package com.rsdp.service.scheme;

import com.rsdp.service.product.ProductPrimaryImages;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rsdp.common.PageResult;
import com.rsdp.dto.response.QuoteItemResponse;
import com.rsdp.dto.response.SchemeItemResponse;
import com.rsdp.dto.response.SchemeResponse;
import com.rsdp.dto.response.SchemeSummaryResponse;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.FactoryMaster;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SchemeItem;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.CategoryDictMapper;
import com.rsdp.mapper.FactoryMasterMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.SchemeItemMapper;
import com.rsdp.mapper.SchemeMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
final class SchemePresentation {

    private final SchemeMapper schemeMapper;
    private final SchemeItemMapper schemeItemMapper;
    private final RspuSceneMapper rspuSceneMapper;
    private final CategoryDictMapper categoryDictMapper;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final RspuMapper rspuMapper;
    private final FactoryMasterMapper factoryMasterMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final DataScopeHelper dataScopeHelper;
    private final SchemeSalePriceService schemeSalePriceService;
    private final SchemeSnapshots schemeSnapshots;

    PageResult<SchemeSummaryResponse> listSchemes(Boolean isTemplate, String tag, long page, long size) {
        QueryWrapper<Scheme> wrapper = new QueryWrapper<Scheme>()
            .eq("status", "active")
            .orderByDesc("created_at");
        if (isTemplate != null) {
            wrapper.eq("is_template", isTemplate);
        }
        if (StringUtils.hasText(tag)) {
            // template_tags 为 JSON 数组字符串，按带引号的标签精确片段匹配
            wrapper.like("template_tags", "\"" + tag + "\"");
        }
        Page<Scheme> result = schemeMapper.selectPage(Page.of(page, size), wrapper);
        // 售价合计（销售价口径改造，方式 A）：批量实时换算，避免逐方案循环单查
        Map<String, BigDecimal> saleTotals = schemeSalePriceService.batchTotalSalePrices(
            result.getRecords().stream().map(Scheme::getSchemeId).toList());
        List<SchemeSummaryResponse> rows = result.getRecords().stream()
            .map(s -> toSummary(s, saleTotals.getOrDefault(s.getSchemeId(), BigDecimal.ZERO)))
            .collect(Collectors.toList());
        return PageResult.of(result.getTotal(), page, size, rows);
    }

    SchemeSummaryResponse toSummary(Scheme s, BigDecimal totalSalePrice) {
        SchemeSummaryResponse summary = new SchemeSummaryResponse();
        summary.setSchemeId(s.getSchemeId());
        summary.setSchemeName(s.getSchemeName());
        summary.setItemCount(s.getItemCount());
        // 成本口径总价仅平台员工可见；其他角色用 totalSalePrice（销售价合计，全角色可见）
        summary.setTotalPrice(SecurityOperatorContext.isPlatformStaff() ? s.getTotalPrice() : null);
        summary.setTotalSalePrice(totalSalePrice);
        summary.setCreatedBy(s.getCreatedBy());
        summary.setCreatedAt(s.getCreatedAt());
        summary.setDeletedAt(s.getDeletedAt());
        summary.setIsTemplate(s.getIsTemplate());
        summary.setTemplateTags(schemeSnapshots.fromJson(s.getTemplateTags()));
        return summary;
    }

    SchemeResponse getSchemeDetail(String schemeId) {
        Scheme scheme = schemeMapper.selectById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }

        List<SchemeItem> items = schemeItemMapper.selectList(
            new QueryWrapper<SchemeItem>()
                .eq("scheme_id", schemeId)
                .orderByAsc("sort_order")
        );

        List<String> rspuIds = items.stream().map(SchemeItem::getRspuId).distinct().toList();
        List<String> rskuIds = items.stream().map(SchemeItem::getRskuId).distinct().toList();
        // 售价合计口径与 scheme.total_price 一致（含全部明细），在数据范围过滤前保留全量明细
        List<SchemeItem> allItems = items;
        // 数据权限过滤：只返回当前用户可见工厂的项
        items = items.stream()
            .filter(item -> dataScopeHelper.canAccessRskuFactory(item.getFactoryCode()))
            .collect(Collectors.toList());

        List<String> factoryCodes = items.stream()
            .map(SchemeItem::getFactoryCode)
            .filter(StringUtils::hasText)
            .distinct()
            .toList();

        Map<String, RspuMaster> rspuMap = batchRspuMap(rspuIds);
        Map<String, RskuSupply> rskuMap = batchRskuMap(rskuIds);
        Map<String, FactoryMaster> factoryMap = batchFactoryMap(factoryCodes);
        Map<String, String> primaryImageUrlMap = ProductPrimaryImages.urls(imageAssetsMapper, rspuIds);

        var salePriceVariants = schemeSalePriceService.loadSalePriceVariants(rskuMap.values());
        List<SchemeItemResponse> itemResponses = items.stream()
            .map(item -> buildItemResponse(item, rspuMap, rskuMap, factoryMap, primaryImageUrlMap, salePriceVariants))
            .collect(Collectors.toList());

        // 空间分区标签（阶段 9 画布空间分区 / 方案 A）：scheme_item.space_tag 覆盖优先，
        // 空则回退产品 rspu_scene 首场景码；显示名批量查场景字典，码已删时原样返回码
        Map<String, String> derivedSpaceCodes = batchSpaceTagCodes(rspuIds);
        Map<Long, String> overrideCodes = items.stream()
            .filter(item -> StringUtils.hasText(item.getSpaceTag()))
            .collect(Collectors.toMap(SchemeItem::getSchemeItemId, SchemeItem::getSpaceTag, (a, b) -> a));
        List<String> effectiveCodes = itemResponses.stream()
            .map(item -> {
                String code = overrideCodes.get(item.getSchemeItemId());
                return StringUtils.hasText(code) ? code : derivedSpaceCodes.get(item.getRspuId());
            })
            .filter(StringUtils::hasText)
            .distinct()
            .toList();
        Map<String, String> sceneNames = batchSceneNames(effectiveCodes);
        itemResponses.forEach(item -> {
            String code = overrideCodes.get(item.getSchemeItemId());
            if (!StringUtils.hasText(code)) {
                code = derivedSpaceCodes.get(item.getRspuId());
            }
            item.setSpaceTag(StringUtils.hasText(code) ? code : null);
            item.setSpaceTagName(StringUtils.hasText(code) ? sceneNames.getOrDefault(code, code) : null);
            item.setSpaceTagOverridden(overrideCodes.containsKey(item.getSchemeItemId()));
        });

        SchemeResponse response = new SchemeResponse();
        response.setSchemeId(scheme.getSchemeId());
        response.setSchemeName(scheme.getSchemeName());
        response.setRoomType(scheme.getRoomType());
        response.setBudgetLimit(scheme.getBudgetLimit());
        // 成本口径总价仅平台员工可见；销售价合计（方式 A 响应层实时换算）全角色可见
        response.setTotalPrice(SecurityOperatorContext.isPlatformStaff() ? scheme.getTotalPrice() : null);
        response.setTotalSalePrice(
            schemeSalePriceService.sumItemsSalePrice(allItems, rspuMap, rskuMap, salePriceVariants));
        response.setFactoryCount(scheme.getFactoryCount());
        response.setMaxLeadTimeDays(scheme.getMaxLeadTimeDays());
        response.setItemCount(scheme.getItemCount());
        response.setStatus(scheme.getStatus());
        response.setProjectId(scheme.getProjectId());
        response.setIsTemplate(scheme.getIsTemplate());
        response.setTemplateTags(schemeSnapshots.fromJson(scheme.getTemplateTags()));
        response.setCanvasLayout(scheme.getCanvasLayout());
        response.setShareEnabled(scheme.getShareEnabled());
        response.setShareExpireAt(scheme.getShareExpireAt());
        response.setCreatedBy(scheme.getCreatedBy());
        response.setCreatedAt(scheme.getCreatedAt());
        response.setItems(itemResponses);
        return response;
    }

    /**
     * 给方案语境的报价项附空间信息（方案 A 步骤 6）：按方案明细生效码
     * （space_tag 覆盖优先，回退产品 rspu_scene 首场景码）匹配 rspuId+rskuId 填充
     * spaceTag/spaceTagName；独立报价构建器（无方案语境）不调用，字段保持 null。
     *
     * @param schemeItems 方案明细（已按数据权限过滤）
     * @param quoteItems  报价项
     */
    void attachSpaceTags(List<SchemeItem> schemeItems, List<QuoteItemResponse> quoteItems) {
        if (quoteItems == null || quoteItems.isEmpty() || schemeItems.isEmpty()) {
            return;
        }
        List<String> rspuIds = schemeItems.stream().map(SchemeItem::getRspuId).distinct().toList();
        Map<String, String> derivedCodes = batchSpaceTagCodes(rspuIds);
        // 键：rspuId|rskuId → 生效空间码
        Map<String, String> codeByItem = new HashMap<>();
        for (SchemeItem item : schemeItems) {
            String code = StringUtils.hasText(item.getSpaceTag())
                ? item.getSpaceTag()
                : derivedCodes.get(item.getRspuId());
            if (StringUtils.hasText(code)) {
                codeByItem.putIfAbsent(item.getRspuId() + "|" + item.getRskuId(), code);
            }
        }
        Map<String, String> sceneNames = batchSceneNames(
            codeByItem.values().stream().distinct().toList());
        for (QuoteItemResponse quoteItem : quoteItems) {
            String code = codeByItem.get(quoteItem.getRspuId() + "|" + quoteItem.getRskuId());
            if (StringUtils.hasText(code)) {
                quoteItem.setSpaceTag(code);
                quoteItem.setSpaceTagName(sceneNames.getOrDefault(code, code));
            }
        }
    }

    private SchemeItemResponse buildItemResponse(SchemeItem item,
                                                 Map<String, RspuMaster> rspuMap,
                                                 Map<String, RskuSupply> rskuMap,
                                                 Map<String, FactoryMaster> factoryMap,
                                                 Map<String, String> primaryImageUrlMap,
                                                 Map<String, com.rsdp.entity.RspuVariant> salePriceVariants) {
        RspuMaster rspu = rspuMap.get(item.getRspuId());
        FactoryMaster factory = item.getFactoryCode() != null
            ? factoryMap.get(item.getFactoryCode())
            : null;
        RskuSupply rsku = rskuMap.get(item.getRskuId());

        SchemeItemResponse response = new SchemeItemResponse();
        response.setSchemeItemId(item.getSchemeItemId());
        response.setRspuId(item.getRspuId());
        response.setRspuName(rspu != null ? rspu.getPositioningLabel() : null);
        response.setPrimaryImageUrl(primaryImageUrlMap.get(item.getRspuId()));
        response.setRskuId(item.getRskuId());
        response.setFactoryCode(item.getFactoryCode());
        response.setFactoryName(factory != null ? factory.getFactoryName() : null);
        response.setFactorySku(rsku != null ? rsku.getFactorySku() : null);
        // 出厂价按角色掩码：仅平台运营人员与本厂管理员可见；掩码时小计同步隐藏
        boolean canViewPrice = dataScopeHelper.canViewFactoryPrice(item.getFactoryCode());
        response.setFactoryPrice(canViewPrice ? item.getFactoryPrice() : null);
        int quantity = item.getQuantity() != null && item.getQuantity() > 0 ? item.getQuantity() : 1;
        response.setQuantity(quantity);
        if (canViewPrice && item.getFactoryPrice() != null) {
            response.setSubtotal(item.getFactoryPrice().multiply(BigDecimal.valueOf(quantity)));
        }
        // 标准售价全角色可见（设计师端方案明细按售价查看，与出厂价掩码互不影响）
        response.setSalePrice(schemeSalePriceService.salePriceOf(rspu, rsku, salePriceVariants));
        response.setLeadTimeDays(item.getLeadTimeDays());
        response.setMoq(item.getMoq());
        response.setSortOrder(item.getSortOrder());
        response.setFloorPlanRoomId(item.getFloorPlanRoomId());
        return response;
    }

    private Map<String, RspuMaster> batchRspuMap(List<String> rspuIds) {
        if (rspuIds.isEmpty()) {
            return Map.of();
        }
        return rspuMapper.selectList(
            new QueryWrapper<RspuMaster>().in("rspu_id", rspuIds)
        ).stream().collect(Collectors.toMap(RspuMaster::getRspuId, r -> r));
    }

    /**
     * 批量获取 RSPU 的推导空间码：取每个 RSPU 的首个场景字典码（无标签则不出现）。
     *
     * @param rspuIds RSPU ID 列表
     * @return rspuId → 首个场景字典码
     */
    private Map<String, String> batchSpaceTagCodes(List<String> rspuIds) {
        if (rspuIds.isEmpty()) {
            return Map.of();
        }
        List<RspuScene> scenes = rspuSceneMapper.selectList(
            new QueryWrapper<RspuScene>()
                .in("rspu_id", rspuIds)
                .orderByAsc("scene_code"));
        Map<String, String> result = new HashMap<>();
        for (RspuScene scene : scenes) {
            result.putIfAbsent(scene.getRspuId(), scene.getSceneCode());
        }
        return result;
    }

    /**
     * 批量查询场景字典名称（category_dict dict_type=scene）。
     *
     * @param codes 场景字典码列表
     * @return 场景码 → 场景名称映射
     */
    private Map<String, String> batchSceneNames(List<String> codes) {
        if (codes.isEmpty()) {
            return Map.of();
        }
        return categoryDictMapper.selectList(
                new QueryWrapper<CategoryDict>()
                    .eq("dict_type", "scene")
                    .in("dict_code", codes))
            .stream().collect(Collectors.toMap(
                CategoryDict::getDictCode,
                CategoryDict::getDictName,
                (a, b) -> a));
    }

    private Map<String, RskuSupply> batchRskuMap(List<String> rskuIds) {
        if (rskuIds.isEmpty()) {
            return Map.of();
        }
        return rskuSupplyMapper.selectList(
            new QueryWrapper<RskuSupply>().in("rsku_id", rskuIds)
        ).stream().collect(Collectors.toMap(RskuSupply::getRskuId, r -> r));
    }

    private Map<String, FactoryMaster> batchFactoryMap(List<String> factoryCodes) {
        if (factoryCodes.isEmpty()) {
            return Map.of();
        }
        return factoryMasterMapper.selectList(
            new QueryWrapper<FactoryMaster>().in("factory_code", factoryCodes)
        ).stream().collect(Collectors.toMap(FactoryMaster::getFactoryCode, f -> f));
    }
}
