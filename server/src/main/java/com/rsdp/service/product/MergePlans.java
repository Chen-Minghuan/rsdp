package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RspuStyleMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.util.ManualOverrideFields;
import com.rsdp.util.VariantKeys;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
final class MergePlans {

    private final RspuStyleMapper rspuStyleMapper;
    private final RspuSceneMapper rspuSceneMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final AuditLogService auditLogService;
    private final RspuAssociationHelper associationHelper;

    /** RSKU 迁移计划（合并执行与预览共用） */
    record RskuPlan(RskuSupply rsku, String newVariantId, RskuSupply conflict, String resolution) { }

    /** RSKU 冲突明细（预览展示/未裁决报错共用） */
    record RskuConflict(String rskuId, String factoryCode, String conflictRskuId) { }

    /**
     * 变体映射规划（只读）：按 uk_variant_attrs 同 COALESCE key 比对，
     * 命中填映射、未命中加入待改挂清单。
     *
     * @param variantIdMap 输出：副本 variantId → 目标 variantId（改挂时为自身）
     * @return 待改挂到目标的副本变体列表
     */
    List<RspuVariant> planVariantMapping(String sourceId, String targetId, Map<String, String> variantIdMap) {
        List<RspuVariant> targetVariants = rspuVariantMapper.selectList(
            new QueryWrapper<RspuVariant>().eq("rspu_id", targetId));
        Map<String, String> targetKeyMap = new HashMap<>();
        for (RspuVariant v : targetVariants) {
            targetKeyMap.put(variantKey(v), v.getVariantId());
        }
        List<RspuVariant> moves = new ArrayList<>();
        List<RspuVariant> sourceVariants = rspuVariantMapper.selectList(
            new QueryWrapper<RspuVariant>().eq("rspu_id", sourceId));
        for (RspuVariant v : sourceVariants) {
            String hit = targetKeyMap.get(variantKey(v));
            if (hit != null) {
                // 同 key 变体已存在：RSKU 改指目标变体，副本变体留在副本下随软删级联清理
                variantIdMap.put(v.getVariantId(), hit);
            } else {
                // 目标无此属性组合：变体整体改挂（variant_id 主键不变，RSKU/容量行无需动）
                variantIdMap.put(v.getVariantId(), v.getVariantId());
                moves.add(v);
            }
        }
        return moves;
    }

    /**
     * 合并「映射到目标既有变体」的副本变体人工修正标记（v3.3 §34.1，P0-D）。
     *
     * <p>改挂变体（variant_id 不变）标记随行保留，无需处理；只有 source≠target 的
     * 映射对（副本变体将随副本软删）需要把标记并入目标变体。同字段两侧均活跃 →
     * 人工治理（抛错阻断合并，事务整体回滚，不得静默丢弃）。</p>
     */
    void mergeVariantOverrideMarks(Map<String, String> variantIdMap) {
        for (Map.Entry<String, String> e : variantIdMap.entrySet()) {
            if (e.getKey().equals(e.getValue())) {
                continue;
            }
            RspuVariant sourceVariant = rspuVariantMapper.selectById(e.getKey());
            RspuVariant targetVariant = rspuVariantMapper.selectById(e.getValue());
            if (sourceVariant == null || targetVariant == null) {
                continue;
            }
            var marksMerge = ManualOverrideFields.merge(
                targetVariant.getManualOverrideFields(), sourceVariant.getManualOverrideFields());
            if (marksMerge.hasConflicts()) {
                throw new BusinessException("变体合并存在同字段活跃人工修正标记冲突，需先人工治理: "
                    + marksMerge.conflicts() + "，sourceVariantId=" + e.getKey());
            }
            if (!marksMerge.mergedJson().equals(
                ManualOverrideFields.canonical(targetVariant.getManualOverrideFields()))) {
                rspuVariantMapper.update(null, new UpdateWrapper<RspuVariant>()
                    .eq("variant_id", e.getValue())
                    .set("manual_override_fields", marksMerge.mergedJson())
                    .set("updated_at", LocalDateTime.now()));
            }
        }
    }

    /** 应用变体改挂（写），返回改挂数量。 */
    int applyVariantMoves(List<RspuVariant> moves, String targetId) {
        for (RspuVariant v : moves) {
            v.setRspuId(targetId);
            v.setUpdatedAt(LocalDateTime.now());
            rspuVariantMapper.updateById(v);
        }
        return moves.size();
    }

    /**
     * RSKU 迁移规划（只读）：计算每条副本 RSKU 的新变体与目标侧冲突，
     * 冲突判定 = 目标已有同 (variant_id, factory_code, supplier_configuration_key) 未删行。
     * 裁决值合法性在此校验；不同供应配置可并存。
     */
    List<RskuPlan> planRskuMigration(String sourceId, String targetId, Map<String, String> variantIdMap,
                                             Map<String, String> resolutions) {
        List<RskuSupply> sourceRskus = rskuSupplyMapper.selectList(
            new QueryWrapper<RskuSupply>().eq("rspu_id", sourceId));
        List<RskuSupply> targetRskus = rskuSupplyMapper.selectList(
            new QueryWrapper<RskuSupply>().eq("rspu_id", targetId));
        Map<RskuIdentity, RskuSupply> targetByIdentity = new HashMap<>();
        for (RskuSupply r : targetRskus) {
            targetByIdentity.put(new RskuIdentity(r.getVariantId(), r.getFactoryCode(), r.getSupplierConfigurationKey()), r);
        }
        List<RskuPlan> plans = new ArrayList<>();
        for (RskuSupply r : sourceRskus) {
            String newVariantId = r.getVariantId() == null ? null
                : variantIdMap.getOrDefault(r.getVariantId(), r.getVariantId());
            RskuSupply conflict = targetByIdentity.get(new RskuIdentity(newVariantId, r.getFactoryCode(), r.getSupplierConfigurationKey()));
            String resolution = conflict == null ? null : resolutions.get(r.getRskuId());
            if (resolution != null && !"keepSource".equals(resolution) && !"keepTarget".equals(resolution)) {
                throw new BusinessException("无效的 RSKU 冲突裁决: " + resolution + "，仅支持 keepSource/keepTarget");
            }
            plans.add(new RskuPlan(r, newVariantId, conflict, resolution));
        }
        return plans;
    }

    /** 找出计划中未裁决的冲突（resolution 为空且 conflict 非空）。 */
    static List<RskuConflict> findUnresolvedConflicts(List<RskuPlan> plans) {
        List<RskuConflict> conflicts = new ArrayList<>();
        for (RskuPlan plan : plans) {
            if (plan.conflict() != null && plan.resolution() == null) {
                conflicts.add(new RskuConflict(plan.rsku().getRskuId(),
                    plan.rsku().getFactoryCode(), plan.conflict().getRskuId()));
            }
        }
        return conflicts;
    }

    static String formatConflicts(List<RskuConflict> conflicts) {
        List<String> items = new ArrayList<>();
        for (RskuConflict c : conflicts) {
            items.add(c.rskuId() + "(" + c.factoryCode() + " ↔ 目标 " + c.conflictRskuId() + ")");
        }
        return String.join("、", items);
    }

    // ==================== 执行步骤 ====================

    /** 执行 RSKU 迁移计划（阶段 2 写入；调用前必须确保冲突已全部裁决）。 */
    Map<String, Object> executeRskuPlans(List<RskuPlan> plans, String sourceId, String targetId,
                                                 String operator) {
        List<String> migratedIds = new ArrayList<>();
        List<String> keepTargetDeleted = new ArrayList<>();
        List<String> keepSourceReplaced = new ArrayList<>();
        for (RskuPlan plan : plans) {
            RskuSupply r = plan.rsku();
            if (plan.conflict() != null && "keepTarget".equals(plan.resolution())) {
                // 留目标报价：副本报价软删（价格历史随之封存）；
                // §34.1：被弃副本行的 manual_override_fields 并入存续目标行，
                // 同字段两侧活跃 → 人工治理（阻断合并，事务回滚）
                var marksMerge = ManualOverrideFields.merge(
                    plan.conflict().getManualOverrideFields(), r.getManualOverrideFields());
                if (marksMerge.hasConflicts()) {
                    throw new BusinessException("RSKU 合并存在同字段活跃人工修正标记冲突（keepTarget），需先人工治理: "
                        + marksMerge.conflicts() + "，rskuId=" + r.getRskuId());
                }
                if (!marksMerge.mergedJson().equals(
                    ManualOverrideFields.canonical(plan.conflict().getManualOverrideFields()))) {
                    rskuSupplyMapper.update(null, new UpdateWrapper<RskuSupply>()
                        .eq("rsku_id", plan.conflict().getRskuId())
                        .set("manual_override_fields", marksMerge.mergedJson())
                        .set("updated_at", LocalDateTime.now()));
                }
                rskuSupplyMapper.deleteById(r.getRskuId());
                keepTargetDeleted.add(r.getRskuId());
                continue;
            }
            if (plan.conflict() != null) {
                // keepSource：目标旧报价软删，副本报价迁移补位
                rskuSupplyMapper.deleteById(plan.conflict().getRskuId());
                keepSourceReplaced.add(plan.conflict().getRskuId());
            }
            // 迁移只改归属（rspu_id/variant_id）：rsku_code 发放后永不变更，原样保留
            // （2026-10-14 编码规则）；注意必须走 UpdateWrapper.set——字段归属变更不受非空策略影响
            rskuSupplyMapper.update(null, new UpdateWrapper<RskuSupply>()
                .eq("rsku_id", r.getRskuId())
                .set("rspu_id", targetId)
                .set("variant_id", plan.newVariantId())
                .set("updated_at", LocalDateTime.now()));
            migratedIds.add(r.getRskuId());
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("migratedCount", migratedIds.size());
        stats.put("migratedRskuIds", migratedIds);
        stats.put("conflictKeepTargetDeleted", keepTargetDeleted);
        stats.put("conflictKeepSourceReplaced", keepSourceReplaced);
        if (!migratedIds.isEmpty() || !keepTargetDeleted.isEmpty()) {
            auditLogService.logUpdate("rsku_supply", targetId, null, Map.of(
                "action", "mergeRsku", "sourceRspuId", sourceId,
                "migrated", migratedIds, "keepTargetDeleted", keepTargetDeleted,
                "keepSourceReplaced", keepSourceReplaced), operator);
        }
        return stats;
    }

    /** 字段归并：仅补空缺 + takeSourceFields 覆盖，返回实际变更的字段名列表。 */
    static List<String> applyFieldMerge(RspuMaster source, RspuMaster target, List<String> takeSourceFields) {
        List<String> changed = new ArrayList<>();
        Set<String> takeSource = new LinkedHashSet<>(takeSourceFields);
        mergeStringField(source.getProductName(), target.getProductName(), takeSource.contains("productName"),
            target::setProductName, changed, "productName");
        mergeStringField(source.getDescription(), target.getDescription(), takeSource.contains("description"),
            target::setDescription, changed, "description");
        mergeStringField(source.getColorPrimaryName(), target.getColorPrimaryName(), takeSource.contains("colorPrimaryName"),
            target::setColorPrimaryName, changed, "colorPrimaryName");
        mergeStringField(source.getMaterialTags(), target.getMaterialTags(), takeSource.contains("materialTags"),
            target::setMaterialTags, changed, "materialTags");
        mergeStringField(source.getFabricTags(), target.getFabricTags(), takeSource.contains("fabricTags"),
            target::setFabricTags, changed, "fabricTags");
        mergeStringField(source.getSixDimTags(), target.getSixDimTags(), takeSource.contains("sixDimTags"),
            target::setSixDimTags, changed, "sixDimTags");
        mergeStringField(source.getReferencePriceBand(), target.getReferencePriceBand(), takeSource.contains("referencePriceBand"),
            target::setReferencePriceBand, changed, "referencePriceBand");
        mergeStringField(source.getProductLevel(), target.getProductLevel(), takeSource.contains("productLevel"),
            target::setProductLevel, changed, "productLevel");
        mergeStringField(source.getKeySpecs(), target.getKeySpecs(), takeSource.contains("keySpecs"),
            target::setKeySpecs, changed, "keySpecs");
        if (source.getRetailPrice() != null && (target.getRetailPrice() == null || takeSource.contains("retailPrice"))) {
            target.setRetailPrice(source.getRetailPrice());
            changed.add("retailPrice");
        }
        if (source.getWarrantyYears() != null && (target.getWarrantyYears() == null || takeSource.contains("warrantyYears"))) {
            target.setWarrantyYears(source.getWarrantyYears());
            changed.add("warrantyYears");
        }
        return changed;
    }

    private static void mergeStringField(String sourceValue, String targetValue, boolean forceTakeSource,
                                  java.util.function.Consumer<String> setter, List<String> changed, String fieldName) {
        if (!StringUtils.hasText(sourceValue)) {
            return;
        }
        if (forceTakeSource || !StringUtils.hasText(targetValue)) {
            setter.accept(sourceValue);
            changed.add(fieldName);
        }
    }

    /** 风格/场景并集重写目标关联表（目标行保持 is_primary，副本码补齐为辅风格），返回场景并集码列表。 */
    List<String> mergeStyleAssociations(String sourceId, RspuMaster target, String operator) {
        String targetId = target.getRspuId();
        List<RspuStyle> targetStyles = rspuStyleMapper.selectList(
            new QueryWrapper<RspuStyle>().eq("rspu_id", targetId));
        List<RspuStyle> sourceStyles = rspuStyleMapper.selectList(
            new QueryWrapper<RspuStyle>().eq("rspu_id", sourceId));
        Set<String> styleCodes = new LinkedHashSet<>();
        targetStyles.forEach(s -> styleCodes.add(s.getStyleCode()));
        List<RspuStyle> addedStyles = new ArrayList<>();
        for (RspuStyle s : sourceStyles) {
            if (styleCodes.add(s.getStyleCode())) {
                addedStyles.add(s);
            }
        }
        if (!addedStyles.isEmpty()) {
            List<RspuStyle> unionRows = new ArrayList<>(targetStyles);
            for (RspuStyle s : addedStyles) {
                RspuStyle row = new RspuStyle();
                row.setRspuId(targetId);
                row.setStyleCode(s.getStyleCode());
                row.setIsPrimary(false);
                unionRows.add(row);
            }
            // 汇总审计（2.3 口径：Map.of("styleCodes", 码列表)，helper 统一）
            associationHelper.replaceStyles(targetId, unionRows, operator, true);
        }

        List<RspuScene> targetScenes = rspuSceneMapper.selectList(
            new QueryWrapper<RspuScene>().eq("rspu_id", targetId));
        List<RspuScene> sourceScenes = rspuSceneMapper.selectList(
            new QueryWrapper<RspuScene>().eq("rspu_id", sourceId));
        Set<String> sceneCodes = new LinkedHashSet<>();
        targetScenes.forEach(s -> sceneCodes.add(s.getSceneCode()));
        List<RspuScene> addedScenes = new ArrayList<>();
        for (RspuScene s : sourceScenes) {
            if (sceneCodes.add(s.getSceneCode())) {
                addedScenes.add(s);
            }
        }
        if (!addedScenes.isEmpty()) {
            List<RspuScene> unionRows = new ArrayList<>(targetScenes);
            for (RspuScene s : addedScenes) {
                RspuScene row = new RspuScene();
                row.setRspuId(targetId);
                row.setSceneCode(s.getSceneCode());
                unionRows.add(row);
            }
            // 汇总审计（2.3 口径：Map.of("sceneCodes", 码列表)，helper 统一）
            associationHelper.replaceScenes(targetId, unionRows, operator, true);
        }
        return List.copyOf(sceneCodes);
    }

    /** uk_variant_attrs 同口径的变体属性 key（委托共享实现，4.3 批③）。 */
    private static String variantKey(RspuVariant v) {
        return VariantKeys.attrKey(v);
    }

    /** 与供应记录唯一身份一致，避免字符串拼接碰撞及不同供应配置被误判冲突。 */
    private record RskuIdentity(String variantId, String factoryCode, String supplierConfigurationKey) { }

    /** 图片改挂目标（variant_id 随变体映射修正），返回改挂数量。 */
    List<String> migrateImages(String sourceId, String targetId, Map<String, String> variantIdMap) {
        List<ImageAssets> images = imageAssetsMapper.selectList(
            new QueryWrapper<ImageAssets>().eq("rspu_id", sourceId));
        List<String> movedIds = new ArrayList<>();
        for (ImageAssets image : images) {
            image.setRspuId(targetId);
            if (image.getVariantId() != null) {
                image.setVariantId(variantIdMap.getOrDefault(image.getVariantId(), image.getVariantId()));
            }
            imageAssetsMapper.updateById(image);
            movedIds.add(image.getImageId());
        }
        moveImageBindings(sourceId, targetId, variantIdMap, movedIds);
        return movedIds;
    }

    void moveImageBindings(String source, String target, Map<String,String> variants, List<String> images) {
        if (images.isEmpty()) return;
        try {
            imageAssetsMapper.moveBindings(source, target, null, null, images);
            for (var pair : variants.entrySet()) {
                if (!pair.getKey().equals(pair.getValue())) {
                    imageAssetsMapper.moveBindings(source, target, pair.getKey(), pair.getValue(), images);
                }
            }
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException("合并后同款或同规格存在图片绑定或主图冲突，请先核对图片");
        }
    }

    /** 引用表改指：先按约束去重再改指；搭配关系改指后清理自环与重复。 */
    /** 供应商身份迁移结果（改指目标 / 撞键去重条数）。 */
    record SupplierRefMoves(int moved, int removedDuplicate) { }
}
