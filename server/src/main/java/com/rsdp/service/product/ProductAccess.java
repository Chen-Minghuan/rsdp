package com.rsdp.service.product;

import com.rsdp.service.identity.UserFactoryService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.SysUser;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.SysUserMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

@Component
@RequiredArgsConstructor
final class ProductAccess {

    private final RspuMapper rspuMapper;
    private final UserFactoryService userFactoryService;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final SysUserMapper sysUserMapper;
    private final DataScopeHelper dataScopeHelper;
    private final CatalogVisibilityService catalogVisibilityService;

    List<String> resolveUserFactoryCodes(String requestedFactoryCode) {
        List<String> userFactoryCodes = userFactoryService.getFactoryCodesByUsername(
            SecurityOperatorContext.currentUsername()
        );
        if (!StringUtils.hasText(requestedFactoryCode)) {
            return userFactoryCodes;
        }
        String code = requestedFactoryCode.trim();
        if (!userFactoryCodes.contains(code)) {
            throw new BusinessException("无权查看该工厂数据: " + code);
        }
        return List.of(code);
    }

    static String resolveViewMode(String viewMode) {
        if (!StringUtils.hasText(viewMode)) {
            return "own";
        }
        String mode = viewMode.trim().toLowerCase();
        if ("own".equals(mode) || "full".equals(mode) || "managed".equals(mode)) {
            return mode;
        }
        return "own";
    }

    boolean isFullViewEligible(List<String> userFactoryCodes) {
        if (!hasFactoryCatalogScope()) {
            return false;
        }
        if (userFactoryCodes.isEmpty()) {
            return false;
        }
        SysUser currentUser = getCurrentSysUser();
        // 全库资格 = 用户级 view_full_catalog 且任一关联厂的公共库开关开启（V28/INTEG-001）
        return currentUser != null && Boolean.TRUE.equals(currentUser.getViewFullCatalog())
            && catalogVisibilityService.isPublicCatalogEnabled(userFactoryCodes);
    }

    static boolean hasFactoryCatalogScope() {
        return SecurityOperatorContext.isCurrentUserFactoryAdmin()
            || SecurityOperatorContext.hasAuthority("ROLE_OFFICE_CATALOG_READER");
    }

    private SysUser getCurrentSysUser() {
        String username = SecurityOperatorContext.currentUsername();
        if ("anonymous".equals(username)) {
            return null;
        }
        return sysUserMapper.selectByUsername(username);
    }

    void requireManaged(String rspuId) {
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        dataScopeHelper.assertCanManageRspu(rspu);
    }

    void requireVisible(String rspuId) {
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null || !canViewProduct(rspu)) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
    }

    boolean canViewOwnEntrySource(RspuMaster rspu) {
        return SecurityOperatorContext.isCurrentUserFactoryAdmin()
            && SecurityOperatorContext.hasAuthority(com.rsdp.security.Permissions.PRODUCT_UPDATE)
            && Boolean.TRUE.equals(rspu.getOwnerVerified())
            && rspu.getOwnerFactoryCode() != null
            && userFactoryService.getFactoryCodesByUsername(SecurityOperatorContext.currentUsername())
                .contains(rspu.getOwnerFactoryCode());
    }

    boolean canViewProduct(RspuMaster rspu) {
        if (SecurityOperatorContext.isPlatformStaff() || SecurityOperatorContext.isCurrentUserDesigner()) {
            return true;
        }
        List<String> factoryCodes = userFactoryService.getFactoryCodesByUsername(
            SecurityOperatorContext.currentUsername()
        );
        // V28/INTEG-001：工厂账号详情可见性与列表同一口径（自家 ∪ 放行 ∪ 全库资格 − 黑名单）。
        // 非 active 产品仍只对自家已报价曝光（半成品不外泄），不受放行/开关放宽。
        if (hasFactoryCatalogScope() && !factoryCodes.isEmpty()) {
            if (!"active".equals(rspu.getStatus())) {
                return (Boolean.TRUE.equals(rspu.getOwnerVerified()) && rspu.getOwnerFactoryCode() != null
                    && factoryCodes.contains(rspu.getOwnerFactoryCode()))
                    || isSelfSuppliedFor(rspu, factoryCodes);
            }
            SysUser currentUser = getCurrentSysUser();
            boolean fullEligible = currentUser != null && Boolean.TRUE.equals(currentUser.getViewFullCatalog())
                && catalogVisibilityService.isPublicCatalogEnabled(factoryCodes);
            return catalogVisibilityService.canViewProduct(rspu, factoryCodes, fullEligible);
        }
        // 复核机制已移除：active 即全体登录用户可见（原「已确认」口径）
        if ("active".equals(rspu.getStatus())
            && !SecurityOperatorContext.hasAuthority("ROLE_OFFICE_CATALOG_READER")) {
            return true;
        }
        if (factoryCodes.isEmpty()) {
            return false;
        }
        return isSelfSuppliedFor(rspu, factoryCodes);
    }

    private boolean isSelfSuppliedFor(RspuMaster rspu, List<String> factoryCodes) {
        Long count = rskuSupplyMapper.selectCount(
            new QueryWrapper<RskuSupply>()
                .eq("rspu_id", rspu.getRspuId())
                .in("factory_code", factoryCodes)
                .isNull("deleted_at")
        );
        return count != null && count > 0;
    }
}
