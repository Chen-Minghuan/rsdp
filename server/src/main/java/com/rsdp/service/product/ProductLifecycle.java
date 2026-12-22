package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.response.ProductBatchDeleteResponse;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuRelation;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.entity.RspuVariant;
import com.rsdp.event.RspuDeletedEvent;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuRelationMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RspuStyleMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 商品回收和恢复。永久删除由 ProductPurge 单独处理。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ProductLifecycle {

    private final RspuMapper rspuMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final RspuStyleMapper rspuStyleMapper;
    private final RspuSceneMapper rspuSceneMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final RspuRelationMapper rspuRelationMapper;
    private final AuditLogService auditLogService;
    private final ApplicationEventPublisher eventPublisher;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final DataScopeHelper dataScopeHelper;
    private final PlatformTransactionManager transactionManager;
    private final RspuPriceSummaryService rspuPriceSummaryService;

    void deleteProduct(String rspuId) {
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        dataScopeHelper.assertCanAccessRspu(rspuId);
        if (!dataScopeHelper.isOnlyAssociatedFactoryForRspu(rspuId)) {
            throw new BusinessException("其他工厂已关联该产品，无法删除: " + rspuId);
        }

        RspuMaster oldSnapshot = ProductSnapshots.snapshot(rspu);
        // 先收集图片 ID 用于 pgvector 向量清理（级联软删后图片将查询不可见）
        List<String> imageIds = imageAssetsMapper.selectList(
            new QueryWrapper<ImageAssets>().eq("rspu_id", rspuId)
        ).stream().map(ImageAssets::getImageId).toList();

        int affected = rspuMapper.deleteById(rspuId);
        if (affected == 0) {
            throw new ResourceNotFoundException("产品不存在或已被删除: " + rspuId);
        }

        cascadeDeleteAssociations(rspuId);

        auditLogService.logDelete("rspu_master", rspuId, oldSnapshot, SecurityOperatorContext.currentUsername());

        eventPublisher.publishEvent(new RspuDeletedEvent(rspuId, imageIds));
    }

    ProductBatchDeleteResponse batchDeleteProducts(List<String> rspuIds) {
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        List<ProductBatchDeleteResponse.Failure> failures = new ArrayList<>();
        int deletedCount = 0;
        for (String rspuId : rspuIds) {
            if (!StringUtils.hasText(rspuId)) {
                failures.add(new ProductBatchDeleteResponse.Failure(rspuId, "RSPU ID 不能为空"));
                continue;
            }
            try {
                transactionTemplate.executeWithoutResult(status -> deleteProduct(rspuId.trim()));
                deletedCount++;
            } catch (Exception e) {
                log.warn("批量删除产品失败: rspuId={}, reason={}", rspuId, e.getMessage());
                failures.add(new ProductBatchDeleteResponse.Failure(rspuId, e.getMessage()));
            }
        }
        return new ProductBatchDeleteResponse(deletedCount, failures.size(), failures);
    }

    /**
     * 级联删除 RSPU 关联数据。
     *
     * <p>变体、报价、图片、搭配关系（双向）随产品一并软删除；
     * 风格、场景为无软删除语义的纯关联行，直接物理删除。</p>
     *
     * @param rspuId RSPU ID
     */
    private void cascadeDeleteAssociations(String rspuId) {
        rspuVariantMapper.delete(new QueryWrapper<RspuVariant>().eq("rspu_id", rspuId));
        rskuSupplyMapper.delete(new QueryWrapper<RskuSupply>().eq("rspu_id", rspuId));
        // RSKU 级联软删后重算价格投影（归 0/NULL），回收站还原时 restoreProduct 会再次重算
        rspuPriceSummaryService.recalculate(rspuId);
        imageAssetsMapper.delete(new QueryWrapper<ImageAssets>().eq("rspu_id", rspuId));
        rspuRelationMapper.delete(new QueryWrapper<RspuRelation>()
            .and(w -> w.eq("anchor_rspu_id", rspuId).or().eq("related_rspu_id", rspuId)));
        rspuStyleMapper.delete(new QueryWrapper<RspuStyle>().eq("rspu_id", rspuId));
        rspuSceneMapper.delete(new QueryWrapper<RspuScene>().eq("rspu_id", rspuId));
    }

    void restoreProduct(String rspuId) {
        RspuMaster existing = rspuMapper.selectAnyById(rspuId);
        if (existing == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        dataScopeHelper.assertCanAccessRspu(rspuId);
        if (existing.getDeletedAt() == null) {
            throw new BusinessException("产品未被删除，无需恢复: " + rspuId);
        }

        // PostgreSQL now() 在同一删除事务中一致。先用主档删除时刻筛选，避免复活更早单独隔离的记录。
        rspuVariantMapper.restoreByRspuId(rspuId);
        rskuSupplyMapper.restoreByRspuId(rspuId);
        imageAssetsMapper.restoreByRspuId(rspuId);
        rspuMapper.restoreById(rspuId);
        // RSKU 级联还原后重算价格投影
        rspuPriceSummaryService.recalculate(rspuId);
        rspuRelationMapper.restoreByRspuId(rspuId);

        auditLogService.logUpdate("rspu_master", rspuId, existing,
            Map.of("action", "restore_from_recycle_bin"), SecurityOperatorContext.currentUsername());
        log.info("产品已从回收站恢复，rspuId={}", rspuId);
    }
}
