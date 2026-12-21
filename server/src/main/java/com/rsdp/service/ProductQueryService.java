package com.rsdp.service;

import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.common.PageResult;
import com.rsdp.dto.request.CatalogPageRequest;
import com.rsdp.dto.request.ProductBatchSalePriceRequest;
import com.rsdp.dto.request.ProductListRequest;
import com.rsdp.dto.request.ProductUpdateRequest;
import com.rsdp.dto.response.ProductBatchDeleteResponse;
import com.rsdp.dto.response.ProductBatchSalePriceRow;
import com.rsdp.dto.response.ProductBatchSalePriceRow.Status;
import com.rsdp.dto.response.ProductBatchSalePriceRow.VariantPrice;
import com.rsdp.dto.response.CatalogPageResponse;
import com.rsdp.dto.response.CatalogVariantResponse;
import com.rsdp.dto.response.ProductDetailResponse;
import com.rsdp.dto.response.ProductStatusCountsResponse;
import com.rsdp.dto.response.ProductStyleMatchResponse;
import com.rsdp.dto.response.ProductSummaryResponse;
import com.rsdp.dto.response.SchemeRefInfo;
import com.rsdp.entity.AiRecognition;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuRelation;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.entity.RspuVariant;
import com.rsdp.entity.RspuFactoryMapping;
import com.rsdp.entity.RspuPriceSummary;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.SysUser;
import com.rsdp.entity.UserFavorite;
import com.rsdp.event.RspuDeletedEvent;
import com.rsdp.exception.BusinessException;
import com.rsdp.util.SixDimTags;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.AiRecognitionMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.ProductStyleMatchMapper;
import com.rsdp.mapper.ProductPurgeMapper;
import com.rsdp.mapper.RspuFactoryMappingMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuRelationMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RspuStyleMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.SysUserMapper;
import com.rsdp.mapper.UserFavoriteMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ManualOverrideFields;
import com.rsdp.util.RskuAvailability;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 产品查询与复核服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductQueryService {

    /**
     * 合法六维维度键（与 {@link SixDimSchemaService} 的 DIM_ORDER 一致；
     * 六维修正 PATCH 的 dimKey 白名单校验用）。
     */
    private static final Set<String> SIX_DIM_KEYS = Set.of("A", "B", "C", "D", "E", "F");

    private final RspuMapper rspuMapper;
    private final com.rsdp.mapper.FactoryMasterMapper factoryMasterMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final AiRecognitionMapper aiRecognitionMapper;
    private final RspuStyleMapper rspuStyleMapper;
    private final RspuSceneMapper rspuSceneMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final RspuRelationMapper rspuRelationMapper;
    private final ProductStyleMatchMapper productStyleMatchMapper;
    private final AuditLogService auditLogService;
    private final RspuAssociationHelper associationHelper;
    private final DictService dictService;
    private final SixDimSelectionService sixDimSelectionService;
    private final KnowledgeProductTypeService knowledgeProductTypeService;
    private final ObjectMapper objectMapper;
    private final RspuRelationService rspuRelationService;
    private final ApplicationEventPublisher eventPublisher;
    private final UserFactoryService userFactoryService;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final CatalogMarkup catalogMarkup;

    private Map<String,BigDecimal> displayPrices(java.util.Collection<RspuMaster> products,boolean variants,String factory) {
        return products.stream().anyMatch(PricingService::derived)?catalogMarkup.prices(products,variants,factory):Map.of();
    }
    private final SysUserMapper sysUserMapper;
    private final DataScopeHelper dataScopeHelper;
    private final PlatformTransactionManager transactionManager;
    private final RspuFactoryMappingMapper rspuFactoryMappingMapper;
    private final UserFavoriteMapper userFavoriteMapper;
    private final StorageService storageService;
    private final ProductPurgeMapper productPurgeMapper;
    private final RspuPriceSummaryService rspuPriceSummaryService;
    /** 工厂可见性统一收口（V28/INTEG-001：放行/黑名单/公共库开关）。 */
    private final CatalogVisibilityService catalogVisibilityService;
    /** §42.3/§43 规则 12：聚合成本投影防反推统一裁决（输出与筛选/排序同一口径）。 */
    private final com.rsdp.supplychain.security.CostSummaryAccess costSummaryAccess;
    private final CatalogSearchService catalogSearchService;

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
        if (match != null) {
            // 分页插件会保留含绑定参数的 ORDER BY；统计必须在添加相关性排序前执行。
            pageParam.setTotal(rspuMapper.selectCount(wrapper));
            pageParam.setSearchCount(false);
        }
        applyListSort(wrapper, request.getSort(), match);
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
            ? resolveUserFactoryCodes(null) : List.of();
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
        List<String> factoryCodes = resolveUserFactoryCodes(request.getFactoryCode());
        String viewMode = resolveViewMode(request.getViewMode());
        boolean full = "full".equals(viewMode) && isFullViewEligible(factoryCodes);
        if ("full".equals(viewMode) && !full && hasFactoryCatalogScope()) {
            viewMode = "own";
        }
        CatalogSearchQuery wrapper = buildListWrapper(request, viewMode, match);
        if ("managed".equals(viewMode)) {
            if (hasFactoryCatalogScope() && !factoryCodes.isEmpty()) {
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
            applyOwnProductFilter(wrapper, factoryCodes);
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

    private CatalogSearchQuery buildListWrapper(ProductListRequest request, String viewMode,
                                               CatalogSearchService.Match match) {
        CatalogSearchQuery wrapper = new CatalogSearchQuery(request.getFactoryCode());
        if (StringUtils.hasText(request.getAiStatus())) {
            if (!SecurityOperatorContext.hasAuthority("product:update")) throw new BusinessException("无权筛选识别状态");
            if (!SecurityOperatorContext.isPlatformStaff()) {
                var factories=userFactoryService.getFactoryCodesByUsername(SecurityOperatorContext.currentUsername());
                if (!hasFactoryCatalogScope() || factories.isEmpty()) wrapper.apply("1 = 0");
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
                String array = writeJson(Map.of(dimKey, List.of(candidate)));
                String scalar = writeJson(Map.of(dimKey, candidate));
                group.or().apply("(six_dim_tags @> {0}::jsonb OR six_dim_tags @> {1}::jsonb)", array, scalar);
            }
            if ("F".equals(dimKey) && "CW-手拉".equals(value)) {
                for (String old : List.of("CW-手拉", "手拉")) {
                    group.or().apply("(category_code = {0} AND (six_dim_tags @> {1}::jsonb OR six_dim_tags @> {2}::jsonb))",
                        "CW", writeJson(Map.of("D", List.of(old))), writeJson(Map.of("D", old)));
                }
            }
        });
    }

    /**
     * 商城状态页签条件：onSale=出售中、warehouse=仓库中、soldOut=已售罄（恒空）。
     * recycled 不走常规 wrapper，由 {@link #listRecycledProducts} 单独处理。
     */
    private void applyStatusTab(QueryWrapper<RspuMaster> wrapper, String statusTab) {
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
    private void applyPrimaryImageFilter(QueryWrapper<RspuMaster> wrapper, Boolean hasImage) {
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
    private void applyListSort(CatalogSearchQuery wrapper, String sort, CatalogSearchService.Match match) {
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

    private List<String> resolveUserFactoryCodes(String requestedFactoryCode) {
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

    private String resolveViewMode(String viewMode) {
        if (!StringUtils.hasText(viewMode)) {
            return "own";
        }
        String mode = viewMode.trim().toLowerCase();
        if ("own".equals(mode) || "full".equals(mode) || "managed".equals(mode)) {
            return mode;
        }
        return "own";
    }

    private boolean isFullViewEligible(List<String> userFactoryCodes) {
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

    private boolean hasFactoryCatalogScope() {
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
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        dataScopeHelper.assertCanManageRspu(rspu);
    }

    /** 校验主档可见性，供子资源读取入口复用。 */
    public void requireVisible(String rspuId) {
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null || !canViewProduct(rspu)) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
    }

    private boolean canViewOwnEntrySource(RspuMaster rspu) {
        return SecurityOperatorContext.isCurrentUserFactoryAdmin()
            && SecurityOperatorContext.hasAuthority(com.rsdp.security.Permissions.PRODUCT_UPDATE)
            && Boolean.TRUE.equals(rspu.getOwnerVerified())
            && rspu.getOwnerFactoryCode() != null
            && userFactoryService.getFactoryCodesByUsername(SecurityOperatorContext.currentUsername())
                .contains(rspu.getOwnerFactoryCode());
    }

    private boolean canViewProduct(RspuMaster rspu) {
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

    private void applyOwnProductFilter(QueryWrapper<RspuMaster> wrapper, List<String> factoryCodes) {
        if (SecurityOperatorContext.isPlatformStaff()) {
            return;
        }
        if (factoryCodes.isEmpty()) {
            wrapper.apply("1 = 0");
            return;
        }
        if (hasFactoryCatalogScope()) {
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
        if (!canViewProduct(rspu)) {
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
        boolean showEntrySource = SecurityOperatorContext.isPlatformStaff() || canViewOwnEntrySource(rspu);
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
        response.setStyleCodes(listStyleCodes(rspuId, rspu.getPositioningLabel()));
        response.setOfficialMatches(rspuRelationService.listByAnchor(rspuId));
        response.setMatchedBy(rspuRelationService.listByRelated(rspuId));
        return response;
    }

    /**
     * 查询产品的风格字典码列表（主风格在前）。
     *
     * <p>无关联记录的老数据回退为 positioningLabel 单值。</p>
     */
    private List<String> listStyleCodes(String rspuId, String positioningLabel) {
        List<RspuStyle> styles = rspuStyleMapper.selectList(new QueryWrapper<RspuStyle>()
            .eq("rspu_id", rspuId).orderByDesc("is_primary"));
        if (styles.isEmpty()) {
            return StringUtils.hasText(positioningLabel) ? List.of(positioningLabel) : List.of();
        }
        return styles.stream().map(RspuStyle::getStyleCode).toList();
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
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        dataScopeHelper.assertCanAccessRspu(rspuId);
        if (!dataScopeHelper.isOnlyAssociatedFactoryForRspu(rspuId)) {
            throw new BusinessException("其他工厂已关联该产品，无法删除: " + rspuId);
        }

        RspuMaster oldSnapshot = snapshot(rspu);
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
        return updateProduct(rspuId, request, false, false, false);
    }

    // 调用者持有商品及主图锁。自动补齐不产生人工修订标记。
    String applyRecognition(String id, ProductUpdateRequest request, boolean automatic) {
        return updateProduct(id, request, true, false, automatic);
    }

    // 单品确认在外层事务持有商品锁，仅写入已验证的差异列。
    String updateSingleProduct(String rspuId, ProductUpdateRequest request, boolean clearWarranty) {
        return updateProduct(rspuId, request, true, clearWarranty, false);
    }

    private String updateProduct(String rspuId, ProductUpdateRequest request, boolean single, boolean clearWarranty, boolean automatic) {
        RspuMaster rspu = rspuMapper.selectForUpdate(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }

        // INTEG-001：元数据/上下架谁录入谁负责（owner 归属判定），取代原 RSKU 报价归属口径
        dataScopeHelper.assertCanManageRspu(rspu);

        if (request.getExpectedUpdatedAt() != null && !Objects.equals(request.getExpectedUpdatedAt(), rspu.getUpdatedAt())) {
            throw new BusinessException("商品已被修改，请重新加载最新资料后再保存");
        }
        RspuMaster oldSnapshot = snapshot(rspu);
        String oldPositioningLabel = rspu.getPositioningLabel();
        String oldSceneTagsJson = rspu.getSceneTags();

        List<String> styleCodes = null;
        if (request.getStyleCodes() != null && !request.getStyleCodes().isEmpty()) {
            // 多风格：首值为主风格写 positioning_label，全量重写 rspu_style
            styleCodes = normalizeCodes(request.getStyleCodes());
            validateDictCodes("style", styleCodes);
            rspu.setPositioningLabel(styleCodes.get(0));
        }
        String styleCode = null;
        if (styleCodes == null && StringUtils.hasText(request.getPositioningLabel())) {
            styleCode = request.getPositioningLabel().trim().toUpperCase();
            boolean grade = single && "OF".equals(rspu.getCategoryCode()) && dictService.listByType("grade").stream()
                .anyMatch(d -> d.getDictCode().equalsIgnoreCase(request.getPositioningLabel()));
            if (!grade) validateDictCode("style", styleCode);
            rspu.setPositioningLabel(styleCode);
        }
        if (request.getColorPrimaryName() != null) {
            rspu.setColorPrimaryName(request.getColorPrimaryName().trim());
        }
        if (request.getProductName() != null) {
            rspu.setProductName(StringUtils.hasText(request.getProductName())
                ? request.getProductName().trim()
                : null);
        }
        if (request.getDescription() != null) {
            rspu.setDescription(StringUtils.hasText(request.getDescription())
                ? request.getDescription().trim()
                : null);
        }
        if (request.getColorPrimaryHsv() != null) {
            rspu.setColorPrimaryHsv(writeJson(request.getColorPrimaryHsv()));
        }
        if (request.getMaterialTags() != null) {
            List<String> materialCodes = normalizeCodes(request.getMaterialTags());
            validateDictCodes("material", materialCodes);
            rspu.setMaterialTags(writeJson(materialCodes));
        }
        if (request.getFabricTags() != null) {
            List<String> fabricCodes = normalizeCodes(request.getFabricTags());
            validateDictCodes("fabric", fabricCodes);
            rspu.setFabricTags(writeJson(fabricCodes));
        }
        List<String> sceneCodes = null;
        if (request.getSceneTags() != null) {
            sceneCodes = normalizeCodes(request.getSceneTags());
            validateDictCodes("scene", sceneCodes);
            rspu.setSceneTags(writeJson(sceneCodes));
        }
        if (request.getProductTypeCode() != null) {
            rspu.setProductTypeCode(knowledgeProductTypeService.validateCode(rspu.getCategoryCode(), request.getProductTypeCode()));
            if (rspu.getProductTypeCode() == null && oldSnapshot.getProductTypeCode() != null) {
                rspuMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RspuMaster>()
                    .eq(RspuMaster::getRspuId, rspuId).set(RspuMaster::getProductTypeCode, null));
            }
        }
        if (request.getSixDimTags() != null && request.getSixDimTagChanges() != null) {
            throw new BusinessException("请提交六维全量值或维度变更之一");
        }
        boolean typeChanged = !java.util.Objects.equals(oldSnapshot.getProductTypeCode(), rspu.getProductTypeCode());
        boolean checkTags = request.getSixDimTags() != null || typeChanged || hasSixDimChanges(request);
        if (checkTags) {
            var tags = request.getSixDimTags() != null ? new LinkedHashMap<>(request.getSixDimTags())
                : SixDimTags.input(SixDimTags.parse(rspu.getSixDimTags()));
            if (request.getSixDimTagChanges() != null) {
                request.getSixDimTagChanges().forEach((key, values) -> {
                    if (values.isEmpty()) tags.remove(key);
                    else tags.put(key, values);
                });
            }
            var validated = sixDimSelectionService.validate(rspu, tags, typeChanged && rspu.getProductTypeCode() != null);
            if (request.getSixDimTags() != null || hasSixDimChanges(request)) {
                rspu.setSixDimTags(writeJson(validated));
            }
        }
        if (request.getReferencePriceBand() != null) {
            rspu.setReferencePriceBand(request.getReferencePriceBand().trim());
        }
        if (request.getRetailPrice()!=null && PricingService.derived(rspu))
            throw new BusinessException("该商品按含税出厂价与系统倍率定价，请调整报价或倍率");
        if (request.getRetailPrice() != null) {
            if (!SecurityOperatorContext.isPlatformStaff()) {
                throw new com.rsdp.exception.ForbiddenException("销售价由平台维护");
            }
            rspu.setRetailPrice(request.getRetailPrice());
        }
        if (StringUtils.hasText(request.getProductLevel())) {
            String productLevel = request.getProductLevel().trim().toUpperCase();
            validateProductLevel(productLevel);
            rspu.setProductLevel(productLevel);
        }
        if (clearWarranty || request.getWarrantyYears() != null) {
            rspu.setWarrantyYears(request.getWarrantyYears());
        }
        if (request.getKeySpecs() != null) {
            rspu.setKeySpecs(writeJson(request.getKeySpecs()));
        }
        if (StringUtils.hasText(request.getStatus())) {
            String status = request.getStatus().trim().toLowerCase();
            if (!"active".equals(status) && !"inactive".equals(status)) {
                throw new BusinessException("非法的销售状态: " + request.getStatus());
            }
            rspu.setStatus(status);
        }

        // v3.3 §34.1（P0-D）：人工编辑业务值时，同一事务为显式提交的字段写入
        // manual_override_fields 活跃标记（JSON Pointer 键）；Excel/AI/重试不得覆盖这些字段
        String operator = SecurityOperatorContext.currentUsername();
        String overrideFields = rspu.getManualOverrideFields();
        var edited = automatic ? new ArrayList<String>() : collectManuallyEditedPointers(request);
        if (clearWarranty) edited.add("/warrantyYears");
        for (String pointer : edited) {
            overrideFields = com.rsdp.util.ManualOverrideFields.markActive(
                overrideFields, pointer, operator, com.rsdp.util.ManualOverrideFields.SOURCE_PRODUCT_UI);
        }
        rspu.setManualOverrideFields(overrideFields);

        rspu.setUpdatedAt(LocalDateTime.now());
        if (single) {
            var delta = new RspuMaster();
            delta.setUpdatedAt(rspu.getUpdatedAt());
            delta.setManualOverrideFields(overrideFields);
            if (request.getColorPrimaryName()!=null) delta.setColorPrimaryName(rspu.getColorPrimaryName());
            if (request.getPositioningLabel()!=null || styleCodes!=null) delta.setPositioningLabel(rspu.getPositioningLabel());
            if (request.getProductLevel()!=null) delta.setProductLevel(rspu.getProductLevel());
            if (request.getProductTypeCode()!=null) delta.setProductTypeCode(rspu.getProductTypeCode());
            if (request.getSixDimTags()!=null) delta.setSixDimTags(rspu.getSixDimTags());
            if (request.getWarrantyYears()!=null) delta.setWarrantyYears(rspu.getWarrantyYears());
            if (request.getSceneTags()!=null) delta.setSceneTags(rspu.getSceneTags());
            if (request.getMaterialTags()!=null) delta.setMaterialTags(rspu.getMaterialTags());
            if (request.getFabricTags()!=null) delta.setFabricTags(rspu.getFabricTags());
            var where = new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RspuMaster>()
                .eq(RspuMaster::getRspuId, rspuId);
            if (clearWarranty) where.set(RspuMaster::getWarrantyYears, null);
            if (request.getProductName()!=null) where.set(RspuMaster::getProductName,rspu.getProductName());
            rspuMapper.update(delta,where);
        } else {
            rspuMapper.updateById(rspu);
        }

        if (styleCodes != null) {
            updateStyles(rspuId, styleCodes);
        } else if (StringUtils.hasText(styleCode)
            && !styleCode.equals(oldPositioningLabel)) {
            if (single) {
                var styles = new ArrayList<>(listStyleCodes(rspuId, oldPositioningLabel));
                styles.remove(oldPositioningLabel);
                styles.remove(styleCode);
                if (dictService.listByType("style").stream().anyMatch(d -> d.getDictCode().equals(rspu.getPositioningLabel())))
                    styles.addFirst(styleCode);
                updateStyles(rspuId, styles);
            } else {
                updatePrimaryStyle(rspuId, styleCode);
            }
        }

        if (sceneCodes != null
            && !writeJson(sceneCodes).equals(oldSceneTagsJson)) {
            updateScenes(rspuId, sceneCodes);
        }

        auditLogService.logUpdate("rspu_master", rspuId, oldSnapshot, rspu, SecurityOperatorContext.currentUsername());
        return checkTags ? sixDimSelectionService.reviewWarning(rspu) : null;
    }

    /**
     * 预览商品主档销售价，使用当前有效人民币报价的最低值。
     *
     * @param request 商品、系数及覆盖选项
     * @return 逐商品预览结果
     */
    public List<ProductBatchSalePriceRow> previewBatchSalePrice(ProductBatchSalePriceRequest request) {
        return batchSalePrice(request, false);
    }

    /**
     * 锁定所选商品，重新试算并在同一事务中保存可定价的商品。
     *
     * @param request 商品、系数及覆盖选项
     * @return 逐商品保存结果
     */
    @Transactional
    public List<ProductBatchSalePriceRow> applyBatchSalePrice(ProductBatchSalePriceRequest request) {
        List<ProductBatchSalePriceRow> rows = batchSalePrice(request, true);
        String operator = SecurityOperatorContext.currentUsername();
        Runnable audit = () -> {
            for (ProductBatchSalePriceRow row : rows) {
                if (row.status() == Status.UPDATED) {
                    auditLogService.logUpdate("rspu_master", row.rspuId(),
                        Collections.singletonMap("retailPrice", row.currentSalePrice()),
                        Map.of("retailPrice", row.newSalePrice()), operator);
                }
                for (VariantPrice variant : row.variants()) {
                    if (variant.status() == Status.UPDATED) {
                        auditLogService.logUpdate("rspu_variant", variant.variantId(),
                            Collections.singletonMap("retailPrice", variant.currentSalePrice()),
                            Map.of("retailPrice", variant.newSalePrice()), operator);
                    }
                }
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    audit.run();
                }
            });
        } else {
            audit.run();
        }
        return rows;
    }

    private List<ProductBatchSalePriceRow> batchSalePrice(ProductBatchSalePriceRequest request, boolean apply) {
        List<String> ids = request.rspuIds().stream().distinct().toList();
        QueryWrapper<RspuMaster> query = new QueryWrapper<RspuMaster>()
            .select("rspu_id", "rspu_code", "product_name", "retail_price", "derived_pricing", "manual_override_fields")
            .in("rspu_id", ids)
            .orderByAsc("rspu_id");
        if (apply) {
            query.last("FOR UPDATE");
        }
        Map<String, RspuMaster> products = rspuMapper.selectList(query).stream()
            .collect(Collectors.toMap(RspuMaster::getRspuId, product -> product));
        List<RskuSupply> quotes = products.isEmpty() ? List.of()
            : rskuSupplyMapper.selectList(RskuAvailability.applyAvailableFactoryQuote(new QueryWrapper<RskuSupply>()
                .select("rspu_id", "variant_id", "factory_price")
                .and(tax -> tax.isNull("tax_included").or().eq("tax_included", true))
                .in("rspu_id", products.keySet())))
            .stream()
            .filter(quote -> quote.getFactoryPrice() != null && quote.getFactoryPrice().signum() > 0)
            .toList();
        Map<String, BigDecimal> costs = quotes.stream()
            .collect(Collectors.toMap(RskuSupply::getRspuId, RskuSupply::getFactoryPrice, BigDecimal::min));
        Map<String, BigDecimal> variantCosts = quotes.stream().filter(quote -> quote.getVariantId() != null)
            .collect(Collectors.toMap(RskuSupply::getVariantId, RskuSupply::getFactoryPrice, BigDecimal::min));
        Map<String, List<RspuVariant>> variants = Map.of();
        if (!products.isEmpty()) {
            QueryWrapper<RspuVariant> variantQuery = new QueryWrapper<RspuVariant>()
                .in("rspu_id", products.keySet()).eq("status", "active").orderByAsc("variant_id");
            if (apply) variantQuery.last("FOR UPDATE");
            variants = rspuVariantMapper.selectList(variantQuery).stream()
                .collect(Collectors.groupingBy(RspuVariant::getRspuId));
        }

        List<ProductBatchSalePriceRow> rows = new ArrayList<>(ids.size());
        for (String id : ids) {
            RspuMaster product = products.get(id);
            if (product == null || PricingService.derived(product)) {
                rows.add(new ProductBatchSalePriceRow(id, null, null, null, null, null, Status.UNAVAILABLE, List.of()));
                continue;
            }
            BigDecimal cost = costs.get(id);
            BigDecimal current = product.getRetailPrice();
            BigDecimal proposed = multiplySalePrice(cost, request.multiplier());
            Status status = batchSalePriceStatus(current, proposed, request.overwriteExisting());
            if (apply && status == Status.READY) {
                saveCalculatedSalePrice(product, proposed);
                status = Status.UPDATED;
            }
            List<VariantPrice> variantPrices = variants.getOrDefault(id, List.of()).stream()
                .map(variant -> batchVariantSalePrice(variant, variantCosts.get(variant.getVariantId()), request, apply))
                .toList();
            rows.add(new ProductBatchSalePriceRow(id, product.getRspuCode(), product.getProductName(),
                cost, current, proposed, status, variantPrices));
        }
        return rows;
    }

    private VariantPrice batchVariantSalePrice(RspuVariant variant, BigDecimal cost,
                                               ProductBatchSalePriceRequest request, boolean apply) {
        BigDecimal current = variant.getRetailPrice();
        BigDecimal proposed = multiplySalePrice(cost, request.multiplier());
        Status status = batchSalePriceStatus(current, proposed, request.overwriteExisting());
        if (apply && status == Status.READY) {
            RspuVariant update = new RspuVariant();
            update.setVariantId(variant.getVariantId());
            update.setRetailPrice(proposed);
            update.setUpdatedAt(LocalDateTime.now());
            if (rspuVariantMapper.updateById(update) != 1) {
                throw new BusinessException("规格售价保存失败: " + variant.getVariantId());
            }
            status = Status.UPDATED;
        }
        return new VariantPrice(variant.getVariantId(), variant.getDisplayName(), cost, current, proposed, status);
    }

    private BigDecimal multiplySalePrice(BigDecimal cost, BigDecimal multiplier) {
        return cost == null ? null : cost.multiply(multiplier).setScale(2, RoundingMode.HALF_UP);
    }

    private Status batchSalePriceStatus(BigDecimal current, BigDecimal proposed, boolean overwriteExisting) {
        if (current != null && !overwriteExisting) {
            return Status.EXISTING;
        }
        if (proposed == null) {
            return Status.NO_COST;
        }
        if (proposed.signum() <= 0 || proposed.precision() > 14) {
            return Status.INVALID_PRICE;
        }
        return current != null && current.compareTo(proposed) == 0 ? Status.UNCHANGED : Status.READY;
    }

    private void saveCalculatedSalePrice(RspuMaster product, BigDecimal price) {
        String operator = SecurityOperatorContext.currentUsername();
        RspuMaster update = new RspuMaster();
        update.setRspuId(product.getRspuId());
        update.setRetailPrice(price);
        update.setManualOverrideFields(ManualOverrideFields.markActive(product.getManualOverrideFields(),
            "/retailPrice", operator, ManualOverrideFields.SOURCE_PRODUCT_UI));
        update.setUpdatedAt(LocalDateTime.now());
        if (rspuMapper.updateById(update) != 1) {
            throw new BusinessException("商品售价保存失败: " + product.getRspuId());
        }
    }

    /**
     * 收集本次人工编辑显式提交的字段指针（v3.3 §34.1；仅请求中非 null 的字段）。
     */
    private List<String> collectManuallyEditedPointers(ProductUpdateRequest request) {
        List<String> pointers = new ArrayList<>();
        if ((request.getStyleCodes() != null && !request.getStyleCodes().isEmpty())
            || StringUtils.hasText(request.getPositioningLabel())) {
            pointers.add("/positioningLabel");
        }
        if (request.getColorPrimaryName() != null) {
            pointers.add("/colorPrimaryName");
        }
        if (request.getProductName() != null) {
            pointers.add("/productName");
        }
        if (request.getDescription() != null) {
            pointers.add("/description");
        }
        if (request.getColorPrimaryHsv() != null) {
            pointers.add("/colorPrimaryHsv");
        }
        if (request.getMaterialTags() != null) {
            pointers.add("/materialTags");
        }
        if (request.getFabricTags() != null) {
            pointers.add("/fabricTags");
        }
        if (request.getSceneTags() != null) {
            pointers.add("/sceneTags");
        }
        if (request.getProductTypeCode() != null) {
            pointers.add("/productTypeCode");
        }
        if (request.getSixDimTags() != null || hasSixDimChanges(request)) {
            pointers.add("/sixDimTags");
        }
        if (request.getReferencePriceBand() != null) {
            pointers.add("/referencePriceBand");
        }
        if (request.getRetailPrice() != null) {
            pointers.add("/retailPrice");
        }
        if (StringUtils.hasText(request.getProductLevel())) {
            pointers.add("/productLevel");
        }
        if (request.getWarrantyYears() != null) {
            pointers.add("/warrantyYears");
        }
        if (request.getKeySpecs() != null) {
            pointers.add("/keySpecs");
        }
        if (StringUtils.hasText(request.getStatus())) {
            pointers.add("/status");
        }
        return pointers;
    }

    private static boolean hasSixDimChanges(ProductUpdateRequest request) {
        return request.getSixDimTagChanges() != null && !request.getSixDimTagChanges().isEmpty();
    }

    /**
     * Replace one A–F dimension while holding the RSPU row lock. An empty input clears its values.
     * @return 六维复核提示，无需复核时返回 null
     */
    @Transactional
    public String updateSixDimTag(String rspuId, String dimKey, List<String> values) {
        String key = dimKey == null ? "" : dimKey.trim().toUpperCase(java.util.Locale.ROOT);
        if (!SIX_DIM_KEYS.contains(key)) {
            throw new BusinessException("非法的六维维度键: " + dimKey);
        }
        RspuMaster rspu = rspuMapper.selectForUpdate(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        dataScopeHelper.assertCanManageRspu(rspu);
        RspuMaster oldSnapshot = snapshot(rspu);
        Map<String, List<String>> tags = new LinkedHashMap<>(SixDimTags.input(SixDimTags.parse(rspu.getSixDimTags())));
        List<String> clean = SixDimTags.inputValues(values);
        if (clean.isEmpty()) tags.remove(key);
        else tags.put(key, clean);
        rspu.setSixDimTags(writeJson(sixDimSelectionService.validate(rspu, tags, false)));
        rspu.setManualOverrideFields(com.rsdp.util.ManualOverrideFields.markActive(
            rspu.getManualOverrideFields(), "/sixDimTags", SecurityOperatorContext.currentUsername(),
            com.rsdp.util.ManualOverrideFields.SOURCE_PRODUCT_UI));
        rspu.setUpdatedAt(LocalDateTime.now());
        rspuMapper.updateById(rspu);
        auditLogService.logUpdate("rspu_master", rspuId, oldSnapshot, rspu, SecurityOperatorContext.currentUsername());
        return sixDimSelectionService.reviewWarning(rspu);
    }

    private void updatePrimaryStyle(String rspuId, String styleCode) {
        RspuStyle style = new RspuStyle();
        style.setRspuId(rspuId);
        style.setDictType("style");
        style.setStyleCode(styleCode);
        style.setIsPrimary(true);
        style.setCreatedAt(LocalDateTime.now());
        associationHelper.replaceStyles(rspuId, List.of(style), null, false);
    }

    /**
     * 全量重写产品风格关联：第一个为主风格，其余为辅风格（自动去重）。
     *
     * @param rspuId     RSPU ID
     * @param styleCodes 风格字典码列表（非空，首值主风格）
     */
    private void updateStyles(String rspuId, List<String> styleCodes) {
        List<RspuStyle> newRows = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean first = true;
        for (String code : styleCodes) {
            if (!StringUtils.hasText(code) || !seen.add(code)) {
                continue;
            }
            RspuStyle style = new RspuStyle();
            style.setRspuId(rspuId);
            style.setDictType("style");
            style.setStyleCode(code);
            style.setIsPrimary(first);
            style.setCreatedAt(LocalDateTime.now());
            newRows.add(style);
            first = false;
        }
        associationHelper.replaceStyles(rspuId, newRows, null, false);
    }

    private void updateScenes(String rspuId, List<String> sceneCodes) {
        List<RspuScene> newRows = new ArrayList<>();
        if (sceneCodes != null) {
            for (String code : sceneCodes) {
                if (!StringUtils.hasText(code)) {
                    continue;
                }
                RspuScene scene = new RspuScene();
                scene.setRspuId(rspuId);
                scene.setDictType("scene");
                scene.setSceneCode(code.trim());
                scene.setCreatedAt(LocalDateTime.now());
                newRows.add(scene);
            }
        }
        associationHelper.replaceScenes(rspuId, newRows, null, false);
    }

    private void validateProductLevel(String level) {
        validateDictCode("factory_level", level);
    }

    private void validateDictCode(String dictType, String dictCode) {
        boolean exists = dictService.listByType(dictType).stream()
            .anyMatch(d -> dictCode.equals(d.getDictCode()));
        if (!exists) {
            throw new BusinessException(dictErrorMessage(dictType, dictCode));
        }
    }

    private void validateDictCodes(String dictType, List<String> dictCodes) {
        if (dictCodes == null || dictCodes.isEmpty()) {
            return;
        }
        List<String> validCodes = dictService.listByType(dictType).stream()
            .map(CategoryDict::getDictCode)
            .toList();
        for (String code : dictCodes) {
            if (!StringUtils.hasText(code)) {
                continue;
            }
            if (!validCodes.contains(code.trim())) {
                throw new BusinessException(dictErrorMessage(dictType, code.trim()));
            }
        }
    }

    private List<String> normalizeCodes(List<String> codes) {
        if (codes == null) {
            return List.of();
        }
        return codes.stream()
            .filter(StringUtils::hasText)
            .map(String::trim)
            .map(String::toUpperCase)
            .toList();
    }

    private String dictErrorMessage(String dictType, String dictCode) {
        return switch (dictType) {
            case "style" -> "风格不存在: " + dictCode;
            case "scene" -> "场景标签不存在: " + dictCode;
            case "material" -> "材质标签不存在: " + dictCode;
            case "factory_level" -> "产品等级不存在: " + dictCode;
            case "category" -> "品类不存在: " + dictCode;
            default -> "字典项不存在: " + dictType + "=" + dictCode;
        };
    }

    private String writeJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.error("JSON 序列化失败: {}", value, e);
            throw new com.rsdp.exception.BusinessException("JSON 序列化失败: " + e.getMessage());
        }
    }

    private RspuMaster snapshot(RspuMaster source) {
        RspuMaster copy = new RspuMaster();
        copy.setRspuId(source.getRspuId());
        copy.setProductName(source.getProductName());
        copy.setCategoryCode(source.getCategoryCode());
        copy.setProductTypeCode(source.getProductTypeCode());
        copy.setCategoryPath(source.getCategoryPath());
        copy.setPositioningLabel(source.getPositioningLabel());
        copy.setColorPrimaryName(source.getColorPrimaryName());
        copy.setColorPrimaryHsv(source.getColorPrimaryHsv());
        copy.setMaterialTags(source.getMaterialTags());
        copy.setFabricTags(source.getFabricTags());
        copy.setSceneTags(source.getSceneTags());
        copy.setSixDimTags(source.getSixDimTags());
        copy.setStatus(source.getStatus());
        copy.setAestheticsConfidence(source.getAestheticsConfidence());
        copy.setProductLevel(source.getProductLevel());
        copy.setSourceAgentVersion(source.getSourceAgentVersion());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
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
