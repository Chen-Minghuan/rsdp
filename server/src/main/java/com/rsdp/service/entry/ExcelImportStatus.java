package com.rsdp.service.entry;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.response.ExcelAiImportFailure;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiImportStatusResponse;
import com.rsdp.dto.response.ExcelAiPreviewDataResponse;
import com.rsdp.dto.response.PreviewDataGroup;
import com.rsdp.dto.response.PreviewDataRow;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.service.entry.ExcelPhysicalLayout.PhysicalLayout;
import com.rsdp.service.entry.ExcelWorkbookFiles.EmbeddedImagesResult;
import com.rsdp.service.storage.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelImportStatus {

    private final ExcelPreviewImages previewImages;
    private final ExcelImportBatchMapper batchMapper;
    private final StorageService storageService;
    private final ObjectMapper objectMapper;
    private final ExcelImportRowService excelImportRowService;
    private final ExcelBatchCodec excelBatchCodec;
    private final ExcelPhysicalLayout excelPhysicalLayout;
    private final ExcelPreviewEdits excelPreviewEdits;
    private final ExcelWorkbookFiles excelWorkbookFiles;

    ExcelAiImportStatusResponse getStatus(String batchId) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        ExcelAiImportStatusResponse response = new ExcelAiImportStatusResponse();
        response.setBatchId(batch.getBatchId());
        response.setFileName(batch.getFileName());
        response.setStatus(batch.getStatus());
        response.setTotalRows(batch.getTotalRows());
        response.setSuccessCount(batch.getSuccessCount());
        response.setFailedCount(batch.getFailedCount());
        response.setCreatedAt(batch.getCreatedAt());
        response.setUpdatedAt(batch.getUpdatedAt());
        if (StringUtils.hasText(batch.getFailures())) {
            try {
                List<ExcelAiImportFailure> failures = objectMapper.readValue(batch.getFailures(),
                    new TypeReference<List<ExcelAiImportFailure>>() {
                    });
                response.setFailures(failures);
            } catch (Exception e) {
                log.warn("解析批次失败明细失败，batchId={}", batchId, e);
            }
        }
        // 从行级记录聚合识别任务列表与跳过行数：前端超时恢复后可凭 tasks 恢复轮询（P2-15）
        List<ExcelImportRow> rows = excelImportRowService.listByBatch(batchId);
        if (rows == null) {
            rows = List.of();
        }
        List<ExcelAiImportResult.TaskLink> tasks = new ArrayList<>();
        int skippedCount = 0;
        int processedRows = 0;
        for (ExcelImportRow row : rows) {
            if (StringUtils.hasText(row.getAiTaskId()) && StringUtils.hasText(row.getGeneratedRspuId())) {
                tasks.add(new ExcelAiImportResult.TaskLink(row.getAiTaskId(), row.getGeneratedRspuId()));
            }
            if ("skipped".equals(row.getStatus())) {
                skippedCount++;
            }
            // 终态行计入已处理进度：importing 期间前端据此渲染进度条，避免裸转圈无反馈
            if ("success".equals(row.getStatus()) || "failed".equals(row.getStatus())
                || "skipped".equals(row.getStatus())) {
                processedRows++;
            }
        }
        response.setTasks(tasks);
        response.setSkippedCount(skippedCount);
        response.setProcessedRows(processedRows);
        return response;
    }

    ExcelAiPreviewDataResponse getPreviewData(String batchId) {
        return getPreviewData(batchId, null);
    }

    ExcelAiPreviewDataResponse getPreviewData(String batchId, Map<String, String> confirmedMapping) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        ExcelAiPreviewDataResponse response = new ExcelAiPreviewDataResponse();
        response.setBatchId(batchId);
        // 批次当前 Preview Revision 指针（P0-B2）：前端恢复清洗页上下文时作为编辑命令的 expectedRevision 基准
        response.setPreviewRevision(batch.getPreviewRevision());

        List<Map<String, String>> rawDataRows = excelBatchCodec.loadRawDataRows(batch);
        response.setTotalRows(rawDataRows.size());
        if (rawDataRows.isEmpty()) {
            response.setHeaders(new ArrayList<>());
            response.setRows(new ArrayList<>());
            return response;
        }

        Map<String, String> mapping = confirmedMapping != null && !confirmedMapping.isEmpty()
            ? ExcelHeaderMapping.sanitizeMapping(confirmedMapping) : excelBatchCodec.loadColumnMapping(batch);

        // 预览阶段同时需要图片与物理布局：一次性读取文件字节，避免重复从 storage 拉取/解析
        byte[] fileBytes = null;
        if (StringUtils.hasText(batch.getStoragePath())) {
            try (InputStream in = storageService.get(batch.getStoragePath())) {
                fileBytes = in.readAllBytes();
            } catch (Exception e) {
                log.warn("预览读取批次文件失败，batchId={}", batch.getBatchId(), e);
            }
        }
        EmbeddedImagesResult embeddedImagesResult = excelWorkbookFiles.loadEmbeddedImages(fileBytes, batch);
        PhysicalLayout physicalLayout = excelPhysicalLayout.loadPhysicalLayout(fileBytes, batch);

        // 型号/品名/品类列向下填充（纵向合并单元格语义），确保预览页同一型号模块行都能显示外部编码
        if ("entry_draft".equals(batch.getStatus())) {
            EntryAmounts.restoreFields(rawDataRows,mapping);
            EntryRowChoices.classify(rawDataRows,mapping,null);
        }
        ExcelRowCleaning.forwardFillKeyColumns(rawDataRows, mapping, physicalLayout);
        int sheetIndex = batch.getSheetIndex() != null ? batch.getSheetIndex() : 0;
        Set<Integer> imageColumns = physicalLayout != null ? physicalLayout.imageColumns() : Collections.emptySet();

        // 表头顺序以物理表头为准（A7）：previewRows 经 JSONB 存储后键序不保序，
        // 不能取 keySet；物理布局不可得（原始文件缺失/解析失败）时回退 keySet 旧行为。
        // 与 preview 接口（buildMappingResponse 按物理列序输出表头）口径一致
        List<String> headers = new ArrayList<>();
        if (physicalLayout != null && !physicalLayout.orderedHeaders().isEmpty()) {
            headers.addAll(physicalLayout.orderedHeaders());
        } else {
            for (String key : rawDataRows.get(0).keySet()) {
                if (key.startsWith("__")) {
                    continue;
                }
                headers.add(key);
            }
        }
        response.setHeaders(headers);

        // 加载用户在数据清洗页对该批次各行设置的覆盖图片（临时图片 key 列表）
        Map<Integer, List<String>> rowOverrideImages = excelPreviewEdits.loadRowOverrideImages(batchId);

        if ("entry_draft".equals(batch.getStatus())) EntryRowChoices.link(rawDataRows,mapping,null,Set.of());
        var entryKeys="entry_draft".equals(batch.getStatus())
            ? EntryModelVariants.previewKeys(rawDataRows,mapping,physicalLayout) : null;
        var modelPrefixes = new HashMap<Integer,String>();
        List<PreviewDataRow> rows = new ArrayList<>();
        Map<Integer, String> groupingCodes = new HashMap<>();
        for (int i = 0; i < rawDataRows.size(); i++) {
            Map<String, String> rawRow = rawDataRows.get(i);
            PreviewDataRow row = new PreviewDataRow();
            String rowIndexStr = rawRow.getOrDefault("__rowIndex__", "");
            int displayRowIndex = StringUtils.hasText(rowIndexStr) ? Integer.parseInt(rowIndexStr) : (i + 2);
            row.setRowIndex(displayRowIndex);
            row.setModelStart("true".equals(rawRow.get("__modelStart__")));
            row.setSystemExcluded(ExcelRowRules.isNoteOrEmptyRow(rawRow, mapping)
                || ExcelSheetLayout.isRepeatedHeaderRow(rawRow) || ExcelRowRules.isPriceGradeHeaderRow(rawRow)
                || ExcelRowRules.isComboSummaryRow(rawRow, mapping));
            Map<String, String> rawValues = new LinkedHashMap<>();
            Map<String, String> mappedFieldByHeader = new LinkedHashMap<>();
            for (String header : headers) {
                rawValues.put(header, rawRow.getOrDefault(header, ""));
                mappedFieldByHeader.put(header, mapping.get(header));
            }
            if (entryKeys!=null) {
                row.setEntryGroup(entryKeys.get(i));
                modelPrefixes.put(displayRowIndex, EntryModelVariants.prefix(rawRow));
                row.setRowHint(rawRow.get("__rowHint__"));
                if (rawRow.containsKey("__previousRow__")) row.setPreviousRow(Integer.valueOf(rawRow.get("__previousRow__")));
                row.setSystemExcluded(entryKeys.get(i)==null);
                String structure=EntryAttributes.structure(rawRow,mapping);
                row.setSuggestedStructure(structure);
                row.setEntryRole(structure.contains("模块") && !structure.contains("组合")?"module":rawRow.get("__entryRole__"));
                row.setSuggestedName(EntryAttributes.name(rawRow,ExcelRowFields.resolveRowProductName(rawRow,mapping),batch.getFileName()));
                row.setSuggestedFinish(EntryModelVariants.finish(rawRow,null));
                row.setColorOptions(EntryAttributes.colors(rawRow));
                row.setSwatchCode(EntryAttributes.swatchCode(rawRow));
                row.setInherited(EntryAttributes.inherited(rawRow));
                row.setFormulaStatus(EntryAttributes.formulas(rawRow));
                row.setPriceDisplays(EntryAmounts.displays(rawRow));
            }
            String groupingCode = ExcelRowFields.resolveRowGroupingCode(rawRow, mapping);
            if (StringUtils.hasText(groupingCode)) {
                groupingCodes.put(displayRowIndex, groupingCode);
            }
            row.setRawValues(rawValues);
            row.setMappedFieldByHeader(mappedFieldByHeader);
            row.setImages(previewImages.rowMetadata(batch.getBatchId(), displayRowIndex, sheetIndex, headers, imageColumns,
                physicalLayout == null ? Set.of() : physicalLayout.swatchColumns(), embeddedImagesResult.images()));
            row.setOverrideImageAssetIds(rowOverrideImages.getOrDefault(displayRowIndex, List.of()));
            if (row.getOverrideImageAssetIds().isEmpty() && !row.isSystemExcluded()) {
                row.setImageReviewHint(embeddedImagesResult.imageReviewHints().get(displayRowIndex));
            }
            rows.add(row);
        }
        response.setRows(rows);

        List<PreviewDataGroup> groups = ExcelPreviewGroups.buildPreviewDataGroups(rows, mapping, headers, groupingCodes);
        groups.forEach(g -> g.setVariantModelPrefix(modelPrefixes.get(g.getRepresentativeRowIndex())));
        response.setGroups(groups);
        response.setProductHeaders(headers.stream()
            .filter(h -> ExcelPreviewGroups.isProductLevelHeader(h, mapping))
            .collect(Collectors.toList()));
        response.setVariantHeaders(headers.stream()
            .filter(h -> !ExcelPreviewGroups.isProductLevelHeader(h, mapping))
            .collect(Collectors.toList()));
        return response;
    }
}
