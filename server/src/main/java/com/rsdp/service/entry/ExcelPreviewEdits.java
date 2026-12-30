package com.rsdp.service.entry;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.response.PreviewDataRow;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.service.entry.ExcelAiImportService.PreviewImageContent;
import com.rsdp.service.entry.ExcelWorkbookFiles.EmbeddedImagesResult;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelPreviewEdits {

    private final ExcelPreviewImages previewImages;
    private final ExcelImportBatchMapper batchMapper;
    private final StorageService storageService;
    private final ObjectMapper objectMapper;
    private final ExcelImportRowService excelImportRowService;
    private final ExcelWorkbookFiles excelWorkbookFiles;
    private final ExcelPhysicalLayout excelPhysicalLayout;

    Map<Integer, List<String>> loadRowOverrideImages(String batchId) {
        return parseRowOverrideImages(batchId, false);
    }

    /**
     * 备份批次下所有行级覆盖图片（重新初始化行记录前调用）。
     */
    Map<Integer, List<String>> preserveRowOverrideImages(String batchId) {
        return parseRowOverrideImages(batchId, true);
    }

    private Map<Integer, List<String>> parseRowOverrideImages(String batchId, boolean logOnEmpty) {
        Map<Integer, List<String>> result = new HashMap<>();
        try {
            List<ExcelImportRow> rows = excelImportRowService.listByBatch(batchId);
            for (ExcelImportRow importRow : rows) {
                if (!StringUtils.hasText(importRow.getOverrideImageAssetIds())) {
                    continue;
                }
                List<String> keys = objectMapper.readValue(importRow.getOverrideImageAssetIds(),
                    new TypeReference<List<String>>() {
                    });
                if (keys != null && !keys.isEmpty() && importRow.getExcelRowNumber() != null) {
                    result.put(importRow.getExcelRowNumber(), keys);
                }
            }
        } catch (Exception e) {
            log.warn("解析行覆盖图片失败，batchId={}", batchId, e);
        }
        return result;
    }

    List<PreviewDataRow.PreviewRowImage> getPreviewRowImages(String batchId, int rowIndex) {
        ExcelImportBatch batch = excelWorkbookFiles.getAccessibleBatch(batchId);
        if (rowIndex < 1) {
            return List.of();
        }
        int sheetIndex = batch.getSheetIndex() != null ? batch.getSheetIndex() : 0;

        if ("entry_draft".equals(batch.getStatus())) {
            var override = loadRowOverrideImages(batchId).getOrDefault(rowIndex,List.of());
            if (!override.isEmpty()) {
                var result = new ArrayList<PreviewDataRow.PreviewRowImage>();
                for (var key : override) {
                    var image = loadPreviewImage(batchId,key);
                    if (image==null) throw new BusinessException("补充图已失效，请重新选择");
                    var item = new PreviewDataRow.PreviewRowImage();
                    item.setImageKey(key);
                    item.setContentHash(ExcelPreviewImages.contentHash(image.bytes()));
                    item.setByteSize(image.bytes().length);
                    item.setThumbnailBase64(ExcelPreviewImages.thumbnail(image.bytes(), image.contentType().substring(6)));
                    result.add(item);
                }
                return result;
            }
        }

        // 优先从 getPreviewData 阶段写入的本地临时文件缓存读取原图，
        // 避免每个按行请求都重新解析整个 Excel（大文件并发时会导致 OOM）。
        var refs = previewImages.list(batchId, sheetIndex, rowIndex - 1);
        if (refs.isEmpty()) {
            // 缓存未命中：可能是缓存过期或 getPreviewData 失败，回退到重新解析 Excel（仅当前行）。
            // 提取后把全量结果写回缓存（5.9 遗留收口）：否则 N 行缓存未命中 = N 次整文件解析，
            // 虽单次提取有 maxTotalImageMb 上限截断，重复解析的 CPU/IO 与瞬时堆占用仍会叠加
            byte[] fileBytes = excelWorkbookFiles.readBatchFileBytes(batch);
            if (fileBytes == null || fileBytes.length == 0) {
                return List.of();
            }
            EmbeddedImagesResult embeddedImagesResult = excelWorkbookFiles.loadEmbeddedImages(fileBytes, batch);
            previewImages.cacheWorkbook(batchId, embeddedImagesResult.images());
            var images = embeddedImagesResult.images().getOrDefault(sheetIndex + "," + (rowIndex - 1), List.of());
            return previewImages.embeddedThumbnails(sheetIndex, rowIndex - 1, images);
        }
        return previewImages.cachedThumbnails(batchId, refs);
    }

    String uploadPreviewImage(String batchId, MultipartFile file) {
        assertBatchEditable(excelWorkbookFiles.getAccessibleBatch(batchId));
        if (file == null || file.isEmpty()) {
            throw new BusinessException("上传图片不能为空");
        }
        String extension = resolveExtension(file.getContentType());
        String tempImageKey = IdGenerator.imageId();
        String objectKey = ExcelPreviewImages.uploadKey(batchId, tempImageKey, extension);
        try {
            storageService.store(file.getInputStream(), objectKey, file.getSize(), file.getContentType());
        } catch (IOException e) {
            log.error("上传预览图片失败，batchId={}", batchId, e);
            throw new BusinessException("上传预览图片失败: " + ExcelImportExecution.safeErrorMessage(e));
        }
        return tempImageKey;
    }

    PreviewImageContent loadPreviewImage(String batchId, String tempImageKey) {
        var batch=excelWorkbookFiles.getAccessibleBatch(batchId);
        if (!StringUtils.hasText(tempImageKey)) {
            return null;
        }
        // 原格放大查看只接受当前批次、当前工作表实际存在的四段物理定位键。
        if (tempImageKey.matches("[0-9]{1,7}(,[0-9]{1,7}){3}")) {
            if (!"entry_draft".equals(batch.getStatus())) return null;
            String[] index=tempImageKey.split(",");
            int sheet=Integer.parseInt(index[0]), row=Integer.parseInt(index[1]);
            if (sheet!=(batch.getSheetIndex()==null?0:batch.getSheetIndex())) return null;
            for (var ref:previewImages.list(batchId,sheet,row)) {
                if (!tempImageKey.equals(ref.imageKey())) continue;
                byte[] bytes=previewImages.read(batchId,ref.imageKey());
                return bytes==null?null:new PreviewImageContent(bytes,previewImageContentType(ref.extension()));
            }
            return null;
        }
        // 临时图片扩展名在存储时已规范化为 web 格式；按 key 反查文件，
        // 命中哪个扩展名就按该扩展名回 Content-Type（不再由调用方猜默认 jpeg）
        for (String ext : List.of("jpeg", "png", "gif", "webp")) {
            String objectKey = ExcelPreviewImages.uploadKey(batchId, tempImageKey, ext);
            try (InputStream in = storageService.get(objectKey)) {
                return new PreviewImageContent(in.readAllBytes(), previewImageContentType(ext));
            } catch (IOException e) {
                // 该扩展名不存在，继续尝试下一个
            }
        }
        return null;
    }

    static void assertBatchEditable(ExcelImportBatch batch) {
        if (!"pending".equals(batch.getStatus()) && !"entry_draft".equals(batch.getStatus())) {
            throw new BusinessException("批次正在导入中或已结束，不能再编辑（当前状态: " + batch.getStatus() + "）");
        }
    }

    static String previewImageContentType(String extension) {
        return switch (extension.toLowerCase()) {
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            default -> "image/jpeg";
        };
    }

    void setRowImageOverrides(String batchId, int rowIndex, List<String> tempImageKeys) {
        ExcelImportBatch editable = excelWorkbookFiles.getAccessibleBatch(batchId);
        assertBatchEditable(editable);
        if ("entry_draft".equals(editable.getStatus())) {
            assertBatchEditable(batchMapper.selectForUpdate(batchId));
            if (batchMapper.isEntryLocked(batchId, rowIndex)) throw new BusinessException("已提交的商品不能修改图片");
        }
        ExcelImportRow row = excelImportRowService.findByBatchAndRowNumber(batchId, rowIndex);
        Long rowId;
        if (row == null) {
            // 数据清洗阶段（导入前）ExcelImportRow 尚未创建，需要占位行来持久化覆盖图。
            // 导入主流程开始时会整体删除重建行记录，并通过 preserveRowOverrideImages 恢复覆盖图。
            rowId = excelImportRowService.createPreviewPlaceholderRow(batchId, rowIndex);
        } else {
            rowId = row.getRowId();
        }
        if (rowId == null) {
            throw new BusinessException("导入行不存在: batchId=" + batchId + ", rowIndex=" + rowIndex);
        }
        List<String> effective = tempImageKeys == null ? List.of()
            : tempImageKeys.stream().filter(StringUtils::hasText).distinct().toList();
        excelImportRowService.updateImageOverrides(rowId, effective);
    }

    List<String> cloneRowImages(String batchId, int sourceRowIndex, int targetRowIndex, Set<String> excluded) {
        ExcelImportBatch batch = excelWorkbookFiles.getAccessibleBatch(batchId);
        assertBatchEditable(batch);
        if (sourceRowIndex < 1 || targetRowIndex < 1) {
            throw new BusinessException("行号必须大于 0");
        }
        if (sourceRowIndex == targetRowIndex) {
            throw new BusinessException("源行与目标行不能相同");
        }
        // 同入库规则，源行已换图时只复用生效的覆盖图，不能把被替换的原图再追加回来。
        var overrides = loadRowOverrideImages(batchId).getOrDefault(sourceRowIndex, List.of());
        List<String> effective = overrides.isEmpty() ? cloneEmbeddedImages(batch, sourceRowIndex - 1, excluded)
            : overrides.stream().filter(StringUtils::hasText).distinct().filter(key -> {
                if (excluded.isEmpty()) return true;
                var image = loadPreviewImage(batchId, key);
                if (image == null) throw new BusinessException("补充图已失效，请重新选择");
                return !excluded.contains(ExcelPreviewImages.contentHash(image.bytes()));
            }).toList();
        if (effective.isEmpty()) throw new BusinessException("源行没有可复制的商品主图");
        setRowImageOverrides(batchId, targetRowIndex, effective);
        log.info("复制行图片完成，batchId={}, sourceRow={}, targetRow={}, clonedCount={}",
            batchId, sourceRowIndex, targetRowIndex, effective.size());
        return effective;
    }

    private record CloneImage(int column, String extension, Supplier<byte[]> bytes) {}

    private List<String> cloneEmbeddedImages(ExcelImportBatch batch, int row, Set<String> excluded) {
        String batchId = batch.getBatchId();
        int sheet = batch.getSheetIndex() != null ? batch.getSheetIndex() : 0;
        var images = new ArrayList<CloneImage>();
        var refs = previewImages.list(batchId, sheet, row);
        if (refs.isEmpty()) {
            var embedded = excelWorkbookFiles.loadEmbeddedImages(batch);
            for (var image : embedded.images().getOrDefault(sheet + "," + row, List.of())) {
                if (!ExcelPreviewImages.isUnsupportedWebImageFormat(image.extension())) {
                    images.add(new CloneImage(image.colIndex(), image.extension(), image::bytes));
                }
            }
        } else {
            for (var ref : refs) {
                images.add(new CloneImage(ref.column(), ref.extension(), () -> previewImages.read(batchId, ref.imageKey())));
            }
        }

        // 覆盖图的第一张会直接成为主图。两条路径均按主图优先、物理列升序、同列保留原序复制。
        var layout = excelPhysicalLayout.loadPhysicalLayout(batch);
        boolean strict = layout != null && layout.hasImageColumns();
        images.sort(Comparator.comparing((CloneImage image) -> strict && !layout.imageColumns().contains(image.column()))
            .thenComparingInt(CloneImage::column));
        var keys = new ArrayList<String>();
        for (var image : images) {
            // 商品图已全部排除，不能继续复制色卡或细节图充当主图。
            if (keys.isEmpty() && strict && !layout.imageColumns().contains(image.column())) break;
            byte[] bytes = image.bytes().get();
            if (bytes == null || bytes.length == 0) throw new BusinessException("源行图片读取失败，请刷新预览后重试");
            if (!excluded.isEmpty() && excluded.contains(ExcelPreviewImages.contentHash(bytes))) continue;
            keys.add(storeClonedPreviewImage(batchId, bytes, image.extension()));
        }
        return keys;
    }

    /** 写入临时存储，任一图片失败都保留目标行原有设置，避免后续辅助图被升为主图。 */
    private String storeClonedPreviewImage(String batchId, byte[] bytes, String extension) {
        String newKey = IdGenerator.imageId();
        String normalizedExt = ExcelPreviewImages.normalizeImageFormat(extension);
        String objectKey = ExcelPreviewImages.uploadKey(batchId, newKey, normalizedExt);
        String contentType = switch (normalizedExt.toLowerCase()) {
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            default -> "image/jpeg";
        };
        try {
            storageService.store(new ByteArrayInputStream(bytes), objectKey, bytes.length, contentType);
            return newKey;
        } catch (IOException e) {
            log.warn("克隆行图片写入存储失败，batchId={}, objectKey={}", batchId, objectKey, e);
            throw new BusinessException("复制行图片失败，请稍后重试");
        }
    }

    static String resolveExtension(String contentType) {
        if (contentType == null) {
            return "jpg";
        }
        return switch (contentType.toLowerCase()) {
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/webp" -> "webp";
            case "image/bmp" -> "bmp";
            default -> "jpg";
        };
    }
}
