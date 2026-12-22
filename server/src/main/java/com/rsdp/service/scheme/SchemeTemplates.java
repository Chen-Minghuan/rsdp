package com.rsdp.service.scheme;

import com.rsdp.service.dictionary.TemplateTagService;
import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.request.CopyFromTemplateRequest;
import com.rsdp.dto.request.SchemeTemplateRequest;
import com.rsdp.dto.response.CopyFromTemplateResponse;
import com.rsdp.dto.response.PriceChangeResponse;
import com.rsdp.dto.response.SchemeResponse;
import com.rsdp.entity.Project;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SchemeItem;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.SchemeItemMapper;
import com.rsdp.mapper.SchemeMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
final class SchemeTemplates {

    private final SchemeMapper schemeMapper;
    private final SchemeItemMapper schemeItemMapper;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final RspuMapper rspuMapper;
    private final DataScopeHelper dataScopeHelper;
    private final ProjectService projectService;
    private final TemplateTagService templateTagService;
    private final AuditLogService auditLogService;
    private final SchemePresentation schemePresentation;
    private final SchemeSnapshots schemeSnapshots;

    SchemeResponse setTemplate(String schemeId, SchemeTemplateRequest request) {
        Scheme scheme = schemeMapper.selectById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }
        SchemeAccess.assertSchemeOwnerOrAdmin(scheme);
        Scheme oldSnapshot = SchemeSnapshots.snapshot(scheme);

        // 设为模板时校验标签必须存在于受控标签字典（阶段 6）
        if (Boolean.TRUE.equals(request.getIsTemplate())) {
            templateTagService.validateTagNames(request.getTemplateTags());
        }

        scheme.setIsTemplate(request.getIsTemplate());
        scheme.setTemplateTags(Boolean.TRUE.equals(request.getIsTemplate())
            ? schemeSnapshots.toJson(request.getTemplateTags())
            : null);
        scheme.setUpdatedAt(LocalDateTime.now());
        schemeMapper.updateById(scheme);
        auditLogService.logUpdate("scheme", schemeId, oldSnapshot, scheme, SchemeAccess.currentUsername());
        return schemePresentation.getSchemeDetail(schemeId);
    }

    CopyFromTemplateResponse copyFromTemplate(String schemeId, CopyFromTemplateRequest request) {
        Scheme template = schemeMapper.selectById(schemeId);
        if (template == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }
        if (!Boolean.TRUE.equals(template.getIsTemplate())) {
            throw new BusinessException("该方案不是模板，无法套用");
        }
        Project project = projectService.getAccessibleProject(request.getProjectId());

        List<SchemeItem> templateItems = schemeItemMapper.selectList(
            new QueryWrapper<SchemeItem>()
                .eq("scheme_id", schemeId)
                .orderByAsc("sort_order")
        );
        if (templateItems.isEmpty()) {
            throw new BusinessException("模板方案没有可套用的方案项");
        }

        String newSchemeId = IdGenerator.schemeId();
        BigDecimal totalPrice = BigDecimal.ZERO;
        int maxLeadTimeDays = 0;
        Set<String> factoryCodes = new HashSet<>();
        List<SchemeItem> newItems = new java.util.ArrayList<>();
        List<PriceChangeResponse> priceChanges = new java.util.ArrayList<>();
        List<String> skippedRskuIds = new java.util.ArrayList<>();

        var supplies = SchemePrices.supplies(rskuSupplyMapper,
            templateItems.stream().map(SchemeItem::getRskuId).toList());
        int sortOrder = 0;
        for (SchemeItem templateItem : templateItems) {
            RskuSupply rsku = supplies.get(templateItem.getRskuId());
            if (rsku == null) {
                skippedRskuIds.add(templateItem.getRskuId());
                continue;
            }
            if (!dataScopeHelper.canAccessFactory(rsku.getFactoryCode())) {
                skippedRskuIds.add(templateItem.getRskuId());
                continue;
            }
            int quantity = templateItem.getQuantity() != null && templateItem.getQuantity() > 0
                ? templateItem.getQuantity()
                : 1;

            // 价格快照对比：模板保存价 vs 当前最新价。
            // 出厂价变动明细（含金额）受出厂价可见性约束：设计师等无权限角色不返回变动条目，
            // 防止经 oldPrice/newPrice 旁路泄露出厂价（canAccessFactory 对设计师恒 true，不能用作价格判据）
            if (templateItem.getFactoryPrice() != null && rsku.getFactoryPrice() != null
                && templateItem.getFactoryPrice().compareTo(rsku.getFactoryPrice()) != 0
                && dataScopeHelper.canViewFactoryPrice(rsku.getFactoryCode())) {
                PriceChangeResponse change = new PriceChangeResponse();
                change.setRspuId(templateItem.getRspuId());
                change.setRskuId(templateItem.getRskuId());
                change.setOldPrice(templateItem.getFactoryPrice());
                change.setNewPrice(rsku.getFactoryPrice());
                priceChanges.add(change);
            }

            if (rsku.getFactoryPrice() != null) {
                totalPrice = totalPrice.add(rsku.getFactoryPrice().multiply(BigDecimal.valueOf(quantity)));
            }
            if (rsku.getLeadTimeDays() != null && rsku.getLeadTimeDays() > maxLeadTimeDays) {
                maxLeadTimeDays = rsku.getLeadTimeDays();
            }
            if (rsku.getFactoryCode() != null) {
                factoryCodes.add(rsku.getFactoryCode());
            }

            SchemeItem item = new SchemeItem();
            item.setSchemeId(newSchemeId);
            item.setRspuId(templateItem.getRspuId());
            item.setRskuId(templateItem.getRskuId());
            item.setFactoryCode(rsku.getFactoryCode());
            item.setFactoryPrice(rsku.getFactoryPrice());
            item.setLeadTimeDays(rsku.getLeadTimeDays());
            item.setMoq(rsku.getMoq());
            item.setQuantity(quantity);
            item.setSortOrder(sortOrder++);
            // 复制空间覆盖标签：模板价值 = 复用空间布局（B3）
            item.setSpaceTag(templateItem.getSpaceTag());
            item.setFloorPlanRoomId(templateItem.getFloorPlanRoomId());
            item.setCreatedAt(LocalDateTime.now());
            newItems.add(item);
        }
        if (newItems.isEmpty()) {
            throw new BusinessException("模板中的 RSKU 均已失效，无法套用");
        }

        String baseName = StringUtils.hasText(request.getSchemeName())
            ? request.getSchemeName().trim()
            : template.getSchemeName() + "-套用";
        String newName = resolveUniqueSchemeName(baseName, project.getProjectId(),
            SecurityOperatorContext.currentUsername());

        Scheme scheme = new Scheme();
        scheme.setSchemeId(newSchemeId);
        scheme.setSchemeName(newName);
        scheme.setRoomType(template.getRoomType());
        scheme.setBudgetLimit(template.getBudgetLimit());
        scheme.setTotalPrice(totalPrice);
        scheme.setFactoryCount(factoryCodes.size());
        scheme.setMaxLeadTimeDays(maxLeadTimeDays);
        scheme.setItemCount(newItems.size());
        scheme.setStatus("active");
        scheme.setProjectId(project.getProjectId());
        scheme.setIsTemplate(false);
        scheme.setCreatedBy(SchemeAccess.currentUsername());
        scheme.setCreatedAt(LocalDateTime.now());
        schemeMapper.insert(scheme);

        schemeItemMapper.insertBatchSafe(newItems);
        auditLogService.logCreate("scheme", newSchemeId, scheme, scheme.getCreatedBy());

        CopyFromTemplateResponse response = new CopyFromTemplateResponse();
        response.setScheme(schemePresentation.getSchemeDetail(newSchemeId));
        SchemePrices.fillNames(rspuMapper, priceChanges);
        response.setPriceChanges(priceChanges);
        response.setSkippedRskuIds(skippedRskuIds);
        return response;
    }

    /**
     * 在指定项目/用户范围内生成不重复的方案名称。
     *
     * @param baseName 基础名称
     * @param projectId 所属项目 ID（可为空）
     * @param owner     创建人用户名
     * @return 可用的方案名称
     */
    private String resolveUniqueSchemeName(String baseName, String projectId, String owner) {
        String name = baseName;
        int suffix = 1;
        while (true) {
            QueryWrapper<Scheme> wrapper = new QueryWrapper<Scheme>()
                .eq("scheme_name", name)
                .eq("status", "active");
            if (StringUtils.hasText(projectId)) {
                wrapper.eq("project_id", projectId);
            } else {
                wrapper.eq("created_by", owner);
            }
            Long count = schemeMapper.selectCount(wrapper);
            if (count == null || count == 0) {
                return name;
            }
            name = baseName + "-" + (++suffix);
        }
    }
}
