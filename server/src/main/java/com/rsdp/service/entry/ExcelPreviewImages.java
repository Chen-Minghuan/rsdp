package com.rsdp.service.entry;

import com.rsdp.dto.response.PreviewDataRow.PreviewRowImage;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.ExcelImageExtractor.EmbeddedImage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.imageio.ImageIO;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Excel 清洗预览图。缓存与临时上传共用批次命名规则，导入和定时回收共用清理入口。 */
@Slf4j
@Component
final class ExcelPreviewImages {
    private final Path root;

    ExcelPreviewImages() {
        this(Path.of(System.getProperty("java.io.tmpdir"), "rsdp-preview-images"));
    }

    ExcelPreviewImages(Path root) {
        this.root = root;
    }

    private static String uploadPrefix(String batchId) {
        return "preview-images/" + sanitizeFileName(batchId) + "/";
    }

    static String uploadKey(String batchId, String tempImageKey, String extension) {
        return uploadPrefix(batchId) + sanitizeFileName(tempImageKey) + "." + normalizeImageFormat(extension);
    }

    /** 按批次清除存储端全部临时上传图和本地行缓存，单步失败不阻断导入或另一项清理。 */
    void cleanBatch(StorageService storageService, String batchId) {
        if (!StringUtils.hasText(batchId)) return;
        try {
            int deleted = storageService.deleteByPrefix(uploadPrefix(batchId));
            if (deleted > 0) {
                log.info("清理预览上传临时图片 {} 个，batchId={}", deleted, batchId);
            }
        } catch (Exception e) {
            log.warn("清理预览上传临时图片失败，batchId={}", batchId, e);
        }
        try {
            Path cacheDir = previewImageCacheDir(batchId);
            if (Files.exists(cacheDir)) {
                deleteDirectory(cacheDir);
                log.info("清理预览行图缓存目录，batchId={}", batchId);
            }
        } catch (Exception e) {
            log.warn("清理预览行图缓存失败，batchId={}", batchId, e);
        }
    }

    void cleanStale() {
        try {
            if (!Files.exists(root)) {
                return;
            }
            long cutoff = System.currentTimeMillis() - 2 * 60 * 60 * 1000L;
            try (var stream = Files.list(root)) {
                stream.forEach(dir -> {
                    try {
                        if (Files.isDirectory(dir) && Files.getLastModifiedTime(dir).toMillis() < cutoff) {
                            deleteDirectory(dir);
                        }
                    } catch (Exception e) {
                        log.warn("清理预览图片缓存目录失败: {}", dir, e);
                    }
                });
            }
        } catch (Exception e) {
            log.warn("启动清理预览图片缓存失败", e);
        }
    }

    private void deleteDirectory(Path dir) throws IOException {
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (Exception e) {
                    log.warn("删除缓存文件失败: {}", path, e);
                }
            });
        }
    }

    List<PreviewRowImage> embeddedThumbnails(int sheet, int row, List<EmbeddedImage> images) {
        List<PreviewRowImage> result = new ArrayList<>();
        for (int i = 0; i < images.size(); i++) {
            EmbeddedImage image = images.get(i);
            if (!isUnsupportedWebImageFormat(image.extension())) {
                addThumbnail(result, buildPreviewImageKey(sheet, row, image.colIndex(), i), image.bytes(), image.extension());
            }
        }
        result.sort(Comparator.comparing(PreviewRowImage::getImageKey, ExcelPreviewImages::compareImageKeys));
        return result;
    }

    List<PreviewRowImage> cachedThumbnails(String batchId, List<PreviewRowImageRef> refs) {
        List<PreviewRowImage> result = new ArrayList<>();
        for (var ref : refs) {
            addThumbnail(result, ref.imageKey(), read(batchId, ref.imageKey()), ref.extension());
        }
        return result;
    }

    private void addThumbnail(List<PreviewRowImage> result, String key, byte[] bytes, String extension) {
        if (bytes == null || bytes.length == 0) return;
        String thumbnail = thumbnail(bytes, extension);
        if (!StringUtils.hasText(thumbnail)) return;
        PreviewRowImage image = new PreviewRowImage();
        image.setImageKey(key);
        image.setContentHash(contentHash(bytes));
        image.setThumbnailBase64(thumbnail);
        image.setByteSize(bytes.length);
        result.add(image);
    }

    /**
     * 为预览行构建内嵌图片元数据，并把原图字节写入本地临时文件缓存，
     * 供按行懒加载缩略图时直接读取，避免每次请求都重新解析整个 Excel。
     *
     * @param batchId          导入批次 ID
     * @param displayRowIndex  展示行号（1-based）
     * @param sheetIndex       工作表索引
     * @param headers          原始表头列表（按物理列顺序）
     * @param imageColumns     图片列物理索引集合
     * @param embeddedImages   Excel 内嵌图片（key = sheetIndex,physicalRowIndex）
     * @return 该行图片元数据列表
     */
    List<PreviewRowImage> rowMetadata(String batchId, int displayRowIndex, int sheetIndex,
                                      List<String> headers, Set<Integer> imageColumns, Set<Integer> swatchColumns,
                                      Map<String, List<EmbeddedImage>> embeddedImages) {
        List<PreviewRowImage> result = new ArrayList<>();
        if (embeddedImages == null || embeddedImages.isEmpty()) {
            return result;
        }
        // displayRowIndex 是 1-based，embeddedImages key 使用 0-based 物理行号
        int physicalRowIndex = displayRowIndex - 1;
        String key = sheetIndex + "," + physicalRowIndex;
        List<EmbeddedImage> rowImages = embeddedImages.get(key);
        if (rowImages == null || rowImages.isEmpty()) {
            return result;
        }
        for (int i = 0; i < rowImages.size(); i++) {
            EmbeddedImage img = rowImages.get(i);
            if (isUnsupportedWebImageFormat(img.extension())) {
                continue;
            }
            String imageKey = buildPreviewImageKey(sheetIndex, physicalRowIndex, img.colIndex(), i);
            cachePreviewImage(batchId, imageKey, img.extension(), img.bytes());
            PreviewRowImage previewImage = new PreviewRowImage();
            previewImage.setImageKey(imageKey);
            previewImage.setContentHash(contentHash(img.bytes()));
            String header = img.colIndex() >= 0 && img.colIndex() < headers.size()
                ? headers.get(img.colIndex())
                : "图片";
            previewImage.setColumnHeader(header);
            previewImage.setPrimaryCandidate(imageColumns.contains(img.colIndex()));
            previewImage.setSwatch(swatchColumns.contains(img.colIndex()));
            if (img.rowIndex() != physicalRowIndex) previewImage.setSharedFromRow(img.rowIndex() + 1);
            previewImage.setByteSize(img.bytes().length);
            result.add(previewImage);
        }
        result.sort(Comparator.comparing(PreviewRowImage::getImageKey, ExcelPreviewImages::compareImageKeys));
        return result;
    }

    /**
     * 缓存未命中回退整文件解析后，把提取结果写回行图缓存（best-effort），
     * 让后续行的懒加载请求直接命中缓存，不再逐行重复整文件解析。
     *
     * @param batchId 批次 ID
     * @param result  内嵌图片提取结果（key 为 "sheetIndex,rowIndex"）
     */
    void cacheWorkbook(String batchId, Map<String, List<EmbeddedImage>> result) {
        if (result == null || result.isEmpty()) {
            return;
        }
        for (Map.Entry<String, List<EmbeddedImage>> entry : result.entrySet()) {
            String[] parts = entry.getKey().split(",");
            if (parts.length != 2) {
                continue;
            }
            int sheetIndex;
            int rowIndex;
            try {
                sheetIndex = Integer.parseInt(parts[0]);
                rowIndex = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                continue;
            }
            List<EmbeddedImage> rowImages = entry.getValue();
            for (int i = 0; i < rowImages.size(); i++) {
                EmbeddedImage img = rowImages.get(i);
                if (isUnsupportedWebImageFormat(img.extension())) {
                    continue;
                }
                cachePreviewImage(batchId, buildPreviewImageKey(sheetIndex, rowIndex, img.colIndex(), i),
                    img.extension(), img.bytes());
            }
        }
    }

    private String buildPreviewImageKey(int sheetIndex, int physicalRowIndex, int colIndex, int imageIndex) {
        return sheetIndex + "," + physicalRowIndex + "," + colIndex + "," + imageIndex;
    }

    /**
     * 预览图片临时文件引用（用于按 sheet/行 列取缓存）。
     */
    record PreviewRowImageRef(String imageKey, String extension) {
        int column() {
            return Integer.parseInt(imageKey.split(",")[2]);
        }
    }

    /**
     * 把预览阶段提取出的原图字节写入本地临时文件缓存。
     */
    private void cachePreviewImage(String batchId, String imageKey, String extension, byte[] bytes) {
        if (!StringUtils.hasText(batchId) || !StringUtils.hasText(imageKey) || bytes == null || bytes.length == 0) {
            return;
        }
        try {
            Path dir = previewImageCacheDir(batchId);
            Files.createDirectories(dir);
            String ext = normalizeImageFormat(extension);
            Path file = dir.resolve(sanitizeFileName(imageKey) + "." + ext);
            Files.write(file, bytes);
        } catch (Exception e) {
            log.warn("写入预览图片缓存失败，batchId={}, imageKey={}", batchId, imageKey, e);
        }
    }

    /**
     * 从本地临时文件缓存读取原图字节。
     */
    byte[] read(String batchId, String imageKey) {
        if (!StringUtils.hasText(batchId) || !StringUtils.hasText(imageKey)) {
            return null;
        }
        try {
            Path dir = previewImageCacheDir(batchId);
            String baseName = sanitizeFileName(imageKey);
            // 缓存文件扩展名在写入时已规范化为 web 格式
            for (String ext : List.of("png", "jpeg", "gif", "webp")) {
                Path file = dir.resolve(baseName + "." + ext);
                if (Files.exists(file)) {
                    return Files.readAllBytes(file);
                }
            }
        } catch (Exception e) {
            log.warn("读取预览图片缓存失败，batchId={}, imageKey={}", batchId, imageKey, e);
        }
        return null;
    }

    /**
     * 列出指定 sheet + 物理行在本地缓存中的所有图片引用。
     */
    List<PreviewRowImageRef> list(String batchId, int sheetIndex, int physicalRowIndex) {
        if (!StringUtils.hasText(batchId)) {
            return List.of();
        }
        String prefix = sheetIndex + "," + physicalRowIndex + ",";
        Path dir = previewImageCacheDir(batchId);
        if (!Files.exists(dir)) {
            return List.of();
        }
        List<PreviewRowImageRef> result = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            stream.forEach(file -> {
                String name = file.getFileName().toString();
                if (!name.startsWith(prefix) || !name.contains(".")) {
                    return;
                }
                String key = name.substring(0, name.lastIndexOf('.'));
                String ext = name.substring(name.lastIndexOf('.') + 1);
                result.add(new PreviewRowImageRef(key, ext));
            });
        } catch (Exception e) {
            log.warn("列取预览图片缓存失败，batchId={}", batchId, e);
        }
        // 按 imageKey 中的 sheetIndex,physicalRowIndex,colIndex,imageIndex 做数值排序，
        // 避免字典序导致 "10" < "2"，从而保证缩略图/克隆顺序与 rowMetadata 一致。
        result.sort(Comparator.comparing(PreviewRowImageRef::imageKey, ExcelPreviewImages::compareImageKeys));
        return result;
    }

    /**
     * 比较两个预览图片 key 的数值顺序。
     *
     * <p>key 格式为 {@code sheetIndex,physicalRowIndex,colIndex,imageIndex}，
     * 必须按整数逐段比较；单纯字符串比较会出现 "10" < "2" 的错误。</p>
     */
    static int compareImageKeys(String k1, String k2) {
        String[] p1 = k1.split(",");
        String[] p2 = k2.split(",");
        int len = Math.min(p1.length, p2.length);
        for (int i = 0; i < len; i++) {
            int cmp = Integer.compare(Integer.parseInt(p1[i]), Integer.parseInt(p2[i]));
            if (cmp != 0) {
                return cmp;
            }
        }
        return Integer.compare(p1.length, p2.length);
    }

    private Path previewImageCacheDir(String batchId) {
        return root.resolve(sanitizeFileName(batchId));
    }

    private static String sanitizeFileName(String name) {
        if (name == null) {
            return "unknown";
        }
        return name.replaceAll("[^a-zA-Z0-9,\\-_]", "_");
    }

    /**
     * 生成 Base64 缩略图 data URL；若图片本身已小于目标尺寸则直接转 Base64。
     */
    static String thumbnail(byte[] imageBytes, String extension) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(imageBytes)) {
            BufferedImage original = ImageIO.read(in);
            if (original == null) {
                return null;
            }
            int w = original.getWidth();
            int h = original.getHeight();
            double scale = Math.min(120.0 / w, 120.0 / h);
            String fmt = normalizeImageFormat(extension);
            if (scale >= 1.0) {
                return toBase64DataUrl(imageBytes, fmt);
            }
            int newW = Math.max(1, (int) (w * scale));
            int newH = Math.max(1, (int) (h * scale));
            BufferedImage thumb = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_RGB);
            var graphics = thumb.createGraphics();
            try {
                graphics.drawImage(original.getScaledInstance(newW, newH, Image.SCALE_SMOOTH), 0, 0, null);
            } finally {
                graphics.dispose();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(thumb, fmt, out);
            return toBase64DataUrl(out.toByteArray(), fmt);
        } catch (Exception e) {
            log.warn("生成预览缩略图失败，extension={}", extension, e);
            return null;
        }
    }

    private static String toBase64DataUrl(byte[] bytes, String format) {
        String mime = switch (format.toLowerCase()) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "webp" -> "image/webp";
            case "gif" -> "image/gif";
            default -> "image/png";
        };
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    static String normalizeImageFormat(String extension) {
        if (!StringUtils.hasText(extension)) {
            return "png";
        }
        String ext = extension.startsWith(".") ? extension.substring(1) : extension;
        ext = ext.toLowerCase();
        return switch (ext) {
            case "jpg", "jpeg", "png", "webp", "gif" -> ext.equals("jpg") ? "jpeg" : ext;
            default -> "png";
        };
    }

    static boolean isUnsupportedWebImageFormat(String extension) {
        if (!StringUtils.hasText(extension)) {
            return false;
        }
        String ext = extension.startsWith(".") ? extension.substring(1) : extension;
        return Set.of("emf", "wmf", "tiff", "tif").contains(ext.toLowerCase());
    }

    /**
     * 计算图片字节数组的内容哈希（SHA-256，十六进制小写），用于跨行锚定图片去重。
     *
     * @param bytes 图片字节
     * @return 十六进制哈希；bytes 为空时返回空字符串
     */
    static String contentHash(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        try {
            return ContentHashes.sha256Hex(bytes);
        } catch (Exception e) {
            // 沿用旧批次的失败回退格式。
            return bytes.length + ":" + bytes[0] + ":" + bytes[bytes.length - 1];
        }
    }
}
