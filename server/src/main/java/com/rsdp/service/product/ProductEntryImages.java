package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.OfficeProductIntakeRequest.Image;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.IdGenerator;
import com.rsdp.util.ImageDimensions;
import com.rsdp.util.ImageUploadValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@RequiredArgsConstructor
final class ProductEntryImages {

    private final RspuMapper rspuMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final ImageUploadValidator imageUploadValidator;
    private final StorageService storageService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final ProductSubjectCropService subjectCropService;
    private final String maxFileSize;

    Map<UUID, String> publishOfficeImages(String rspuId, List<Image> images, Map<UUID, String> previous) throws IOException {
        Map<UUID, String> updated = new LinkedHashMap<>();
        List<String> stored = new ArrayList<>();
        registerStorageRollbackCleanup(stored);
        for (Image image : images) {
            boolean primary = updated.isEmpty();
            String contentHash = ContentHashes.sha256Hex(image.content());
            String previousId = previous.get(image.id());
            ImageAssets asset = previousId == null ? null : imageAssetsMapper.selectById(previousId);
            if (asset != null && rspuId.equals(asset.getRspuId()) && contentHash.equals(asset.getContentHash())) {
                if (Boolean.TRUE.equals(asset.getPrimary()) != primary) {
                    var before = objectMapper.valueToTree(asset);
                    asset.setPrimary(primary);
                    imageAssetsMapper.updateById(asset);
                    auditLogService.logUpdate("image_assets", asset.getImageId(), before, asset,
                        SecurityOperatorContext.currentUsername());
                }
            } else {
                String format = switch (image.mediaType()) {
                    case "image/jpeg" -> "jpg";
                    case "image/png" -> "png";
                    case "image/webp" -> "webp";
                    default -> throw new BusinessException("商品图片格式不支持");
                };
                String id = IdGenerator.imageId();
                String path = storageService.store(new ByteArrayInputStream(image.content()), "images/" + id + "." + format,
                    image.content().length, image.mediaType());
                stored.add(path);
                asset = new ImageAssets();
                asset.setImageId(id);
                asset.setRspuId(rspuId);
                asset.setImageType("original");
                asset.setPrimary(primary);
                asset.setAiProcessed(false);
                asset.setStoragePath(path);
                asset.setContentHash(contentHash);
                asset.setFileSize((long) image.content().length);
                asset.setFormat(format);
                asset.setUploadedBy(SecurityOperatorContext.currentUsername());
                asset.setCreatedAt(LocalDateTime.now());
                int[] dimensions = ImageDimensions.read(image.content());
                if (dimensions != null) {
                    asset.setWidth(dimensions[0]);
                    asset.setHeight(dimensions[1]);
                }
                imageAssetsMapper.insert(asset);
                auditLogService.logCreate("image_assets", id, asset, SecurityOperatorContext.currentUsername());
            }
            updated.put(image.id(), asset.getImageId());
        }
        for (String oldId : previous.values()) {
            if (updated.containsValue(oldId)) continue;
            ImageAssets removed = imageAssetsMapper.selectById(oldId);
            if (removed == null || !rspuId.equals(removed.getRspuId())) continue;
            imageAssetsMapper.deleteById(oldId);
            auditLogService.logUpdate("image_assets", oldId, removed, Map.of("removedFromOfficeRevision", true),
                SecurityOperatorContext.currentUsername());
        }
        return updated;
    }

    /**
     * 保存录入图片（可选）：第一张为主图，逐张写入 image_assets 并记审计。
     *
     * <p>主图 AI 智能裁剪不在本事务内同步执行（避免长事务占库连接 + AI 慢/挂导致录入超时），
     * 而是收集主图信息后注册 afterCommit 回调，事务提交后异步投递到 taskExecutor 执行；
     * 事务回滚时裁剪不会执行，也不会产生孤儿裁剪文件。异步裁剪失败只记日志，主图保持原图。</p>
     *
     * <p>图片内容查重（2.5）：每张图写入 {@code content_hash}（SHA-256）。已入库的图片阻止重复建档，单次请求内的重复图片只登记一次。</p>
     */
    List<String> storeEntryImages(String rspuId, String variantId, List<MultipartFile> images) throws IOException {
        List<String> imageIds = new ArrayList<>();
        if (images == null || images.isEmpty()) {
            return imageIds;
        }
        List<String> storedObjectKeys = new ArrayList<>();
        // 先注册再逐张写入，后续图片校验或登记失败时也能清理已经保存的原件。
        registerStorageRollbackCleanup(storedObjectKeys);
        Set<String> seenHashes = new HashSet<>();
        // 主图裁剪所需信息：字节 + imageId + 对象键，事务提交后异步裁剪使用
        byte[] primaryBytes = null;
        String primaryImageId = null;
        String primaryObjectKey = null;
        long maxSize = parseMaxFileSize(maxFileSize);
        for (int i = 0; i < images.size(); i++) {
            MultipartFile image = images.get(i);
            imageUploadValidator.validate(image, maxSize);
            // 本地磁盘存储的 store(MultipartFile) 内部走 transferTo 会移走 Tomcat 上传临时文件，
            // 之后再读内容会 NoSuchFileException；先一次性读入字节，存储与主图裁剪共用
            byte[] imageBytes = image.getBytes();
            String contentHash = ContentHashes.sha256Hex(imageBytes);
            // 同一请求内重复选择同一张图：保留首次出现的图，跳过重登记（首图永不会被跳过，主图口径不变）
            if (contentHash != null && !seenHashes.add(contentHash)) {
                log.info("同一请求内重复图片，跳过重登记，rspuId={}, filename={}", rspuId, image.getOriginalFilename());
                continue;
            }
            // 全库查重：拦截在存储之前，不产生孤儿文件
            if (contentHash != null) {
                ImageAssets duplicate = imageAssetsMapper.selectByContentHash(contentHash);
                if (duplicate != null) {
                    throw new BusinessException(
                        buildFactoryDuplicateMessage(image.getOriginalFilename(), duplicate));
                }
            }
            String imageId = IdGenerator.imageId();
            String objectKey = "images/" + imageId + "." + getExtension(image.getOriginalFilename());
            String storagePath = storageService.store(
                new ByteArrayInputStream(imageBytes), objectKey, imageBytes.length, image.getContentType());
            storedObjectKeys.add(storagePath);

            boolean isPrimary = i == 0;
            ImageAssets imageAsset = new ImageAssets();
            imageAsset.setImageId(imageId);
            imageAsset.setRspuId(rspuId);
            imageAsset.setVariantId(variantId);
            imageAsset.setImageType(isPrimary ? "white_bg" : "detail");
            imageAsset.setStoragePath(storagePath);
            imageAsset.setPrimary(isPrimary);
            imageAsset.setAiProcessed(false);
            imageAsset.setFileSize((long) imageBytes.length);
            imageAsset.setFormat(getExtension(image.getOriginalFilename()));
            // 内容哈希落库（2.5）：供录入查重与跨链路查重命中
            imageAsset.setContentHash(contentHash);
            int[] dims = ImageDimensions.read(imageBytes);
            if (dims != null) {
                imageAsset.setWidth(dims[0]);
                imageAsset.setHeight(dims[1]);
            }
            imageAsset.setUploadedBy(SecurityOperatorContext.currentUsername());
            imageAsset.setCreatedAt(LocalDateTime.now());
            imageAssetsMapper.insert(imageAsset);
            auditLogService.logCreate("image_assets", imageId, imageAsset, SecurityOperatorContext.currentUsername());
            imageIds.add(imageId);

            // 主图智能裁剪信息收集：事务提交后异步执行，AI 识别产品主体并替换主图，
            // 失败时回退原图；响应不等待裁剪，主图可能在裁剪完成前短暂显示原图
            if (isPrimary) {
                primaryBytes = imageBytes;
                primaryImageId = imageId;
                primaryObjectKey = storagePath;
            }
        }
        if (primaryImageId != null) {
            registerPostCommitSubjectCrop(primaryBytes, rspuId, variantId, primaryImageId, primaryObjectKey);
        }
        return imageIds;
    }

    /**
     * 注册主图裁剪任务：事务提交后（afterCommit）异步执行；无活动事务时直接异步投递。
     */
    private void registerPostCommitSubjectCrop(byte[] imageBytes, String rspuId, String variantId,
                                               String imageId, String objectKey) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    subjectCropService.cropAndReplacePrimaryAsync(imageBytes, rspuId, variantId, imageId, objectKey);
                }
            });
        } else {
            subjectCropService.cropAndReplacePrimaryAsync(imageBytes, rspuId, variantId, imageId, objectKey);
        }
    }

    /**
     * 注册事务回滚清理：若当前事务最终回滚，则删除已写入存储的文件，避免孤儿文件。
     *
     * @param objectKeys 已存储文件的对象键列表
     */
    void registerStorageRollbackCleanup(List<String> objectKeys) {
        registerStorageRollbackCleanup(storageService, objectKeys);
    }

    static void registerStorageRollbackCleanup(StorageService storageService, List<String> objectKeys) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                for (String objectKey : objectKeys) {
                    try {
                        storageService.delete(objectKey);
                    } catch (IOException e) {
                        log.warn("事务回滚后清理文件失败: {}", objectKey, e);
                    }
                }
            }
        });
    }

    /**
     * 构造图片查重命中的报错文案。
     *
     * <p>跨数据归属脱敏口径：非平台员工（DESIGNER/FACTORY_ADMIN 等）仅返回不含已有产品
     * 品名/编码的中性表述，避免泄露他厂产品信息；平台员工（ADMIN/EDITOR）保留带定位信息
     * （品名 + 业务编码/RSPU ID）的文案，便于排查重复。</p>
     *
     * @param filename  本次上传的文件名（用户自己的文件，可保留）
     * @param duplicate 哈希命中的图片资产
     * @return 报错文案
     */
    private String buildFactoryDuplicateMessage(String filename, ImageAssets duplicate) {
        if (!SecurityOperatorContext.isPlatformStaff()) {
            return "图片「" + filename + "」已录入过系统，请勿重复录入；如确属新品请联系平台管理员处理";
        }
        return "图片「" + filename + "」已录入过，对应产品：" + describeDuplicateProduct(duplicate)
            + "。工厂录入暂不支持强制跳过查重，请确认是否为重复录入";
    }

    /**
     * 描述图片查重命中的已有产品（品名 + 业务编码/RSPU ID），用于重复导入提示。
     *
     * @param duplicate 哈希命中的图片资产
     * @return 产品描述文本
     */
    private String describeDuplicateProduct(ImageAssets duplicate) {
        if (duplicate.getRspuId() == null) {
            return "（图片 " + duplicate.getImageId() + "）";
        }
        RspuMaster rspu = rspuMapper.selectById(duplicate.getRspuId());
        if (rspu == null) {
            return "RSPU " + duplicate.getRspuId();
        }
        String name = StringUtils.hasText(rspu.getProductName()) ? rspu.getProductName() : rspu.getRspuId();
        String code = StringUtils.hasText(rspu.getRspuCode()) ? "（" + rspu.getRspuCode() + "）" : "";
        return "「" + name + "」" + code;
    }

    static String getExtension(String filename) {
        if (filename == null || filename.lastIndexOf(".") == -1) {
            return "jpg";
        }
        return filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
    }

    private static long parseMaxFileSize(String size) {
        if (size == null || size.isBlank()) {
            return 20 * 1024 * 1024;
        }
        String value = size.trim().toUpperCase();
        long multiplier = 1;
        if (value.endsWith("MB")) {
            multiplier = 1024 * 1024;
            value = value.substring(0, value.length() - 2);
        } else if (value.endsWith("KB")) {
            multiplier = 1024;
            value = value.substring(0, value.length() - 2);
        } else if (value.endsWith("GB")) {
            multiplier = 1024L * 1024 * 1024;
            value = value.substring(0, value.length() - 2);
        }
        try {
            return Long.parseLong(value.trim()) * multiplier;
        } catch (NumberFormatException e) {
            log.warn("无法解析 max-file-size: {}", size);
            return 20 * 1024 * 1024;
        }
    }
}
