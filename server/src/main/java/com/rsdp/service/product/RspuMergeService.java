package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.RspuMergeRequest;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuMergeMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.product.MergePlans.RskuConflict;
import com.rsdp.service.product.MergePlans.RskuPlan;
import com.rsdp.service.product.MergePlans.SupplierRefMoves;
import com.rsdp.util.ManualOverrideFields;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 同款产品合并服务（决策点②共享主档模型：平台归一去重的执行器）。
 *
 * <p>把重复副本 RSPU 合并到目标 RSPU：字段仅补空缺（可指定取副本值）、风格/场景并集、
 * 变体按 (尺寸,颜色,材质) key 自动映射或改挂、RSKU 迁移（冲突必须人工裁决）、图片改挂
 * （imageId 主键不变，pgvector 向量无需重建）、全部引用表改指（含 supplier_product_ref
 * 供应商身份：同身份键去重后改指目标，合并后副本厂型号再导入命中目标而非空坟）、双投影重算，
 * 最后副本走既有 deleteProduct 软删（回收站可见，删除审计与向量清理复用既有链路）。</p>
 *
 * <p>合并视为逻辑不可逆：迁移映射快照写入审计 detail 供人工补救参考，不提供一键撤销。
 * 仅平台员工可执行（共享主数据的结构性操作，不收口到工厂）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RspuMergeService {

    private final RspuMapper rspuMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final RspuMergeMapper rspuMergeMapper;
    private final AuditLogService auditLogService;
    private final RspuPriceSummaryService rspuPriceSummaryService;
    private final ProductQueryService productQueryService;
    private final ObjectMapper objectMapper;
    private final MergePlans mergePlans;
    private final MergeReferences mergeReferences;
    private final MergeRollback mergeRollback;
    private final MergeSuspects mergeSuspects;

    /** 允许参与归并的主档字段白名单（关联表/编码/状态类字段不在此列，走专门逻辑） */
    private static final Set<String> MERGEABLE_FIELDS = Set.of(
        "productName", "description", "retailPrice", "colorPrimaryName", "materialTags",
        "fabricTags", "sixDimTags", "referencePriceBand", "productLevel", "warrantyYears", "keySpecs");

    /** 字段中文标签（预览接口返回给前端合并向导展示） */
    private static final Map<String, String> FIELD_LABELS = Map.ofEntries(
        Map.entry("productName", "品名"), Map.entry("description", "描述"), Map.entry("retailPrice", "零售参考价"),
        Map.entry("colorPrimaryName", "主色"), Map.entry("materialTags", "材质标签"), Map.entry("fabricTags", "面料标签"),
        Map.entry("sixDimTags", "六维标签"), Map.entry("referencePriceBand", "参考价格带"),
        Map.entry("productLevel", "产品等级"), Map.entry("warrantyYears", "质保年限"), Map.entry("keySpecs", "关键规格"));

    /**
     * 执行同款合并（单事务；任何一步失败整体回滚，不产生半合并状态）。
     *
     * @param request 合并请求（副本/目标 + 字段覆盖选择 + RSKU 冲突裁决）
     * @return 合并结果统计（迁移的变体/RSKU/图片数量、重发编码数）
     */
    @Transactional
    public Map<String, Object> merge(RspuMergeRequest request) {
        String sourceId = request.getSourceRspuId().trim();
        String targetId = request.getTargetRspuId().trim();
        String operator = SecurityOperatorContext.currentUsername();

        // ---- 1. 守卫 ----
        RspuMaster[] pair = loadAndValidatePair(sourceId, targetId);
        RspuMaster source = pair[0];
        RspuMaster target = pair[1];
        List<String> takeSourceFields = request.getTakeSourceFields() == null
            ? List.of() : request.getTakeSourceFields();
        for (String field : takeSourceFields) {
            if (!MERGEABLE_FIELDS.contains(field)) {
                throw new BusinessException("字段不允许从副本覆盖: " + field);
            }
        }

        // ---- 2. 字段归并：目标已有值不动、仅补空缺；takeSourceFields 显式取副本值 ----
        RspuMaster targetOldSnapshot = snapshotMergeableFields(target);
        List<String> changedFields = MergePlans.applyFieldMerge(source, target, takeSourceFields);

        // ---- 2.1 v3.3 §34.1（P0-D）：Merge 必须合并 manual_override_fields；
        //     同一字段两侧均活跃 → 活跃冲突进入人工治理（阻断合并，不得静默丢弃） ----
        var marksMerge = ManualOverrideFields.merge(
            target.getManualOverrideFields(), source.getManualOverrideFields());
        if (marksMerge.hasConflicts()) {
            throw new BusinessException("副本与目标存在同一字段的活跃人工修正标记冲突，需先人工治理: "
                + marksMerge.conflicts());
        }
        if (!marksMerge.mergedJson().equals(
            ManualOverrideFields.canonical(target.getManualOverrideFields()))) {
            target.setManualOverrideFields(marksMerge.mergedJson());
        }

        // ---- 3. 风格/场景并集重写（副本的关联随副本软删物理删除不可恢复，必须先并集） ----
        List<String> unionSceneCodes = mergePlans.mergeStyleAssociations(sourceId, target, operator);
        target.setSceneTags(toJsonQuietly(unionSceneCodes));
        target.setUpdatedAt(LocalDateTime.now());
        rspuMapper.updateById(target);
        if (!changedFields.isEmpty()) {
            auditLogService.logUpdate("rspu_master", targetId, targetOldSnapshot,
                snapshotMergeableFields(target), operator);
        }

        // ---- 4. 变体映射：uk_variant_attrs 同 key → 映射到目标变体；否则改挂到目标 ----
        Map<String, String> variantIdMap = new HashMap<>();
        List<RspuVariant> variantMoves = mergePlans.planVariantMapping(sourceId, targetId, variantIdMap);
        // 只延迟两条归属组合外键；变体与所有子行迁完后立即恢复校验。
        rspuMergeMapper.deferVariantOwnershipConstraints();
        int movedVariantCount = mergePlans.applyVariantMoves(variantMoves, targetId);

        // ---- 4.1 §34.1：映射到目标既有变体的副本变体随副本软删，其 manual_override_fields
        //     并入目标变体；同字段两侧活跃 → 人工治理（阻断合并） ----
        mergePlans.mergeVariantOverrideMarks(variantIdMap);

        // ---- 5. RSKU 迁移（先全量校验冲突裁决齐不齐，再执行；冲突未裁决整体拒绝） ----
        Map<String, String> resolutions = request.getRskuConflictResolutions() == null
            ? Map.of() : request.getRskuConflictResolutions();
        List<RskuPlan> plans = mergePlans.planRskuMigration(sourceId, targetId, variantIdMap, resolutions);
        List<RskuConflict> conflicts = MergePlans.findUnresolvedConflicts(plans);
        if (!conflicts.isEmpty()) {
            throw new BusinessException("存在 " + conflicts.size()
                + " 条 RSKU 报价冲突（同变体同工厂同供应配置），请逐条裁决后重试: " + MergePlans.formatConflicts(conflicts));
        }
        Map<String, Object> rskuStats = mergePlans.executeRskuPlans(plans, sourceId, targetId, operator);

        // ---- 6. 编码处理（2026-10-14 编码规则：发放后永不变更）----
        // 迁移的 RSKU 保留原 rsku_code（编码是发放时刻的快照，合并不改码；
        // 历史无码行仍可由 AiRecognitionPersistenceService 的 backfill 链路补发）

        // ---- 7. 图片改挂（主键 imageId 不变 → pgvector 向量行无需动，检索经 JOIN 自动跟随） ----
        List<String> movedImageIds = mergePlans.migrateImages(sourceId, targetId, variantIdMap);
        int movedImageCount = movedImageIds.size();
        // 软删行仍受外键约束：跟随整体改挂的变体保留归属，避免提交时遗留旧 rspu_id。
        for (RspuVariant variant : variantMoves) {
            rspuMergeMapper.repointArchivedVariantRskus(sourceId, targetId, variant.getVariantId());
            rspuMergeMapper.repointArchivedVariantImages(sourceId, targetId, variant.getVariantId());
        }
        rspuMergeMapper.checkVariantOwnershipConstraints();

        // ---- 8. 引用表改指（先改指再删副本，deleteProduct 级联才不会误伤已迁数据） ----
        // 回滚记录（合并历史/取消合并）：改指前捕获各引用表行 ID，回滚按 ID 精确逆向
        List<Long> supplierRefIdsBefore = rspuMergeMapper.listSupplierRefIds(sourceId);
        List<Long> factoryMappingIdsBefore = rspuMergeMapper.listFactoryMappingIds(sourceId);
        List<String> anchorRelationIdsBefore = rspuMergeMapper.listAnchorRelationIds(sourceId);
        List<String> relatedRelationIdsBefore = rspuMergeMapper.listRelatedRelationIds(sourceId);
        SupplierRefMoves supplierRefMoves = mergeReferences.repointReferences(sourceId, targetId);

        // ---- 9. 双投影重算（源副本上的 RSKU 已迁走/软删，目标新增迁移 RSKU） ----
        rspuPriceSummaryService.recalculate(sourceId);
        rspuPriceSummaryService.recalculate(targetId);

        // ---- 10. 疑似同款配对闭环：本配对 merged，副本其余 pending 配对一并 dismissed ----
        mergeReferences.closeSuspectPairs(sourceId, targetId, operator);

        // ---- 11. 副本软删（复用既有 deleteProduct：级联清理残留变体/关系 + 审计 + 向量事件） ----
        productQueryService.deleteProduct(sourceId);

        // 回滚支持（合并历史 + 取消合并）：迁移明细全量落审计——目标字段旧值、
        // 变体映射、迁移 RSKU/图片/供应商身份/搭配关系/工厂关联的行 ID 清单
        Map<String, Object> targetFieldBefore = new LinkedHashMap<>();
        for (String field : changedFields) {
            targetFieldBefore.put(field, readField(targetOldSnapshot, field));
        }
        Map<String, Object> mergeAudit = new LinkedHashMap<>();
        mergeAudit.put("action", "merge");
        mergeAudit.put("sourceRspuId", sourceId);
        mergeAudit.put("sourceRspuCode", source.getRspuCode() == null ? "" : source.getRspuCode());
        mergeAudit.put("sourceProductName", source.getProductName() == null ? "" : source.getProductName());
        mergeAudit.put("changedFields", changedFields);
        mergeAudit.put("targetFieldBefore", targetFieldBefore);
        mergeAudit.put("rsku", rskuStats);
        mergeAudit.put("movedVariants", movedVariantCount);
        mergeAudit.put("movedVariantIds", variantMoves.stream().map(RspuVariant::getVariantId).toList());
        mergeAudit.put("variantIdMap", variantIdMap);
        mergeAudit.put("movedImages", movedImageCount);
        mergeAudit.put("movedImageIds", movedImageIds);
        mergeAudit.put("movedSupplierRefs", supplierRefMoves.moved());
        mergeAudit.put("removedDuplicateSupplierRefs", supplierRefMoves.removedDuplicate());
        mergeAudit.put("supplierRefIdsBefore", supplierRefIdsBefore);
        mergeAudit.put("factoryMappingIdsBefore", factoryMappingIdsBefore);
        mergeAudit.put("anchorRelationIdsBefore", anchorRelationIdsBefore);
        mergeAudit.put("relatedRelationIdsBefore", relatedRelationIdsBefore);
        auditLogService.logUpdate("rspu_master", targetId, null, mergeAudit, operator);
        log.info("同款合并完成：{} → {}，迁移 RSKU {} 条、变体 {} 条、图片 {} 张、供应商身份 {} 条",
            sourceId, targetId, rskuStats.get("migratedCount"), movedVariantCount, movedImageCount,
            supplierRefMoves.moved());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceRspuId", sourceId);
        result.put("targetRspuId", targetId);
        result.put("changedFields", changedFields);
        result.put("movedVariantCount", movedVariantCount);
        result.putAll(rskuStats);
        result.put("movedImageCount", movedImageCount);
        result.put("movedSupplierRefs", supplierRefMoves.moved());
        result.put("removedDuplicateSupplierRefs", supplierRefMoves.removedDuplicate());
        result.put("message", "合并完成，副本已移入回收站");
        return result;
    }

    /**
     * 合并预览（只读，M4 前端合并向导数据源）：字段差异 + 变体映射计划 + RSKU 冲突清单。
     * 守卫口径与正式合并一致（仅平台员工、双方存在且非识别中）。
     *
     * @param request 仅需 sourceRspuId/targetRspuId
     * @return 预览结果（fieldDiffs/conflicts/movedVariantCount/imageCount）
     */
    @Transactional(readOnly = true)
    public Map<String, Object> preview(RspuMergeRequest request) {
        String sourceId = request.getSourceRspuId().trim();
        String targetId = request.getTargetRspuId().trim();
        RspuMaster[] pair = loadAndValidatePair(sourceId, targetId);
        RspuMaster source = pair[0];
        RspuMaster target = pair[1];

        List<Map<String, Object>> fieldDiffs = new ArrayList<>();
        for (String field : MERGEABLE_FIELDS) {
            Object sourceValue = readField(source, field);
            Object targetValue = readField(target, field);
            Map<String, Object> diff = new LinkedHashMap<>();
            diff.put("field", field);
            diff.put("label", FIELD_LABELS.get(field));
            diff.put("sourceValue", sourceValue);
            diff.put("targetValue", targetValue);
            // 默认行为 = 仅补空缺：源有值且目标空缺时自动填入
            diff.put("willFill", hasValue(sourceValue) && !hasValue(targetValue));
            fieldDiffs.add(diff);
        }

        Map<String, String> variantIdMap = new HashMap<>();
        List<RspuVariant> variantMoves = mergePlans.planVariantMapping(sourceId, targetId, variantIdMap);
        List<RskuPlan> plans = mergePlans.planRskuMigration(sourceId, targetId, variantIdMap, Map.of());
        List<RskuConflict> conflicts = MergePlans.findUnresolvedConflicts(plans);
        int imageCount = imageAssetsMapper.selectCount(
            new QueryWrapper<ImageAssets>().eq("rspu_id", sourceId)).intValue();

        List<Map<String, Object>> conflictItems = new ArrayList<>();
        for (RskuConflict c : conflicts) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rskuId", c.rskuId());
            item.put("factoryCode", c.factoryCode());
            item.put("conflictRskuId", c.conflictRskuId());
            conflictItems.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceRspuId", sourceId);
        result.put("targetRspuId", targetId);
        result.put("fieldDiffs", fieldDiffs);
        result.put("conflicts", conflictItems);
        result.put("movedVariantCount", variantMoves.size());
        result.put("rskuCount", plans.size());
        result.put("imageCount", imageCount);
        // 副本名下的供应商身份记录数（合并时将改指目标；同身份键撞目标的会被去重删除）
        result.put("supplierRefCount", rspuMergeMapper.countSupplierProductRefs(sourceId));
        return result;
    }

    /**
     * 查询产品的 pending 疑似同款配对（合并候选，M4 前端合并向导数据源）。
     *
     * @param rspuId RSPU ID
     * @return 配对列表（含命中产品的编码与品名）
     */
    public List<Map<String, Object>> listPendingSuspects(String rspuId) {
        return mergeSuspects.listPendingSuspects(rspuId);
    }

    /**
     * 全局待归类队列（归类工作台数据源）：所有 pending 疑似同款配对，
     * 按相似度降序，含双侧产品的编码与品名。
     *
     * @return 配对列表
     */
    public List<Map<String, Object>> listAllPendingSuspects() {
        return mergeSuspects.listAllPendingSuspects();
    }

    /**
     * 疑似同款组聚合（归类工作台 V2）：对 pending 配对做并查集连通分组——
     * 多个产品互为同款（A↔B、B↔C）时聚成一组，组内一键合并到选定目标。
     *
     * @return 同款组列表（按组内最高相似度降序），每组含全部成员的富信息与最高相似度
     */
    public List<Map<String, Object>> listSuspectClusters() {
        return mergeSuspects.listSuspectClusters();
    }

    /**
     * 人工排除疑似同款配对（确认不是同款）：状态置 dismissed。
     * 仅平台员工可执行（与合并同一守卫口径）。
     *
     * @param suspectId 配对记录 ID
     */
    public void dismissSuspect(Long suspectId) {
        mergeSuspects.dismissSuspect(suspectId);
    }

    /**
     * 变体归并（同一 RSPU 下两个语义重复变体的收口，归类工作台配套能力）：
     * 源变体的 RSKU 报价（同工厂同供应配置冲突必须人工裁决）与图片改挂目标变体，
     * 人工修正标记并集（同字段两侧活跃冲突阻断），源变体软删，价格投影重算。
     *
     * @param rspuId  所属产品 ID（两个变体必须同属该产品）
     * @param request 源/目标变体 + RSKU 冲突裁决（副本 rskuId → keepSource/keepTarget）
     * @return 归并结果统计（migratedRskuCount/movedImageCount/冲突处置清单）
     */
    @Transactional
    public Map<String, Object> mergeVariants(String rspuId, com.rsdp.dto.request.VariantMergeRequest request) {
        String operator = SecurityOperatorContext.currentUsername();
        if (!SecurityOperatorContext.isPlatformStaff()) {
            throw new BusinessException("变体归并仅平台运营人员可执行");
        }
        String sourceId = request.getSourceVariantId().trim();
        String targetId = request.getTargetVariantId().trim();
        if (sourceId.equals(targetId)) {
            throw new BusinessException("源变体与目标变体不能是同一个");
        }
        RspuVariant source = rspuVariantMapper.selectById(sourceId);
        RspuVariant target = rspuVariantMapper.selectById(targetId);
        if (source == null || target == null) {
            throw new ResourceNotFoundException("变体不存在: " + (source == null ? sourceId : targetId));
        }
        if (!rspuId.equals(source.getRspuId()) || !rspuId.equals(target.getRspuId())) {
            throw new BusinessException("变体归并仅支持同一产品下的变体");
        }

        // 人工修正标记并集：同字段两侧均活跃 → 阻断（与 RSPU 合并同语义，不静默丢弃）
        var marksMerge = ManualOverrideFields.merge(
            target.getManualOverrideFields(), source.getManualOverrideFields());
        if (marksMerge.hasConflicts()) {
            throw new BusinessException("源变体与目标变体存在同字段活跃人工修正标记冲突，需先人工治理: "
                + marksMerge.conflicts());
        }

        // RSKU 迁移规划：冲突 = 目标变体已有同（工厂 + 供应配置）未删报价
        List<RskuSupply> sourceRskus = rskuSupplyMapper.selectList(
            new QueryWrapper<RskuSupply>().eq("variant_id", sourceId));
        List<RskuSupply> targetRskus = rskuSupplyMapper.selectList(
            new QueryWrapper<RskuSupply>().eq("variant_id", targetId));
        Map<String, RskuSupply> targetByKey = new HashMap<>();
        for (RskuSupply t : targetRskus) {
            targetByKey.put(t.getFactoryCode() + "|" + t.getSupplierConfigurationKey(), t);
        }
        Map<String, String> resolutions = request.getRskuConflictResolutions() == null
            ? Map.of() : request.getRskuConflictResolutions();
        List<String> unresolved = new ArrayList<>();
        for (RskuSupply r : sourceRskus) {
            RskuSupply conflict = targetByKey.get(r.getFactoryCode() + "|" + r.getSupplierConfigurationKey());
            if (conflict != null) {
                String resolution = resolutions.get(r.getRskuId());
                if (!"keepSource".equals(resolution) && !"keepTarget".equals(resolution)) {
                    unresolved.add(r.getRskuId() + "（与 " + conflict.getRskuId() + " 同厂同配置冲突）");
                }
            }
        }
        if (!unresolved.isEmpty()) {
            throw new BusinessException("存在 " + unresolved.size()
                + " 条 RSKU 报价冲突（归并后同工厂同供应配置），请逐条裁决后重试: " + String.join(", ", unresolved));
        }

        List<String> migrated = new ArrayList<>();
        List<String> keepTargetDeleted = new ArrayList<>();
        List<String> keepSourceReplaced = new ArrayList<>();
        for (RskuSupply r : sourceRskus) {
            RskuSupply conflict = targetByKey.get(r.getFactoryCode() + "|" + r.getSupplierConfigurationKey());
            if (conflict != null && "keepTarget".equals(resolutions.get(r.getRskuId()))) {
                rskuSupplyMapper.deleteById(r.getRskuId());
                keepTargetDeleted.add(r.getRskuId());
                continue;
            }
            if (conflict != null) {
                // keepSource：目标旧报价软删，源报价迁移补位
                rskuSupplyMapper.deleteById(conflict.getRskuId());
                keepSourceReplaced.add(conflict.getRskuId());
            }
            // 只改 variant_id（rspu_id 不变，组合 FK (rspu_id, variant_id) 天然满足）
            rskuSupplyMapper.update(null, new UpdateWrapper<RskuSupply>()
                .eq("rsku_id", r.getRskuId())
                .set("variant_id", targetId)
                .set("updated_at", LocalDateTime.now()));
            migrated.add(r.getRskuId());
        }

        // 图片改挂（@TableLogic 口径：仅未删除行；已删图片随源变体留档，不影响展示与检索）
        imageAssetsMapper.collapseSharedBindings(rspuId, sourceId, targetId);
        try {
            imageAssetsMapper.mergeBindings(rspuId, sourceId, targetId);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException("两个规格均设有主图，请先核对主图再合并");
        }
        int movedImages = imageAssetsMapper.update(null, new UpdateWrapper<ImageAssets>()
            .eq("variant_id", sourceId)
            .set("variant_id", targetId));

        // 人工修正标记并入目标变体
        if (!marksMerge.mergedJson().equals(
            ManualOverrideFields.canonical(target.getManualOverrideFields()))) {
            rspuVariantMapper.update(null, new UpdateWrapper<RspuVariant>()
                .eq("variant_id", targetId)
                .set("manual_override_fields", marksMerge.mergedJson())
                .set("updated_at", LocalDateTime.now()));
        }

        // 源变体软删
        rspuVariantMapper.deleteById(sourceId);
        rspuPriceSummaryService.recalculate(rspuId);

        auditLogService.logUpdate("rspu_variant", targetId, null, Map.of(
            "action", "mergeVariant",
            "rspuId", rspuId,
            "sourceVariantId", sourceId,
            "migratedRskuIds", migrated,
            "conflictKeepTargetDeleted", keepTargetDeleted,
            "conflictKeepSourceReplaced", keepSourceReplaced,
            "movedImageCount", movedImages), operator);
        log.info("变体归并完成：{} → {}（{}），迁移 RSKU {} 条、图片 {} 张",
            sourceId, targetId, rspuId, migrated.size(), movedImages);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceVariantId", sourceId);
        result.put("targetVariantId", targetId);
        result.put("migratedRskuCount", migrated.size());
        result.put("migratedRskuIds", migrated);
        result.put("conflictKeepTargetDeleted", keepTargetDeleted);
        result.put("conflictKeepSourceReplaced", keepSourceReplaced);
        result.put("movedImageCount", movedImages);
        return result;
    }

    // ==================== 守卫与规划（合并/预览共用） ====================

    /** 加载并校验合并配对：仅平台员工、source≠target、双方存在且非识别中。 */
    private RspuMaster[] loadAndValidatePair(String sourceId, String targetId) {
        if (!SecurityOperatorContext.isPlatformStaff()) {
            throw new BusinessException("同款合并仅平台运营人员可执行");
        }
        if (sourceId.equals(targetId)) {
            throw new BusinessException("副本与目标不能是同一个产品");
        }
        RspuMaster source = rspuMapper.selectById(sourceId);
        if (source == null) {
            throw new ResourceNotFoundException("副本产品不存在: " + sourceId);
        }
        RspuMaster target = rspuMapper.selectById(targetId);
        if (target == null) {
            throw new ResourceNotFoundException("目标产品不存在: " + targetId);
        }
        if ("processing".equals(target.getStatus())) {
            throw new BusinessException("目标产品仍在识别中，请等待识别完成后再合并");
        }
        if ("processing".equals(source.getStatus())) {
            throw new BusinessException("副本产品仍在识别中，请等待识别完成后再合并");
        }
        return new RspuMaster[]{source, target};
    }

    // ==================== 预览辅助 ====================

    /** 读取白名单字段值（预览展示）。 */
    private Object readField(RspuMaster rspu, String field) {
        return switch (field) {
            case "productName" -> rspu.getProductName();
            case "description" -> rspu.getDescription();
            case "retailPrice" -> rspu.getRetailPrice();
            case "colorPrimaryName" -> rspu.getColorPrimaryName();
            case "materialTags" -> rspu.getMaterialTags();
            case "fabricTags" -> rspu.getFabricTags();
            case "sixDimTags" -> rspu.getSixDimTags();
            case "referencePriceBand" -> rspu.getReferencePriceBand();
            case "productLevel" -> rspu.getProductLevel();
            case "warrantyYears" -> rspu.getWarrantyYears();
            case "keySpecs" -> rspu.getKeySpecs();
            default -> null;
        };
    }

    private boolean hasValue(Object value) {
        if (value == null) {
            return false;
        }
        return !(value instanceof String s) || StringUtils.hasText(s);
    }

    /** 归并字段快照（审计用）。 */
    private RspuMaster snapshotMergeableFields(RspuMaster rspu) {
        RspuMaster snapshot = new RspuMaster();
        snapshot.setRspuId(rspu.getRspuId());
        snapshot.setProductName(rspu.getProductName());
        snapshot.setDescription(rspu.getDescription());
        snapshot.setRetailPrice(rspu.getRetailPrice());
        snapshot.setColorPrimaryName(rspu.getColorPrimaryName());
        snapshot.setMaterialTags(rspu.getMaterialTags());
        snapshot.setFabricTags(rspu.getFabricTags());
        snapshot.setSixDimTags(rspu.getSixDimTags());
        snapshot.setReferencePriceBand(rspu.getReferencePriceBand());
        snapshot.setProductLevel(rspu.getProductLevel());
        snapshot.setWarrantyYears(rspu.getWarrantyYears());
        snapshot.setKeySpecs(rspu.getKeySpecs());
        return snapshot;
    }

    private String toJsonQuietly(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (Exception e) {
            log.warn("场景并集码序列化失败，保留目标原值", e);
            return null;
        }
    }

    // ==================== 合并历史与回滚 ====================

    /**
     * 合并历史列表（工作台「合并历史」页）：audit_log 中 action=merge 的记录，
     * 新→旧排序，含副本/目标信息、迁移统计与是否已回滚标记。
     *
     * @return 合并历史列表
     */
    public List<Map<String, Object>> listMergeHistory() {
        return mergeRollback.listMergeHistory();
    }

    /**
     * 取消合并（回滚）：按合并时审计记录的迁移明细精确逆向——
     * 副本 RSPU 从回收站恢复，迁移的变体/报价/图片/供应商身份/搭配关系/工厂关联
     * 按行 ID 改挂回副本，目标被字段归并覆盖的值还原，双端价格投影重算。
     *
     * <p>回滚边界（有意不还原）：风格/场景并集保留在目标（并集元数据无害）；业务凭证
     * （方案明细/收藏/产品集）仍指向目标产品（合并语义上"该产品"的延续）；撞键删除的
     * 重复供应商身份/工厂关联行是物理删除，回滚不重建（目标侧已有同键记录）。</p>
     *
     * @param mergeAuditId 合并审计记录 ID
     * @return 回滚结果统计
     */
    @Transactional
    public Map<String, Object> rollbackMerge(long mergeAuditId) {
        return mergeRollback.rollbackMerge(mergeAuditId);
    }
}
