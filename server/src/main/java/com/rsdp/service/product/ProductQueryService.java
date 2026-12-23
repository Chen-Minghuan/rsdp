package com.rsdp.service.product;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.pricing.PricingService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.common.PageResult;
import com.rsdp.dto.request.CatalogPageRequest;
import com.rsdp.dto.request.ProductBatchSalePriceRequest;
import com.rsdp.dto.request.ProductListRequest;
import com.rsdp.dto.request.ProductUpdateRequest;
import com.rsdp.dto.response.CatalogPageResponse;
import com.rsdp.dto.response.CatalogVariantResponse;
import com.rsdp.dto.response.ProductBatchDeleteResponse;
import com.rsdp.dto.response.ProductBatchSalePriceRow;
import com.rsdp.dto.response.ProductDetailResponse;
import com.rsdp.dto.response.ProductStatusCountsResponse;
import com.rsdp.dto.response.ProductStyleMatchResponse;
import com.rsdp.dto.response.ProductSummaryResponse;
import com.rsdp.entity.AiRecognition;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuPriceSummary;
import com.rsdp.entity.RspuVariant;
import com.rsdp.event.RspuDeletedEvent;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.AiRecognitionMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.ProductStyleMatchMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 产品查询与复核服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductQueryService {

    private final RspuMapper rspuMapper;
    private final com.rsdp.mapper.FactoryMasterMapper factoryMasterMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final AiRecognitionMapper aiRecognitionMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final ProductStyleMatchMapper productStyleMatchMapper;
    private final DictService dictService;
    private final ObjectMapper objectMapper;
    private final RspuRelationService rspuRelationService;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final CatalogMarkup catalogMarkup;
    private final DataScopeHelper dataScopeHelper;
    private final RspuPriceSummaryService rspuPriceSummaryService;
    private final CatalogVisibilityService catalogVisibilityService;
    private final com.rsdp.supplychain.security.CostSummaryAccess costSummaryAccess;
    private final CatalogSearchService catalogSearchService;
    private final ProductAccess productAccess;
    private final ProductEditor productEditor;
    private final ProductFilters productFilters;
    private final ProductLifecycle productLifecycle;
    private final ProductPurge productPurge;
    private final ProductSalePricing productSalePricing;

    private Map<String,BigDecimal> displayPrices(java.util.Collection<RspuMaster> products,boolean variants,String factory) {
        return products.stream().anyMatch(PricingService::derived)?catalogMarkup.prices(products,variants,factory):Map.of();
    }

    /**
     * 分页查询产品列表。
     *
     * <p>支持工厂管理员视角：
     * <ul>
     *   <li>{@code viewMode=own}：仅返回当前用户关联工厂已录入 RSKU 的产品。</li>
     *   <li>{@code viewMode=full}：在用户和厂级公共库开关均开启时返回允许查看的公共商品，
     *       按工厂黑名单过滤并保留自家已报价商品；未取得全库资格的工厂账号
     *       请求 {@code full} 时服务端强制回退为 {@code own} 视图（默认严格隔离口径）。</li>
     * </ul>
     *
     * @param request 查询条件
     * @return 分页结果
     */
    public PageResult<ProductSummaryResponse> listProducts(ProductListRequest request) {
        if ("recycled".equals(request.getStatusTab())) {
            return listRecycledProducts(request);
        }
        CatalogSearchService.Match match = searchMatch(request);
        CatalogSearchQuery wrapper = scopedListWrapper(request, match);
        Page<RspuMaster> pageParam = new Page<>(request.getPage(), request.getSize());
        if (match != null || StringUtils.hasText(request.getAiStatus())) {
            // 识别状态含 PostgreSQL 专用子查询，分页插件无法安全改写。与相关性搜索共用排序前的可见范围计数。
            pageParam.setTotal(rspuMapper.selectCount(wrapper));
            pageParam.setSearchCount(false);
        }
        productFilters.applyListSort(wrapper, request.getSort(), match);
        Page<RspuMaster> page = rspuMapper.selectPage(pageParam, wrapper);

        List<String> rspuIds = page.getRecords().stream().map(RspuMaster::getRspuId).toList();
        Map<String, String> primaryImageUrlMap = batchPrimaryImageUrls(rspuIds);
        Map<String, List<String>> factoryCodeMap = batchFactoryCodes(rspuIds);
        // 当页最低价与报价数取自价格投影表（V44），不再批量查 RSKU 实体解密聚合。
        // 成本投影访问统一经 CostSummaryAccess 裁决（§42.3/§43 规则 12）：
        // 平台员工（cost_price_exact）可见真实值；其他主体不发起查询、输出 null，
        // 报价数全角色可见，故掩码只影响成本投影输出。
        Map<String, RspuPriceSummary> priceSummaryMap = SecurityOperatorContext.isPlatformStaff()
            ? rspuPriceSummaryService.batchSummaries(rspuIds)
            : Map.of();
        Map<String, Long> rskuCountMap = priceSummaryMap.entrySet().stream()
            .collect(Collectors.toMap(
                Map.Entry::getKey,
                e -> (long) e.getValue().getActiveRskuCount(),
                (a, b) -> a));

        Map<String, String> ownerNames = ownerFactoryNames(page.getRecords());
        boolean platformStaff = SecurityOperatorContext.isPlatformStaff();
        List<String> sourceFactories = SecurityOperatorContext.isCurrentUserFactoryAdmin()
            && SecurityOperatorContext.hasAuthority(com.rsdp.security.Permissions.PRODUCT_UPDATE)
            ? productAccess.resolveUserFactoryCodes(null) : List.of();
        var salePrices=displayPrices(page.getRecords(),false,request.getFactoryCode());
        List<ProductSummaryResponse> rows = page.getRecords().stream()
            .map(rspu -> {
                ProductSummaryResponse row = toSummary(rspu, primaryImageUrlMap, factoryCodeMap, priceSummaryMap, rskuCountMap);
                if (PricingService.derived(rspu)) row.setRetailPrice(salePrices.get(rspu.getRspuId()));
                if (row.getOwnerFactoryCode() != null) {
                    row.setOwnerFactoryName(ownerNames.get(row.getOwnerFactoryCode()));
                }
                if (platformStaff || (row.getOwnerFactoryCode() != null
                    && sourceFactories.contains(row.getOwnerFactoryCode()))) {
                    JsonNode source = readEntrySource(rspu);
                    if (source != null) {
                        row.setEntryActorName(source.path("actorName").asText(null));
                        row.setEntryActorUsername(source.path("actorUsername").asText(null));
                        row.setEntryActorKind(source.path("actorKind").asText(null));
                    }
                }
                return row;
            })
            .collect(Collectors.toList());

        return PageResult.of(page.getTotal(), page.getCurrent(), page.getSize(), rows);
    }

    private JsonNode readEntrySource(RspuMaster rspu) {
        if (!StringUtils.hasText(rspu.getEntryProvenance())) return null;
        try {
            return objectMapper.readTree(rspu.getEntryProvenance());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            log.warn("商品录入来源无法读取，rspuId={}", rspu.getRspuId());
            return null;
        }
    }

    private String legacySourceFactoryName(RspuMaster rspu, JsonNode source) {
        if (!"OFFICE_LEGACY".equals(rspu.getSourceChannel()) || source == null) return null;
        return source.path("factoryName").asText(null);
    }

    private Map<String, String> ownerFactoryNames(List<RspuMaster> products) {
        List<String> codes = products.stream().filter(product -> Boolean.TRUE.equals(product.getOwnerVerified()))
            .map(RspuMaster::getOwnerFactoryCode).filter(Objects::nonNull).distinct().toList();
        if (codes.isEmpty()) return Map.of();
        return factoryMasterMapper.selectBatchIds(codes).stream().collect(Collectors.toMap(
            com.rsdp.entity.FactoryMaster::getFactoryCode, com.rsdp.entity.FactoryMaster::getFactoryName));
    }

    private CatalogSearchService.Match searchMatch(ProductListRequest request) {
        if (StringUtils.hasText(request.getImageSearchId())
            || (request.isSemantic() && StringUtils.hasText(request.getKeyword()))) {
            return catalogSearchService.match(request.getKeyword(), request.getImageSearchId(), false);
        }
        return null;
    }

    private CatalogSearchQuery scopedListWrapper(ProductListRequest request, CatalogSearchService.Match match) {
        List<String> factoryCodes = productAccess.resolveUserFactoryCodes(request.getFactoryCode());
        String viewMode = ProductAccess.resolveViewMode(request.getViewMode());
        boolean full = "full".equals(viewMode) && productAccess.isFullViewEligible(factoryCodes);
        if ("full".equals(viewMode) && !full && ProductAccess.hasFactoryCatalogScope()) {
            viewMode = "own";
        }
        CatalogSearchQuery wrapper = productFilters.buildListWrapper(request, viewMode, match);
        if ("managed".equals(viewMode)) {
            if (ProductAccess.hasFactoryCatalogScope() && !factoryCodes.isEmpty()) {
                wrapper.eq("owner_type", "FACTORY").in("owner_factory_code", factoryCodes)
                    .and(scope -> {
                        scope.eq("owner_verified", true);
                        if (SecurityOperatorContext.hasAuthority("ROLE_OFFICE_CATALOG_READER")) {
                            scope.or(history -> history.eq("source_channel", "OFFICE_LEGACY")
                                .apply("rspu_master.entry_provenance ->> 'factoryCode' = rspu_master.owner_factory_code"));
                        }
                    });
            } else {
                wrapper.apply("1 = 0");
            }
        } else if ("own".equals(viewMode)) {
            productFilters.applyOwnProductFilter(wrapper, factoryCodes);
        } else if (full) {
            catalogVisibilityService.applyProductVisibility(wrapper, factoryCodes, true);
        }
        return wrapper;
    }

    /** 在可见性过滤之后搜索、计数和分页，只读取当前页主图。 */
    public CatalogPageResponse listCatalogPage(CatalogPageRequest request) {
        QueryWrapper<RspuMaster> visible = catalogScope(request.getViewMode(), request.getFactoryCode());
        boolean managed = "managed".equals(request.getViewMode());

        QueryWrapper<RspuMaster> filtered = visible.clone();
        boolean hasSearch = StringUtils.hasText(request.getSearch());
        boolean hasId = StringUtils.hasText(request.getRspuId());
        String status = request.getStatus();
        if (hasSearch) {
            String term = request.getSearch().strip().replace("!", "!!").replace("%", "!%").replace("_", "!_");
            filtered.apply("(product_name ILIKE {0} ESCAPE '!' OR rspu_code ILIKE {0} ESCAPE '!'"
                + " OR external_code ILIKE {0} ESCAPE '!' OR rspu_id ILIKE {0} ESCAPE '!')", "%" + term + "%");
        }
        if (hasId) filtered.eq("rspu_id", request.getRspuId());
        if ("active".equals(status) && managed) filtered.eq("status", "active");
        if ("other".equals(status)) {
            filtered.and(w -> w.ne("status", "active").or().isNull("status"));
        }

        filtered.select("rspu_id", "rspu_code", "external_code", "product_name", "color_primary_name",
            "category_path", "six_dim_tags", "source_channel", "owner_verified", "owner_factory_code", "entry_provenance",
            "retail_price", "derived_pricing", "category_code", "status", "created_at", "updated_at")
            .orderByDesc("created_at").orderByAsc("rspu_id");
        Page<RspuMaster> page = rspuMapper.selectPage(new Page<>(request.getPage(), request.getSize()), filtered);
        boolean hasFilters = hasSearch || hasId || "other".equals(status) || (managed && "active".equals(status));
        long catalogTotal = hasFilters ? rspuMapper.selectCount(visible) : page.getTotal();
        long activeTotal = managed ? rspuMapper.selectCount(visible.clone().eq("status", "active")) : catalogTotal;
        var salePrices=displayPrices(page.getRecords(),false,null);
        Map<String, String> images = batchPrimaryImageUrls(page.getRecords().stream().map(RspuMaster::getRspuId).toList());
        Map<String, String> ownerNames = ownerFactoryNames(page.getRecords());
        List<CatalogPageResponse.Card> rows = page.getRecords().stream().map(rspu -> {
            boolean verified = Boolean.TRUE.equals(rspu.getOwnerVerified());
            String owner = verified ? rspu.getOwnerFactoryCode() : null;
            String factoryName = owner == null ? null : ownerNames.get(owner);
            if ("OFFICE_LEGACY".equals(rspu.getSourceChannel())) {
                factoryName = legacySourceFactoryName(rspu, readEntrySource(rspu));
            }
            return new CatalogPageResponse.Card(rspu.getRspuId(), rspu.getRspuCode(), rspu.getExternalCode(), rspu.getProductName(),
                rspu.getColorPrimaryName(), rspu.getCategoryPath(), rspu.getSixDimTags(), rspu.getSourceChannel(),
                verified, owner, factoryName, images.get(rspu.getRspuId()), salePrices.getOrDefault(rspu.getRspuId(),rspu.getRetailPrice()),
                rspu.getStatus(), rspu.getCreatedAt(), rspu.getUpdatedAt());
        }).toList();
        return new CatalogPageResponse(page.getTotal(), catalogTotal, activeTotal, request.getPage(), request.getSize(), rows);
    }

    /** 仅查指定规格及其可见的在售主档。缺价、下架和不可见规格统一省略。 */
    public Map<String, BigDecimal> variantRetailPrices(List<String> variantIds, String viewMode, String factoryCode) {
        if (variantIds.isEmpty()) return Map.of();
        QueryWrapper<RspuMaster> visible = catalogScope(viewMode, factoryCode);
        List<RspuVariant> variants = rspuVariantMapper.selectList(activeVariants(variantIds)
            .select("variant_id", "rspu_id", "retail_price"));
        if (variants.isEmpty()) return Map.of();

        List<String> rspuIds = variants.stream().map(RspuVariant::getRspuId).distinct().toList();
        Map<String, RspuMaster> products = rspuMapper.selectList(visible
                .select("rspu_id", "retail_price","category_code","derived_pricing").in("rspu_id", rspuIds)
                .eq("status", "active"))
            .stream().collect(Collectors.toMap(RspuMaster::getRspuId, product -> product));
        var salePrices=displayPrices(products.values(),true,factoryCode);
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (RspuVariant variant : variants) {
            RspuMaster product = products.get(variant.getRspuId());
            if (product == null) continue;
            BigDecimal price = salePrices.getOrDefault(variant.getVariantId(),PricingService.catalogSalePrice(product, variant));
            if (price != null) result.put(variant.getVariantId(), price);
        }
        return result;
    }

    /** 读取已选商品的报价展示资料，供应商价格继续走原 RSKU 权限。 */
    public Map<String, CatalogVariantResponse> variantCatalogItems(List<String> variantIds) {
        if (variantIds.isEmpty()) return Map.of();
        QueryWrapper<RspuMaster> visible = catalogScope("full", null);
        List<RspuVariant> variants = rspuVariantMapper.selectList(activeVariants(variantIds)
            .select("variant_id", "rspu_id", "display_name", "size_text", "color_text", "material_text"));
        if (variants.isEmpty()) return Map.of();

        List<String> rspuIds = variants.stream().map(RspuVariant::getRspuId).distinct().toList();
        Map<String, RspuMaster> products = rspuMapper.selectList(visible
                .select("rspu_id", "product_name").in("rspu_id", rspuIds).eq("status", "active"))
            .stream().collect(Collectors.toMap(RspuMaster::getRspuId, row -> row));
        Map<String, String> images = batchPrimaryImageUrls(List.copyOf(products.keySet()));
        Map<String, CatalogVariantResponse> result = new LinkedHashMap<>();
        for (RspuVariant variant : variants) {
            RspuMaster product = products.get(variant.getRspuId());
            if (product != null) {
                result.put(variant.getVariantId(), new CatalogVariantResponse(product.getRspuId(), product.getProductName(),
                    images.get(product.getRspuId()), variant.getDisplayName(), variant.getSizeText(), variant.getColorText(),
                    variant.getMaterialText()));
            }
        }
        return result;
    }

    private QueryWrapper<RspuVariant> activeVariants(List<String> variantIds) {
        return new QueryWrapper<RspuVariant>().in("variant_id", variantIds)
            .and(w -> w.eq("status", "active").or().isNull("status"));
    }

    private QueryWrapper<RspuMaster> catalogScope(String viewMode, String factoryCode) {
        if ("managed".equals(viewMode) && !StringUtils.hasText(factoryCode)) {
            throw new BusinessException("本厂目录需要工厂编码");
        }
        ProductListRequest request = new ProductListRequest();
        request.setViewMode(viewMode);
        request.setFactoryCode(factoryCode);
        if ("full".equals(viewMode)) request.setStatus("active");
        return scopedListWrapper(request, null);
    }

    /** Rechecks supplied search candidates against the caller's current catalog scope. */
    public List<RspuMaster> visibleCatalogSearchCandidates(List<String> ids) {
        if (ids.isEmpty()) return List.of();
        ProductListRequest request = new ProductListRequest();
        request.setViewMode("full");
        return rspuMapper.selectList(scopedListWrapper(request, null).in("rspu_id", ids)
            .select("rspu_id", "rspu_code", "external_code", "product_name"));
    }

    /**
     * 回收站分页查询（已软删除的 RSPU，绕过 @TableLogic 自动过滤）。
     * 已删除产品的 RSKU/图片多已级联软删，最低出厂价与工厂代码可能为空。
     */
    private PageResult<ProductSummaryResponse> listRecycledProducts(ProductListRequest request) {
        Page<RspuMaster> page = rspuMapper.selectRecycledPage(new Page<>(request.getPage(), request.getSize()));
        List<String> rspuIds = page.getRecords().stream().map(RspuMaster::getRspuId).toList();
        Map<String, String> primaryImageUrlMap = batchPrimaryImageUrls(rspuIds);
        List<ProductSummaryResponse> rows = page.getRecords().stream()
            .map(rspu -> toSummary(rspu, primaryImageUrlMap, Map.of(), Map.of(), Map.of()))
            .collect(Collectors.toList());
        return PageResult.of(page.getTotal(), page.getCurrent(), page.getSize(), rows);
    }

    /**
     * 商城商品列表状态页签统计。
     *
     * <p>出售中/仓库中复用列表过滤条件（不含 statusTab 自身）；已售罄当前无业务概念恒为 0；
     * 回收站为全库软删除总数（不叠加搜索条件）。
     *
     * @param request 查询条件（statusTab 忽略）
     * @return 各页签数量
     */
    public ProductStatusCountsResponse statusCounts(ProductListRequest request) {
        QueryWrapper<RspuMaster> base = scopedListWrapper(request, searchMatch(request));

        QueryWrapper<RspuMaster> onSale = base.clone();
        onSale.eq("status", "active");
        QueryWrapper<RspuMaster> inWarehouse = base.clone();
        inWarehouse.ne("status", "active");

        return new ProductStatusCountsResponse(
            rspuMapper.selectCount(onSale),
            rspuMapper.selectCount(inWarehouse),
            0L,
            rspuMapper.selectRecycledCount()
        );
    }

    /**
     * 判断当前登录用户是否有权查看指定产品。
     *
     * <p>规则：
     * <ul>
     *   <li>平台运营人员（ADMIN/EDITOR）和设计师始终可见。</li>
     *   <li>已确认（复核通过）产品对所有用户可见。</li>
     *   <li>非确认产品仅对关联工厂管理员可见（通过 RSKU 工厂归属判断）。</li>
     * </ul>
     *
     * @param rspu 产品主档
     * @return 是否可见
     */
    /** 校验主档维护权限，厂商关联报价不授予款式编辑权。 */
    public void requireManaged(String rspuId) {
        productAccess.requireManaged(rspuId);
    }

    /** 校验主档可见性，供子资源读取入口复用。 */
    public void requireVisible(String rspuId) {
        productAccess.requireVisible(rspuId);
    }

    private Map<String, String> batchPrimaryImageUrls(List<String> rspuIds) {
        if (rspuIds == null || rspuIds.isEmpty()) {
            return Map.of();
        }
        List<ImageAssets> images = imageAssetsMapper.selectList(
            new QueryWrapper<ImageAssets>()
                .in("rspu_id", rspuIds)
                .eq("is_primary", true)
        );
        var covers = images.stream().collect(Collectors.toMap(
            ImageAssets::getRspuId, img -> buildImageUrl(img.getImageId()), (a,b) -> a));
        var missing = rspuIds.stream().filter(id -> !covers.containsKey(id)).distinct().toList();
        if (!missing.isEmpty()) {
            for (var candidate : imageAssetsMapper.selectCoverCandidates(missing)) {
                covers.putIfAbsent(candidate.getRspuId(), buildImageUrl(candidate.getImageId()));
            }
        }
        return covers;
    }

    /**
     * 批量查询 RSPU 关联的工厂编码列表（用于列表项展示与前端删除权限判断）。
     *
     * <p>只取 rspu_id/factory_code 两列，避免整实体映射触发 factory_price 解密。</p>
     *
     * @param rspuIds RSPU ID 列表
     * @return RSPU ID -> 工厂编码列表（去重）
     */
    private Map<String, List<String>> batchFactoryCodes(List<String> rspuIds) {
        if (rspuIds == null || rspuIds.isEmpty()) {
            return Map.of();
        }
        List<RskuSupply> rskus = rskuSupplyMapper.selectList(
            new QueryWrapper<RskuSupply>()
                .select("rspu_id", "factory_code")
                .in("rspu_id", rspuIds)
                .isNull("deleted_at")
        );
        return rskus.stream()
            .collect(Collectors.groupingBy(
                RskuSupply::getRspuId,
                Collectors.mapping(
                    RskuSupply::getFactoryCode,
                    Collectors.collectingAndThen(Collectors.toSet(), ArrayList::new)
                )
            ));
    }

    /**

     * 查询产品详情。
     *
     * @param rspuId RSPU ID
     * @return 产品详情
     */
    public ProductDetailResponse getProductDetail(String rspuId) {
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        if (!productAccess.canViewProduct(rspu)) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }

        List<ImageAssets> images = imageAssetsMapper.selectList(
            new QueryWrapper<ImageAssets>().eq("rspu_id", rspuId).orderByDesc("is_primary").orderByAsc("display_order","image_id")
        );
        // AI 识别记录（含原始 OCR、模型输出）仅对平台运营人员返回，其他角色只看解析后的产品标签
        List<AiRecognition> recognitions = SecurityOperatorContext.isPlatformStaff()
            ? aiRecognitionMapper.selectList(
                new QueryWrapper<AiRecognition>().eq("rspu_id", rspuId).orderByDesc("created_at")
            )
            : List.of();
        List<ProductStyleMatchResponse> styleMatches = listStyleMatches(rspuId);

        ProductDetailResponse response = new ProductDetailResponse();
        if (PricingService.derived(rspu)) rspu.setRetailPrice(displayPrices(List.of(rspu),false,null).get(rspuId));
        response.setRspu(rspu);
        if (rspu.getOwnerFactoryCode() != null) {
            response.setOwnerFactoryName(ownerFactoryNames(List.of(rspu)).get(rspu.getOwnerFactoryCode()));
        }
        boolean showEntrySource = SecurityOperatorContext.isPlatformStaff() || productAccess.canViewOwnEntrySource(rspu);
        if (!showEntrySource) {
            rspu.setCreatedBy(null);
        }
        if (showEntrySource || "OFFICE_LEGACY".equals(rspu.getSourceChannel())) {
            JsonNode entrySource = readEntrySource(rspu);
            response.setSourceFactoryName(legacySourceFactoryName(rspu, entrySource));
            if (showEntrySource) response.setEntrySource(entrySource);
        }
        response.setImages(images);
        response.setImageBindings(imageAssetsMapper.bindings(rspuId));
        response.setBundleParts(rspuVariantMapper.bundleParts(rspuId).stream()
            .filter(part -> dataScopeHelper.canAccessFactory(part.factoryCode())).toList());
        response.setRecognitions(recognitions);
        response.setStyleMatches(styleMatches);
        response.setStyleCodes(productEditor.listStyleCodes(rspuId, rspu.getPositioningLabel()));
        response.setOfficialMatches(rspuRelationService.listByAnchor(rspuId));
        response.setMatchedBy(rspuRelationService.listByRelated(rspuId));
        return response;
    }

    /**
     * 软删除产品。
     *
     * <p>数据库软删除和审计日志在事务内完成；pgvector 向量清理通过
     * {@link RspuDeletedEvent} 异步解耦执行，避免外部 IO 拖长事务。</p>
     *
     * @param rspuId RSPU ID
     */
    @Transactional
    public void deleteProduct(String rspuId) {
        productLifecycle.deleteProduct(rspuId);
    }

    /**
     * 批量软删除产品。
     *
     * <p>每个产品在独立事务中删除（复用 {@link #deleteProduct} 的归属校验、
     * 级联清理、审计与向量事件），单个失败不影响其他产品，失败明细逐个返回。</p>
     *
     * @param rspuIds 待删除的 RSPU ID 列表
     * @return 删除结果（成功数 + 失败明细）
     */
    public ProductBatchDeleteResponse batchDeleteProducts(List<String> rspuIds) {
        return productLifecycle.batchDeleteProducts(rspuIds);
    }

    /**
     * 从回收站恢复产品（连带恢复级联软删的变体/报价/图片/搭配关系）。
     *
     * <p>注意：风格、场景关联在删除时已物理清除，无法恢复——恢复后需重新触发
     * AI 识别或手工补充。图片文件本体与 pgvector 向量在软删时已清理/保留情况
     * 不变（向量已清，恢复后如需以图搜图可走向量回填）。</p>
     *
     * @param rspuId RSPU ID
     */
    @Transactional
    public void restoreProduct(String rspuId) {
        productLifecycle.restoreProduct(rspuId);
    }

    /**
     * 彻底删除回收站中的产品：物理删除主表与全部关联行，
     * 事务提交后清理存储文件与 pgvector 残留向量（幂等补刀）。
     *
     * <p>仅限已软删除（回收站中）的产品；正常产品须先软删除。风格/场景关联、
     * 工厂映射、风格匹配结果、收藏条目一并物理清除；订单/方案明细为快照语义保留。</p>
     *
     * @param rspuId RSPU ID
     */
    @Transactional
    public void permanentDeleteProduct(String rspuId) {
        productPurge.permanentDeleteProduct(rspuId);
    }

    /**
     * 更新产品元数据。
     *
     * <p>只更新请求中非 {@code null} 的字段；风格/场景变更会同步维护
     * {@code rspu_style} / {@code rspu_scene} 关联表。
     *
     * @param rspuId  RSPU ID
     * @param request 更新请求
     * @return 六维复核提示，无需复核时返回 null
     */
    @Transactional
    public String updateProduct(String rspuId, ProductUpdateRequest request) {
        return productEditor.updateProduct(rspuId, request);
    }

    // 调用者持有商品及主图锁。自动补齐不产生人工修订标记。
    /** 按采纳方式把识别结果写入商品。 */
    public String applyRecognition(String id, ProductUpdateRequest request, boolean automatic) {
        return productEditor.applyRecognition(id, request, automatic);
    }

    // 单品确认在外层事务持有商品锁，仅写入已验证的差异列。
    /** 更新单品字段并处理显式清空保修期的请求。 */
    public String updateSingleProduct(String rspuId, ProductUpdateRequest request, boolean clearWarranty) {
        return productEditor.updateSingleProduct(rspuId, request, clearWarranty);
    }

    /**
     * 预览商品主档销售价，使用当前有效人民币报价的最低值。
     *
     * @param request 商品、系数及覆盖选项
     * @return 逐商品预览结果
     */
    public List<ProductBatchSalePriceRow> previewBatchSalePrice(ProductBatchSalePriceRequest request) {
        return productSalePricing.previewBatchSalePrice(request);
    }

    /**
     * 锁定所选商品，重新试算并在同一事务中保存可定价的商品。
     *
     * @param request 商品、系数及覆盖选项
     * @return 逐商品保存结果
     */
    @Transactional
    public List<ProductBatchSalePriceRow> applyBatchSalePrice(ProductBatchSalePriceRequest request) {
        return productSalePricing.applyBatchSalePrice(request);
    }

    /**
     * Replace one A–F dimension while holding the RSPU row lock. An empty input clears its values.
     * @return 六维复核提示，无需复核时返回 null
     */
    @Transactional
    public String updateSixDimTag(String rspuId, String dimKey, List<String> values) {
        return productEditor.updateSixDimTag(rspuId, dimKey, values);
    }

    private List<ProductStyleMatchResponse> listStyleMatches(String rspuId) {
        var entities = productStyleMatchMapper.selectByRspuId(rspuId);
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }
        return entities.stream().map(entity -> {
            ProductStyleMatchResponse r = new ProductStyleMatchResponse();
            r.setMatchId(entity.getMatchId());
            r.setRspuId(entity.getRspuId());
            r.setStyleCode(entity.getStyleCode());
            r.setStyleName(resolveStyleName(entity.getStyleCode()));
            r.setOverallScore(entity.getOverallScore());
            r.setConfidence(entity.getConfidence());
            r.setElementMatch(entity.getElementMatch());
            r.setFormulaScores(entity.getFormulaScores());
            r.setCreatedAt(entity.getCreatedAt());
            r.setUpdatedAt(entity.getUpdatedAt());
            return r;
        }).collect(Collectors.toList());
    }

    private String resolveStyleName(String styleCode) {
        if (!StringUtils.hasText(styleCode)) {
            return styleCode;
        }
        return dictService.listByType("style").stream()
            .filter(d -> styleCode.equals(d.getDictCode()))
            .findFirst()
            .map(com.rsdp.entity.CategoryDict::getDictName)
            .orElse(styleCode);
    }

    private ProductSummaryResponse toSummary(RspuMaster rspu,
                                             Map<String, String> primaryImageUrlMap,
                                             Map<String, List<String>> factoryCodeMap,
                                             Map<String, RspuPriceSummary> priceSummaryMap,
                                             Map<String, Long> rskuCountMap) {
        ProductSummaryResponse summary = new ProductSummaryResponse();
        summary.setRspuId(rspu.getRspuId());
        summary.setRspuCode(rspu.getRspuCode());
        summary.setExternalCode(rspu.getExternalCode());
        summary.setSourceChannel(rspu.getSourceChannel());
        if ("OFFICE_LEGACY".equals(rspu.getSourceChannel())) {
            summary.setSourceFactoryName(legacySourceFactoryName(rspu, readEntrySource(rspu)));
        }
        summary.setOwnerVerified(Boolean.TRUE.equals(rspu.getOwnerVerified()));
        if (summary.isOwnerVerified()) {
            summary.setOwnerFactoryCode(rspu.getOwnerFactoryCode());
        }
        summary.setProductName(rspu.getProductName());
        summary.setCategoryCode(rspu.getCategoryCode());
        summary.setCategoryPath(rspu.getCategoryPath());
        summary.setPositioningLabel(rspu.getPositioningLabel());
        summary.setProductName(rspu.getProductName());
        summary.setColorPrimaryName(rspu.getColorPrimaryName());
        summary.setStatus(rspu.getStatus());
        summary.setAestheticsConfidence(rspu.getAestheticsConfidence());
        summary.setProductLevel(rspu.getProductLevel());
        // 最低出厂价经 CostSummaryAccess 统一裁决（§42.3 确定性输出规则）：
        // 平台员工（cost_price_exact，§43.1 矩阵）输出真实值——含 active_rsku_count<2 /
        // min=max 的降级场景（exact 主体允许等价精确值，不经降级）；
        // 其他主体（summary-only / 无成本权限）不发起投影查询，min/max 恒 null，
        // 工厂查看本厂报价走 RSKU 详情（已有按厂掩码）。
        com.rsdp.supplychain.security.CostSummaryAccess.SummaryView costView = costSummaryAccess.project(
            priceSummaryMap.get(rspu.getRspuId()),
            SecurityOperatorContext.isPlatformStaff(), false);
        summary.setMinFactoryPrice(costView.minFactoryPrice());
        summary.setHasFactoryQuote(costView.hasFactoryQuote());
        summary.setRetailPrice(rspu.getRetailPrice());
        summary.setCreatedAt(rspu.getCreatedAt());
        summary.setUpdatedAt(rspu.getUpdatedAt());
        summary.setPrimaryImageUrl(primaryImageUrlMap.get(rspu.getRspuId()));
        summary.setFactoryCodes(factoryCodeMap.getOrDefault(rspu.getRspuId(), List.of()));
        summary.setRskuCount(rskuCountMap.getOrDefault(rspu.getRspuId(), 0L));
        return summary;
    }

    private String buildImageUrl(String imageId) {
        return "/api/v1/images/" + imageId;
    }
}
