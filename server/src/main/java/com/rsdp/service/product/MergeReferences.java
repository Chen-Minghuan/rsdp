package com.rsdp.service.product;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.rsdp.entity.RspuDuplicateSuspect;
import com.rsdp.entity.RspuRelation;
import com.rsdp.mapper.RspuDuplicateSuspectMapper;
import com.rsdp.mapper.RspuMergeMapper;
import com.rsdp.mapper.RspuRelationMapper;
import com.rsdp.service.product.MergePlans.SupplierRefMoves;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
final class MergeReferences {

    private final RspuDuplicateSuspectMapper duplicateSuspectMapper;
    private final RspuMergeMapper rspuMergeMapper;
    private final RspuRelationMapper rspuRelationMapper;

    /**
     * 引用表改指目标。返回供应商身份迁移计数（合并审计与结果用）。
     *
     * <p>supplier_product_ref 必须先按身份键去重再改指：目标已有同
     * (factory_code, source_namespace, normalized_source_product_code) 记录时
     * 保留目标记录、删除副本记录（撞 uk_supplier_product_ref），其余改指目标——
     * 合并后副本厂型号再导入必须命中目标 RSPU，不得悬空指向已软删副本。</p>
     */
    SupplierRefMoves repointReferences(String sourceId, String targetId) {
        // 业务凭证（含软删行，否则副本永久删除永被拦截）
        rspuMergeMapper.repointSchemeItems(sourceId, targetId);
        // 收藏/产品集：先按 (用户/产品集, 目标) 去重再改指
        rspuMergeMapper.deleteDuplicateFavorites(sourceId, targetId);
        rspuMergeMapper.repointFavorites(sourceId, targetId);
        rspuMergeMapper.deleteDuplicateCollectionItems(sourceId, targetId);
        rspuMergeMapper.repointCollectionItems(sourceId, targetId);
        // 工厂关联：UNIQUE(rspu_id, factory_code) + 单主供语义
        rspuMergeMapper.deleteDuplicateFactoryMappings(sourceId, targetId);
        rspuMergeMapper.repointFactoryMappings(sourceId, targetId);
        rspuMergeMapper.collapseDuplicatePrimaryMappings(targetId);
        // 识别历史/匹配反馈/风格匹配/方案候选归拢
        rspuMergeMapper.repointAiRecognitions(sourceId, targetId);
        rspuMergeMapper.repointProductStyleMatch(sourceId, targetId);
        rspuMergeMapper.repointSchemeCandidates(sourceId, targetId);
        // 搭配关系双侧改指（实体走 @TableLogic，仅未删行）+ 自环/重复清理
        repointRelations(sourceId, targetId);
        rspuMergeMapper.softDeleteSelfRelations();
        rspuMergeMapper.softDeleteDuplicateRelations(targetId);
        // 供应商源商品身份：先去重（撞 uk_supplier_product_ref 的副本记录物理删）再改指目标
        int removedDuplicateRefs = rspuMergeMapper.deleteDuplicateSupplierProductRefs(sourceId, targetId);
        int movedRefs = rspuMergeMapper.repointSupplierProductRefs(sourceId, targetId);
        return new SupplierRefMoves(movedRefs, removedDuplicateRefs);
    }

    private void repointRelations(String sourceId, String targetId) {
        // anchor 侧（@TableLogic 自动过滤已删行）
        rspuRelationMapper.update(null, new UpdateWrapper<RspuRelation>()
            .eq("anchor_rspu_id", sourceId)
            .set("anchor_rspu_id", targetId)
            .set("updated_at", LocalDateTime.now()));
        // related 侧
        rspuRelationMapper.update(null, new UpdateWrapper<RspuRelation>()
            .eq("related_rspu_id", sourceId)
            .set("related_rspu_id", targetId)
            .set("updated_at", LocalDateTime.now()));
    }

    /** 疑似同款配对闭环：source↔target 配对置 merged，副本其余 pending 配对置 dismissed。 */
    void closeSuspectPairs(String sourceId, String targetId, String operator) {
        LocalDateTime now = LocalDateTime.now();
        duplicateSuspectMapper.update(null, new UpdateWrapper<RspuDuplicateSuspect>()
            .eq("status", "pending")
            .and(w -> w
                .and(q -> q.eq("rspu_id", sourceId).eq("matched_rspu_id", targetId))
                .or(q -> q.eq("rspu_id", targetId).eq("matched_rspu_id", sourceId)))
            .set("status", "merged")
            .set("resolved_by", operator)
            .set("resolved_at", now));
        duplicateSuspectMapper.update(null, new UpdateWrapper<RspuDuplicateSuspect>()
            .eq("rspu_id", sourceId)
            .eq("status", "pending")
            .set("status", "dismissed")
            .set("resolved_by", operator)
            .set("resolved_at", now));
    }
}
