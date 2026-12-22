package com.rsdp.service.scheme;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.SaveCanvasLayoutRequest;
import com.rsdp.dto.request.SchemeItemReorderRequest;
import com.rsdp.dto.response.SchemeResponse;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SchemeItem;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.SchemeItemMapper;
import com.rsdp.mapper.SchemeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
final class SchemeLayout {

    private final SchemeMapper schemeMapper;
    private final SchemeItemMapper schemeItemMapper;
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLogService;
    private final SchemePresentation schemePresentation;
    private final SchemeSnapshots schemeSnapshots;

    SchemeResponse reorderItems(String schemeId, SchemeItemReorderRequest request) {
        Scheme scheme = schemeMapper.selectById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }
        SchemeAccess.assertSchemeOwnerOrAdmin(scheme);

        List<Long> itemIds = request.getItemIds();
        List<SchemeItem> items = schemeItemMapper.selectList(
            new QueryWrapper<SchemeItem>().eq("scheme_id", schemeId));
        Set<Long> existingIds = items.stream().map(SchemeItem::getSchemeItemId).collect(Collectors.toSet());
        if (itemIds.size() != existingIds.size()
            || !existingIds.containsAll(itemIds)
            || new HashSet<>(itemIds).size() != itemIds.size()) {
            throw new BusinessException("排序列表必须与方案全部明细一致（完整且不重复）");
        }

        Map<Long, String> spaceTags = request.getSpaceTags();
        if (spaceTags != null && !spaceTags.isEmpty() && !existingIds.containsAll(spaceTags.keySet())) {
            throw new BusinessException("空间覆盖标签包含不属于本方案的明细");
        }

        Scheme oldSnapshot = SchemeSnapshots.snapshot(scheme);
        int order = 1;
        for (Long itemId : itemIds) {
            UpdateWrapper<SchemeItem> update = new UpdateWrapper<SchemeItem>()
                .eq("scheme_item_id", itemId)
                .set("sort_order", order++);
            if (spaceTags != null && spaceTags.containsKey(itemId)) {
                String spaceTag = spaceTags.get(itemId);
                update.set("space_tag", StringUtils.hasText(spaceTag) ? spaceTag.trim() : null);
            }
            schemeItemMapper.update(null, update);
        }
        scheme.setUpdatedAt(LocalDateTime.now());
        schemeMapper.updateById(scheme);
        auditLogService.logUpdate("scheme", schemeId, oldSnapshot, scheme, SchemeAccess.currentUsername());
        return schemePresentation.getSchemeDetail(schemeId);
    }

    SchemeResponse saveCanvasLayout(String schemeId,
                                           Map<String, SaveCanvasLayoutRequest.CanvasPosition> layout,
                                           String operator) {
        Scheme scheme = schemeMapper.selectById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }
        SchemeAccess.assertSchemeOwnerOrAdmin(scheme);
        Scheme oldSnapshot = SchemeSnapshots.snapshot(scheme);

        if (layout == null || layout.isEmpty()) {
            // 清空画布布局
            scheme.setCanvasLayout(null);
        } else {
            List<SchemeItem> items = schemeItemMapper.selectList(
                new QueryWrapper<SchemeItem>().eq("scheme_id", schemeId));
            Set<String> existingIds = items.stream()
                .map(item -> String.valueOf(item.getSchemeItemId()))
                .collect(Collectors.toSet());
            if (!existingIds.containsAll(layout.keySet())) {
                throw new BusinessException("画布布局包含不属于本方案的明细");
            }
            scheme.setCanvasLayout(schemeSnapshots.toJson(layout));
        }
        scheme.setUpdatedAt(LocalDateTime.now());
        schemeMapper.updateById(scheme);
        auditLogService.logUpdate("scheme", schemeId, oldSnapshot, scheme, operator);
        return schemePresentation.getSchemeDetail(schemeId);
    }

    /**
     * 清理画布布局中的失效摆位键（V41 联动清理）：剔除不在存活明细 ID 集合中的 key，
     * 清理后为空则置 {@code null}；存量脏数据无法解析时防御性清空。
     *
     * @param scheme       方案实体（仅修改内存对象，由调用方负责落库）
     * @param validItemIds 存活明细 ID 集合（scheme_item_id 字符串）
     */
    void pruneCanvasLayout(Scheme scheme, Set<String> validItemIds) {
        if (!StringUtils.hasText(scheme.getCanvasLayout())) {
            return;
        }
        try {
            Map<String, Object> layout = objectMapper.readValue(
                scheme.getCanvasLayout(), new TypeReference<Map<String, Object>>() {
                });
            boolean changed = layout.keySet().removeIf(key -> !validItemIds.contains(key));
            if (changed) {
                scheme.setCanvasLayout(layout.isEmpty() ? null : schemeSnapshots.toJson(layout));
            }
        } catch (JsonProcessingException e) {
            // 存量脏数据防御：无法解析的布局直接清空，避免脏数据长期残留
            scheme.setCanvasLayout(null);
        }
    }
}
