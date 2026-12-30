package com.rsdp.service.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
final class ProductSnapshots {

    private final ObjectMapper objectMapper;

    java.util.List<String> materialTags(RspuMaster product) {
        String raw = product.getMaterialTags();
        if (raw == null || raw.isBlank()) return java.util.List.of();
        try {
            String[] values = objectMapper.readValue(raw, String[].class);
            return values == null ? java.util.List.of() : java.util.Arrays.asList(values);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("原有材质标签格式异常，请先核对材质原文");
        }
    }

    String writeJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.error("JSON 序列化失败: {}", value, e);
            throw new com.rsdp.exception.BusinessException("JSON 序列化失败: " + e.getMessage());
        }
    }

    static RspuMaster snapshot(RspuMaster source) {
        RspuMaster copy = new RspuMaster();
        copy.setRspuId(source.getRspuId());
        copy.setProductName(source.getProductName());
        copy.setDescription(source.getDescription());
        copy.setCategoryCode(source.getCategoryCode());
        copy.setProductTypeCode(source.getProductTypeCode());
        copy.setCategoryPath(source.getCategoryPath());
        copy.setPositioningLabel(source.getPositioningLabel());
        copy.setColorPrimaryName(source.getColorPrimaryName());
        copy.setColorPrimaryHsv(source.getColorPrimaryHsv());
        copy.setMaterialTags(source.getMaterialTags());
        copy.setFabricTags(source.getFabricTags());
        copy.setSceneTags(source.getSceneTags());
        copy.setSixDimTags(source.getSixDimTags());
        copy.setStatus(source.getStatus());
        copy.setAestheticsConfidence(source.getAestheticsConfidence());
        copy.setProductLevel(source.getProductLevel());
        copy.setSourceAgentVersion(source.getSourceAgentVersion());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }
}
