package com.rsdp.service.scheme;

import com.rsdp.service.dictionary.TemplateTagService;
import com.rsdp.service.quote.QuoteService;
import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.common.PageResult;
import com.rsdp.dto.request.CopyFromTemplateRequest;
import com.rsdp.dto.request.QuoteItemRequest;
import com.rsdp.dto.request.SaveCanvasLayoutRequest;
import com.rsdp.dto.request.SchemeCreateRequest;
import com.rsdp.dto.request.SchemeItemRequest;
import com.rsdp.dto.request.SchemeTemplateRequest;
import com.rsdp.dto.request.SchemeUpdateRequest;
import com.rsdp.dto.response.CopyFromTemplateResponse;
import com.rsdp.dto.response.QuoteResponse;
import com.rsdp.dto.response.SchemeItemResponse;
import com.rsdp.dto.response.SchemeResponse;
import com.rsdp.dto.response.SchemeSummaryResponse;
import com.rsdp.entity.FactoryMaster;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.Project;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SchemeItem;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.FactoryMasterMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.CategoryDictMapper;
import com.rsdp.mapper.DesignOrderMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.SchemeItemMapper;
import com.rsdp.mapper.SchemeMapper;
import com.rsdp.security.datascope.DataScopeHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link SchemeService} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
class SchemeServiceTest {

    @Mock
    private SchemeMapper schemeMapper;

    @Mock
    private SchemeItemMapper schemeItemMapper;

    @Mock
    private DesignOrderMapper designOrderMapper;

    @Mock
    private RskuSupplyMapper rskuSupplyMapper;

    @Mock
    private RspuMapper rspuMapper;

    @Mock
    private FactoryMasterMapper factoryMasterMapper;

    @Mock
    private ImageAssetsMapper imageAssetsMapper;

    @Mock
    private QuoteService quoteService;

    @Mock
    private DataScopeHelper dataScopeHelper;

    @Mock
    private ProjectService projectService;

    @Mock
    private TemplateTagService templateTagService;

    @Mock
    private RspuSceneMapper rspuSceneMapper;

    @Mock
    private CategoryDictMapper categoryDictMapper;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private SchemeSalePriceService schemeSalePriceService;

    private SchemeService schemeService;

    @BeforeEach
    void setUp() {
        var schemeSnapshots = new SchemeSnapshots(objectMapper);
        var schemePresentation = new SchemePresentation(schemeMapper, schemeItemMapper, rspuSceneMapper,
            categoryDictMapper, rskuSupplyMapper, rspuMapper, factoryMasterMapper, imageAssetsMapper,
            dataScopeHelper, schemeSalePriceService, schemeSnapshots);
        var schemeLayout = new SchemeLayout(schemeMapper, schemeItemMapper, objectMapper, auditLogService,
            schemePresentation, schemeSnapshots);
        var schemeQuotes = new SchemeQuotes(schemeMapper, schemeItemMapper, rskuSupplyMapper, rspuMapper,
            quoteService, dataScopeHelper, schemePresentation);
        var schemeTemplates = new SchemeTemplates(schemeMapper, schemeItemMapper, rskuSupplyMapper, rspuMapper,
            dataScopeHelper, projectService, templateTagService, auditLogService, schemePresentation,
            schemeSnapshots);
        schemeService = new SchemeService(schemeMapper, schemeItemMapper, designOrderMapper, rskuSupplyMapper,
            dataScopeHelper, projectService, schemeSalePriceService, auditLogService, schemeLayout,
            schemePresentation, schemeQuotes, schemeTemplates);
        lenient().when(dataScopeHelper.canAccessRskuFactory(any())).thenReturn(true);
        lenient().when(dataScopeHelper.canAccessFactory(any())).thenReturn(true);
        lenient().when(dataScopeHelper.canViewFactoryPrice(any())).thenReturn(true);
        // 售价合计服务默认返回空/0，具体用例按需覆盖存根
        lenient().when(schemeSalePriceService.batchTotalSalePrices(any())).thenReturn(Map.of());
        lenient().when(schemeSalePriceService.sumItemsSalePrice(any(), any(), any(), any())).thenReturn(BigDecimal.ZERO);
        var user = User.withUsername("testuser").password("").authorities("ROLE_DESIGNER", "scheme:read", "scheme:create", "scheme:update", "scheme:delete").build();
        var auth = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /**
     * 以指定角色重新认证当前用户（仿 ProductQueryServiceTest 范式），
     * 用于覆盖 setUp 默认的 DESIGNER 身份。
     */
    private void authenticateWithRoles(String username, String... roles) {
        SecurityContextHolder.clearContext();
        var user = User.withUsername(username).password("").roles(roles).build();
        var auth = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void pricesReadDistinctIdsOnceAndKeepMissingAndHiddenRowsOutOfChanges() {
        var first = new RskuSupply();
        first.setRskuId("S1");
        var second = new RskuSupply();
        second.setRskuId("S2");
        when(rskuSupplyMapper.selectBatchIds(List.of("S1", "S2", "missing")))
            .thenReturn(List.of(second, first));
        var supplies = SchemePrices.supplies(rskuSupplyMapper, List.of("S1", "S2", "S1", "missing"));
        assertThat(supplies.get("S1")).isSameAs(first);
        assertThat(supplies.get("S2")).isSameAs(second);
        assertThat(supplies).doesNotContainKey("missing");
        verify(rskuSupplyMapper).selectBatchIds(any());
        verify(rskuSupplyMapper, never()).selectById(anyString());

        var a = new com.rsdp.dto.response.PriceChangeResponse();
        var b = new com.rsdp.dto.response.PriceChangeResponse();
        a.setRspuId("P1");
        b.setRspuId("P1");
        var product = new RspuMaster();
        product.setRspuId("P1");
        product.setPositioningLabel("办公");
        when(rspuMapper.selectBatchIds(List.of("P1"))).thenReturn(List.of(product));
        SchemePrices.fillNames(rspuMapper, List.of());
        SchemePrices.fillNames(rspuMapper, List.of(a, b));
        assertThat(a.getRspuName()).isEqualTo("办公");
        assertThat(b.getRspuName()).isEqualTo("办公");
        verify(rspuMapper).selectBatchIds(any());
    }

    @Test
    void createScheme_shouldSaveAndComputeSummary() {
        SchemeItemRequest itemRequest = new SchemeItemRequest();
        itemRequest.setRspuId("RSPU-001");
        itemRequest.setRskuId("RSKU-001");
        itemRequest.setQuantity(2);

        SchemeCreateRequest request = new SchemeCreateRequest();
        request.setSchemeName("客厅搭配方案");
        request.setItems(List.of(itemRequest));

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        rsku.setFactoryPrice(new BigDecimal("2500"));
        rsku.setLeadTimeDays(25);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("中古风");

        FactoryMaster factory = new FactoryMaster();
        factory.setFactoryCode("F001");
        factory.setFactoryName("测试工厂");

        SchemeItem savedItem = new SchemeItem();
        savedItem.setSchemeItemId(1L);
        savedItem.setSchemeId("SCHEME-001");
        savedItem.setRspuId("RSPU-001");
        savedItem.setRskuId("RSKU-001");
        savedItem.setFactoryCode("F001");
        savedItem.setFactoryPrice(new BigDecimal("2500"));
        savedItem.setQuantity(2);

        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of(rsku));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of(rsku));
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(savedItem));
        when(schemeMapper.selectById(any())).thenReturn(new Scheme());
        when(schemeMapper.selectCount(any())).thenReturn(0L);

        SchemeResponse response = schemeService.createScheme(request);

        assertThat(response).isNotNull();
        assertThat(response.getItems()).hasSize(1);
        assertThat(response.getItems().get(0).getQuantity()).isEqualTo(2);
        assertThat(response.getItems().get(0).getSubtotal()).isEqualByComparingTo(new BigDecimal("5000"));
        verify(schemeMapper).insert(any(Scheme.class));
        verify(schemeItemMapper).insertBatchSafe(any(List.class));
    }

    @Test
    void createScheme_shouldThrowWhenRskuNotFound() {
        SchemeItemRequest itemRequest = new SchemeItemRequest();
        itemRequest.setRspuId("RSPU-001");
        itemRequest.setRskuId("RSKU-NOTEXIST");

        SchemeCreateRequest request = new SchemeCreateRequest();
        request.setSchemeName("测试方案");
        request.setItems(List.of(itemRequest));

        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-NOTEXIST"))).thenReturn(List.of());

        assertThatThrownBy(() -> schemeService.createScheme(request))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void createScheme_shouldRejectDuplicateName() {
        SchemeItemRequest itemRequest = new SchemeItemRequest();
        itemRequest.setRspuId("RSPU-001");
        itemRequest.setRskuId("RSKU-001");

        SchemeCreateRequest request = new SchemeCreateRequest();
        request.setSchemeName("客厅搭配方案");
        request.setItems(List.of(itemRequest));

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");

        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of(rsku));
        when(schemeMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> schemeService.createScheme(request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("已存在同名方案");
    }

    @Test
    void createScheme_shouldRejectDuplicateNameInSameProject() {
        SchemeItemRequest itemRequest = new SchemeItemRequest();
        itemRequest.setRspuId("RSPU-001");
        itemRequest.setRskuId("RSKU-001");

        SchemeCreateRequest request = new SchemeCreateRequest();
        request.setSchemeName("客厅搭配方案");
        request.setProjectId("PROJ-1");
        request.setItems(List.of(itemRequest));

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");

        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of(rsku));
        when(schemeMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> schemeService.createScheme(request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("已存在同名方案");
    }

    @Test
    void createScheme_shouldRejectMoreThan50Items() {
        List<SchemeItemRequest> items = new java.util.ArrayList<>();
        for (int i = 0; i < 51; i++) {
            SchemeItemRequest item = new SchemeItemRequest();
            item.setRspuId("RSPU-" + i);
            item.setRskuId("RSKU-" + i);
            items.add(item);
        }

        SchemeCreateRequest request = new SchemeCreateRequest();
        request.setSchemeName("超量方案");
        request.setItems(items);

        assertThatThrownBy(() -> schemeService.createScheme(request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("方案项数量不能超过 50 个");
    }

    @Test
    void getSchemeDetail_shouldReturnScheme() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setTotalPrice(new BigDecimal("2500"));
        scheme.setItemCount(1);

        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(1L);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryCode("F001");
        item.setFactoryPrice(new BigDecimal("2500"));
        item.setQuantity(3);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("中古风");

        FactoryMaster factory = new FactoryMaster();
        factory.setFactoryCode("F001");
        factory.setFactoryName("测试工厂");

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item));
        when(rspuMapper.selectList(any())).thenReturn(List.of(rspu));
        when(factoryMasterMapper.selectList(any())).thenReturn(List.of(factory));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of());
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        SchemeResponse response = schemeService.getSchemeDetail("SCHEME-001");

        assertThat(response.getSchemeId()).isEqualTo("SCHEME-001");
        assertThat(response.getItems()).hasSize(1);
        assertThat(response.getItems().get(0).getQuantity()).isEqualTo(3);
        assertThat(response.getItems().get(0).getSubtotal()).isEqualByComparingTo(new BigDecimal("7500"));
    }

    @Test
    void getSchemeDetail_designerShouldSeeSaleTotalButNotCostTotal() {
        // 默认 setUp 身份为 DESIGNER（非平台员工）
        stubDetailTotalFixtures();
        // 设计师无出厂价查看权限：覆盖 setUp 的默认存根
        when(dataScopeHelper.canViewFactoryPrice(any())).thenReturn(false);
        when(schemeSalePriceService.sumItemsSalePrice(any(), any(), any(), any()))
            .thenReturn(new BigDecimal("6250.00"));
        when(schemeSalePriceService.salePriceOf(any(), any(), any())).thenReturn(new BigDecimal("2500.00"));

        SchemeResponse response = schemeService.getSchemeDetail("SCHEME-001");

        // 销售价合计全角色可见；成本口径总价对设计师掩码为 null
        assertThat(response.getTotalSalePrice()).isEqualByComparingTo("6250.00");
        assertThat(response.getTotalPrice()).isNull();
        // item 级售价对设计师可见，出厂价仍掩码
        assertThat(response.getItems().get(0).getSalePrice()).isEqualByComparingTo("2500.00");
        assertThat(response.getItems().get(0).getFactoryPrice()).isNull();
    }

    @Test
    void getSchemeDetail_adminShouldSeeBothCostAndSaleTotals() {
        authenticateWithRoles("admin", "ADMIN");
        stubDetailTotalFixtures();
        when(schemeSalePriceService.sumItemsSalePrice(any(), any(), any(), any()))
            .thenReturn(new BigDecimal("6250.00"));

        SchemeResponse response = schemeService.getSchemeDetail("SCHEME-001");

        // 平台员工双口径皆有：成本总价 + 销售价合计
        assertThat(response.getTotalPrice()).isEqualByComparingTo("2500");
        assertThat(response.getTotalSalePrice()).isEqualByComparingTo("6250.00");
    }

    /**
     * 方案详情总价用例的公共夹具：1 个明细，scheme.total_price=2500（成本口径）。
     */
    private void stubDetailTotalFixtures() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setTotalPrice(new BigDecimal("2500"));
        scheme.setItemCount(1);

        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(1L);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryCode("F001");
        item.setFactoryPrice(new BigDecimal("2500"));
        item.setQuantity(1);

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item));
        when(rspuMapper.selectList(any())).thenReturn(List.of());
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of());
        when(factoryMasterMapper.selectList(any())).thenReturn(List.of());
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
    }

    @Test
    void deleteScheme_shouldSoftDelete() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setStatus("active");
        scheme.setCreatedBy("testuser");

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeMapper.deleteById("SCHEME-001")).thenReturn(1);

        schemeService.deleteScheme("SCHEME-001");

        verify(schemeMapper).deleteById("SCHEME-001");
        // 级联软删除方案明细，避免残留孤儿记录
        verify(schemeItemMapper).delete(argThat((QueryWrapper<SchemeItem> w) ->
            w != null && String.valueOf(w.getSqlSegment()).contains("scheme_id")));
    }

    @Test
    void purgeScheme_shouldPhysicallyDeleteSoftDeletedSchemeAndItems() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试3");
        scheme.setStatus("active");
        scheme.setCreatedBy("testuser");
        scheme.setDeletedAt(java.time.LocalDateTime.now());

        when(schemeMapper.selectAnyById("SCHEME-001")).thenReturn(scheme);
        when(designOrderMapper.countSchemeRefsAny("SCHEME-001")).thenReturn(0L);

        schemeService.purgeScheme("SCHEME-001", "testuser");

        // 先物理清除全部明细（含软删），再物理删除方案行
        verify(schemeItemMapper).physicalDeleteBySchemeId("SCHEME-001");
        verify(schemeMapper).physicalDeleteById("SCHEME-001");
        verify(auditLogService).logDelete(eq("scheme"), eq("SCHEME-001"), any(), eq("testuser"));
    }

    @Test
    void purgeScheme_shouldRejectWhenNotSoftDeleted() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("testuser");
        // deletedAt 为空 = 未软删，未进回收站

        when(schemeMapper.selectAnyById("SCHEME-001")).thenReturn(scheme);

        assertThatThrownBy(() -> schemeService.purgeScheme("SCHEME-001", "testuser"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("请先执行删除");
        verify(schemeMapper, never()).physicalDeleteById(any());
        verify(schemeItemMapper, never()).physicalDeleteBySchemeId(any());
    }

    @Test
    void purgeScheme_shouldRejectWhenReferencedByOrder() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("testuser");
        scheme.setDeletedAt(java.time.LocalDateTime.now());

        when(schemeMapper.selectAnyById("SCHEME-001")).thenReturn(scheme);
        when(designOrderMapper.countSchemeRefsAny("SCHEME-001")).thenReturn(1L);

        assertThatThrownBy(() -> schemeService.purgeScheme("SCHEME-001", "testuser"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("业务凭证");
        verify(schemeMapper, never()).physicalDeleteById(any());
        verify(schemeItemMapper, never()).physicalDeleteBySchemeId(any());
    }

    @Test
    void purgeScheme_shouldRejectWhenNotOwner() {
        // 非归属且非 ADMIN：与软删除一致的归属校验
        authenticateWithRoles("otheruser", "DESIGNER");
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("testuser");
        scheme.setDeletedAt(java.time.LocalDateTime.now());

        when(schemeMapper.selectAnyById("SCHEME-001")).thenReturn(scheme);

        assertThatThrownBy(() -> schemeService.purgeScheme("SCHEME-001", "otheruser"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("无权操作该方案");
        verify(schemeMapper, never()).physicalDeleteById(any());
    }

    @Test
    void purgeScheme_shouldThrowWhenNotFound() {
        when(schemeMapper.selectAnyById("SCHEME-MISSING")).thenReturn(null);

        assertThatThrownBy(() -> schemeService.purgeScheme("SCHEME-MISSING", "testuser"))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateScheme_shouldReplaceItemsAndUpdateSummary() {
        Scheme existingScheme = new Scheme();
        existingScheme.setSchemeId("SCHEME-001");
        existingScheme.setSchemeName("旧方案");
        existingScheme.setStatus("active");
        existingScheme.setCreatedBy("testuser");

        SchemeItemRequest itemRequest = new SchemeItemRequest();
        itemRequest.setRspuId("RSPU-001");
        itemRequest.setRskuId("RSKU-002");

        SchemeUpdateRequest request = new SchemeUpdateRequest();
        request.setSchemeName("更新后方案");
        request.setItems(List.of(itemRequest));

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-002");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F002");
        rsku.setFactoryPrice(new BigDecimal("3000"));
        rsku.setLeadTimeDays(30);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("中古风");

        FactoryMaster factory = new FactoryMaster();
        factory.setFactoryCode("F002");
        factory.setFactoryName("新工厂");

        SchemeItem savedItem = new SchemeItem();
        savedItem.setSchemeItemId(1L);
        savedItem.setSchemeId("SCHEME-001");
        savedItem.setRspuId("RSPU-001");
        savedItem.setRskuId("RSKU-002");
        savedItem.setFactoryCode("F002");

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(existingScheme);
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-002"))).thenReturn(List.of(rsku));
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(savedItem));
        when(rspuMapper.selectList(any())).thenReturn(List.of(rspu));
        when(factoryMasterMapper.selectList(any())).thenReturn(List.of(factory));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of());
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
        when(schemeMapper.selectCount(any())).thenReturn(0L);

        SchemeResponse response = schemeService.updateScheme("SCHEME-001", request);

        assertThat(response).isNotNull();
        assertThat(response.getItems()).hasSize(1);
        assertThat(existingScheme.getSchemeName()).isEqualTo("更新后方案");
        assertThat(existingScheme.getTotalPrice()).isEqualTo(new BigDecimal("3000"));
        assertThat(existingScheme.getItemCount()).isEqualTo(1);
        verify(schemeItemMapper).delete(any(QueryWrapper.class));
        verify(schemeMapper).updateById(existingScheme);
        verify(schemeItemMapper).insertBatchSafe(any(List.class));
    }

    @Test
    void generateQuote_shouldDetectPriceChanges() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setStatus("active");

        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(1L);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryPrice(new BigDecimal("2000"));
        item.setQuantity(3);

        RskuSupply currentRsku = new RskuSupply();
        currentRsku.setRskuId("RSKU-001");
        currentRsku.setRspuId("RSPU-001");
        currentRsku.setFactoryPrice(new BigDecimal("2200"));

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("中古风");

        QuoteResponse quote = new QuoteResponse();
        quote.setItems(List.of());

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item));
        when(quoteService.generateQuote(List.of(req("RSKU-001", 3)), null)).thenReturn(quote);
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of(currentRsku));
        when(rspuMapper.selectBatchIds(List.of("RSPU-001"))).thenReturn(List.of(rspu));

        QuoteResponse response = schemeService.generateQuote("SCHEME-001");

        assertThat(response.getPriceChanges()).hasSize(1);
        assertThat(response.getPriceChanges().get(0).getOldPrice()).isEqualTo(new BigDecimal("2000"));
        assertThat(response.getPriceChanges().get(0).getNewPrice()).isEqualTo(new BigDecimal("2200"));
    }

    @Test
    void generateQuote_shouldMaskPriceChangesWhenFactoryPriceNotVisible() {
        // 出厂价不可见角色（设计师等）：价格变动条目整体不返回，防止 oldPrice/newPrice 旁路泄露
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setStatus("active");

        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(1L);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryPrice(new BigDecimal("2000"));
        item.setQuantity(3);

        RskuSupply currentRsku = new RskuSupply();
        currentRsku.setRskuId("RSKU-001");
        currentRsku.setRspuId("RSPU-001");
        currentRsku.setFactoryCode("F001");
        currentRsku.setFactoryPrice(new BigDecimal("2200"));

        QuoteResponse quote = new QuoteResponse();
        quote.setItems(List.of());

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item));
        when(quoteService.generateQuote(List.of(req("RSKU-001", 3)), null)).thenReturn(quote);
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of(currentRsku));
        when(dataScopeHelper.canViewFactoryPrice(any())).thenReturn(false);

        QuoteResponse response = schemeService.generateQuote("SCHEME-001");

        assertThat(response.getPriceChanges()).isEmpty();
    }

    @Test
    void generateQuote_shouldPassSaleModeToQuoteService() {
        // 方案报价支持口径透传：sale 口径原样传给报价服务
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setStatus("active");

        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(1L);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setQuantity(3);

        QuoteResponse quote = new QuoteResponse();
        quote.setItems(List.of());

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item));
        when(quoteService.generateQuote(List.of(req("RSKU-001", 3)), "sale")).thenReturn(quote);
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of());

        QuoteResponse response = schemeService.generateQuote("SCHEME-001", "sale");

        assertThat(response).isSameAs(quote);
        verify(quoteService).generateQuote(eq(List.of(req("RSKU-001", 3))), eq("sale"));
    }

    @Test
    void generateQuote_shouldAttachSpaceTagsFromSchemeItems() {
        // 方案语境报价：覆盖码优先附到报价项（rspuId+rskuId 匹配），显示名走场景字典
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setStatus("active");

        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(1L);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setSpaceTag("BEDROOM");
        item.setQuantity(3);

        com.rsdp.dto.response.QuoteItemResponse quoteItem = new com.rsdp.dto.response.QuoteItemResponse();
        quoteItem.setRspuId("RSPU-001");
        quoteItem.setRskuId("RSKU-001");
        QuoteResponse quote = new QuoteResponse();
        quote.setItems(List.of(quoteItem));

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item));
        when(quoteService.generateQuote(List.of(req("RSKU-001", 3)), null)).thenReturn(quote);
        when(rspuSceneMapper.selectList(any())).thenReturn(List.of());
        when(categoryDictMapper.selectList(any())).thenReturn(List.of(sceneDict("BEDROOM", "卧室")));
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of());

        QuoteResponse response = schemeService.generateQuote("SCHEME-001");

        assertThat(response.getItems().get(0).getSpaceTag()).isEqualTo("BEDROOM");
        assertThat(response.getItems().get(0).getSpaceTagName()).isEqualTo("卧室");
    }

    @Test
    void generateQuote_shouldAttachDerivedSpaceTagWhenNoOverride() {
        // 无覆盖码：回退产品 rspu_scene 首场景码
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setStatus("active");

        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(1L);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setQuantity(3);

        com.rsdp.dto.response.QuoteItemResponse quoteItem = new com.rsdp.dto.response.QuoteItemResponse();
        quoteItem.setRspuId("RSPU-001");
        quoteItem.setRskuId("RSKU-001");
        QuoteResponse quote = new QuoteResponse();
        quote.setItems(List.of(quoteItem));

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item));
        when(quoteService.generateQuote(List.of(req("RSKU-001", 3)), null)).thenReturn(quote);
        when(rspuSceneMapper.selectList(any())).thenReturn(List.of(scene("RSPU-001", "LIVING")));
        when(categoryDictMapper.selectList(any())).thenReturn(List.of(sceneDict("LIVING", "客厅")));
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of());

        QuoteResponse response = schemeService.generateQuote("SCHEME-001");

        assertThat(response.getItems().get(0).getSpaceTag()).isEqualTo("LIVING");
        assertThat(response.getItems().get(0).getSpaceTagName()).isEqualTo("客厅");
    }

    @Test
    void createScheme_shouldMergeDuplicateRskuQuantities() {
        SchemeItemRequest itemRequest1 = new SchemeItemRequest();
        itemRequest1.setRspuId("RSPU-001");
        itemRequest1.setRskuId("RSKU-001");
        itemRequest1.setQuantity(2);

        SchemeItemRequest itemRequest2 = new SchemeItemRequest();
        itemRequest2.setRspuId("RSPU-001");
        itemRequest2.setRskuId("RSKU-001");
        itemRequest2.setQuantity(3);

        SchemeCreateRequest request = new SchemeCreateRequest();
        request.setSchemeName("合并数量方案");
        request.setItems(List.of(itemRequest1, itemRequest2));

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        rsku.setFactoryPrice(new BigDecimal("1000"));
        rsku.setFactorySku("FACTORY-SKU-001");
        rsku.setLeadTimeDays(20);

        SchemeItem savedItem = new SchemeItem();
        savedItem.setSchemeItemId(1L);
        savedItem.setSchemeId("SCHEME-001");
        savedItem.setRspuId("RSPU-001");
        savedItem.setRskuId("RSKU-001");
        savedItem.setFactoryCode("F001");
        savedItem.setFactoryPrice(new BigDecimal("1000"));
        savedItem.setQuantity(5);

        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of(rsku));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of(rsku));
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(savedItem));
        when(schemeMapper.selectById(any())).thenReturn(new Scheme());
        when(schemeMapper.selectCount(any())).thenReturn(0L);

        SchemeResponse response = schemeService.createScheme(request);

        assertThat(response.getItems()).hasSize(1);
        SchemeItemResponse itemResponse = response.getItems().get(0);
        assertThat(itemResponse.getQuantity()).isEqualTo(5);
        assertThat(itemResponse.getSubtotal()).isEqualByComparingTo(new BigDecimal("5000"));
        assertThat(itemResponse.getRskuId()).isEqualTo("RSKU-001");
        assertThat(itemResponse.getFactoryCode()).isEqualTo("F001");
        assertThat(itemResponse.getFactorySku()).isEqualTo("FACTORY-SKU-001");
    }

    private QuoteItemRequest req(String rskuId, int quantity) {
        QuoteItemRequest r = new QuoteItemRequest();
        r.setRskuId(rskuId);
        r.setQuantity(quantity);
        return r;
    }

    @Test
    void copyFromTemplate_shouldCopyItemsWithLatestPricesAndKeepTemplateUntouched() {
        // 成本口径总价仅平台员工可见：以 ADMIN 身份断言 totalPrice
        authenticateWithRoles("admin", "ADMIN");
        Scheme template = new Scheme();
        template.setSchemeId("SCHEME-TPL");
        template.setSchemeName("现代客厅模板");
        template.setIsTemplate(true);
        template.setCreatedBy("testuser");

        Project project = new Project();
        project.setProjectId("PROJ-1");
        when(projectService.getAccessibleProject("PROJ-1")).thenReturn(project);

        SchemeItem tplItem = new SchemeItem();
        tplItem.setSchemeId("SCHEME-TPL");
        tplItem.setRspuId("RSPU-001");
        tplItem.setRskuId("RSKU-001");
        tplItem.setFactoryCode("F001");
        tplItem.setFactoryPrice(new BigDecimal("2000"));
        tplItem.setQuantity(1);
        tplItem.setSpaceTag("BEDROOM");
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(tplItem));

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        rsku.setFactoryPrice(new BigDecimal("2500"));
        rsku.setLeadTimeDays(20);
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of(rsku));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of(rsku));

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("布艺沙发");
        when(rspuMapper.selectBatchIds(List.of("RSPU-001"))).thenReturn(List.of(rspu));
        when(rspuMapper.selectList(any())).thenReturn(List.of(rspu));
        when(factoryMasterMapper.selectList(any())).thenReturn(List.of());
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
        when(schemeMapper.selectCount(any())).thenReturn(0L);

        AtomicReference<Scheme> inserted = new AtomicReference<>();
        when(schemeMapper.insert(any(Scheme.class))).thenAnswer(inv -> {
            inserted.set(inv.getArgument(0));
            return 1;
        });
        when(schemeMapper.selectById(anyString())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            if ("SCHEME-TPL".equals(id)) {
                return template;
            }
            Scheme saved = inserted.get();
            return saved != null && saved.getSchemeId().equals(id) ? saved : null;
        });

        CopyFromTemplateRequest request = new CopyFromTemplateRequest();
        request.setProjectId("PROJ-1");

        CopyFromTemplateResponse response = schemeService.copyFromTemplate("SCHEME-TPL", request);

        assertThat(response.getPriceChanges()).hasSize(1);
        assertThat(response.getPriceChanges().get(0).getOldPrice()).isEqualByComparingTo("2000");
        assertThat(response.getPriceChanges().get(0).getNewPrice()).isEqualByComparingTo("2500");
        assertThat(response.getSkippedRskuIds()).isEmpty();
        assertThat(response.getScheme().getProjectId()).isEqualTo("PROJ-1");
        assertThat(response.getScheme().getIsTemplate()).isFalse();
        assertThat(response.getScheme().getTotalPrice()).isEqualByComparingTo("2500");
        assertThat(response.getScheme().getSchemeName()).startsWith("现代客厅模板-套用");

        // 模板自身不被修改
        verify(schemeMapper, never()).updateById(any(Scheme.class));

        // 空间覆盖标签随明细复制（模板价值 = 复用空间布局，B3）
        ArgumentCaptor<List<SchemeItem>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        verify(schemeItemMapper).insertBatchSafe(itemsCaptor.capture());
        assertThat(itemsCaptor.getValue().get(0).getSpaceTag()).isEqualTo("BEDROOM");
    }

    @Test
    void copyFromTemplate_shouldMaskPriceChangesWhenFactoryPriceNotVisible() {
        // 出厂价可见性由 dataScopeHelper mock 控制；身份用 ADMIN 以便断言成本口径 totalPrice
        authenticateWithRoles("admin", "ADMIN");
        // 出厂价不可见角色：套用模板的价格变动条目整体不返回，防止 oldPrice/newPrice 旁路泄露
        Scheme template = new Scheme();
        template.setSchemeId("SCHEME-TPL");
        template.setSchemeName("现代客厅模板");
        template.setIsTemplate(true);
        template.setCreatedBy("testuser");

        Project project = new Project();
        project.setProjectId("PROJ-1");
        when(projectService.getAccessibleProject("PROJ-1")).thenReturn(project);

        SchemeItem tplItem = new SchemeItem();
        tplItem.setSchemeId("SCHEME-TPL");
        tplItem.setRspuId("RSPU-001");
        tplItem.setRskuId("RSKU-001");
        tplItem.setFactoryCode("F001");
        tplItem.setFactoryPrice(new BigDecimal("2000"));
        tplItem.setQuantity(1);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(tplItem));

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        rsku.setFactoryPrice(new BigDecimal("2500"));
        rsku.setLeadTimeDays(20);
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-001"))).thenReturn(List.of(rsku));
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of(rsku));

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("布艺沙发");
        when(rspuMapper.selectList(any())).thenReturn(List.of(rspu));
        when(factoryMasterMapper.selectList(any())).thenReturn(List.of());
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
        when(schemeMapper.selectCount(any())).thenReturn(0L);

        AtomicReference<Scheme> inserted = new AtomicReference<>();
        when(schemeMapper.insert(any(Scheme.class))).thenAnswer(inv -> {
            inserted.set(inv.getArgument(0));
            return 1;
        });
        when(schemeMapper.selectById(anyString())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            if ("SCHEME-TPL".equals(id)) {
                return template;
            }
            Scheme saved = inserted.get();
            return saved != null && saved.getSchemeId().equals(id) ? saved : null;
        });
        when(dataScopeHelper.canViewFactoryPrice(any())).thenReturn(false);

        CopyFromTemplateRequest request = new CopyFromTemplateRequest();
        request.setProjectId("PROJ-1");

        CopyFromTemplateResponse response = schemeService.copyFromTemplate("SCHEME-TPL", request);

        assertThat(response.getPriceChanges()).isEmpty();
        assertThat(response.getSkippedRskuIds()).isEmpty();
        // 方案仍正常生成（掩码只影响变动明细展示）
        assertThat(response.getScheme().getTotalPrice()).isEqualByComparingTo("2500");
    }

    @Test
    void copyFromTemplate_shouldRejectNonTemplateScheme() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-1");
        scheme.setIsTemplate(false);
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(scheme);

        CopyFromTemplateRequest request = new CopyFromTemplateRequest();
        request.setProjectId("PROJ-1");

        assertThatThrownBy(() -> schemeService.copyFromTemplate("SCHEME-1", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("不是模板");
    }

    @Test
    void setTemplate_shouldPersistTemplateFlagAndTags() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-1");
        scheme.setSchemeName("客厅方案");
        scheme.setIsTemplate(false);
        scheme.setCreatedBy("testuser");
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of());

        SchemeTemplateRequest request = new SchemeTemplateRequest();
        request.setIsTemplate(true);
        request.setTemplateTags(List.of("客厅", "现代"));

        SchemeResponse response = schemeService.setTemplate("SCHEME-1", request);

        ArgumentCaptor<Scheme> captor = ArgumentCaptor.forClass(Scheme.class);
        verify(schemeMapper).updateById(captor.capture());
        assertThat(captor.getValue().getIsTemplate()).isTrue();
        assertThat(captor.getValue().getTemplateTags()).isEqualTo("[\"客厅\",\"现代\"]");
        assertThat(response.getIsTemplate()).isTrue();
        assertThat(response.getTemplateTags()).containsExactly("客厅", "现代");
    }

    @Test
    void setTemplate_shouldRejectNonOwner() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-1");
        scheme.setCreatedBy("otheruser");
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(scheme);

        SchemeTemplateRequest request = new SchemeTemplateRequest();
        request.setIsTemplate(true);

        assertThatThrownBy(() -> schemeService.setTemplate("SCHEME-1", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("无权操作");
        verify(schemeMapper, never()).updateById(any(Scheme.class));
    }

    @Test
    void setTemplate_shouldRejectInvalidTags() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-1");
        scheme.setCreatedBy("testuser");
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(scheme);
        org.mockito.Mockito.doThrow(new BusinessException("以下模板标签不存在，请先在标签管理中创建: 不存在标签"))
            .when(templateTagService).validateTagNames(any());

        SchemeTemplateRequest request = new SchemeTemplateRequest();
        request.setIsTemplate(true);
        request.setTemplateTags(List.of("不存在标签"));

        assertThatThrownBy(() -> schemeService.setTemplate("SCHEME-1", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("模板标签不存在");
        verify(schemeMapper, never()).updateById(any(Scheme.class));
    }

    @Test
    void listSchemes_shouldReturnPagedResultWithCorrectTotal() {
        Scheme s1 = new Scheme();
        s1.setSchemeId("SCHEME-1");
        s1.setSchemeName("方案一");
        s1.setStatus("active");

        Scheme s2 = new Scheme();
        s2.setSchemeId("SCHEME-2");
        s2.setSchemeName("方案二");
        s2.setStatus("active");

        Page<Scheme> page = Page.of(1, 2);
        page.setRecords(List.of(s1, s2));
        page.setTotal(5);
        when(schemeMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(page);

        PageResult<SchemeSummaryResponse> result = schemeService.listSchemes(null, null, 1, 2);

        assertThat(result.getTotal()).isEqualTo(5L);
        assertThat(result.getPage()).isEqualTo(1L);
        assertThat(result.getSize()).isEqualTo(2L);
        assertThat(result.getRows())
            .extracting("schemeId")
            .containsExactly("SCHEME-1", "SCHEME-2");
    }

    @Test
    void listSchemes_shouldApplyFiltersBeforePaging() {
        Page<Scheme> page = Page.of(2, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(schemeMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(page);

        schemeService.listSchemes(true, "客厅", 2, 10);

        ArgumentCaptor<Page<Scheme>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        ArgumentCaptor<QueryWrapper<Scheme>> wrapperCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(schemeMapper).selectPage(pageCaptor.capture(), wrapperCaptor.capture());
        // 筛选条件必须在分页查询的 wrapper 中（先过滤后分页），不能在内存中过滤
        assertThat(wrapperCaptor.getValue().getSqlSegment())
            .contains("status")
            .contains("is_template")
            .contains("template_tags");
        assertThat(pageCaptor.getValue().getCurrent()).isEqualTo(2);
        assertThat(pageCaptor.getValue().getSize()).isEqualTo(10);
    }

    @Test
    void listSchemes_shouldKeepActiveStatusConditionWhenPaged() {
        Page<Scheme> page = Page.of(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(schemeMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(page);

        schemeService.listSchemes(null, null, 1, 10);

        ArgumentCaptor<QueryWrapper<Scheme>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(schemeMapper).selectPage(any(Page.class), captor.capture());
        // 分页不能破坏既有的可见性语义：仅返回 active 方案，已删除方案不出现在任何一页
        assertThat(captor.getValue().getSqlSegment()).contains("status");
        // 分页查询不应走全量 selectList
        verify(schemeMapper, never()).selectList(any(QueryWrapper.class));
    }

    @Test
    void listSchemes_designerShouldMaskCostTotalAndExposeSaleTotal() {
        // 默认 setUp 身份为 DESIGNER（非平台员工）
        Scheme s1 = new Scheme();
        s1.setSchemeId("SCHEME-1");
        s1.setSchemeName("方案一");
        s1.setStatus("active");
        s1.setTotalPrice(new BigDecimal("1000"));

        Page<Scheme> page = Page.of(1, 10);
        page.setRecords(List.of(s1));
        page.setTotal(1);
        when(schemeMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(page);
        when(schemeSalePriceService.batchTotalSalePrices(any()))
            .thenReturn(Map.of("SCHEME-1", new BigDecimal("2500")));

        PageResult<SchemeSummaryResponse> result = schemeService.listSchemes(null, null, 1, 10);

        // 销售价合计全角色可见；成本口径总价对设计师掩码为 null
        SchemeSummaryResponse row = result.getRows().get(0);
        assertThat(row.getTotalSalePrice()).isEqualByComparingTo("2500");
        assertThat(row.getTotalPrice()).isNull();
    }

    @Test
    void listSchemes_adminShouldSeeBothCostAndSaleTotals() {
        authenticateWithRoles("admin", "ADMIN");
        Scheme s1 = new Scheme();
        s1.setSchemeId("SCHEME-1");
        s1.setSchemeName("方案一");
        s1.setStatus("active");
        s1.setTotalPrice(new BigDecimal("1000"));

        Page<Scheme> page = Page.of(1, 10);
        page.setRecords(List.of(s1));
        page.setTotal(1);
        when(schemeMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(page);
        when(schemeSalePriceService.batchTotalSalePrices(any()))
            .thenReturn(Map.of("SCHEME-1", new BigDecimal("2500")));

        PageResult<SchemeSummaryResponse> result = schemeService.listSchemes(null, null, 1, 10);

        // 平台员工双口径皆有
        SchemeSummaryResponse row = result.getRows().get(0);
        assertThat(row.getTotalPrice()).isEqualByComparingTo("1000");
        assertThat(row.getTotalSalePrice()).isEqualByComparingTo("2500");
    }

    @Test
    void reorderItemsShouldRewriteSortOrder() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setCreatedBy("testuser");

        SchemeItem item1 = new SchemeItem();
        item1.setSchemeItemId(1L);
        item1.setSchemeId("SCHEME-001");
        item1.setRspuId("RSPU-001");
        item1.setRskuId("RSKU-001");
        item1.setFactoryCode("F001");
        SchemeItem item2 = new SchemeItem();
        item2.setSchemeItemId(2L);
        item2.setSchemeId("SCHEME-001");
        item2.setRspuId("RSPU-002");
        item2.setRskuId("RSKU-002");
        item2.setFactoryCode("F001");

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item1, item2));
        when(rspuMapper.selectList(any())).thenReturn(List.of());
        when(factoryMasterMapper.selectList(any())).thenReturn(List.of());
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of());
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());

        com.rsdp.dto.request.SchemeItemReorderRequest request = new com.rsdp.dto.request.SchemeItemReorderRequest();
        request.setItemIds(List.of(2L, 1L));

        schemeService.reorderItems("SCHEME-001", request);

        // 每个明细按新顺序写入 sort_order（1..N）
        verify(schemeItemMapper, times(2)).update(any(), any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
        verify(auditLogService).logUpdate(eq("scheme"), eq("SCHEME-001"), any(), any(Scheme.class), any());
    }

    @Test
    void reorderItemsShouldRejectIncompleteList() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("testuser");

        SchemeItem item1 = new SchemeItem();
        item1.setSchemeItemId(1L);
        SchemeItem item2 = new SchemeItem();
        item2.setSchemeItemId(2L);

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item1, item2));

        com.rsdp.dto.request.SchemeItemReorderRequest request = new com.rsdp.dto.request.SchemeItemReorderRequest();
        request.setItemIds(List.of(1L));

        assertThatThrownBy(() -> schemeService.reorderItems("SCHEME-001", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("完整");
        verify(schemeItemMapper, never()).update(any(), any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
    }

    @Test
    void reorderItemsShouldRejectNonOwner() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("otheruser");
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);

        com.rsdp.dto.request.SchemeItemReorderRequest request = new com.rsdp.dto.request.SchemeItemReorderRequest();
        request.setItemIds(List.of(1L));

        assertThatThrownBy(() -> schemeService.reorderItems("SCHEME-001", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("无权操作");
        verify(schemeItemMapper, never()).update(any(), any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
    }

    // ==================== spaceTag 解析（覆盖优先、推导回退，方案 A 步骤 2） ====================

    private SchemeItem baseDetailItem() {
        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(1L);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryCode("F001");
        item.setQuantity(1);
        return item;
    }

    private void stubDetailFixtures(SchemeItem item) {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setCreatedBy("testuser");
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(item));
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("中古风");
        when(rspuMapper.selectList(any())).thenReturn(List.of(rspu));
        when(factoryMasterMapper.selectList(any())).thenReturn(List.of());
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of());
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
    }

    private RspuScene scene(String rspuId, String sceneCode) {
        RspuScene scene = new RspuScene();
        scene.setRspuId(rspuId);
        scene.setSceneCode(sceneCode);
        return scene;
    }

    private CategoryDict sceneDict(String code, String name) {
        CategoryDict dict = new CategoryDict();
        dict.setDictCode(code);
        dict.setDictName(name);
        return dict;
    }

    // ==================== 方案分享开关（V42） ====================

    @Test
    void updateSchemeShare_shouldEnableWithExpireDays() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setCreatedBy("testuser");
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of());

        com.rsdp.dto.request.SchemeShareRequest request = new com.rsdp.dto.request.SchemeShareRequest();
        request.setShareEnabled(true);
        request.setExpireDays(30);

        java.time.LocalDateTime before = java.time.LocalDateTime.now();
        SchemeResponse response = schemeService.updateSchemeShare("SCHEME-001", request);

        ArgumentCaptor<Scheme> captor = ArgumentCaptor.forClass(Scheme.class);
        verify(schemeMapper).updateById(captor.capture());
        assertThat(captor.getValue().getShareEnabled()).isTrue();
        assertThat(captor.getValue().getShareExpireAt())
            .isAfter(before.plusDays(29))
            .isBefore(java.time.LocalDateTime.now().plusDays(31));
        assertThat(response.getShareEnabled()).isTrue();
        assertThat(response.getShareExpireAt()).isNotNull();
        verify(auditLogService).logUpdate(eq("scheme"), eq("SCHEME-001"), any(), any(Scheme.class), any());
    }

    @Test
    void updateSchemeShare_shouldBePermanentWhenExpireDaysNull() {
        // expireDays 为空 = 永久有效
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("testuser");
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of());

        com.rsdp.dto.request.SchemeShareRequest request = new com.rsdp.dto.request.SchemeShareRequest();
        request.setShareEnabled(true);

        SchemeResponse response = schemeService.updateSchemeShare("SCHEME-001", request);

        assertThat(response.getShareEnabled()).isTrue();
        assertThat(response.getShareExpireAt()).isNull();
    }

    @Test
    void updateSchemeShare_shouldClearExpireAtWhenDisabled() {
        // 关闭分享时清空过期时间
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("testuser");
        scheme.setShareEnabled(true);
        scheme.setShareExpireAt(java.time.LocalDateTime.now().plusDays(10));
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(List.of());

        com.rsdp.dto.request.SchemeShareRequest request = new com.rsdp.dto.request.SchemeShareRequest();
        request.setShareEnabled(false);
        request.setExpireDays(30);

        SchemeResponse response = schemeService.updateSchemeShare("SCHEME-001", request);

        assertThat(response.getShareEnabled()).isFalse();
        assertThat(response.getShareExpireAt()).isNull();
    }

    @Test
    void updateSchemeShare_shouldRejectNonOwner() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("otheruser");
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);

        com.rsdp.dto.request.SchemeShareRequest request = new com.rsdp.dto.request.SchemeShareRequest();
        request.setShareEnabled(true);

        assertThatThrownBy(() -> schemeService.updateSchemeShare("SCHEME-001", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("无权操作");
        verify(schemeMapper, never()).updateById(any(Scheme.class));
    }

    @Test
    void updateSchemeShare_shouldRejectMissingScheme() {
        when(schemeMapper.selectById("SCHEME-X")).thenReturn(null);

        com.rsdp.dto.request.SchemeShareRequest request = new com.rsdp.dto.request.SchemeShareRequest();
        request.setShareEnabled(true);

        assertThatThrownBy(() -> schemeService.updateSchemeShare("SCHEME-X", request))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getSchemeDetail_spaceTagOverrideShouldWin() {
        // 覆盖优先：scheme_item.space_tag=BEDROOM 时忽略产品首场景 LIVING
        SchemeItem item = baseDetailItem();
        item.setSpaceTag("BEDROOM");
        stubDetailFixtures(item);
        when(rspuSceneMapper.selectList(any())).thenReturn(List.of(scene("RSPU-001", "LIVING")));
        when(categoryDictMapper.selectList(any()))
            .thenReturn(List.of(sceneDict("BEDROOM", "卧室"), sceneDict("LIVING", "客厅")));

        SchemeResponse response = schemeService.getSchemeDetail("SCHEME-001");

        assertThat(response.getItems().get(0).getSpaceTag()).isEqualTo("BEDROOM");
        assertThat(response.getItems().get(0).getSpaceTagName()).isEqualTo("卧室");
        assertThat(response.getItems().get(0).isSpaceTagOverridden()).isTrue();
    }

    @Test
    void getSchemeDetail_spaceTagShouldFallbackToProductScene() {
        // 推导回退：无覆盖码时取产品 rspu_scene 首场景码
        SchemeItem item = baseDetailItem();
        stubDetailFixtures(item);
        when(rspuSceneMapper.selectList(any())).thenReturn(List.of(scene("RSPU-001", "LIVING")));
        when(categoryDictMapper.selectList(any())).thenReturn(List.of(sceneDict("LIVING", "客厅")));

        SchemeResponse response = schemeService.getSchemeDetail("SCHEME-001");

        assertThat(response.getItems().get(0).getSpaceTag()).isEqualTo("LIVING");
        assertThat(response.getItems().get(0).getSpaceTagName()).isEqualTo("客厅");
        assertThat(response.getItems().get(0).isSpaceTagOverridden()).isFalse();
    }

    @Test
    void getSchemeDetail_spaceTagNameShouldFallbackToCodeWhenDictDeleted() {
        // 码已删：覆盖码不在场景字典时 spaceTagName 原样返回码
        SchemeItem item = baseDetailItem();
        item.setSpaceTag("OLDSPACE");
        stubDetailFixtures(item);
        when(rspuSceneMapper.selectList(any())).thenReturn(List.of());
        when(categoryDictMapper.selectList(any())).thenReturn(List.of());

        SchemeResponse response = schemeService.getSchemeDetail("SCHEME-001");

        assertThat(response.getItems().get(0).getSpaceTag()).isEqualTo("OLDSPACE");
        assertThat(response.getItems().get(0).getSpaceTagName()).isEqualTo("OLDSPACE");
    }

    @Test
    void getSchemeDetail_spaceTagShouldBeNullWhenNoSpace() {
        // 无空间：spaceTag/spaceTagName 均 null（前端归「未分区」）
        SchemeItem item = baseDetailItem();
        stubDetailFixtures(item);
        when(rspuSceneMapper.selectList(any())).thenReturn(List.of());

        SchemeResponse response = schemeService.getSchemeDetail("SCHEME-001");

        assertThat(response.getItems().get(0).getSpaceTag()).isNull();
        assertThat(response.getItems().get(0).getSpaceTagName()).isNull();
    }

    // ==================== reorder 携带空间覆盖标签 ====================

    private SchemeItem reorderItem(long id) {
        SchemeItem item = new SchemeItem();
        item.setSchemeItemId(id);
        item.setSchemeId("SCHEME-001");
        item.setRspuId("RSPU-00" + id);
        item.setRskuId("RSKU-00" + id);
        item.setFactoryCode("F001");
        return item;
    }

    private void stubReorderFixtures(Scheme scheme, List<SchemeItem> items) {
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(items);
        // 详情回查相关 stub：校验失败场景不会走到，统一 lenient
        lenient().when(rspuMapper.selectList(any())).thenReturn(List.of());
        lenient().when(factoryMasterMapper.selectList(any())).thenReturn(List.of());
        lenient().when(rskuSupplyMapper.selectList(any())).thenReturn(List.of());
        lenient().when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
    }

    @Test
    void reorderItemsShouldUpdateSpaceTagWhenProvided() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setCreatedBy("testuser");
        stubReorderFixtures(scheme, List.of(reorderItem(1L), reorderItem(2L)));

        com.rsdp.dto.request.SchemeItemReorderRequest request = new com.rsdp.dto.request.SchemeItemReorderRequest();
        request.setItemIds(List.of(1L, 2L));
        // item1 覆盖为 LIVING；item2 显式 null 清除覆盖（键出现即更新列）
        request.setSpaceTags(new java.util.HashMap<>(java.util.Map.of(1L, "LIVING")));
        request.getSpaceTags().put(2L, null);

        schemeService.reorderItems("SCHEME-001", request);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SchemeItem>> captor =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class);
        verify(schemeItemMapper, times(2)).update(any(), captor.capture());
        // 两条更新都写 sort_order，且都写 space_tag（item2 为显式置 null）
        assertThat(captor.getAllValues().get(0).getSqlSet()).contains("sort_order").contains("space_tag");
        assertThat(captor.getAllValues().get(1).getSqlSet()).contains("sort_order").contains("space_tag");
    }

    @Test
    void reorderItemsShouldNotTouchSpaceTagWhenAbsent() {
        // 纯排序调用（spaceTags 不出现）：不动 space_tag 列
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setCreatedBy("testuser");
        stubReorderFixtures(scheme, List.of(reorderItem(1L), reorderItem(2L)));

        com.rsdp.dto.request.SchemeItemReorderRequest request = new com.rsdp.dto.request.SchemeItemReorderRequest();
        request.setItemIds(List.of(2L, 1L));

        schemeService.reorderItems("SCHEME-001", request);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SchemeItem>> captor =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class);
        verify(schemeItemMapper, times(2)).update(any(), captor.capture());
        assertThat(captor.getAllValues().get(0).getSqlSet()).contains("sort_order").doesNotContain("space_tag");
        assertThat(captor.getAllValues().get(1).getSqlSet()).contains("sort_order").doesNotContain("space_tag");
    }

    @Test
    void reorderItemsShouldRejectSpaceTagOfForeignItem() {
        // 空间覆盖键必须属于本方案明细，否则整体报错（同事务：不产生任何更新）
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setCreatedBy("testuser");
        stubReorderFixtures(scheme, List.of(reorderItem(1L), reorderItem(2L)));

        com.rsdp.dto.request.SchemeItemReorderRequest request = new com.rsdp.dto.request.SchemeItemReorderRequest();
        request.setItemIds(List.of(1L, 2L));
        request.setSpaceTags(java.util.Map.of(99L, "LIVING"));

        assertThatThrownBy(() -> schemeService.reorderItems("SCHEME-001", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("不属于本方案");
        verify(schemeItemMapper, never()).update(any(), any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
    }

    // ==================== 画布布局（搭配画布，V41） ====================

    private SaveCanvasLayoutRequest.CanvasPosition pos(double x, double y, double scale, Integer z) {
        SaveCanvasLayoutRequest.CanvasPosition p = new SaveCanvasLayoutRequest.CanvasPosition();
        p.setX(x);
        p.setY(y);
        p.setScale(scale);
        p.setZ(z);
        return p;
    }

    private void stubCanvasDetailFixtures(Scheme scheme, List<SchemeItem> items) {
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);
        when(schemeItemMapper.selectList(any())).thenReturn(items);
        // 详情回查相关 stub
        lenient().when(rspuMapper.selectList(any())).thenReturn(List.of());
        lenient().when(factoryMasterMapper.selectList(any())).thenReturn(List.of());
        lenient().when(rskuSupplyMapper.selectList(any())).thenReturn(List.of());
        lenient().when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
        lenient().when(rspuSceneMapper.selectList(any())).thenReturn(List.of());
        lenient().when(categoryDictMapper.selectList(any())).thenReturn(List.of());
    }

    @Test
    void saveCanvasLayout_shouldPersistLayout() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setSchemeName("测试方案");
        scheme.setCreatedBy("testuser");
        stubCanvasDetailFixtures(scheme, List.of(reorderItem(1L), reorderItem(2L)));

        Map<String, SaveCanvasLayoutRequest.CanvasPosition> layout = new java.util.LinkedHashMap<>();
        layout.put("1", pos(0.12, 0.30, 1.0, 1));
        layout.put("2", pos(0.50, 0.60, 1.5, 2));

        SchemeResponse response = schemeService.saveCanvasLayout("SCHEME-001", layout, "testuser");

        ArgumentCaptor<Scheme> captor = ArgumentCaptor.forClass(Scheme.class);
        verify(schemeMapper).updateById(captor.capture());
        String json = captor.getValue().getCanvasLayout();
        assertThat(json).contains("\"1\"").contains("\"x\":0.12").contains("\"scale\":1.5");
        assertThat(response.getCanvasLayout()).isEqualTo(json);
        verify(auditLogService).logUpdate(eq("scheme"), eq("SCHEME-001"), any(), any(Scheme.class), eq("testuser"));
    }

    @Test
    void saveCanvasLayout_shouldRejectUnknownItemKey() {
        // 布局 key 必须是本方案现存（未软删）明细，否则整体报错不落库
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("testuser");
        stubCanvasDetailFixtures(scheme, List.of(reorderItem(1L)));

        Map<String, SaveCanvasLayoutRequest.CanvasPosition> layout = new java.util.LinkedHashMap<>();
        layout.put("1", pos(0.1, 0.1, 1.0, 1));
        layout.put("99", pos(0.5, 0.5, 1.0, 2));

        assertThatThrownBy(() -> schemeService.saveCanvasLayout("SCHEME-001", layout, "testuser"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("不属于本方案");
        verify(schemeMapper, never()).updateById(any(Scheme.class));
    }

    @Test
    void saveCanvasLayout_shouldClearLayoutWhenNullOrEmpty() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("testuser");
        scheme.setCanvasLayout("{\"1\":{\"x\":0.1,\"y\":0.2,\"scale\":1.0,\"z\":1}}");
        stubCanvasDetailFixtures(scheme, List.of(reorderItem(1L)));

        // 传 null 清空
        schemeService.saveCanvasLayout("SCHEME-001", null, "testuser");
        ArgumentCaptor<Scheme> captor = ArgumentCaptor.forClass(Scheme.class);
        verify(schemeMapper).updateById(captor.capture());
        assertThat(captor.getValue().getCanvasLayout()).isNull();

        // 传空 Map 同样清空
        scheme.setCanvasLayout("{\"1\":{\"x\":0.1}}");
        schemeService.saveCanvasLayout("SCHEME-001", Map.of(), "testuser");
        verify(schemeMapper, times(2)).updateById(captor.capture());
        assertThat(captor.getValue().getCanvasLayout()).isNull();
    }

    @Test
    void saveCanvasLayout_shouldRejectNonOwner() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-001");
        scheme.setCreatedBy("otheruser");
        when(schemeMapper.selectById("SCHEME-001")).thenReturn(scheme);

        assertThatThrownBy(() -> schemeService.saveCanvasLayout(
                "SCHEME-001", Map.of("1", pos(0.1, 0.1, 1.0, 1)), "otheruser"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("无权操作");
        verify(schemeMapper, never()).updateById(any(Scheme.class));
    }

    @Test
    void saveCanvasLayout_shouldThrowWhenSchemeNotFound() {
        when(schemeMapper.selectById("SCHEME-NONE")).thenReturn(null);

        assertThatThrownBy(() -> schemeService.saveCanvasLayout("SCHEME-NONE", null, "testuser"))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateScheme_shouldClearCanvasLayoutWhenItemsReplaced() {
        // 删项联动清理（V41）：整体替换明细后旧 scheme_item_id 全部失效，画布布局同步清空
        Scheme existingScheme = new Scheme();
        existingScheme.setSchemeId("SCHEME-001");
        existingScheme.setSchemeName("旧方案");
        existingScheme.setStatus("active");
        existingScheme.setCreatedBy("testuser");
        existingScheme.setCanvasLayout("{\"1\":{\"x\":0.12,\"y\":0.30,\"scale\":1.0,\"z\":1}}");

        SchemeItemRequest itemRequest = new SchemeItemRequest();
        itemRequest.setRspuId("RSPU-001");
        itemRequest.setRskuId("RSKU-002");

        SchemeUpdateRequest request = new SchemeUpdateRequest();
        request.setSchemeName("更新后方案");
        request.setItems(List.of(itemRequest));

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-002");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F002");

        SchemeItem savedItem = new SchemeItem();
        savedItem.setSchemeItemId(2L);
        savedItem.setSchemeId("SCHEME-001");
        savedItem.setRspuId("RSPU-001");
        savedItem.setRskuId("RSKU-002");
        savedItem.setFactoryCode("F002");

        when(schemeMapper.selectById("SCHEME-001")).thenReturn(existingScheme);
        when(rskuSupplyMapper.selectBatchIds(List.of("RSKU-002"))).thenReturn(List.of(rsku));
        when(schemeItemMapper.selectList(any())).thenReturn(List.of(savedItem));
        when(rspuMapper.selectList(any())).thenReturn(List.of());
        when(factoryMasterMapper.selectList(any())).thenReturn(List.of());
        when(rskuSupplyMapper.selectList(any())).thenReturn(List.of());
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of());
        when(schemeMapper.selectCount(any())).thenReturn(0L);

        SchemeResponse response = schemeService.updateScheme("SCHEME-001", request);

        assertThat(existingScheme.getCanvasLayout()).isNull();
        assertThat(response.getCanvasLayout()).isNull();
        verify(schemeMapper).updateById(existingScheme);
    }
}
