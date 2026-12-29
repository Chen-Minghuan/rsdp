package com.rsdp.service.product;

import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.SixDimSelectionService;
import com.rsdp.service.identity.UserFactoryService;
import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.common.PageResult;
import com.rsdp.dto.request.CatalogPageRequest;
import com.rsdp.dto.request.ProductBatchSalePriceRequest;
import com.rsdp.dto.request.ProductListRequest;
import com.rsdp.dto.request.ProductUpdateRequest;
import com.rsdp.dto.response.ProductDetailResponse;
import com.rsdp.dto.response.ProductBatchSalePriceRow;
import com.rsdp.dto.response.ProductBatchSalePriceRow.Status;
import com.rsdp.dto.response.ProductSummaryResponse;
import com.rsdp.dto.response.SchemeRefInfo;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuPriceSummary;
import com.rsdp.entity.RspuStyle;
import com.rsdp.entity.RspuVariant;
import com.rsdp.entity.SysUser;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.AiRecognitionMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.ProductStyleMatchMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuRelationMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RspuStyleMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.SysUserMapper;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.dto.response.RspuRelationResponse;
import com.rsdp.event.RspuDeletedEvent;
import com.rsdp.util.ManualOverrideFields;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ProductQueryService} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
class ProductQueryServiceTest {

    @Mock private com.rsdp.mapper.FactoryMasterMapper factoryMasterMapper;

    @Mock
    private CatalogSearchService catalogSearchService;

    @BeforeEach
    void setSecurityContext() {
        var sixDimSelectionService = new SixDimSelectionService(new DictResolverService(dictService, objectMapper), null, objectMapper);
        var productAccess = new ProductAccess(rspuMapper, userFactoryService, rskuSupplyMapper, sysUserMapper,
            dataScopeHelper, catalogVisibilityService);
        var productSnapshots = new ProductSnapshots(objectMapper);
        var productEditor = new ProductEditor(rspuMapper, rspuStyleMapper, auditLogService, associationHelper,
            dictService, sixDimSelectionService, null, dataScopeHelper, productSnapshots, org.mockito.Mockito.mock(ProductAiEdits.class));
        var productFilters = new ProductFilters(dictService, objectMapper, userFactoryService, rskuSupplyMapper,
            null, catalogVisibilityService, costSummaryAccess, productSnapshots);
        var productLifecycle = new ProductLifecycle(rspuMapper, imageAssetsMapper, rspuStyleMapper,
            rspuSceneMapper, rspuVariantMapper, rspuRelationMapper, auditLogService, eventPublisher,
            rskuSupplyMapper, dataScopeHelper, transactionManager, rspuPriceSummaryService);
        var productPurge = new ProductPurge(rspuMapper, imageAssetsMapper, rspuStyleMapper, rspuSceneMapper,
            rspuVariantMapper, rspuRelationMapper, productStyleMatchMapper, auditLogService, eventPublisher,
            rskuSupplyMapper, rspuFactoryMappingMapper, userFavoriteMapper, storageService, productPurgeMapper);
        var productSalePricing = new ProductSalePricing(rspuMapper, rspuVariantMapper, auditLogService,
            rskuSupplyMapper);
        productQueryService = new ProductQueryService(rspuMapper, factoryMasterMapper, imageAssetsMapper,
            aiRecognitionMapper, rspuVariantMapper, productStyleMatchMapper, dictService, objectMapper,
            rspuRelationService, rskuSupplyMapper, null, dataScopeHelper, rspuPriceSummaryService,
            catalogVisibilityService, costSummaryAccess, catalogSearchService, productAccess, productEditor,
            productFilters, productLifecycle, productPurge, productSalePricing);
        var user = User.withUsername("admin").password("").roles("ADMIN").build();
        var auth = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
        lenient().when(userFactoryService.getFactoryCodesByUsername("admin")).thenReturn(List.of());
        lenient().when(dataScopeHelper.canAccessRspu(any())).thenReturn(true);
        lenient().when(dataScopeHelper.isOnlyAssociatedFactoryForRspu(any())).thenReturn(true);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Mock
    private RspuMapper rspuMapper;

    @Mock
    private ImageAssetsMapper imageAssetsMapper;

    @Mock
    private AiRecognitionMapper aiRecognitionMapper;

    @Mock
    private RspuStyleMapper rspuStyleMapper;

    @Mock
    private RspuSceneMapper rspuSceneMapper;

    @Mock
    private RspuVariantMapper rspuVariantMapper;

    @Mock
    private RspuRelationMapper rspuRelationMapper;

    @Mock
    private com.rsdp.mapper.RspuDuplicateSuspectMapper duplicateSuspectMapper;

    @Mock
    private ProductStyleMatchMapper productStyleMatchMapper;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private DictService dictService;

    @Mock
    private RspuRelationService rspuRelationService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private UserFactoryService userFactoryService;

    @Mock
    private RskuSupplyMapper rskuSupplyMapper;

    @Mock
    private SysUserMapper sysUserMapper;

    @Mock
    private DataScopeHelper dataScopeHelper;

    @Mock
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Mock
    private com.rsdp.mapper.RspuFactoryMappingMapper rspuFactoryMappingMapper;

    @Mock
    private com.rsdp.mapper.UserFavoriteMapper userFavoriteMapper;

    @Mock
    private com.rsdp.service.storage.StorageService storageService;

    @Mock
    private com.rsdp.mapper.ProductPurgeMapper productPurgeMapper;

    @Mock
    private RspuPriceSummaryService rspuPriceSummaryService;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private com.rsdp.service.product.RspuAssociationHelper associationHelper;

    @Mock
    private CatalogVisibilityService catalogVisibilityService;

    private ProductQueryService productQueryService;

    @Spy
    private com.rsdp.supplychain.security.CostSummaryAccess costSummaryAccess =
        new com.rsdp.supplychain.security.CostSummaryAccess();

    private void sofaOptions(RspuMaster rspu, String dim, String... terms) {
        rspu.setCategoryCode("SF");
        when(dictService.listByType("six_dim_" + dim)).thenReturn(java.util.Arrays.stream(terms).map(term -> {
            var item = new com.rsdp.entity.CategoryDict();
            item.setParentCode("SF");
            item.setDictCode("SF-" + term);
            item.setDictName(term);
            return item;
        }).toList());
    }

    private List<com.rsdp.entity.CategoryDict> factoryLevelDicts() {
        com.rsdp.entity.CategoryDict s = new com.rsdp.entity.CategoryDict();
        s.setDictType("factory_level");
        s.setDictCode("S");
        s.setDictName("S级");
        com.rsdp.entity.CategoryDict c = new com.rsdp.entity.CategoryDict();
        c.setDictType("factory_level");
        c.setDictCode("C");
        c.setDictName("C级");
        return List.of(s, c);
    }

    private List<com.rsdp.entity.CategoryDict> styleDicts() {
        com.rsdp.entity.CategoryDict mc = new com.rsdp.entity.CategoryDict();
        mc.setDictType("style");
        mc.setDictCode("MC");
        mc.setDictName("现代简约");
        return List.of(mc);
    }

    private List<com.rsdp.entity.CategoryDict> sceneDicts() {
        com.rsdp.entity.CategoryDict living = new com.rsdp.entity.CategoryDict();
        living.setDictType("scene");
        living.setDictCode("LIVING");
        living.setDictName("客厅");
        return List.of(living);
    }

    private List<com.rsdp.entity.CategoryDict> materialDicts() {
        com.rsdp.entity.CategoryDict wo = new com.rsdp.entity.CategoryDict();
        wo.setDictType("material");
        wo.setDictCode("WO");
        wo.setDictName("实木");
        return List.of(wo);
    }

    @Test
    void semanticProductListCountsMatchesBeforeAddingSort() {
        ProductListRequest request = new ProductListRequest();
        request.setKeyword("木椅子");
        request.setSemantic(true);
        when(catalogSearchService.match("木椅子", null, false))
            .thenReturn(new CatalogSearchService.Match("木椅子", List.of("RSPU-TEST01")));
        when(rspuMapper.selectCount(any())).thenAnswer(call -> {
            QueryWrapper<?> wrapper = call.getArgument(0);
            assertThat(wrapper.getSqlSegment()).contains("product_name ILIKE").doesNotContain("ORDER BY");
            return 1L;
        });
        when(rspuMapper.selectPage(any(Page.class), any())).thenAnswer(call -> {
            Page<RspuMaster> page = call.getArgument(0);
            QueryWrapper<?> wrapper = call.getArgument(1);
            assertThat(page.searchCount()).isFalse();
            assertThat(wrapper.getSqlSegment()).contains("ORDER BY CASE", "array_position");
            return page;
        });

        assertThat(productQueryService.listProducts(request).getTotal()).isEqualTo(1);
    }

    @Test
    void aiStatusCountsTheScopedQueryWithoutPaginationSqlRewriting() {
        var user = User.withUsername("admin").password("").authorities("ROLE_ADMIN", "product:update").build();
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        var request = new ProductListRequest();
        request.setAiStatus("pending");
        request.setCategoryCode("FS");
        request.setPage(2L);
        request.setSize(10L);
        when(rspuMapper.selectCount(any())).thenAnswer(call -> {
            QueryWrapper<?> query = call.getArgument(0);
            assertThat(query.getSqlSegment()).contains("advice.task_id IS NOT NULL", "category_code =");
            assertThat(query.getParamNameValuePairs()).containsValue("FS");
            return 14L;
        });
        when(rspuMapper.selectPage(any(Page.class), any())).thenAnswer(call -> {
            Page<RspuMaster> page = call.getArgument(0);
            assertThat(page.searchCount()).isFalse();
            assertThat(page.getCurrent()).isEqualTo(2);
            return page;
        });
        assertThat(productQueryService.listProducts(request).getTotal()).isEqualTo(14);
    }

    @Test
    void catalogPageSearchesModelLiterallyAndCountsVisibleProductsBeforeFiltering() {
        var request = new CatalogPageRequest();
        request.setPage(2);
        request.setSize(10);
        request.setSearch("A_%");
        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(new Page<>(2, 10, 11));
        when(rspuMapper.selectCount(any())).thenReturn(20L);

        var page = productQueryService.listCatalogPage(request);

        assertThat(page.total()).isEqualTo(11);
        assertThat(page.catalogTotal()).isEqualTo(20);
        assertThat(page.activeTotal()).isEqualTo(20);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> query = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), query.capture());
        assertThat(query.getValue().getSqlSegment()).contains("external_code ILIKE", "ORDER BY created_at DESC,rspu_id ASC");
        assertThat(query.getValue().getParamNameValuePairs()).containsValue("%A!_!%%");
    }

    @Test
    void previewBatchSalePriceUsesLowestAvailableCostAndReportsSkippedRowsWithoutWriting() {
        var unpriced = salePriceProduct("P1", null);
        var priced = salePriceProduct("P2", "450.00");
        var noCost = salePriceProduct("P3", null);
        when(rspuMapper.selectList(any())).thenReturn(List.of(unpriced, priced, noCost));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of(
            factoryQuote("P1", "110.00"), factoryQuote("P1", "95.01"), factoryQuote("P2", "125.00")));
        var request = new ProductBatchSalePriceRequest(List.of("P1", "P2", "P3", "P4", "P1"),
            new BigDecimal("2.5"), false);

        var preview = productQueryService.previewBatchSalePrice(request);

        assertThat(preview).extracting(ProductBatchSalePriceRow::status)
            .containsExactly(Status.READY, Status.EXISTING, Status.NO_COST, Status.UNAVAILABLE);
        assertThat(preview.getFirst().minFactoryPrice()).isEqualByComparingTo("95.01");
        assertThat(preview.getFirst().newSalePrice()).isEqualByComparingTo("237.53");
        verify(rskuSupplyMapper).selectList(org.mockito.ArgumentMatchers.<QueryWrapper<RskuSupply>>argThat(query ->
            List.of("status", "currency_code", "effective_from", "effective_to").stream()
                .allMatch(query.getSqlSegment()::contains)));
        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
        verify(auditLogService, never()).logUpdate(any(), any(), any(), any(), any());
    }

    @Test
    void applyBatchSalePriceOnlyUpdatesAllowedRowsAndAuditsEachChange() {
        var unpriced = salePriceProduct("P1", null);
        unpriced.setManualOverrideFields(ManualOverrideFields.markActive(
            null, "/productName", "other-editor", ManualOverrideFields.SOURCE_PRODUCT_UI));
        var priced = salePriceProduct("P2", "450.00");
        when(rspuMapper.selectList(any())).thenReturn(List.of(unpriced, priced));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of(
            factoryQuote("P1", "80.00"), factoryQuote("P2", "125.00")));
        when(rspuMapper.updateById(any(RspuMaster.class))).thenReturn(1);

        var request = new ProductBatchSalePriceRequest(List.of("P1", "P2"), new BigDecimal("2.5"), false);

        assertThat(productQueryService.applyBatchSalePrice(request)).extracting(ProductBatchSalePriceRow::status)
            .containsExactly(Status.UPDATED, Status.EXISTING);
        var changes = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).updateById(changes.capture());
        assertThat(changes.getValue().getRspuId()).isEqualTo("P1");
        assertThat(changes.getValue().getRetailPrice()).isEqualByComparingTo("200.00");
        assertThat(ManualOverrideFields.activePointers(changes.getValue().getManualOverrideFields()))
            .containsExactlyInAnyOrder("/productName", "/retailPrice");
        verify(auditLogService).logUpdate("rspu_master", "P1", Collections.singletonMap("retailPrice", null),
            Map.of("retailPrice", new BigDecimal("200.00")), "admin");
    }

    @Test
    void applyBatchSalePriceOverwritesOnlyOnRequestAndSkipsSameOrInvalidPrices() {
        when(rspuMapper.selectList(any())).thenReturn(List.of(
            salePriceProduct("P1", "450.00"), salePriceProduct("P2", "250.00"), salePriceProduct("P3", null)));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of(
            factoryQuote("P1", "125.00"), factoryQuote("P2", "125.00"), factoryQuote("P3", "900000000000.00")));
        when(rspuMapper.updateById(any(RspuMaster.class))).thenReturn(1);
        var request = new ProductBatchSalePriceRequest(List.of("P1", "P2", "P3"), new BigDecimal("2"), true);

        assertThat(productQueryService.applyBatchSalePrice(request)).extracting(ProductBatchSalePriceRow::status)
            .containsExactly(Status.UPDATED, Status.UNCHANGED, Status.INVALID_PRICE);
        verify(rspuMapper).updateById(any(RspuMaster.class));
        verify(auditLogService).logUpdate("rspu_master", "P1", Map.of("retailPrice", new BigDecimal("450.00")),
            Map.of("retailPrice", new BigDecimal("250.00")), "admin");
    }

    private RspuMaster salePriceProduct(String id, String price) {
        var product = new RspuMaster();
        product.setRspuId(id);
        product.setRetailPrice(price == null ? null : new BigDecimal(price));
        return product;
    }

    private RskuSupply factoryQuote(String id, String price) {
        var quote = new RskuSupply();
        quote.setRspuId(id);
        quote.setFactoryPrice(new BigDecimal(price));
        return quote;
    }

    @Test
    void batchSalePriceFillsEachVariantAtItsOwnCostWhileKeepingAnExistingProductPrice() {
        var product = salePriceProduct("P1", "300.00");
        var first = new RspuVariant();
        first.setVariantId("V1");
        first.setRspuId("P1");
        var second = new RspuVariant();
        second.setVariantId("V2");
        second.setRspuId("P1");
        var firstQuote = factoryQuote("P1", "100.00");
        firstQuote.setVariantId("V1");
        var secondQuote = factoryQuote("P1", "140.00");
        secondQuote.setVariantId("V2");
        when(rspuMapper.selectList(any())).thenReturn(List.of(product));
        when(rspuVariantMapper.selectList(any())).thenReturn(List.of(first, second));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of(firstQuote, secondQuote));
        when(rspuVariantMapper.updateById(any(RspuVariant.class))).thenReturn(1);
        var request = new ProductBatchSalePriceRequest(List.of("P1"), new BigDecimal("2"), false);

        var preview = productQueryService.previewBatchSalePrice(request).getFirst();
        assertThat(preview.status()).isEqualTo(Status.EXISTING);
        assertThat(preview.variants()).extracting(ProductBatchSalePriceRow.VariantPrice::newSalePrice)
            .containsExactly(new BigDecimal("200.00"), new BigDecimal("280.00"));
        verify(rspuVariantMapper, never()).updateById(any(RspuVariant.class));

        var saved = productQueryService.applyBatchSalePrice(request).getFirst();
        assertThat(saved.variants()).extracting(ProductBatchSalePriceRow.VariantPrice::status)
            .containsExactly(Status.UPDATED, Status.UPDATED);
        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
        verify(auditLogService).logUpdate(eq("rspu_variant"), eq("V2"), any(),
            eq(Map.of("retailPrice", new BigDecimal("280.00"))), eq("admin"));
    }

    @Test
    void batchRetailPricesOnlyMapsRequestedVariantsToVisibleActiveMasters() {
        var visible = new RspuVariant();
        visible.setVariantId("VA");
        visible.setRspuId("P1");
        var hidden = new RspuVariant();
        hidden.setVariantId("VB");
        hidden.setRspuId("P2");
        hidden.setRetailPrice(new BigDecimal("99.00"));
        var independentlyPriced = new RspuVariant();
        independentlyPriced.setVariantId("VC");
        independentlyPriced.setRspuId("P1");
        independentlyPriced.setRetailPrice(new BigDecimal("22.00"));
        var master = new RspuMaster();
        master.setRspuId("P1");
        master.setRetailPrice(new BigDecimal("10.50"));
        when(rspuVariantMapper.selectList(any())).thenReturn(List.of(visible, hidden, independentlyPriced));
        when(rspuMapper.selectList(any())).thenReturn(List.of(master));

        assertThat(productQueryService.variantRetailPrices(List.of("VA", "VB", "VC", "UNKNOWN"), "full", null))
            .containsExactlyInAnyOrderEntriesOf(Map.of("VA", new BigDecimal("10.50"), "VC", new BigDecimal("22.00")));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> query = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectList(query.capture());
        assertThat(query.getValue().getSqlSegment()).contains("rspu_id IN", "status");
    }

    @Test
    void managedCatalogRejectsFactoryUnrelatedToPrincipalBeforeQueries() {
        var request = new CatalogPageRequest();
        request.setViewMode("managed");
        request.setFactoryCode("OTHER");
        assertThatThrownBy(() -> productQueryService.listCatalogPage(request)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> productQueryService.variantRetailPrices(List.of("V"), "managed", "OTHER"))
            .isInstanceOf(BusinessException.class);
        verify(rspuMapper, never()).selectPage(any(Page.class), any());
        verify(rspuVariantMapper, never()).selectList(any());
    }

    @Test
    void listPrefersExistingCoverAndOnlyLooksUpMissingBindings() {
        var products = List.of("existing","missing","no-photo").stream().map(id -> {
            var item=new RspuMaster();
            item.setRspuId(id);
            item.setCategoryCode("FS");
            item.setStatus("active");
            return item;
        }).toList();
        var page = new Page<RspuMaster>(1,10,3);
        page.setRecords(products);
        when(rspuMapper.selectPage(any(Page.class),any())).thenReturn(page);
        var primary=new ImageAssets();
        primary.setImageId("cover");
        primary.setRspuId("existing");
        var variant=new ImageAssets();
        variant.setImageId("spec");
        variant.setRspuId("missing");
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of(primary));
        when(imageAssetsMapper.selectCoverCandidates(List.of("missing","no-photo"))).thenReturn(List.of(variant));
        var request=new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        var rows=productQueryService.listProducts(request).getRows();
        assertThat(rows).extracting(ProductSummaryResponse::getPrimaryImageUrl)
            .containsExactly("/api/v1/images/cover","/api/v1/images/spec",null);
    }

    @Test
    void listProducts_shouldReturnPageResult() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setCategoryCode("FS");
        rspu.setCategoryPath("[\"家具\",\"座椅\"]");
        rspu.setPositioningLabel("MC");
        rspu.setStatus("active");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getRows()).hasSize(1);
        assertThat(result.getRows().get(0).getRspuId()).isEqualTo("RSPU-TEST01");
    }

    @Test
    void listProducts_shouldFilterByStyleCode() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setPositioningLabel("MC");

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setCategoryCode("FS");
        rspu.setPositioningLabel("MC");
        rspu.setStatus("active");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows()).hasSize(1);
        assertThat(result.getRows().get(0).getPositioningLabel()).isEqualTo("MC");
    }

    @Test
    void listProducts_shouldFilterByMaterialTag() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setMaterialTag("WO");

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setCategoryCode("FS");
        rspu.setPositioningLabel("MC");
        rspu.setMaterialTags("[\"WO\",\"LI\"]");
        rspu.setStatus("active");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows()).hasSize(1);
    }

    @Test
    void listProducts_shouldFilterBySceneCode() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setSceneCode("LIVING");

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setCategoryCode("FS");
        rspu.setPositioningLabel("MC");
        rspu.setStatus("active");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows()).hasSize(1);
        assertThat(result.getRows().get(0).getRspuId()).isEqualTo("RSPU-TEST01");
    }

    @Test
    void listProducts_sixDimFilters_shouldAppendJsonbContainsConditions() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setDimA("SF-一字型");
        request.setDimC("SF-宽厚扶手");

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment();
        // A、C 两维各生成一条 JSONB 包含条件（命中 GIN 索引），未传维度不追加
        assertThat(sqlSegment).contains("six_dim_tags @>", "category_code =");
        assertThat(captor.getValue().getParamNameValuePairs()).containsValue("SF");
        assertThat(sqlSegment.split("six_dim_tags @>", -1)).hasSize(5);
    }

    @Test
    void listProducts_hasImageFilters_shouldAppendExistsConditions() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setHasPrimaryImage(false);

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment();
        // 无主图 → NOT EXISTS is_primary
        assertThat(sqlSegment).contains("NOT EXISTS");
        assertThat(sqlSegment).contains("ia.is_primary = TRUE");
    }

    @Test
    void listProducts_withoutHasImageFilters_shouldNotAppendImageCondition() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).doesNotContain("image_assets");
    }

    @Test
    void listProducts_withoutSixDimFilters_shouldNotAppendSixDimCondition() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).doesNotContain("six_dim_tags");
    }

    @Test
    void getProductDetail_shouldReturnDetail() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setStatus("active");

        when(rspuMapper.selectById(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
        when(aiRecognitionMapper.selectList(any())).thenReturn(List.of());
        when(productStyleMatchMapper.selectByRspuId("RSPU-TEST01")).thenReturn(List.of());
        when(rspuRelationService.listByAnchor("RSPU-TEST01")).thenReturn(List.of());
        when(rspuRelationService.listByRelated("RSPU-TEST01")).thenReturn(List.of());

        ProductDetailResponse detail = productQueryService.getProductDetail("RSPU-TEST01");

        assertThat(detail.getRspu()).isNotNull();
        assertThat(detail.getImages()).isEmpty();
        assertThat(detail.getRecognitions()).isEmpty();
        assertThat(detail.getStyleMatches()).isEmpty();
    }

    @Test
    void getProductDetail_shouldShowHistoricalFactoryWithoutExposingServiceAccountToSharedReaders() {
        SecurityContextHolder.clearContext();
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-LEGACY");
        rspu.setStatus("active");
        rspu.setOwnerVerified(false);
        rspu.setSourceChannel("OFFICE_LEGACY");
        rspu.setEntryProvenance("""
            {"factoryName":"伟豪","actorId":"LEGACY-SERVICE","actorKind":"SERVICE_ACCOUNT"}
            """);
        when(rspuMapper.selectById("RSPU-LEGACY")).thenReturn(rspu);

        ProductDetailResponse detail = productQueryService.getProductDetail("RSPU-LEGACY");

        assertThat(detail.getSourceFactoryName()).isEqualTo("伟豪");
        assertThat(detail.getEntrySource()).isNull();
    }

    @Test
    void getProductDetail_shouldIncludeRelations() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-BED");
        rspu.setStatus("active");

        RspuRelationResponse match = new RspuRelationResponse();
        match.setRelationId("REL-001");
        match.setRelatedRspuId("RSPU-MATTRESS");

        RspuRelationResponse matchedBy = new RspuRelationResponse();
        matchedBy.setRelationId("REL-002");
        matchedBy.setAnchorRspuId("RSPU-TABLE");

        when(rspuMapper.selectById(eq("RSPU-BED"))).thenReturn(rspu);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
        when(aiRecognitionMapper.selectList(any())).thenReturn(List.of());
        when(productStyleMatchMapper.selectByRspuId("RSPU-BED")).thenReturn(List.of());
        when(rspuRelationService.listByAnchor("RSPU-BED")).thenReturn(List.of(match));
        when(rspuRelationService.listByRelated("RSPU-BED")).thenReturn(List.of(matchedBy));

        ProductDetailResponse detail = productQueryService.getProductDetail("RSPU-BED");

        assertThat(detail.getOfficialMatches()).hasSize(1);
        assertThat(detail.getOfficialMatches().get(0).getRelatedRspuId()).isEqualTo("RSPU-MATTRESS");
        assertThat(detail.getMatchedBy()).hasSize(1);
        assertThat(detail.getMatchedBy().get(0).getAnchorRspuId()).isEqualTo("RSPU-TABLE");
    }

    @Test
    void getProductDetail_shouldThrowWhenNotFound() {
        when(rspuMapper.selectById(eq("RSPU-NOTEXIST"))).thenReturn(null);

        assertThatThrownBy(() -> productQueryService.getProductDetail("RSPU-NOTEXIST"))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateProduct_rejectsStaleEntryReviewBeforeWriting() {
        var product = new RspuMaster();
        var now = java.time.LocalDateTime.now();
        product.setUpdatedAt(now);
        when(rspuMapper.selectForUpdate("RSPU-TEST01")).thenReturn(product);
        var request = new ProductUpdateRequest();
        request.setExpectedUpdatedAt(now.minusSeconds(1));
        request.setProductName("旧名称");
        assertThatThrownBy(() -> productQueryService.updateProduct("RSPU-TEST01", request))
            .hasMessageContaining("商品已被修改");
        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
    }

    @Test
    void updateProduct_shouldUpdateFieldsAndRelations() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setPositioningLabel("OLD");
        rspu.setSceneTags("[]");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(dictService.listByType("style")).thenReturn(styleDicts());
        when(dictService.listByType("scene")).thenReturn(sceneDicts());
        when(dictService.listByType("material")).thenReturn(materialDicts());

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setPositioningLabel("MC");
        request.setColorPrimaryName("原木色");
        request.setMaterialTags(List.of("WO"));
        request.setSceneTags(List.of("LIVING"));
        sofaOptions(rspu, "A", "一字型");
        request.setSixDimTags(Map.of("A", "一字型"));
        request.setReferencePriceBand("mid");
        request.setRetailPrice(new java.math.BigDecimal("1999.00"));
        request.setWarrantyYears(3);
        request.setKeySpecs(Map.of("width", "80cm"));

        productQueryService.updateProduct("RSPU-TEST01", request);

        assertThat(rspu.getPositioningLabel()).isEqualTo("MC");
        assertThat(rspu.getColorPrimaryName()).isEqualTo("原木色");
        assertThat(rspu.getMaterialTags()).isEqualTo("[\"WO\"]");
        assertThat(rspu.getSceneTags()).isEqualTo("[\"LIVING\"]");
        assertThat(rspu.getSixDimTags()).isEqualTo("{\"A\":[\"SF-一字型\"]}");
        assertThat(rspu.getReferencePriceBand()).isEqualTo("mid");
        assertThat(rspu.getRetailPrice()).isEqualByComparingTo("1999.00");
        assertThat(rspu.getWarrantyYears()).isEqualTo(3);
        assertThat(rspu.getKeySpecs()).isEqualTo("{\"width\":\"80cm\"}");

        verify(associationHelper).replaceStyles(eq("RSPU-TEST01"), any(), isNull(), eq(false));
        verify(associationHelper).replaceScenes(eq("RSPU-TEST01"), any(), isNull(), eq(false));
        verify(auditLogService).logUpdate(eq("rspu_master"), eq("RSPU-TEST01"), any(), eq(rspu), eq("admin"));
    }

    @Test
    void updateProduct_shouldUpdateMultipleStylesWithFirstAsPrimary() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setPositioningLabel("OLD");
        rspu.setSceneTags("[]");

        com.rsdp.entity.CategoryDict cr = new com.rsdp.entity.CategoryDict();
        cr.setDictType("style");
        cr.setDictCode("CR");
        cr.setDictName("奶油风");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(dictService.listByType("style")).thenReturn(List.of(styleDicts().get(0), cr));

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setStyleCodes(List.of("MC", "CR"));

        productQueryService.updateProduct("RSPU-TEST01", request);

        // 首值为主风格写 positioning_label
        assertThat(rspu.getPositioningLabel()).isEqualTo("MC");

        // rspu_style 全量重写：MC 主、CR 辅（经 RspuAssociationHelper，4.3 批②）
        ArgumentCaptor<List<RspuStyle>> styleCaptor = ArgumentCaptor.forClass(List.class);
        verify(associationHelper).replaceStyles(eq("RSPU-TEST01"), styleCaptor.capture(), isNull(), eq(false));
        assertThat(styleCaptor.getValue().get(0).getStyleCode()).isEqualTo("MC");
        assertThat(styleCaptor.getValue().get(0).getIsPrimary()).isTrue();
        assertThat(styleCaptor.getValue().get(1).getStyleCode()).isEqualTo("CR");
        assertThat(styleCaptor.getValue().get(1).getIsPrimary()).isFalse();
    }


    @Test
    void updateProduct_shouldUpdateProductLevel() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setPositioningLabel("MC");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(dictService.listByType("factory_level")).thenReturn(factoryLevelDicts());

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setProductLevel("C");

        productQueryService.updateProduct("RSPU-TEST01", request);

        assertThat(rspu.getProductLevel()).isEqualTo("C");
    }

    @Test
    void updateProduct_shouldIgnoreNullFields() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setPositioningLabel("MC");
        rspu.setColorPrimaryName("原木色");
        rspu.setRetailPrice(new java.math.BigDecimal("1299.00"));

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setWarrantyYears(5);

        productQueryService.updateProduct("RSPU-TEST01", request);

        assertThat(rspu.getPositioningLabel()).isEqualTo("MC");
        assertThat(rspu.getColorPrimaryName()).isEqualTo("原木色");
        assertThat(rspu.getRetailPrice()).isEqualByComparingTo("1299.00");
        assertThat(rspu.getWarrantyYears()).isEqualTo(5);
    }

    @Test
    void updateProduct_shouldThrowWhenNotFound() {
        when(rspuMapper.selectForUpdate(eq("RSPU-NOTEXIST"))).thenReturn(null);

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setColorPrimaryName("黑色");

        assertThatThrownBy(() -> productQueryService.updateProduct("RSPU-NOTEXIST", request))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateProduct_shouldRejectInvalidPositioningLabel() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setPositioningLabel("MC");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(dictService.listByType("style")).thenReturn(styleDicts());

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setPositioningLabel("INVALID");

        assertThatThrownBy(() -> productQueryService.updateProduct("RSPU-TEST01", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("风格不存在");
    }

    @Test
    void updateProduct_shouldRejectInvalidSceneTag() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setPositioningLabel("MC");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(dictService.listByType("scene")).thenReturn(sceneDicts());

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setSceneTags(List.of("INVALID"));

        assertThatThrownBy(() -> productQueryService.updateProduct("RSPU-TEST01", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("场景标签不存在");
    }

    @Test
    void updateProduct_shouldNormalizeStyleCodeToUpperCase() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setPositioningLabel("OLD");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(dictService.listByType("style")).thenReturn(styleDicts());

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setPositioningLabel("mc");

        productQueryService.updateProduct("RSPU-TEST01", request);

        assertThat(rspu.getPositioningLabel()).isEqualTo("MC");
        verify(associationHelper).replaceStyles(eq("RSPU-TEST01"), any(), isNull(), eq(false));
    }

    @Test
    void deleteProduct_shouldSoftDeleteAndPublishEvent() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setStatus("active");

        when(rspuMapper.selectById(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(rspuMapper.deleteById(eq("RSPU-TEST01"))).thenReturn(1);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        productQueryService.deleteProduct("RSPU-TEST01");

        verify(rspuMapper).deleteById("RSPU-TEST01");
        // 级联：变体/报价/图片/搭配关系软删，风格/场景关联行物理删除
        verify(rspuVariantMapper).delete(any());
        verify(rskuSupplyMapper).delete(any());
        verify(imageAssetsMapper).delete(any());
        verify(rspuRelationMapper).delete(any());
        verify(rspuStyleMapper).delete(any());
        verify(rspuSceneMapper).delete(any());
        verify(auditLogService).logDelete(eq("rspu_master"), eq("RSPU-TEST01"), any(), eq("admin"));

        ArgumentCaptor<RspuDeletedEvent> eventCaptor = ArgumentCaptor.forClass(RspuDeletedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getRspuId()).isEqualTo("RSPU-TEST01");
        assertThat(eventCaptor.getValue().getImageIds()).isEmpty();
    }

    @Test
    void deleteProduct_shouldPublishEventWithImageIds() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setStatus("active");

        ImageAssets image = new ImageAssets();
        image.setImageId("IMG-01");

        when(rspuMapper.selectById(eq("RSPU-TEST01"))).thenReturn(rspu);
        when(rspuMapper.deleteById(eq("RSPU-TEST01"))).thenReturn(1);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of(image));

        productQueryService.deleteProduct("RSPU-TEST01");

        verify(rspuMapper).deleteById("RSPU-TEST01");

        ArgumentCaptor<RspuDeletedEvent> eventCaptor = ArgumentCaptor.forClass(RspuDeletedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getRspuId()).isEqualTo("RSPU-TEST01");
        assertThat(eventCaptor.getValue().getImageIds()).containsExactly("IMG-01");
    }

    @Test
    void deleteProduct_shouldThrowWhenNotFound() {
        when(rspuMapper.selectById(eq("RSPU-NOTEXIST"))).thenReturn(null);

        assertThatThrownBy(() -> productQueryService.deleteProduct("RSPU-NOTEXIST"))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void restoreProduct_shouldRestoreCascadeSoftDeletedRows() {
        RspuMaster deleted = new RspuMaster();
        deleted.setRspuId("RSPU-DEL01");
        deleted.setDeletedAt(java.time.LocalDateTime.now());
        when(rspuMapper.selectAnyById("RSPU-DEL01")).thenReturn(deleted);

        productQueryService.restoreProduct("RSPU-DEL01");

        var restore = org.mockito.Mockito.inOrder(rspuVariantMapper, rskuSupplyMapper, rspuMapper);
        restore.verify(rspuVariantMapper).restoreByRspuId("RSPU-DEL01");
        restore.verify(rskuSupplyMapper).restoreByRspuId("RSPU-DEL01");
        restore.verify(rspuMapper).restoreById("RSPU-DEL01");
        verify(imageAssetsMapper).restoreByRspuId("RSPU-DEL01");
        verify(rspuRelationMapper).restoreByRspuId("RSPU-DEL01");
        verify(auditLogService).logUpdate(eq("rspu_master"), eq("RSPU-DEL01"), any(), any(), any());
    }

    @Test
    void restoreProduct_shouldRejectWhenNotDeleted() {
        RspuMaster active = new RspuMaster();
        active.setRspuId("RSPU-ACT01");
        when(rspuMapper.selectAnyById("RSPU-ACT01")).thenReturn(active);

        assertThatThrownBy(() -> productQueryService.restoreProduct("RSPU-ACT01"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("无需恢复");
    }

    @Test
    void restoreProduct_shouldThrowWhenNotFound() {
        when(rspuMapper.selectAnyById("RSPU-NOTEXIST")).thenReturn(null);

        assertThatThrownBy(() -> productQueryService.restoreProduct("RSPU-NOTEXIST"))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void permanentDeleteProduct_shouldPhysicallyDeleteAndPublishEvent() {
        RspuMaster deleted = new RspuMaster();
        deleted.setRspuId("RSPU-DEL01");
        deleted.setDeletedAt(java.time.LocalDateTime.now());
        ImageAssets image = new ImageAssets();
        image.setImageId("IMG-01");
        image.setStoragePath("images/IMG-01.jpg");
        when(rspuMapper.selectAnyById("RSPU-DEL01")).thenReturn(deleted);
        when(imageAssetsMapper.selectAnyByRspuId("RSPU-DEL01")).thenReturn(List.of(image));
        when(productPurgeMapper.countSchemeItemRefs("RSPU-DEL01")).thenReturn(0L);

        productQueryService.permanentDeleteProduct("RSPU-DEL01");

        // 外键依赖顺序：导入引用置空 → AI 识别 → 弱引用表 → 变体/RSKU 子表 → 图片/RSKU/变体 → 主表
        verify(productPurgeMapper).nullifyImportRowRspuRefs("RSPU-DEL01");
        verify(productPurgeMapper).nullifyImportRowVariantRefs("RSPU-DEL01");
        verify(productPurgeMapper).deleteSupplierProductRefs("RSPU-DEL01");
        verify(productPurgeMapper).deleteAiRecognitions("RSPU-DEL01");
        verify(productPurgeMapper).deleteCollectionItems("RSPU-DEL01");
        verify(productPurgeMapper).deleteSchemeCandidates("RSPU-DEL01");
        verify(productPurgeMapper).deleteDuplicateSuspects("RSPU-DEL01");
        verify(productPurgeMapper).deletePriceHistory("RSPU-DEL01");
        verify(productPurgeMapper).deleteVariantCodeCounter("RSPU-DEL01");
        verify(imageAssetsMapper).physicalDeleteByRspuId("RSPU-DEL01");
        verify(rskuSupplyMapper).physicalDeleteByRspuId("RSPU-DEL01");
        verify(rspuVariantMapper).physicalDeleteByRspuId("RSPU-DEL01");
        verify(rspuRelationMapper).physicalDeleteByRspuId("RSPU-DEL01");
        verify(rspuStyleMapper).delete(any());
        verify(rspuSceneMapper).delete(any());
        verify(productStyleMatchMapper).delete(any());
        verify(rspuFactoryMappingMapper).delete(any());
        verify(userFavoriteMapper).delete(any());
        verify(rspuMapper).physicalDeleteById("RSPU-DEL01");
        verify(auditLogService).logDelete(eq("rspu_master"), eq("RSPU-DEL01"), any(), any());
        // 向量清理走既有删除事件（幂等补刀）；存储文件删除挂在事务 afterCommit，单测无活跃事务不触发
        ArgumentCaptor<RspuDeletedEvent> eventCaptor = ArgumentCaptor.forClass(RspuDeletedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getImageIds()).containsExactly("IMG-01");
    }

    @Test
    void permanentDeleteProduct_shouldRejectWhenReferencedBySchemeItems() {
        RspuMaster deleted = new RspuMaster();
        deleted.setRspuId("RSPU-DEL01");
        deleted.setDeletedAt(java.time.LocalDateTime.now());
        when(rspuMapper.selectAnyById("RSPU-DEL01")).thenReturn(deleted);
        when(imageAssetsMapper.selectAnyByRspuId("RSPU-DEL01")).thenReturn(List.of());
        when(productPurgeMapper.countSchemeItemRefs("RSPU-DEL01")).thenReturn(2L);
        // 混合场景：一个使用中方案 + 一个已软删方案
        SchemeRefInfo inUse = new SchemeRefInfo();
        inUse.setSchemeId("SCHEME-A");
        inUse.setSchemeName("客厅方案");
        inUse.setInUse(true);
        SchemeRefInfo softDeleted = new SchemeRefInfo();
        softDeleted.setSchemeId("SCHEME-B");
        softDeleted.setSchemeName("测试3");
        softDeleted.setInUse(false);
        when(productPurgeMapper.listSchemeRefsByRspu("RSPU-DEL01")).thenReturn(List.of(inUse, softDeleted));

        assertThatThrownBy(() -> productQueryService.permanentDeleteProduct("RSPU-DEL01"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("引用方案：「客厅方案」（使用中）、「测试3」（已删除，可在方案回收站彻底删除）")
            .hasMessageContaining("使用中方案请先删除方案或移除明细");
        // 任何物理删除都不应发生
        verify(rspuMapper, never()).physicalDeleteById(any());
    }

    @Test
    void permanentDeleteProduct_shouldOmitInUseHintWhenAllRefSchemesDeleted() {
        RspuMaster deleted = new RspuMaster();
        deleted.setRspuId("RSPU-DEL01");
        deleted.setDeletedAt(java.time.LocalDateTime.now());
        when(rspuMapper.selectAnyById("RSPU-DEL01")).thenReturn(deleted);
        when(imageAssetsMapper.selectAnyByRspuId("RSPU-DEL01")).thenReturn(List.of());
        when(productPurgeMapper.countSchemeItemRefs("RSPU-DEL01")).thenReturn(1L);
        // 全部为已软删方案：引导到方案回收站彻底删除，不出现"使用中方案"提示
        SchemeRefInfo softDeleted = new SchemeRefInfo();
        softDeleted.setSchemeId("SCHEME-B");
        softDeleted.setSchemeName("测试3");
        softDeleted.setInUse(false);
        when(productPurgeMapper.listSchemeRefsByRspu("RSPU-DEL01")).thenReturn(List.of(softDeleted));

        assertThatThrownBy(() -> productQueryService.permanentDeleteProduct("RSPU-DEL01"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("「测试3」（已删除，可在方案回收站彻底删除）")
            .hasMessageNotContaining("使用中");
        verify(rspuMapper, never()).physicalDeleteById(any());
    }

    @Test
    void permanentDeleteProduct_shouldRejectWhenNotInRecycleBin() {
        RspuMaster active = new RspuMaster();
        active.setRspuId("RSPU-ACT01");
        when(rspuMapper.selectAnyById("RSPU-ACT01")).thenReturn(active);

        assertThatThrownBy(() -> productQueryService.permanentDeleteProduct("RSPU-ACT01"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("仅回收站");
    }

    @Test
    void batchDeleteProducts_shouldReturnPartialFailures() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-OK01");
        rspu.setStatus("active");

        when(rspuMapper.selectById(eq("RSPU-OK01"))).thenReturn(rspu);
        when(rspuMapper.deleteById(eq("RSPU-OK01"))).thenReturn(1);
        when(rspuMapper.selectById(eq("RSPU-MISSING"))).thenReturn(null);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        var result = productQueryService.batchDeleteProducts(List.of("RSPU-OK01", "RSPU-MISSING"));

        assertThat(result.getDeletedCount()).isEqualTo(1);
        assertThat(result.getFailedCount()).isEqualTo(1);
        assertThat(result.getFailures()).hasSize(1);
        assertThat(result.getFailures().get(0).getRspuId()).isEqualTo("RSPU-MISSING");
        // 失败项不影响成功项：成功产品仍完成软删与事件发布
        verify(rspuMapper).deleteById("RSPU-OK01");
        verify(eventPublisher).publishEvent(any(RspuDeletedEvent.class));
    }

    @Test
    void batchDeleteProducts_shouldRejectBlankId() {
        var result = productQueryService.batchDeleteProducts(List.of("  "));

        assertThat(result.getDeletedCount()).isZero();
        assertThat(result.getFailedCount()).isEqualTo(1);
        assertThat(result.getFailures().get(0).getReason()).contains("不能为空");
    }

    @Test
    void batchDeleteProducts_shouldContinueWhenOneDeleteThrows() {
        RspuMaster rspu1 = new RspuMaster();
        rspu1.setRspuId("RSPU-FAIL01");
        RspuMaster rspu2 = new RspuMaster();
        rspu2.setRspuId("RSPU-OK02");

        when(rspuMapper.selectById(eq("RSPU-FAIL01"))).thenReturn(rspu1);
        when(rspuMapper.selectById(eq("RSPU-OK02"))).thenReturn(rspu2);
        when(rspuMapper.deleteById(eq("RSPU-FAIL01"))).thenReturn(0); // 已被删除，触发异常
        when(rspuMapper.deleteById(eq("RSPU-OK02"))).thenReturn(1);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        var result = productQueryService.batchDeleteProducts(List.of("RSPU-FAIL01", "RSPU-OK02"));

        assertThat(result.getDeletedCount()).isEqualTo(1);
        assertThat(result.getFailedCount()).isEqualTo(1);
        verify(rspuMapper).deleteById("RSPU-OK02");
    }

    @Test
    void listProducts_viewModeOwn_shouldReturnOnlyOwnProducts() {
        authenticateFactoryAdmin("factory");
        when(userFactoryService.getFactoryCodesByUsername("factory")).thenReturn(List.of("F001"));

        ProductListRequest request = new ProductListRequest();
        request.setViewMode("own");

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-OWN01");
        rspu.setCategoryCode("FS");
        rspu.setPositioningLabel("MC");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows()).hasSize(1);
        assertThat(result.getRows().get(0).getRspuId()).isEqualTo("RSPU-OWN01");
        // V28/INTEG-001：工厂账号 own 视图委托可见性收口（自家 ∪ 放行 − 黑名单）
        verify(catalogVisibilityService).applyProductVisibility(any(), eq(List.of("F001")), eq(false));
    }

    @Test
    void listProducts_viewModeFull_shouldDelegateToCatalogVisibility() {
        authenticateFactoryAdmin("factory");
        when(userFactoryService.getFactoryCodesByUsername("factory")).thenReturn(List.of("F001"));

        SysUser user = new SysUser();
        user.setUsername("factory");
        user.setViewFullCatalog(true);
        when(sysUserMapper.selectByUsername("factory")).thenReturn(user);
        // V28/INTEG-001：全库资格 = 用户级开关 且 厂级公共库开关开
        when(catalogVisibilityService.isPublicCatalogEnabled(List.of("F001"))).thenReturn(true);

        ProductListRequest request = new ProductListRequest();
        request.setViewMode("full");
        request.setSize(10L);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-UNCOVERED");
        rspu.setCategoryCode("FS");
        rspu.setPositioningLabel("BA");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows()).hasSize(1);
        // 全库视图委托可见性收口（全量 − 黑名单），不再拉全量候选进 JVM
        verify(rspuMapper, never()).selectList(any());
        verify(catalogVisibilityService).applyProductVisibility(any(), eq(List.of("F001")), eq(true));
    }

    @Test
    void listProducts_viewModeFull_factoryToggleOff_shouldFallbackToOwn() {
        // V28/INTEG-001：用户级开关开但厂级公共库开关关，同样回退 own 视图
        authenticateFactoryAdmin("factory");
        when(userFactoryService.getFactoryCodesByUsername("factory")).thenReturn(List.of("F001"));

        SysUser user = new SysUser();
        user.setUsername("factory");
        user.setViewFullCatalog(true);
        when(sysUserMapper.selectByUsername("factory")).thenReturn(user);
        when(catalogVisibilityService.isPublicCatalogEnabled(List.of("F001"))).thenReturn(false);

        ProductListRequest request = new ProductListRequest();
        request.setViewMode("full");
        request.setSize(10L);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-OWN01");
        rspu.setCategoryCode("FS");
        rspu.setPositioningLabel("MC");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows()).hasSize(1);
        verify(catalogVisibilityService).applyProductVisibility(any(), eq(List.of("F001")), eq(false));
    }

    @Test
    void listProducts_viewModeFull_withoutViewFullCatalog_shouldFallbackToOwn() {
        // 口径（决策点①）：未开启 view_full_catalog 的工厂账号请求 full，服务端强制回退 own 视图
        authenticateFactoryAdmin("factory");
        when(userFactoryService.getFactoryCodesByUsername("factory")).thenReturn(List.of("F001"));

        SysUser user = new SysUser();
        user.setUsername("factory");
        user.setViewFullCatalog(false);
        when(sysUserMapper.selectByUsername("factory")).thenReturn(user);

        ProductListRequest request = new ProductListRequest();
        request.setViewMode("full");
        request.setSize(10L);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-OWN01");
        rspu.setCategoryCode("FS");
        rspu.setPositioningLabel("MC");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows()).hasSize(1);
        // 回退 own：委托可见性收口（非全库资格），不走全库过滤
        verify(catalogVisibilityService).applyProductVisibility(any(), eq(List.of("F001")), eq(false));
    }

    @Test
    void listProducts_viewModeFull_forPlatformStaff_shouldKeepFullCatalog() {
        // 平台员工（ADMIN）请求 full 不受 view_full_catalog 开关影响，始终保留全库视图
        ProductListRequest request = new ProductListRequest();
        request.setViewMode("full");
        request.setSize(10L);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setCategoryCode("FS");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows()).hasSize(1);
        // 平台员工不回退 own：不查询自有 RSKU 候选
        verify(rskuSupplyMapper, never()).selectObjs(any());
    }

    @Test
    void updateProduct_nonOwnerFactoryAdmin_shouldThrow() {
        authenticateFactoryAdmin("factory");

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-OTHER");
        rspu.setPositioningLabel("MC");

        when(rspuMapper.selectForUpdate(eq("RSPU-OTHER"))).thenReturn(rspu);
        // INTEG-001：维护权改按录入归属（谁录入谁负责）
        doThrow(new BusinessException("只能维护本厂录入的产品"))
            .when(dataScopeHelper).assertCanManageRspu(rspu);

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setColorPrimaryName("黑色");

        assertThatThrownBy(() -> productQueryService.updateProduct("RSPU-OTHER", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("只能维护本厂录入的产品");
    }

    @Test
    void listProducts_recycledTab_shouldQuerySoftDeleted() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setStatusTab("recycled");

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-DELETED");
        rspu.setCategoryCode("FS");
        rspu.setStatus("active");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectRecycledPage(any(Page.class))).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getRows()).hasSize(1);
        assertThat(result.getRows().get(0).getRspuId()).isEqualTo("RSPU-DELETED");
        verify(rspuMapper).selectRecycledPage(any(Page.class));
        verify(rspuMapper, times(0)).selectPage(any(Page.class), any());
    }

    @Test
    void listProducts_rspuCodeAndSupplierCode_shouldAppendConditions() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setRspuCode("FS-MC");
        request.setSupplierCode("A004");
        request.setCreatedFrom("2026-07-01");
        request.setCreatedTo("2026-07-29");

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment();
        assertThat(sqlSegment).contains("rspu_code");
        assertThat(sqlSegment).contains("rsku_supply");
        assertThat(sqlSegment).contains("created_at");
    }

    @Test
    void listProducts_statusTabWarehouse_shouldFilterNonActive() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setStatusTab("warehouse");

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("status");
    }

    @Test
    void statusCounts_shouldReturnCountsPerTab() {
        ProductListRequest request = new ProductListRequest();

        when(rspuMapper.selectCount(any())).thenReturn(5L, 2L);
        when(rspuMapper.selectRecycledCount()).thenReturn(3L);

        com.rsdp.dto.response.ProductStatusCountsResponse counts = productQueryService.statusCounts(request);

        assertThat(counts.getOnSale()).isEqualTo(5L);
        assertThat(counts.getInWarehouse()).isEqualTo(2L);
        assertThat(counts.getSoldOut()).isZero();
        assertThat(counts.getRecycled()).isEqualTo(3L);
        verify(rspuMapper, times(2)).selectCount(any());
    }

    @Test
    void updateProduct_shouldUpdateStatus() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setStatus("active");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setStatus("inactive");

        productQueryService.updateProduct("RSPU-TEST01", request);

        assertThat(rspu.getStatus()).isEqualTo("inactive");
        verify(rspuMapper).updateById(rspu);
    }

    @Test
    void updateProduct_shouldRejectInvalidStatus() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);

        ProductUpdateRequest request = new ProductUpdateRequest();
        request.setStatus("deleted");

        assertThatThrownBy(() -> productQueryService.updateProduct("RSPU-TEST01", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("非法的销售状态");
    }

    @Test
    void listProducts_admin_shouldExposeMinFactoryPrice() {
        // 默认安全上下文为 ADMIN（@BeforeEach），平台运营可见最低出厂价
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setCategoryCode("FS");
        rspu.setStatus("active");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        RspuPriceSummary summary = new RspuPriceSummary();
        summary.setRspuId("RSPU-TEST01");
        summary.setMinFactoryPrice(new java.math.BigDecimal("800.00"));
        summary.setActiveRskuCount(1);
        when(rspuPriceSummaryService.batchSummaries(List.of("RSPU-TEST01")))
            .thenReturn(Map.of("RSPU-TEST01", summary));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows().get(0).getMinFactoryPrice())
            .isEqualByComparingTo("800.00");
    }

    @Test
    void listProducts_designer_shouldMaskMinFactoryPriceAndSkipPriceQuery() {
        authenticateWithRoles("designer", "DESIGNER");
        when(userFactoryService.getFactoryCodesByUsername("designer")).thenReturn(List.of());

        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setCategoryCode("FS");
        rspu.setStatus("active");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        // 非平台员工：最低出厂价掩码为 null，且不发起价格投影查询（出厂价泄露封堵口径）
        assertThat(result.getRows().get(0).getMinFactoryPrice()).isNull();
        verify(rspuPriceSummaryService, never()).batchSummaries(anyList());
    }

    @Test
    void listProducts_user_shouldMaskMinFactoryPrice() {
        authenticateWithRoles("user", "USER");
        when(userFactoryService.getFactoryCodesByUsername("user")).thenReturn(List.of());

        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setCategoryCode("FS");
        rspu.setStatus("active");

        Page<RspuMaster> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(rspu));

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        PageResult<ProductSummaryResponse> result = productQueryService.listProducts(request);

        assertThat(result.getRows().get(0).getMinFactoryPrice()).isNull();
        // 非平台员工不发起最低出厂价查询：仅 1 次工厂代码聚合查询，且无 factory_price 条件
        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<com.rsdp.entity.RskuSupply>> captor =
            ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rskuSupplyMapper, times(1)).selectList(captor.capture());
        assertThat(captor.getValue().getSqlSegment()).doesNotContain("factory_price");
    }

    @Test
    void emptySixDimChangesDoNotBlockFutureRecognition() {
        var request = new ProductUpdateRequest();
        request.setSixDimTagChanges(Map.of());
        List<String> pointers = ProductEditor.collectManuallyEditedPointers(request);
        assertThat(pointers).doesNotContain("/sixDimTags");
    }

    @Test
    void updateSixDimTag_shouldUpdateSingleDimPreservingOthers() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setSixDimTags("{\"A\":\"SF-一字型\",\"C\":\"SF-宽厚扶手\"}");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);

        sofaOptions(rspu, "B", "分段靠包", "高靠背");
        productQueryService.updateSixDimTag("RSPU-TEST01", "B", List.of("SF-分段靠包", "SF-高靠背", "SF-分段靠包"));

        assertThat(com.rsdp.util.ManualOverrideFields.activePointers(rspu.getManualOverrideFields()))
            .containsExactly("/sixDimTags/B");
        // 只改 B 维，A/C 两维原样保留（单字段 PATCH 消除整对象读-改-写竞态）
        assertThat(rspu.getSixDimTags()).isEqualTo("{\"A\":[\"SF-一字型\"],\"C\":[\"SF-宽厚扶手\"],\"B\":[\"SF-分段靠包\",\"SF-高靠背\"]}");
        verify(rspuMapper).updateById(rspu);
        verify(auditLogService).logUpdate(eq("rspu_master"), eq("RSPU-TEST01"), any(), eq(rspu), eq("admin"));
    }

    @Test
    void partitionPatchChecksTheOtherStoredDimensionAndClearingRemovesTheWarning() {
        var product = new RspuMaster();
        product.setRspuId("RSPU-TEST01");
        product.setCategoryCode("PD");
        product.setSixDimTags("{\"A\":\"PD-单片直立\"}");
        when(rspuMapper.selectForUpdate("RSPU-TEST01")).thenReturn(product);
        var connector = new com.rsdp.entity.CategoryDict();
        connector.setParentCode("PD");
        connector.setDictCode("PD-片间铰链");
        connector.setDictName("片间铰链");
        when(dictService.listByType("six_dim_C")).thenReturn(List.of(connector));
        assertThat(productQueryService.updateSixDimTag("RSPU-TEST01", "C", List.of("片间铰链")))
            .contains("单片直立", "片间铰链");
        assertThat(product.getSixDimTags()).contains("PD-单片直立", "PD-片间铰链");
        assertThat(productQueryService.updateSixDimTag("RSPU-TEST01", "A", List.of())).isNull();
        assertThat(product.getSixDimTags()).doesNotContain("单片直立").contains("PD-片间铰链");
    }

    @Test
    void updateSixDimTag_shouldNormalizeLowerCaseDimKey() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);

        sofaOptions(rspu, "A", "一字型");
        productQueryService.updateSixDimTag("RSPU-TEST01", "a", List.of("SF-一字型"));

        assertThat(rspu.getSixDimTags()).isEqualTo("{\"A\":[\"SF-一字型\"]}");
    }

    @Test
    void updateSixDimTag_shouldRejectInvalidDimKey() {
        assertThatThrownBy(() -> productQueryService.updateSixDimTag("RSPU-TEST01", "Z", List.of("任意值")))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("非法的六维维度键");
        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
    }

    @Test
    void updateSixDimTag_shouldClearDimWhenValueNull() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-TEST01");
        rspu.setSixDimTags("{\"A\":\"SF-一字型\",\"C\":\"SF-宽厚扶手\"}");

        when(rspuMapper.selectForUpdate(eq("RSPU-TEST01"))).thenReturn(rspu);

        productQueryService.updateSixDimTag("RSPU-TEST01", "C", null);

        // value=null 表示清除该维度，其余维度保留
        assertThat(rspu.getSixDimTags()).isEqualTo("{\"A\":[\"SF-一字型\"]}");
        verify(rspuMapper).updateById(rspu);
    }

    @Test
    void updateSixDimTag_shouldThrowWhenNotFound() {
        when(rspuMapper.selectForUpdate(eq("RSPU-NOTEXIST"))).thenReturn(null);

        assertThatThrownBy(() -> productQueryService.updateSixDimTag("RSPU-NOTEXIST", "A", List.of("SF-一字型")))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void listProducts_priceRangeAsPlatformStaff_shouldFilterByPriceSummarySubquery() {
        // 默认安全上下文为 ADMIN（@BeforeEach），平台员工按价格投影表最低出厂价筛选
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setPriceMin(new java.math.BigDecimal("100"));
        request.setPriceMax(new java.math.BigDecimal("500"));

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment();
        assertThat(sqlSegment).contains("rspu_price_summary");
        assertThat(sqlSegment).contains("min_factory_price");
        assertThat(sqlSegment).doesNotContain("retail_price");
    }

    @Test
    void listProducts_priceRangeAsDesigner_shouldFilterByRetailPrice() {
        // 非平台员工按零售参考价筛选，不触碰价格投影表
        authenticateWithRoles("designer", "DESIGNER");
        when(userFactoryService.getFactoryCodesByUsername("designer")).thenReturn(List.of());

        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setPriceMin(new java.math.BigDecimal("100"));

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment();
        assertThat(sqlSegment).contains("entry_catalog_sale", "ELSE retail_price END) >=");
        assertThat(sqlSegment).doesNotContain("rspu_price_summary");
    }

    @Test
    void listProducts_withoutPriceRange_shouldNotAppendPriceCondition() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        assertThat(captor.getValue().getSqlSegment())
            .doesNotContain("retail_price")
            .doesNotContain("min_factory_price");
    }

    @Test
    void listProducts_priceSortAsPlatformStaff_shouldOrderByMinFactoryPriceNullsLast() {
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setSort("price_desc");

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        String customSql = captor.getValue().getCustomSqlSegment();
        assertThat(customSql).contains("ORDER BY");
        assertThat(customSql).contains("min_factory_price");
        assertThat(customSql).contains("DESC NULLS LAST");
        assertThat(customSql).contains("created_at DESC");
    }

    @Test
    void listProducts_priceSortAsDesigner_shouldOrderByRetailPriceNullsLast() {
        authenticateWithRoles("designer", "DESIGNER");
        when(userFactoryService.getFactoryCodesByUsername("designer")).thenReturn(List.of());

        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);
        request.setSort("price_asc");

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        String customSql = captor.getValue().getCustomSqlSegment();
        assertThat(customSql).contains("entry_catalog_sale", "ELSE retail_price END) ASC NULLS LAST");
        assertThat(customSql).doesNotContain("rspu_price_summary");
    }

    @Test
    void listProducts_defaultSort_shouldKeepCreatedAtDesc() {
        // 不传 sort：行为与现状一致（created_at DESC），不追加 NULLS LAST
        ProductListRequest request = new ProductListRequest();
        request.setPage(1L);
        request.setSize(10L);

        Page<RspuMaster> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());

        when(rspuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        productQueryService.listProducts(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<RspuMaster>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(rspuMapper).selectPage(any(Page.class), captor.capture());
        String customSql = captor.getValue().getCustomSqlSegment();
        assertThat(customSql).contains("created_at");
        assertThat(customSql).doesNotContain("NULLS LAST");
    }

    private void authenticateWithRoles(String username, String... roles) {
        SecurityContextHolder.clearContext();
        var user = User.withUsername(username).password("").roles(roles).build();
        var auth = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void authenticateFactoryAdmin(String username) {        SecurityContextHolder.clearContext();
        var user = User.withUsername(username).password("").roles("FACTORY_ADMIN").build();
        var auth = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
