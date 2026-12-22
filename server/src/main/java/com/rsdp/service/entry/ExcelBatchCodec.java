package com.rsdp.service.entry;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelBatchCodec {

    private final ObjectMapper objectMapper;

    Map<String, String> loadColumnMapping(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getColumnMapping())) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(batch.getColumnMapping(), new TypeReference<Map<String, String>>() {
            });
        } catch (Exception e) {
            log.warn("解析批次字段映射失败，batchId={}", batch.getBatchId(), e);
            return new HashMap<>();
        }
    }

    List<Map<String, String>> loadRawDataRows(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getPreviewRows())) {
            return List.of();
        }
        try {
            return objectMapper.readValue(batch.getPreviewRows(), new TypeReference<List<Map<String, String>>>() {
            });
        } catch (Exception e) {
            log.error("读取批次原始数据失败，batchId={}", batch.getBatchId(), e);
            throw new BusinessException("读取批次原始数据失败");
        }
    }

    List<PriceColumnInfo> loadPriceColumns(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getPriceColumns())) {
            return List.of();
        }
        try {
            List<PriceColumnInfo> columns = objectMapper.readValue(batch.getPriceColumns(), new TypeReference<List<PriceColumnInfo>>() {
            });
            columns.forEach(ExcelPriceRules::normalizeStoredPriceRole);
            return columns;
        } catch (Exception e) {
            log.error("读取批次价格列失败，batchId={}", batch.getBatchId(), e);
            return List.of();
        }
    }

    String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("JSON 序列化失败", e);
            return "[]";
        }
    }
}
