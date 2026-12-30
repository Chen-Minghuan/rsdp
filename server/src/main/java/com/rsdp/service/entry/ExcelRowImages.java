package com.rsdp.service.entry;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.entity.ImageAssets;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.entry.ExcelAiImportService.PreviewImageContent;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.service.entry.ExcelPhysicalLayout.PhysicalLayout;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ExcelImageExtractor;
import com.rsdp.util.IdGenerator;
import com.rsdp.util.ImageDimensions;
import com.rsdp.util.ImageUrlDownloads;
import com.rsdp.util.ImageUrlValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelRowImages {

    private final ImageAssetsMapper imageAssetsMapper;
    private final StorageService storageService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final ExcelImportRowService excelImportRowService;
    private final ExcelPreviewEdits excelPreviewEdits;

    @Value("${rsdp.import.allowed-image-hosts:}")
    private Set<String> allowedImageHosts = Set.of();

    List<DownloadedImage> downloadUrlImages(ProductImportRow row, int rowIndex) {
        List<DownloadedImage> images = new ArrayList<>();
        if (StringUtils.hasText(row.getPrimaryImageUrl())) {
            String url = row.getPrimaryImageUrl().trim();
            if (!ExcelRowRules.looksLikeUrl(url)) {
                log.debug("第 {} 行主图值不是 URL，跳过: {}", rowIndex, url);
            } else if (ImageUrlValidator.isAllowed(url, allowedImageHosts)) {
                DownloadedImage image = downloadImage(url, true);
                if (image != null) {
                    images.add(image);
                }
            } else {
                log.warn("第 {} 行主图 URL 不安全，已跳过: {}", rowIndex, url);
            }
        }
        if (StringUtils.hasText(row.getDetailImageUrls())) {
            for (String url : row.getDetailImageUrls().split("[，,]")) {
                url = url.trim();
                if (url.isBlank()) {
                    continue;
                }
                if (!ExcelRowRules.looksLikeUrl(url)) {
                    log.debug("第 {} 行详情图值不是 URL，跳过: {}", rowIndex, url);
                    continue;
                }
                if (ImageUrlValidator.isAllowed(url, allowedImageHosts)) {
                    DownloadedImage image = downloadImage(url, false);
                    if (image != null) {
                        images.add(image);
                    }
                } else {
                    log.warn("第 {} 行详情图 URL 不安全，已跳过: {}", rowIndex, url);
                }
            }
        }
        return images;
    }

    static DownloadedImage downloadImage(String url, boolean primary) {
        ImageUrlDownloads.FetchResult fetched = ImageUrlDownloads.fetch(url);
        if (fetched == null) {
            return null;
        }
        return new DownloadedImage(url, fetched.bytes(), fetched.contentType(), primary, false,
            ExcelPreviewImages.contentHash(fetched.bytes()));
    }

    /**
     * 加载用户在数据清洗页覆盖到当前行的图片（临时存储）。
     *
     * <p>覆盖图片统一视为产品级图片，第一张设为主图候选；导入流程后续会把它迁移到
     * 正式 {@code images/} 路径并登记/更新 image_assets。</p>
     */
    List<DownloadedImage> loadOverrideImages(String batchId, Long importRowId, int rowIndex,
                                                     List<String> rowIssues) {
        if (importRowId == null || !StringUtils.hasText(batchId)) {
            return List.of();
        }
        ExcelImportRow importRow = excelImportRowService.findById(importRowId);
        if (importRow == null || !StringUtils.hasText(importRow.getOverrideImageAssetIds())) {
            return List.of();
        }
        List<String> tempImageKeys;
        try {
            tempImageKeys = objectMapper.readValue(importRow.getOverrideImageAssetIds(), new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            log.warn("解析行覆盖图片失败，rowId={}", importRowId, e);
            return List.of();
        }
        if (tempImageKeys == null || tempImageKeys.isEmpty()) {
            return List.of();
        }
        List<DownloadedImage> result = new ArrayList<>();
        boolean primaryAssigned = false;
        for (String key : tempImageKeys) {
            PreviewImageContent image = excelPreviewEdits.loadPreviewImage(batchId, key);
            if (image == null || image.bytes() == null || image.bytes().length == 0) {
                log.warn("第 {} 行覆盖图片临时文件缺失，tempImageKey={}", rowIndex, key);
                rowIssues.add("覆盖图片临时文件缺失: " + key);
                continue;
            }
            byte[] bytes = image.bytes();
            // Content-Type 由 loadPreviewImage 按实际存储扩展名解析，不再二次探测
            result.add(new DownloadedImage("override://" + key, bytes, image.contentType(), !primaryAssigned, false,
                ExcelPreviewImages.contentHash(bytes)));
            primaryAssigned = true;
        }
        return result;
    }

    static List<DownloadedImage> extractEmbeddedImagesForRow(
        Map<String, List<ExcelImageExtractor.EmbeddedImage>> embeddedImages, int rowIndex, Integer physicalRowIndex,
        PhysicalLayout physicalLayout, int sheetIndex, List<String> rowIssues) {
        // 物理行号（0-based）：优先取导入时重建的真实行号（双行表头/标题行/空行场景仍精确）；
        // 缺失时回退旧的「rowIndex - 1」换算（表头 1 行假设），保证行为不劣化。
        // ExcelImageExtractor 的 key 格式为 "sheetIndex,physicalRowIndex"，按批次 sheet_index 取本工作表的图。
        int physicalRow = physicalRowIndex != null ? physicalRowIndex : rowIndex - 1;
        String key = sheetIndex + "," + physicalRow;
        List<ExcelImageExtractor.EmbeddedImage> images = embeddedImages.get(key);
        if (images == null || images.isEmpty()) {
            return Collections.emptyList();
        }
        List<DownloadedImage> result = new ArrayList<>();
        // 同行图片列锚多张内嵌图时仅首个升主图，其余降为详情图，
        // 避免同一 RSPU 产生多条 is_primary=true（P2-13）
        boolean primaryAssigned = false;
        boolean smallPrimaryReported = false;
        for (ExcelImageExtractor.EmbeddedImage img : images) {
            String extension = img.extension() != null ? img.extension().toLowerCase() : "jpg";
            // 非 web 图片格式（EMF/WMF/TIFF）浏览器无法渲染，跳过不入库并记入行失败明细
            // （提取器内已提前跳过同类格式，此处为双保险）
            if (extension.equals("emf") || extension.equals("wmf") || extension.equals("tiff")) {
                log.warn("第 {} 行内嵌图片格式不支持（{}），已跳过", rowIndex, extension);
                rowIssues.add("不支持的图片格式: " + extension);
                continue;
            }
            boolean primary = false;
            boolean variantLevel = false;
            if (physicalLayout != null && physicalLayout.maxDataColumn() >= 0) {
                // 数据区域之外的图（logo/二维码/装饰图）不视为产品图
                if (img.colIndex() < physicalLayout.minDataColumn() || img.colIndex() > physicalLayout.maxDataColumn()) {
                    log.debug("第 {} 行忽略数据区域外的内嵌图，colIndex={}", rowIndex, img.colIndex());
                    continue;
                }
                // 锚定在图片列的图是产品主图候选（每行仅首个升主图）；
                // 其他数据列（如规格/模块列）的图是模块样式示例图，归属本行变体
                boolean inImageColumn = physicalLayout.imageColumns().contains(img.colIndex());
                // 过小的内嵌图（图标/缩略图/装饰角标）不具升主图资格，降级为详情图，
                // 避免小图被升主图后再被 AI 裁剪放大导致画质崩坏；
                // 首个被拒候选记行级问题——全行图都被尺寸拦截时用户可见根因（2026-11-04 实测暴露：
                // WPS 压缩粘贴的 110px 缩略图导致整批产品无主图且无反馈）
                if (inImageColumn && !primaryAssigned) {
                    if (isTooSmallForPrimary(img.bytes())) {
                        if (!smallPrimaryReported) {
                            rowIssues.add("内嵌图片宽或高不足 " + MIN_PRIMARY_IMAGE_PIXELS
                                + "px，未设为主图（已降级为详情图）；请关闭表格软件的图片压缩后重新插入原图");
                            smallPrimaryReported = true;
                        }
                    } else {
                        primary = true;
                        primaryAssigned = true;
                    }
                }
                variantLevel = physicalLayout.hasImageColumns() && !inImageColumn;
            }
            String contentType = switch (extension) {
                case "png" -> "image/png";
                case "gif" -> "image/gif";
                case "bmp" -> "image/bmp";
                default -> "image/jpeg";
            };
            result.add(new DownloadedImage("embedded://" + img.rowIndex() + "-" + img.colIndex(),
                img.bytes(), contentType, primary, variantLevel, ExcelPreviewImages.contentHash(img.bytes()),
                physicalLayout != null && physicalLayout.swatchColumns().contains(img.colIndex())));
        }
        return result;
    }

    /** 升主图的最小像素尺寸：小于该尺寸的内嵌图视为图标/缩略图，不具备主图资格
     *  （WPS/Excel 压缩粘贴的 ~110px 缩略图在此被拦截——低清主图不可用，宁缺毋滥） */
    private static final int MIN_PRIMARY_IMAGE_PIXELS = 200;

    /**
     * 判断内嵌图是否过小、不具备升主图资格。
     *
     * <p>解码失败（格式异常等）时返回 false——不阻断原有挂接逻辑，由后续流程容错。</p>
     *
     * @param bytes 图片字节
     * @return 宽或高小于 {@link #MIN_PRIMARY_IMAGE_PIXELS} 像素（图标/装饰级）时返回 true
     */
    private static boolean isTooSmallForPrimary(byte[] bytes) {
        return imageDimensionBelow(bytes, MIN_PRIMARY_IMAGE_PIXELS);
    }

    /** 宽或高小于 limit 像素时返回 true；解码失败返回 false（不阻断原流程）。 */
    private static boolean imageDimensionBelow(byte[] bytes, int limit) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) {
                return false;
            }
            return image.getWidth() < limit || image.getHeight() < limit;
        } catch (Exception e) {
            log.debug("内嵌图尺寸探测失败，按原逻辑处理：{}", e.getMessage());
            return false;
        }
    }

    /**
     * 将下载的图片写入对象存储（事务外调用）。
     *
     * <p>MinIO 不参与 DB 事务，必须先于行事务执行；存储失败的图片记入 rowIssues
     * （用户可在批次失败明细中看到），不再静默降级。</p>
     *
     * @param images    已下载的图片
     * @param rowIssues 行级问题收集器
     * @return 存储成功的图片列表
     */
    List<StoredImage> storeImages(List<DownloadedImage> images, List<String> rowIssues) {
        if (images == null || images.isEmpty()) {
            return List.of();
        }
        List<StoredImage> stored = new ArrayList<>();
        for (DownloadedImage downloaded : images) {
            String imageId = IdGenerator.imageId();
            String extension = ExcelPreviewEdits.resolveExtension(downloaded.contentType());
            String objectKey = "images/" + imageId + "." + extension;
            try {
                storageService.store(new ByteArrayInputStream(downloaded.bytes()), objectKey,
                    downloaded.bytes().length, downloaded.contentType());
            } catch (IOException e) {
                log.error("存储图片失败，imageId={}, source={}", imageId, downloaded.source(), e);
                rowIssues.add("图片存储失败: " + downloaded.source());
                continue;
            }
            int[] dims = ImageDimensions.read(downloaded.bytes());
            stored.add(new StoredImage(imageId, objectKey, extension, downloaded.contentType(),
                downloaded.bytes().length, downloaded.primary(), downloaded.variantLevel(), downloaded.contentHash(),
                dims != null ? dims[0] : null, dims != null ? dims[1] : null));
        }
        return stored;
    }

    /**
     * 登记已存储图片的 image_assets 元数据（事务内调用，纯数据库写入）。
     *
     * @param rspuId        所属 RSPU
     * @param variantId     所属变体（可为 null）
     * @param images        已存储的图片列表
     * @param allowPrimary  是否允许产生主图；false 时全部登记为详情图
     *                      （同产品模块行的规格图不应覆盖组主图）
     * @param strictPrimary 严格主图模式（表格有明确图片列时启用）：
     *                      true 时只有标记为 primary 的图（产品图样列的图）才能成为主图，
     *                      规格模块示例图等不再兜底升主图，行内无产品图样图则该产品无主图；
     *                      false 时保持旧行为（无 primary 标记则首图升主图）
     * @param importCache   批次导入缓存（查重快照按 rspu_id 缓存，miss 时单查回填）
     * @return 登记结果：主图 objectKey + 本次是否新登记了主图；未登记任何图片时为 null
     */
    ImageRegistration registerImages(String rspuId, String variantId, List<StoredImage> images,
                                             boolean allowPrimary, boolean strictPrimary,
                                             BatchImportCache importCache) {
        if (images == null || images.isEmpty()) {
            return null;
        }
        // 跨导入查重（V31 content_hash）：同 RSPU 已登记同内容图片时跳过重复登记——
        // 重复/更新导入、跨行锚定组合图分发不再产生图片副本；
        // 库中已有主图时本轮不再设新主图（防多主图并存），主图 objectKey 直接复用库中值。
        // 快照按 rspu_id 进批次缓存：原实现每次调用都 selectList，同一产品组的模块行
        // 会重复查同一 RSPU 的全部图片；本行新登记图片追加回缓存，保证同行第二次调用
        // （变体图）与后续同组行可见，对齐原"同事务/已提交 re-select"语义
        importCache.touchedRspuIds.add(rspuId);
        List<ImageAssets> existingImages = importCache.imagesByRspuId.computeIfAbsent(rspuId,
            id -> new ArrayList<>(imageAssetsMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<ImageAssets>()
                    .eq("rspu_id", id))));
        Map<String, ImageAssets> existingByHash = new HashMap<>();
        String existingPrimaryKey = null;
        for (ImageAssets existing : existingImages) {
            if (StringUtils.hasText(existing.getContentHash())) {
                existingByHash.putIfAbsent(existing.getContentHash(), existing);
            }
            if (Boolean.TRUE.equals(existing.getPrimary()) && existingPrimaryKey == null) {
                existingPrimaryKey = existing.getStoragePath();
            }
        }

        String primaryObjectKey = existingPrimaryKey;
        // 本行是否新登记了主图：库中已有主图（existingPrimaryKey 复用）不算，
        // 供调用方区分「本行新主图入库」与「库中已有主图」，避免重导入重复创建 AI 识别任务（0.2 修复）
        boolean newPrimaryRegistered = false;
        boolean hasPrimary = images.stream().anyMatch(StoredImage::primary);
        List<ImageAssets> newAssets = new ArrayList<>();
        for (int i = 0; i < images.size(); i++) {
            StoredImage stored = images.get(i);
            if (StringUtils.hasText(stored.contentHash()) && existingByHash.containsKey(stored.contentHash())) {
                continue;
            }
            boolean isPrimary = allowPrimary && primaryObjectKey == null
                && (stored.primary() || (!strictPrimary && !hasPrimary && i == 0));
            ImageAssets imageAsset = new ImageAssets();
            imageAsset.setImageId(stored.imageId());
            imageAsset.setRspuId(rspuId);
            imageAsset.setVariantId(variantId);
            imageAsset.setImageType(isPrimary ? "white_bg" : "detail");
            imageAsset.setStoragePath(stored.objectKey());
            imageAsset.setPrimary(isPrimary);
            imageAsset.setAiProcessed(false);
            imageAsset.setFileSize(stored.size());
            imageAsset.setFormat(stored.extension());
            // 内容哈希落库（V31）：StoredImage.contentHash 为组内去重时已算好的 SHA-256
            imageAsset.setContentHash(stored.contentHash());
            imageAsset.setWidth(stored.width());
            imageAsset.setHeight(stored.height());
            imageAsset.setUploadedBy(SecurityOperatorContext.currentUsername());
            imageAsset.setCreatedAt(LocalDateTime.now());
            newAssets.add(imageAsset);
            if (StringUtils.hasText(stored.contentHash())) {
                existingByHash.put(stored.contentHash(), imageAsset);
            }

            if (isPrimary) {
                primaryObjectKey = stored.objectKey();
                newPrimaryRegistered = true;
            }
        }
        if (!newAssets.isEmpty()) {
            // 批量插入（ImageAssetsMapper.insertBatch，与 ProductService 录入路径同一惯例）；
            // 审计保持逐条：审计粒度为每个新建实体一条 audit_log，且 AuditLogService 经
            // AuditLogWriter 异步落库，不占用导入线程的数据库往返
            imageAssetsMapper.insertBatch(newAssets);
            for (ImageAssets imageAsset : newAssets) {
                auditLogService.logCreate("image_assets", imageAsset.getImageId(), imageAsset,
                    SecurityOperatorContext.currentUsername());
            }
            existingImages.addAll(newAssets);
        }
        return new ImageRegistration(primaryObjectKey, newPrimaryRegistered);
    }

    /**
     * 图片登记结果：主图 objectKey + 本次调用是否新登记了主图
     * （库中已有主图复用时 newPrimaryRegistered=false，用于决定是否触发 AI 识别任务）。
     */
    record ImageRegistration(String primaryObjectKey, boolean newPrimaryRegistered) {
    }

    record DownloadedImage(String source, byte[] bytes, String contentType, boolean primary,
                           boolean variantLevel, String contentHash, boolean swatch) {
        DownloadedImage(String source, byte[] bytes, String contentType, boolean primary,
                        boolean variantLevel, String contentHash) {
            this(source, bytes, contentType, primary, variantLevel, contentHash, false);
        }
    }

    /** 已写入对象存储的图片（事务外产出，事务内只登记元数据）。 */
    record StoredImage(String imageId, String objectKey, String extension, String contentType,
                               long size, boolean primary, boolean variantLevel, String contentHash,
                               Integer width, Integer height) {
    }
}
