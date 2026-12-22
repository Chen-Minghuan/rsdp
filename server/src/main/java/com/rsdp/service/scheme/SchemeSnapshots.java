package com.rsdp.service.scheme;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.Scheme;
import com.rsdp.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

@Component
@RequiredArgsConstructor
final class SchemeSnapshots {

    private final ObjectMapper objectMapper;

    static Scheme snapshot(Scheme source) {
        Scheme copy = new Scheme();
        copy.setSchemeId(source.getSchemeId());
        copy.setSchemeName(source.getSchemeName());
        copy.setRoomType(source.getRoomType());
        copy.setProjectId(source.getProjectId());
        copy.setBudgetLimit(source.getBudgetLimit());
        copy.setTotalPrice(source.getTotalPrice());
        copy.setFactoryCount(source.getFactoryCount());
        copy.setMaxLeadTimeDays(source.getMaxLeadTimeDays());
        copy.setItemCount(source.getItemCount());
        copy.setStatus(source.getStatus());
        copy.setIsTemplate(source.getIsTemplate());
        copy.setTemplateTags(source.getTemplateTags());
        copy.setCanvasLayout(source.getCanvasLayout());
        copy.setShareEnabled(source.getShareEnabled());
        copy.setShareExpireAt(source.getShareExpireAt());
        copy.setCreatedBy(source.getCreatedBy());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        copy.setDeletedAt(source.getDeletedAt());
        return copy;
    }

    String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new BusinessException("JSON 序列化失败: " + e.getMessage());
        }
    }

    List<String> fromJson(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (JsonProcessingException e) {
            throw new BusinessException("JSON 反序列化失败: " + e.getMessage());
        }
    }
}
