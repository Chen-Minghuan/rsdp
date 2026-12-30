package com.rsdp.service.entry;

import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.mapper.FactoryMasterMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ExcelImageExtractor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelWorkbookFiles {

    private final ExcelImportBatchMapper batchMapper;
    private final StorageService storageService;
    private final DataScopeHelper dataScopeHelper;
    private final FactoryMasterMapper factoryMasterMapper;
    private final ExcelPhysicalLayout excelPhysicalLayout;

    @Value("${rsdp.excel-import.max-total-image-mb:500}")
    private int maxTotalImageMb = 500;

    byte[] readBatchFileBytes(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getStoragePath())) {
            return null;
        }
        try (InputStream in = storageService.get(batch.getStoragePath())) {
            return in.readAllBytes();
        } catch (Exception e) {
            log.warn("读取批次文件失败，batchId={}", batch.getBatchId(), e);
            return null;
        }
    }

    ExcelImportBatch getAccessibleBatch(String batchId) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        if ("entry_deleted".equals(batch.getStatus())) throw new BusinessException(404,"录入记录已删除");
        if ("entry_draft".equals(batch.getStatus())) {
            if (batch.getCreatedBy()==null || !batch.getCreatedBy().equals(SecurityOperatorContext.currentUserId()))
                throw new ForbiddenException("无权读取该录入原件");
            if (batch.getFactoryCode()!=null) checkEntryFactory(batch.getFactoryCode());
        }
        if (SecurityOperatorContext.isCurrentUserAdmin()) {
            return batch;
        }
        // createdBy 为 null 的历史批次无法确认归属，仅 ADMIN 可访问（P2-7）
        if (batch.getCreatedBy() == null
            || !batch.getCreatedBy().equals(SecurityOperatorContext.currentUserId())) {
            throw new ForbiddenException("无权访问该导入批次: " + batchId);
        }
        return batch;
    }

    EmbeddedImagesResult loadEmbeddedImages(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getStoragePath())) {
            return new EmbeddedImagesResult(Collections.emptyMap(), false, null, null);
        }
        try (InputStream in = storageService.get(batch.getStoragePath())) {
            return loadEmbeddedImages(in.readAllBytes(), batch);
        } catch (Exception e) {
            log.warn("提取 Excel 内嵌图片失败，batchId={}", batch.getBatchId(), e);
            return new EmbeddedImagesResult(Collections.emptyMap(), false, null, e.getMessage());
        }
    }

    /** 清洗、缓存回源与入库都根据同一原件和工作表布局补图，不传播用户上传的覆盖图。 */
    EmbeddedImagesResult loadEmbeddedImages(byte[] fileBytes, ExcelImportBatch batch) {
        var result = loadEmbeddedImages(fileBytes, batch.getFileName(), batch.getBatchId());
        if (result.truncated() || result.images().isEmpty()) return result;
        var layout = excelPhysicalLayout.loadPhysicalLayout(fileBytes, batch);
        int sheet = batch.getSheetIndex() == null ? 0 : batch.getSheetIndex();
        var hints = ExcelMergedPictures.apply(result.images(), sheet, layout);
        return new EmbeddedImagesResult(result.images(), false, null, null, hints);
    }

    /** 上传预检仅统计实际锚点，避免推断的共图影响说明行和商品行的初次判定。 */
    EmbeddedImagesResult loadEmbeddedImages(byte[] fileBytes, String fileName, String batchId) {
        if (fileBytes == null || fileBytes.length == 0) {
            return new EmbeddedImagesResult(Collections.emptyMap(), false, null, null);
        }
        try {
            // CSV 无内嵌图片概念：直接返回空结果，不走 POI 解析，
            // 避免每个 CSV 批次都产生一条虚假的「图片提取失败」批次级失败明细（P2-9）
            if (ExcelWorkbookReader.isCsvContent(fileBytes, fileName)) {
                return new EmbeddedImagesResult(Collections.emptyMap(), false, null, null);
            }
            long maxBytes = (long) maxTotalImageMb * 1024 * 1024;
            ExcelImageExtractor.ExtractionResult extraction =
                ExcelImageExtractor.extractWithLimit(new MultipartFileAdapter(fileBytes, fileName), maxBytes);
            return new EmbeddedImagesResult(extraction.images(), extraction.truncated(),
                extraction.truncationReason(), null);
        } catch (Exception e) {
            log.warn("提取 Excel 内嵌图片失败，batchId={}", batchId, e);
            return new EmbeddedImagesResult(Collections.emptyMap(), false, null, e.getMessage());
        }
    }

    /**
     * 内嵌图片提取结果：图片分组 + 是否截断 + 截断原因（区分总字节/总张数超限）+ 整体失败原因。
     */
    record EmbeddedImagesResult(Map<String, List<ExcelImageExtractor.EmbeddedImage>> images,
                                boolean truncated, String truncationReason, String errorMessage,
                                Map<Integer, String> imageReviewHints) {
        EmbeddedImagesResult(Map<String, List<ExcelImageExtractor.EmbeddedImage>> images,
                             boolean truncated, String truncationReason, String errorMessage) {
            this(images, truncated, truncationReason, errorMessage, Map.of());
        }
    }

    void checkEntryFactory(String code) {
        var factory = StringUtils.hasText(code) && dataScopeHelper.canAccessFactory(code)
            ? factoryMasterMapper.selectById(code) : null;
        if (factory == null || !"active".equals(factory.getStatus())) {
            throw new BusinessException("请选择有权限的有效工厂");
        }
    }

    /**
     * 将 byte[] 包装为 MultipartFile，以便复用 ExcelImageExtractor。
     */
    private static class MultipartFileAdapter implements MultipartFile {

        private final byte[] bytes;
        private final String filename;

        MultipartFileAdapter(byte[] bytes, String filename) {
            this.bytes = bytes;
            this.filename = filename;
        }

        @Override
        public String getName() {
            return filename;
        }

        @Override
        public String getOriginalFilename() {
            return filename;
        }

        @Override
        public String getContentType() {
            return "application/octet-stream";
        }

        @Override
        public boolean isEmpty() {
            return bytes == null || bytes.length == 0;
        }

        @Override
        public long getSize() {
            return bytes.length;
        }

        @Override
        public byte[] getBytes() {
            return bytes;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void transferTo(java.io.File dest) {
            throw new UnsupportedOperationException();
        }
    }
}
