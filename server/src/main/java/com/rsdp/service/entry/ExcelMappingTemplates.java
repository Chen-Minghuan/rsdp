package com.rsdp.service.entry;

import static com.rsdp.service.entry.ExcelAiImportService.PREVIEW_ROW_COUNT;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.UnmappedColumnInfo;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportMappingTemplate;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ExternalServiceException;
import com.rsdp.mapper.ExcelImportMappingTemplateMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.entry.ExcelWorkbookReader.IndexedRow;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelMappingTemplates {

    private final ExcelImportMappingTemplateMapper mappingTemplateMapper;
    private final ObjectMapper objectMapper;
    private final ExcelBatchCodec excelBatchCodec;

    static String buildHeadersText(Map<Integer, String> headerMap) {
        return headerMap.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .map(e -> "列" + e.getKey() + ": " + (e.getValue() != null ? e.getValue() : "未命名列"))
            .collect(Collectors.joining("\n"));
    }

    static String buildPreviewText(Map<Integer, String> headerMap, List<Map<Integer, String>> dataRows) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(dataRows.size(), PREVIEW_ROW_COUNT);
        for (int i = 0; i < limit; i++) {
            sb.append("行").append(i + 2).append(":\n");
            Map<Integer, String> row = dataRows.get(i);
            for (Map.Entry<Integer, String> entry : headerMap.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                String header = entry.getValue() != null ? entry.getValue() : "未命名列";
                sb.append("  ").append(header).append("=").append(row.getOrDefault(entry.getKey(), "")).append("\n");
            }
        }
        return sb.toString();
    }

    AiMappingResult parseMappingResponse(String aiResponse) {
        if (!StringUtils.hasText(aiResponse)) {
            throw new ExternalServiceException("AI 映射返回为空");
        }
        try {
            Map<String, Object> map = objectMapper.readValue(aiResponse, new TypeReference<>() {
            });
            AiMappingResult result = new AiMappingResult();
            Object mappingObj = map.get("mapping");
            if (mappingObj instanceof Map<?, ?> rawMapping) {
                Map<String, String> mapping = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : rawMapping.entrySet()) {
                    String key = entry.getKey() != null ? entry.getKey().toString() : null;
                    String value = entry.getValue() != null ? entry.getValue().toString() : null;
                    if (key != null) {
                        mapping.put(key, value);
                    }
                }
                result.mapping = mapping;
            }
            Object categoryGuess = map.get("categoryGuess");
            result.categoryGuess = categoryGuess != null ? categoryGuess.toString() : null;
            Object notes = map.get("notes");
            result.notes = notes != null ? notes.toString() : null;
            return result;
        } catch (Exception e) {
            log.error("解析 AI 映射响应失败，response={}", aiResponse, e);
            throw new BusinessException("解析 AI 字段映射失败，请重试");
        }
    }

    // ==================== 标准模板直导（V26 映射模板） ====================

    /**
     * 计算表头指纹：合并表头按物理列序拼接后取 SHA-256。
     * 指纹键与批次 column_mapping 的 key（合并表头）同口径，模板命中后映射可直接使用。
     *
     * @param mergedHeaders 列索引 → 合并表头
     * @return 表头指纹（64 位十六进制）
     */
    static String computeHeaderSignature(Map<Integer, String> mergedHeaders) {
        StringBuilder sb = new StringBuilder();
        mergedHeaders.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .forEach(entry -> sb.append(entry.getValue() == null ? "" : entry.getValue().trim()).append('\001'));
        return ContentHashes.sha256Hex(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 按表头指纹查找映射模板。
     *
     * @param headerSignature 表头指纹
     * @return 命中的模板；未命中为 null
     */
    ExcelImportMappingTemplate findMappingTemplate(String headerSignature) {
        return mappingTemplateMapper.selectOne(new QueryWrapper<ExcelImportMappingTemplate>()
            .eq("header_signature", headerSignature));
    }

    /**
     * 从命中模板还原映射结果：字段映射与价格列（含角色）直接取模板固化值，不调 AI。
     *
     * @param template 命中的映射模板
     * @return 映射结果（notes 标注模板来源，categoryGuess 为空走原有兜底链）
     */
    AiMappingResult mappingResultFromTemplate(ExcelImportMappingTemplate template) {
        AiMappingResult result = new AiMappingResult();
        try {
            result.mapping = objectMapper.readValue(template.getColumnMapping(),
                new TypeReference<Map<String, String>>() {
                });
            if (StringUtils.hasText(template.getPriceColumnRoles())) {
                result.priceColumns = objectMapper.readValue(template.getPriceColumnRoles(),
                    new TypeReference<List<PriceColumnInfo>>() {
                    });
                result.priceColumns.forEach(ExcelPriceRules::normalizeStoredPriceRole);
            }
            var previousPriceFields = new ArrayList<String>();
            result.mapping.forEach((header, field) -> {
                if (!"retailPrice".equals(field)) return;
                previousPriceFields.add(header);
                if (result.priceColumns.stream().anyMatch(column -> header.equals(column.getHeader()))) return;
                var column = new PriceColumnInfo();
                column.setHeader(header);
                column.setRole(ExcelPriceRules.resolvePriceRole(header));
                result.priceColumns.add(column);
            });
            previousPriceFields.forEach(result.mapping::remove);
        } catch (Exception e) {
            throw new BusinessException("映射模板数据损坏，请重新保存模板: " + template.getTemplateName());
        }
        result.notes = "已套用映射模板「" + template.getTemplateName() + "」（未调用 AI 识别）";
        return result;
    }

    /**
     * 确认导入时按需保存映射模板：按表头指纹 upsert（同指纹覆盖更新映射/角色/名称）。
     * 旧批次无表头指纹时跳过（不阻断导入）。
     *
     * @param batch   导入批次
     * @param mapping 用户确认后的字段映射
     * @param request 确认请求（saveAsTemplate/templateName/priceColumnSelections）
     */
    void saveMappingTemplateIfRequested(ExcelImportBatch batch, Map<String, String> mapping,
                                                ExcelAiMappingRequest request) {
        if (!request.isSaveAsTemplate()) {
            return;
        }
        if (!StringUtils.hasText(batch.getHeaderSignature())) {
            log.warn("批次无表头指纹，跳过保存映射模板，batchId={}", batch.getBatchId());
            return;
        }
        try {
            // 价格列角色：用户确认的角色选择优先，未选择的按当前角色落库
            List<PriceColumnInfo> priceColumns = excelBatchCodec.loadPriceColumns(batch);
            if (request.getPriceColumnSelections() != null) {
                Map<String, String> roleByHeader = ExcelPriceRules.explicitPriceRoles(request.getPriceColumnSelections());
                for (PriceColumnInfo info : priceColumns) {
                    String selectedRole = roleByHeader.get(info.getHeader());
                    if (selectedRole != null) {
                        info.setRole(selectedRole);
                        info.setRoleConfirmed(true);
                    }
                }
            }
            ExcelImportMappingTemplate template = findMappingTemplate(batch.getHeaderSignature());
            if (template != null) {
                template.setTemplateName(request.getTemplateName().trim());
                template.setColumnMapping(objectMapper.writeValueAsString(mapping));
                template.setPriceColumnRoles(objectMapper.writeValueAsString(priceColumns));
                template.setUpdatedAt(LocalDateTime.now());
                mappingTemplateMapper.updateById(template);
            } else {
                template = new ExcelImportMappingTemplate();
                template.setTemplateId(IdGenerator.mappingTemplateId());
                template.setHeaderSignature(batch.getHeaderSignature());
                template.setTemplateName(request.getTemplateName().trim());
                template.setColumnMapping(objectMapper.writeValueAsString(mapping));
                template.setPriceColumnRoles(objectMapper.writeValueAsString(priceColumns));
                template.setCreatedBy(SecurityOperatorContext.currentUsername());
                template.setCreatedAt(LocalDateTime.now());
                template.setUpdatedAt(LocalDateTime.now());
                try {
                    mappingTemplateMapper.insert(template);
                } catch (DuplicateKeyException e) {
                    // 并发双写撞 uk_import_mapping_template_signature：回读后改为更新
                    ExcelImportMappingTemplate concurrent = findMappingTemplate(batch.getHeaderSignature());
                    if (concurrent == null) {
                        throw e;
                    }
                    concurrent.setTemplateName(template.getTemplateName());
                    concurrent.setColumnMapping(template.getColumnMapping());
                    concurrent.setPriceColumnRoles(template.getPriceColumnRoles());
                    concurrent.setUpdatedAt(LocalDateTime.now());
                    mappingTemplateMapper.updateById(concurrent);
                    template = concurrent;
                }
            }
            log.info("映射模板已保存/更新：name={}，signature={}，batchId={}",
                template.getTemplateName(), batch.getHeaderSignature(), batch.getBatchId());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("保存映射模板失败: " + e.getMessage());
        }
    }

    ExcelAiMappingResponse buildMappingResponse(ExcelImportBatch batch, Map<Integer, String> headerMap,
                                                        AiMappingResult mappingResult) {
        ExcelAiMappingResponse response = new ExcelAiMappingResponse();
        response.setBatchId(batch.getBatchId());
        response.setHeaders(headerMap.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .map(Map.Entry::getValue)
            .toList());
        response.setSuggestedMapping(mappingResult.mapping);
        response.setPriceColumns(mappingResult.priceColumns);
        response.setNotes(mappingResult.notes);

        try {
            List<Map<String, String>> previewRows = objectMapper.readValue(batch.getPreviewRows(),
                new TypeReference<List<Map<String, String>>>() {
                });
            response.setPreviewRows(previewRows.subList(0, Math.min(previewRows.size(), PREVIEW_ROW_COUNT)));
            response.setUnmappedColumns(buildUnmappedColumns(headerMap, mappingResult, previewRows));
        } catch (Exception e) {
            log.warn("解析预览行失败，batchId={}", batch.getBatchId(), e);
            response.setPreviewRows(new ArrayList<>());
            response.setUnmappedColumns(new ArrayList<>());
        }
        return response;
    }

    /**
     * 构建未映射列清单：所有非空表头中，未被建议映射且未被识别为价格列的列。
     *
     * @param headerMap     原始表头映射（物理列索引 → 表头）
     * @param mappingResult AI 映射结果
     * @param previewRows   原始数据行（表头 → 值）
     * @return 未映射列信息列表（按列顺序）
     */
    private static List<UnmappedColumnInfo> buildUnmappedColumns(Map<Integer, String> headerMap,
                                                          AiMappingResult mappingResult,
                                                          List<Map<String, String>> previewRows) {
        Set<String> mappedHeaders = new HashSet<>(mappingResult.mapping.keySet());
        for (PriceColumnInfo priceColumn : mappingResult.priceColumns) {
            if (StringUtils.hasText(priceColumn.getHeader())) {
                mappedHeaders.add(priceColumn.getHeader());
            }
        }

        List<UnmappedColumnInfo> result = new ArrayList<>();
        int sampleLimit = 3;
        for (String header : headerMap.values()) {
            if (!StringUtils.hasText(header) || mappedHeaders.contains(header)) {
                continue;
            }
            UnmappedColumnInfo info = new UnmappedColumnInfo();
            info.setHeader(header);
            List<String> samples = new ArrayList<>();
            for (Map<String, String> row : previewRows) {
                String value = row.get(header);
                if (StringUtils.hasText(value)) {
                    String trimmed = value.trim();
                    if (!samples.contains(trimmed)) {
                        samples.add(trimmed);
                        if (samples.size() >= sampleLimit) {
                            break;
                        }
                    }
                }
            }
            info.setSampleValues(samples);
            result.add(info);
        }
        return result;
    }

    static class AiMappingResult {
        boolean entry;
        String fileHash;
        List<IndexedRow> rawRows;
        Set<Integer> pictureRows = Set.of();
        String factory;
        Map<String, String> mapping;
        List<PriceColumnInfo> priceColumns = new ArrayList<>();
        String categoryGuess;
        String notes;
    }
}
