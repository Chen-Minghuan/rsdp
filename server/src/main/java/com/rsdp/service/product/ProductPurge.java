package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.response.SchemeRefInfo;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuFactoryMapping;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.entity.UserFavorite;
import com.rsdp.event.RspuDeletedEvent;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.ProductPurgeMapper;
import com.rsdp.mapper.ProductStyleMatchMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuFactoryMappingMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuRelationMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RspuStyleMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.mapper.UserFavoriteMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.storage.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
final class ProductPurge {

    private final RspuMapper rspuMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final RspuStyleMapper rspuStyleMapper;
    private final RspuSceneMapper rspuSceneMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final RspuRelationMapper rspuRelationMapper;
    private final ProductStyleMatchMapper productStyleMatchMapper;
    private final AuditLogService auditLogService;
    private final ApplicationEventPublisher eventPublisher;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final RspuFactoryMappingMapper rspuFactoryMappingMapper;
    private final UserFavoriteMapper userFavoriteMapper;
    private final StorageService storageService;
    private final ProductPurgeMapper productPurgeMapper;

    void permanentDeleteProduct(String rspuId) {
        RspuMaster existing = rspuMapper.selectAnyById(rspuId);
        if (existing == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        if (existing.getDeletedAt() == null) {
            throw new BusinessException("仅回收站中的产品可彻底删除，请先执行删除: " + rspuId);
        }

        // 先收集图片（含软删）的存储对象键与向量 ID，供提交后清理
        List<ImageAssets> images = imageAssetsMapper.selectAnyByRspuId(rspuId);
        List<String> objectKeys = images.stream()
            .map(ImageAssets::getStoragePath).filter(StringUtils::hasText).toList();
        List<String> imageIds = images.stream().map(ImageAssets::getImageId).toList();

        // 方案明细是业务凭证，被引用时禁止彻底删除（含软删引用——外键不看 deleted_at）；
        // 拦截提示列出具体引用方案，软删方案引导到方案回收站彻底删除
        long schemeRefs = productPurgeMapper.countSchemeItemRefs(rspuId);
        if (schemeRefs > 0) {
            List<SchemeRefInfo> refSchemes = productPurgeMapper.listSchemeRefsByRspu(rspuId);
            StringBuilder detail = new StringBuilder();
            boolean hasInUse = false;
            for (SchemeRefInfo ref : refSchemes) {
                if (detail.length() > 0) {
                    detail.append("、");
                }
                if (Boolean.TRUE.equals(ref.getInUse())) {
                    hasInUse = true;
                    detail.append("「").append(ref.getSchemeName()).append("」（使用中）");
                } else {
                    detail.append("「").append(ref.getSchemeName()).append("」（已删除，可在方案回收站彻底删除）");
                }
            }
            throw new BusinessException("产品仍被方案明细引用，无法彻底删除。引用方案：" + detail
                + (hasInUse ? "；使用中方案请先删除方案或移除明细" : "")
                + ": " + rspuId);
        }

        // 按外键依赖顺序物理删除关联行（风格/场景关联在软删时已清除，此处幂等补刀）：
        // ① 导入历史置空引用（保留导入记录本身）+ 供应商身份记录（fk ON DELETE RESTRICT，必删）
        productPurgeMapper.nullifyImportRowRspuRefs(rspuId);
        productPurgeMapper.nullifyImportRowVariantRefs(rspuId);
        productPurgeMapper.deleteSupplierProductRefs(rspuId);
        // ② AI 识别记录（解除对 image_assets 的引用）
        productPurgeMapper.deleteAiRecognitions(rspuId);
        // ③ 无实体的弱引用表
        productPurgeMapper.deleteCollectionItems(rspuId);
        productPurgeMapper.deleteSchemeCandidates(rspuId);
        productPurgeMapper.deleteDuplicateSuspects(rspuId);
        // ④ 变体/RSKU 的子表
        productPurgeMapper.deletePriceHistory(rspuId);
        productPurgeMapper.deleteSupplyBundles(rspuId);
        productPurgeMapper.deleteImageBindings(rspuId);
        productPurgeMapper.deleteImageOccurrences(rspuId);
        // ⑤ 图片（引用 RSKU/变体）→ RSKU（引用变体）→ 变体
        imageAssetsMapper.physicalDeleteByRspuId(rspuId);
        rskuSupplyMapper.physicalDeleteByRspuId(rspuId);
        rspuVariantMapper.physicalDeleteByRspuId(rspuId);
        // ⑥ RSPU 的其余直接子表
        rspuRelationMapper.physicalDeleteByRspuId(rspuId);
        rspuStyleMapper.delete(new QueryWrapper<RspuStyle>().eq("rspu_id", rspuId));
        rspuSceneMapper.delete(new QueryWrapper<RspuScene>().eq("rspu_id", rspuId));
        productStyleMatchMapper.delete(new QueryWrapper<com.rsdp.entity.ProductStyleMatch>().eq("rspu_id", rspuId));
        rspuFactoryMappingMapper.delete(new QueryWrapper<RspuFactoryMapping>().eq("rspu_id", rspuId));
        userFavoriteMapper.delete(new QueryWrapper<UserFavorite>().eq("rspu_id", rspuId));
        productPurgeMapper.deleteVariantCodeCounter(rspuId);
        // RSKU 发号计数器（4.4：按 rspu_code 键段清理，彻底删除不再残留孤儿行）
        if (StringUtils.hasText(existing.getRspuCode())) {
            productPurgeMapper.deleteRskuCodeCounter(existing.getRspuCode());
        }
        // 价格投影行（引用 rspu_master，须先于主表删除）
        productPurgeMapper.deletePriceSummary(rspuId);
        // ⑦ 主表
        rspuMapper.physicalDeleteById(rspuId);

        auditLogService.logDelete("rspu_master", rspuId, existing, SecurityOperatorContext.currentUsername());
        log.info("产品已彻底删除（物理），rspuId={}，清理图片文件 {} 个", rspuId, objectKeys.size());

        // 事务提交后清理外部资源：存储文件逐个删（失败仅记日志），向量走既有删除事件
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    for (String objectKey : objectKeys) {
                        try {
                            storageService.delete(objectKey);
                        } catch (Exception e) {
                            log.warn("彻底删除：清理图片文件失败，objectKey={}", objectKey, e);
                        }
                    }
                }
            });
        }
        eventPublisher.publishEvent(new RspuDeletedEvent(rspuId, imageIds));
    }
}
