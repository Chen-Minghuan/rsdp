package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuMergeMapper;
import com.rsdp.security.SecurityOperatorContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
final class MergeRollback {

    private final RspuMapper rspuMapper;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final RspuMergeMapper rspuMergeMapper;
    private final com.rsdp.mapper.AuditLogMapper auditLogMapper;
    private final AuditLogService auditLogService;
    private final RspuPriceSummaryService rspuPriceSummaryService;
    private final ObjectMapper objectMapper;
    private final MergePlans mergePlans;

    List<Map<String, Object>> listMergeHistory() {
        List<RspuMergeMapper.MergeHistoryRow> entries = rspuMergeMapper.listMergeHistory();
        List<Map<String, Object>> result = new ArrayList<>();
        for (RspuMergeMapper.MergeHistoryRow entry : entries) {
            Map<String, Object> detail = parseAuditDetail(entry.getNewValueJson());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("mergeAuditId", entry.getId());
            item.put("sourceRspuId", detail.get("sourceRspuId"));
            item.put("sourceRspuCode", detail.get("sourceRspuCode"));
            item.put("sourceProductName", detail.get("sourceProductName"));
            item.put("targetRspuId", entry.getRecordId());
            item.put("changedFields", detail.get("changedFields"));
            item.put("movedVariants", detail.get("movedVariants"));
            item.put("movedImages", detail.get("movedImages"));
            Object rsku = detail.get("rsku");
            item.put("migratedRskuCount", rsku instanceof Map<?, ?> m ? m.get("migratedCount") : null);
            item.put("movedSupplierRefs", detail.get("movedSupplierRefs"));
            item.put("operator", entry.getOperator());
            item.put("createdAt", entry.getCreatedAt());
            item.put("rolledBack", rspuMergeMapper.countRollbacksForMerge(entry.getId()) > 0);
            result.add(item);
        }
        return result;
    }

    Map<String, Object> rollbackMerge(long mergeAuditId) {
        String operator = SecurityOperatorContext.currentUsername();
        if (!SecurityOperatorContext.isPlatformStaff()) {
            throw new BusinessException("取消合并仅平台运营人员可执行");
        }
        com.rsdp.entity.AuditLog mergeEntry = auditLogMapper.selectById(mergeAuditId);
        if (mergeEntry == null || mergeEntry.getNewValue() == null
            || !"merge".equals(mergeEntry.getNewValue().get("action"))) {
            throw new ResourceNotFoundException("合并记录不存在: " + mergeAuditId);
        }
        if (rspuMergeMapper.countRollbacksForMerge(mergeAuditId) > 0) {
            throw new BusinessException("该合并已被回滚过，不能重复回滚");
        }
        Map<String, Object> detail = mergeEntry.getNewValue();
        String sourceId = String.valueOf(detail.get("sourceRspuId"));
        String targetId = mergeEntry.getRecordId();

        // 副本当前必须仍在回收站（彻底删除后无法回滚）
        RspuMaster source = rspuMapper.selectAnyById(sourceId);
        if (source == null) {
            throw new ResourceNotFoundException("副本产品不存在: " + sourceId);
        }
        if (source.getDeletedAt() == null) {
            throw new BusinessException("副本产品当前未处于回收站状态，无法回滚（可能已被恢复或有其他合并）");
        }

        List<String> movedVariantIds = stringList(detail.get("movedVariantIds"));
        Map<String, String> variantIdMap = stringMap(detail.get("variantIdMap"));
        List<String> migratedRskuIds = stringList(nestedList(detail.get("rsku"), "migratedRskuIds"));
        List<String> keepTargetDeletedIds = stringList(nestedList(detail.get("rsku"), "conflictKeepTargetDeleted"));
        List<String> keepSourceReplacedIds = stringList(nestedList(detail.get("rsku"), "conflictKeepSourceReplaced"));
        List<String> movedImageIds = stringList(detail.get("movedImageIds"));
        List<Long> supplierRefIds = longList(detail.get("supplierRefIdsBefore"));
        List<Long> factoryMappingIds = longList(detail.get("factoryMappingIdsBefore"));
        List<String> anchorRelationIds = stringList(detail.get("anchorRelationIdsBefore"));
        List<String> relatedRelationIds = stringList(detail.get("relatedRelationIdsBefore"));
        Map<String, Object> targetFieldBefore = detail.get("targetFieldBefore") instanceof Map<?, ?> m
            ? (Map<String, Object>) m : Map.of();

        // 变体归属组合外键（fk_rsku_rspu_variant）在迁移中间态暂缓，迁完立即校验
        rspuMergeMapper.deferVariantOwnershipConstraints();

        // 1. 副本 RSPU 从回收站恢复
        if (rspuMergeMapper.restoreRspuRow(sourceId) == 0) {
            throw new BusinessException("副本产品已被彻底删除，无法回滚: " + sourceId);
        }

        // 2. 目标被字段归并覆盖的值还原
        if (!targetFieldBefore.isEmpty()) {
            RspuMaster target = rspuMapper.selectById(targetId);
            if (target != null) {
                for (Map.Entry<String, Object> entry : targetFieldBefore.entrySet()) {
                    writeField(target, entry.getKey(), entry.getValue());
                }
                target.setUpdatedAt(LocalDateTime.now());
                rspuMapper.updateById(target);
            }
        }

        // 3. 变体：整体改挂的移回副本；映射到目标既有变体的副本变体（随副本软删过）恢复
        for (String variantId : movedVariantIds) {
            rspuMergeMapper.repointVariantTo(variantId, sourceId);
            rspuMergeMapper.repointArchivedVariantRskus(targetId, sourceId, variantId);
            rspuMergeMapper.repointArchivedVariantImages(targetId, sourceId, variantId);
        }
        for (Map.Entry<String, String> entry : variantIdMap.entrySet()) {
            if (!entry.getKey().equals(entry.getValue())) {
                rspuMergeMapper.restoreVariantRow(entry.getKey());
            }
        }

        // 4. RSKU：迁移的按逆映射改挂回副本变体；冲突处置软删的双方报价恢复
        Map<String, String> inverseVariantMap = new HashMap<>();
        for (Map.Entry<String, String> entry : variantIdMap.entrySet()) {
            inverseVariantMap.put(entry.getValue(), entry.getKey());
        }
        for (String rskuId : migratedRskuIds) {
            RskuSupply rsku = rskuSupplyMapper.selectById(rskuId);
            if (rsku == null) {
                continue;
            }
            String originalVariantId = inverseVariantMap.getOrDefault(rsku.getVariantId(), rsku.getVariantId());
            rskuSupplyMapper.update(null, new UpdateWrapper<RskuSupply>()
                .eq("rsku_id", rskuId)
                .set("rspu_id", sourceId)
                .set("variant_id", originalVariantId)
                .set("updated_at", LocalDateTime.now()));
        }
        for (String rskuId : keepTargetDeletedIds) {
            rspuMergeMapper.restoreRskuRow(rskuId);
        }
        for (String rskuId : keepSourceReplacedIds) {
            rspuMergeMapper.restoreRskuRow(rskuId);
        }

        // 5. 图片改挂回副本（变体归属按逆映射修正）
        for (String imageId : movedImageIds) {
            ImageAssets image = imageAssetsMapper.selectById(imageId);
            if (image == null) {
                continue;
            }
            String originalVariantId = image.getVariantId() == null ? null
                : inverseVariantMap.getOrDefault(image.getVariantId(), image.getVariantId());
            rspuMergeMapper.repointImageTo(imageId, sourceId, originalVariantId);
        }

        mergePlans.moveImageBindings(targetId, sourceId, inverseVariantMap, movedImageIds);
        rspuMergeMapper.checkVariantOwnershipConstraints();

        // 6. 供应商身份改挂回副本（仅当前仍在目标上的行；撞键删除行不重建）
        for (Long refId : supplierRefIds) {
            rspuMergeMapper.repointSupplierRefToIfOn(refId, sourceId, targetId);
        }

        // 7. 搭配关系按捕获的双侧清单改回副本（自环/重复清理不动：那是合并语义的一部分）
        for (String relationId : anchorRelationIds) {
            rspuMergeMapper.repointRelationAnchorTo(relationId, sourceId);
        }
        for (String relationId : relatedRelationIds) {
            rspuMergeMapper.repointRelationRelatedTo(relationId, sourceId);
        }

        // 8. 工厂关联改挂回副本（仅当前仍在目标上的行）
        for (Long mappingId : factoryMappingIds) {
            rspuMergeMapper.repointFactoryMappingToIfOn(mappingId, sourceId, targetId);
        }

        // 9. 双端价格投影重算
        rspuPriceSummaryService.recalculate(sourceId);
        rspuPriceSummaryService.recalculate(targetId);

        // 10. 回滚审计（含防重复回滚标记）
        Map<String, Object> rollbackAudit = new LinkedHashMap<>();
        rollbackAudit.put("action", "merge_rollback");
        rollbackAudit.put("mergeAuditId", mergeAuditId);
        rollbackAudit.put("sourceRspuId", sourceId);
        rollbackAudit.put("restoredVariants", movedVariantIds.size() + variantIdMap.size());
        rollbackAudit.put("restoredRskus", migratedRskuIds.size());
        rollbackAudit.put("restoredImages", movedImageIds.size());
        rollbackAudit.put("restoredSupplierRefs", supplierRefIds.size());
        auditLogService.logUpdate("rspu_master", targetId, null, rollbackAudit, operator);
        log.info("合并回滚完成：mergeAuditId={}，副本 {} 已从 {} 拆出恢复", mergeAuditId, sourceId, targetId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mergeAuditId", mergeAuditId);
        result.put("sourceRspuId", sourceId);
        result.put("targetRspuId", targetId);
        result.put("message", "已取消合并，副本产品已从回收站恢复");
        return result;
    }

    /** 合并历史审计明细解析（jsonb 文本 → Map；解析失败按空明细降级，不阻断列表）。 */
    private Map<String, Object> parseAuditDetail(String newValueJson) {
        if (!StringUtils.hasText(newValueJson)) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(newValueJson,
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                });
        } catch (Exception e) {
            log.warn("合并历史审计明细解析失败: {}", e.getMessage());
            return Map.of();
        }
    }

    /** 审计明细 JSON 读取：字符串列表字段。 */
    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(String::valueOf).toList();
    }

    /** 审计明细 JSON 读取：长整型列表字段。 */
    private static List<Long> longList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(v -> Long.valueOf(String.valueOf(v))).toList();
    }

    /** 审计明细 JSON 读取：字符串键值映射字段。 */
    private static Map<String, String> stringMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
        }
        return result;
    }

    /** 审计明细 JSON 读取：嵌套 map 内的列表字段（如 rsku.migratedRskuIds）。 */
    private static Object nestedList(Object parent, String key) {
        if (!(parent instanceof Map<?, ?> map)) {
            return null;
        }
        return map.get(key);
    }

    /** 回滚写字段（readField 的逆操作，仅白名单字段）。 */
    private static void writeField(RspuMaster target, String field, Object value) {
        switch (field) {
            case "productName" -> target.setProductName((String) value);
            case "description" -> target.setDescription((String) value);
            case "retailPrice" -> target.setRetailPrice(value == null ? null : new java.math.BigDecimal(String.valueOf(value)));
            case "colorPrimaryName" -> target.setColorPrimaryName((String) value);
            case "materialTags" -> target.setMaterialTags((String) value);
            case "fabricTags" -> target.setFabricTags((String) value);
            case "sixDimTags" -> target.setSixDimTags((String) value);
            case "referencePriceBand" -> target.setReferencePriceBand((String) value);
            case "productLevel" -> target.setProductLevel((String) value);
            case "warrantyYears" -> target.setWarrantyYears(value == null ? null : Integer.valueOf(String.valueOf(value)));
            case "keySpecs" -> target.setKeySpecs((String) value);
            default -> throw new BusinessException("字段不允许回滚写入: " + field);
        }
    }
}
