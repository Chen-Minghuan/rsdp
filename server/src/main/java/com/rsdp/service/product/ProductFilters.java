package com.rsdp.service.product;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.SixDimSelectionService;
import com.rsdp.service.entry.ProductAiReview;
import com.rsdp.service.identity.UserFactoryService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.ProductListRequest;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.SixDimTags;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
final class ProductFilters {

    private final DictService dictService;
    private final ObjectMapper objectMapper;
    private final UserFactoryService userFactoryService;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final CatalogMarkup catalogMarkup;
    private final CatalogVisibilityService catalogVisibilityService;
    private final com.rsdp.supplychain.security.CostSummaryAccess costSummaryAccess;
    private final ProductSnapshots productSnapshots;

    CatalogSearchQuery buildListWrapper(ProductListRequest request, String viewMode,
                                               CatalogSearchService.Match match) {
        CatalogSearchQuery wrapper = new CatalogSearchQuery(request.getFactoryCode());
        if (StringUtils.hasText(request.getAiStatus())) {
            if (!SecurityOperatorContext.hasAuthority("product:update")) throw new BusinessException("无权筛选识别状态");
            if (!SecurityOperatorContext.isPlatformStaff()) {
                var factories=userFactoryService.getFactoryCodesByUsername(SecurityOperatorContext.currentUsername());
                if (!ProductAccess.hasFactoryCatalogScope() || factories.isEmpty()) wrapper.apply("1 = 0");
                else wrapper.eq("owner_type","FACTORY").eq("owner_verified",true).in("owner_factory_code",factories);
            }
            wrapper.apply(ProductAiReview.filter(request.getAiStatus()));
        }
        if (StringUtils.hasText(request.getEntryBatch())) {
            if (!SecurityOperatorContext.hasAuthority("product:import") || SecurityOperatorContext.currentUserId()==null)
                throw new BusinessException("无权筛选录入批次");
            wrapper.exists("""
                SELECT 1 FROM product_entry_draft d JOIN product_entry_task e ON e.task_id=d.task_id
                WHERE d.target_id=rspu_master.rspu_id AND d.state='done' AND d.task_id={0} AND e.owner_id={1}
                """,request.getEntryBatch(),SecurityOperatorContext.currentUserId());
        }

        if (StringUtils.hasText(request.getCategoryCode())) {
            wrapper.eq("category_code", request.getCategoryCode());
        }
        if (StringUtils.hasText(request.getProductTypeCode())) {
            wrapper.eq("product_type_code", request.getProductTypeCode().trim());
        }
        if (StringUtils.hasText(request.getExternalCode())) {
            wrapper.eq("external_code", request.getExternalCode().trim());
        }
        if (StringUtils.hasText(request.getRspuId())) {
            wrapper.eq("rspu_id", request.getRspuId().trim());
        }
        if (StringUtils.hasText(request.getSourceChannel())) {
            wrapper.eq("source_channel", request.getSourceChannel().trim());
        }
        if (StringUtils.hasText(request.getPositioningLabel())) {
            wrapper.exists(
                "SELECT 1 FROM rspu_style s WHERE s.rspu_id = rspu_master.rspu_id AND s.style_code = {0}",
                request.getPositioningLabel().trim()
            );
        }
        if (StringUtils.hasText(request.getSceneCode())) {
            wrapper.exists(
                "SELECT 1 FROM rspu_scene s WHERE s.rspu_id = rspu_master.rspu_id AND s.scene_code = {0}",
                request.getSceneCode().trim()
            );
        }
        if (StringUtils.hasText(request.getMaterialTag())) {
            try {
                String tagJson = objectMapper.writeValueAsString(List.of(request.getMaterialTag().trim()));
                wrapper.apply("material_tags @> {0}::jsonb", tagJson);
            } catch (Exception e) {
                log.warn("材质标签 JSON 序列化失败: {}", request.getMaterialTag(), e);
                wrapper.apply("1 = 0");
            }
        }
        boolean anySixDim = "any".equalsIgnoreCase(request.getSixDimMatch());
        applySixDimFilter(wrapper, "E", request.getDimE(), anySixDim);
        applySixDimFilter(wrapper, "A", request.getDimA(), anySixDim);
        applySixDimFilter(wrapper, "B", request.getDimB(), anySixDim);
        applySixDimFilter(wrapper, "C", request.getDimC(), anySixDim);
        applySixDimFilter(wrapper, "D", request.getDimD(), anySixDim);
        applySixDimFilter(wrapper, "F", request.getDimF(), anySixDim);
        if (StringUtils.hasText(request.getStatus())) {
            wrapper.eq("status", request.getStatus());
        } else if (!SecurityOperatorContext.isPlatformStaff()
            && !SecurityOperatorContext.isCurrentUserDesigner()
            && !"own".equals(viewMode) && !"managed".equals(viewMode)) {
            // 复核机制移除后的等价口径：非平台员工/设计师在「全库视图」未显式指定状态时
            // 只看 active 成品（原「强制已确认」语义；识别中的半成品不对外曝光）
            wrapper.eq("status", "active");
        }
        if (StringUtils.hasText(request.getProductLevel())) {
            wrapper.eq("product_level", request.getProductLevel());
        }
        if (StringUtils.hasText(request.getRspuCode())) {
            wrapper.like("rspu_code", "%" + request.getRspuCode().trim() + "%");
        }
        if (StringUtils.hasText(request.getSupplierCode())) {
            wrapper.exists(
                "SELECT 1 FROM rsku_supply r WHERE r.rspu_id = rspu_master.rspu_id"
                    + " AND r.deleted_at IS NULL AND r.factory_code LIKE {0}",
                "%" + request.getSupplierCode().trim() + "%"
            );
        }
        if (StringUtils.hasText(request.getCreatedFrom())) {
            wrapper.ge("created_at", LocalDate.parse(request.getCreatedFrom().trim()).atStartOfDay());
        }
        if (StringUtils.hasText(request.getCreatedTo())) {
            wrapper.le("created_at", LocalDate.parse(request.getCreatedTo().trim()).atTime(LocalTime.MAX));
        }
        applyStatusTab(wrapper, request.getStatusTab());
        applyPrimaryImageFilter(wrapper, request.getHasPrimaryImage());
        applyPriceRangeFilter(wrapper, request.getPriceMin(), request.getPriceMax());
        if (match != null) {
            wrapper.applyMatch(match, true);
        } else if (StringUtils.hasText(request.getKeyword())) {
            String keyword = "%" + request.getKeyword().trim() + "%";
            wrapper.and(w -> w.like("product_name", keyword).or().like("category_path", keyword).or().like("rspu_id", keyword));
        }
        // 待归类筛选（归类工作台）：无业务编码或存在 pending 疑似同款配对
        if (Boolean.TRUE.equals(request.getPendingClassification())) {
            wrapper.and(w -> w.isNull("rspu_code").or().exists(
                "SELECT 1 FROM rspu_duplicate_suspect ds WHERE ds.status = 'pending'"
                    + " AND (ds.rspu_id = rspu_master.rspu_id OR ds.matched_rspu_id = rspu_master.rspu_id)"));
        }

        return wrapper;
    }

    private void applySixDimFilter(QueryWrapper<RspuMaster> wrapper, String dimKey, String requested, boolean any) {
        if (!StringUtils.hasText(requested)) return;
        List<String> values = SixDimTags.values(java.util.Arrays.asList(requested.split(",")));
        if (values.isEmpty()) return;
        if (any) {
            wrapper.and(group -> values.forEach(value -> group.or(nested -> applySixDimValue(nested, dimKey, value))));
        } else {
            values.forEach(value -> wrapper.and(group -> applySixDimValue(group, dimKey, value)));
        }
    }

    private void applySixDimValue(QueryWrapper<RspuMaster> wrapper, String dimKey, String value) {
        Set<String> candidates = new java.util.LinkedHashSet<>();
        candidates.add(value);
        SixDimSelectionService.EQUIVALENTS.forEach((old, current) -> {
            if (old.startsWith(dimKey + ":") && (current.equals(value) || old.substring(2).equals(value))) {
                candidates.add(current);
                candidates.add(old.substring(2));
                candidates.add(old.substring(5));
            }
        });
        String dictType = "six_dim_" + dimKey;
        String code = value;
        if ("E".equals(dimKey)) {
            int separator = value.indexOf(':');
            if (separator > 0) {
                dictType = value.substring(0, separator);
                code = value.substring(separator + 1);
            }
        }
        if (!"E".equals(dimKey) || "material".equals(dictType) || "fabric".equals(dictType)) {
            String dictCode = code;
            String name = dictService.listAllByType(dictType).stream().filter(item -> dictCode.equals(item.getDictCode()))
                .map(CategoryDict::getDictName).filter(StringUtils::hasText).findFirst().orElse(null);
            if (name != null && (!"E".equals(dimKey)
                    || dictService.listByType("material".equals(dictType) ? "fabric" : "material").stream()
                        .noneMatch(item -> name.equals(item.getDictName())))) {
                candidates.add(name);
            }
        }
        // Historical bare names (e.g. 无扶手) are shared across unrelated categories.
        if (!"E".equals(dimKey) && value.matches("^[A-Z0-9]{2,8}-.+")) {
            wrapper.eq("category_code", value.substring(0, value.indexOf('-')));
        }
        wrapper.and(group -> {
            for (String candidate : candidates) {
                String array = productSnapshots.writeJson(Map.of(dimKey, List.of(candidate)));
                String scalar = productSnapshots.writeJson(Map.of(dimKey, candidate));
                group.or().apply("(six_dim_tags @> {0}::jsonb OR six_dim_tags @> {1}::jsonb)", array, scalar);
            }
            if ("F".equals(dimKey) && "CW-手拉".equals(value)) {
                for (String old : List.of("CW-手拉", "手拉")) {
                    group.or().apply("(category_code = {0} AND (six_dim_tags @> {1}::jsonb OR six_dim_tags @> {2}::jsonb))",
                        "CW", productSnapshots.writeJson(Map.of("D", List.of(old))), productSnapshots.writeJson(Map.of("D", old)));
                }
            }
        });
    }

    /**
     * 商城状态页签条件：onSale=出售中、warehouse=仓库中、soldOut=已售罄（恒空）。
     * recycled 不走常规 wrapper，由 {@link ProductQueryService#listRecycledProducts} 单独处理。
     */
    private static void applyStatusTab(QueryWrapper<RspuMaster> wrapper, String statusTab) {
        if (!StringUtils.hasText(statusTab)) {
            return;
        }
        switch (statusTab.trim()) {
            case "onSale" -> wrapper.eq("status", "active");
            case "warehouse" -> wrapper.ne("status", "active");
            case "soldOut" -> wrapper.apply("1 = 0");
            default -> { /* 未知页签不追加条件 */ }
        }
    }

    /**
     * 主图资产筛选：按主图存在性过滤（EXISTS / NOT EXISTS 子查询）。
     *
     * @param wrapper  查询构造器
     * @param hasImage true=仅有主图，false=仅无主图，null 不过滤
     */
    private static void applyPrimaryImageFilter(QueryWrapper<RspuMaster> wrapper, Boolean hasImage) {
        if (hasImage == null) {
            return;
        }
        String subquery = "SELECT 1 FROM image_assets ia WHERE ia.rspu_id = rspu_master.rspu_id"
            + " AND ia.deleted_at IS NULL AND ia.is_primary = TRUE";
        if (hasImage) {
            wrapper.exists(subquery);
        } else {
            wrapper.notExists(subquery);
        }
    }

    /**
     * 价格区间筛选（闭区间，含上下限）。
     *
     * <p>口径按角色区分：平台员工（ADMIN/EDITOR）按价格投影表
     * {@code rspu_price_summary.min_factory_price}（与列表 minFactoryPrice 同源）筛选，
     * 其他角色按 {@code rspu_master.retail_price} 筛选。价格为 NULL 的产品
     * SQL 比较结果为 UNKNOWN，在任何价格区间筛选下自然不返回。</p>
     *
     * @param wrapper  查询构造器
     * @param priceMin 价格下限（可空）
     * @param priceMax 价格上限（可空）
     */
    private void applyPriceRangeFilter(CatalogSearchQuery wrapper, BigDecimal priceMin, BigDecimal priceMax) {
        if (priceMin != null) {
            wrapper.apply(priceColumnExpression(wrapper) + " >= {0}", priceMin);
        }
        if (priceMax != null) {
            wrapper.apply(priceColumnExpression(wrapper) + " <= {0}", priceMax);
        }
    }

    /**
     * 列表排序。缺省/newest 保持原有 created_at DESC；价格排序与价格筛选同口径，
     * 价格为 NULL 的排在最后（NULLS LAST），同价按创建时间倒序稳定分页。
     *
     * @param wrapper 查询构造器
     * @param sort    newest / price_asc / price_desc（可空，未知值回退 newest）
     */
    void applyListSort(CatalogSearchQuery wrapper, String sort, CatalogSearchService.Match match) {
        String mode = StringUtils.hasText(sort) ? sort.trim() : "newest";
        if (match != null) {
            String secondary = switch (mode) {
                case "price_asc" -> priceColumnExpression(wrapper) + " ASC NULLS LAST, created_at DESC";
                case "price_desc" -> priceColumnExpression(wrapper) + " DESC NULLS LAST, created_at DESC";
                default -> "created_at DESC";
            };
            wrapper.orderByMatch(match, true, secondary, mode.equals("price_asc") || mode.equals("price_desc"));
            return;
        }
        switch (mode) {
            // NULLS LAST 需内联进 ORDER BY，列表达式为服务端常量拼接（无用户输入），无注入面
            case "price_asc" -> wrapper.last(
                "ORDER BY " + priceColumnExpression(wrapper) + " ASC NULLS LAST, created_at DESC");
            case "price_desc" -> wrapper.last(
                "ORDER BY " + priceColumnExpression(wrapper) + " DESC NULLS LAST, created_at DESC");
            default -> wrapper.orderByDesc("created_at");
        }
    }

    /**
     * 价格列表达式（筛选与排序共用口径）：平台员工（cost_price_exact）按价格投影表
     * 最低出厂价（标量子查询，与列表 minFactoryPrice 同源），其他主体按零售参考价列。
     *
     * <p>§43 规则 12（筛选/排序预言机）：是否允许按真实成本值筛选/排序由
     * {@code CostSummaryAccess} 统一裁决，与输出规则同一判定口径——summary-only
     * 主体对降级 RSPU 的真实值筛选会构成二分区间预言机，故非 exact 主体一律
     * 回退零售参考价列，不使用 rspu_price_summary 真实值。</p>
     *
     * @return SQL 价格表达式
     */
    private String priceColumnExpression(CatalogSearchQuery wrapper) {
        return costSummaryAccess.exactCostProjectionAllowed(SecurityOperatorContext.isPlatformStaff())
            ? "(SELECT ps.min_factory_price FROM rspu_price_summary ps WHERE ps.rspu_id = rspu_master.rspu_id)"
            : wrapper.displayPrice(catalogMarkup);
    }

    void applyOwnProductFilter(QueryWrapper<RspuMaster> wrapper, List<String> factoryCodes) {
        if (SecurityOperatorContext.isPlatformStaff()) {
            return;
        }
        if (factoryCodes.isEmpty()) {
            wrapper.apply("1 = 0");
            return;
        }
        if (ProductAccess.hasFactoryCatalogScope()) {
            // V28/INTEG-001：工厂账号私有视图 = 自家已报价 ∪ 整批放行 − 黑名单（可见性统一收口）
            catalogVisibilityService.applyProductVisibility(wrapper, factoryCodes, false);
            return;
        }
        List<Object> rspuIdObjs = rskuSupplyMapper.selectObjs(
            new QueryWrapper<RskuSupply>()
                .select("DISTINCT rspu_id")
                .in("factory_code", factoryCodes)
                .isNull("deleted_at")
        );
        List<String> rspuIds = rspuIdObjs.stream()
            .map(Object::toString)
            .distinct()
            .toList();
        if (rspuIds.isEmpty()) {
            wrapper.apply("1 = 0");
        } else {
            wrapper.in("rspu_id", rspuIds);
        }
    }
}
