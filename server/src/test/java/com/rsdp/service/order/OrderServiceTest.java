package com.rsdp.service.order;

import com.rsdp.service.pricing.EffectivePriceRateResolver;
import com.rsdp.service.pricing.PricingService;
import com.rsdp.service.scheme.ProjectService;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.service.system.ConfigService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rsdp.dto.request.OrderCreateRequest;
import com.rsdp.dto.request.OrderUpdateRequest;
import com.rsdp.dto.response.OrderDetailResponse;
import com.rsdp.dto.response.OrderListResponse;
import com.rsdp.dto.response.OrderResponse;
import com.rsdp.entity.DesignOrder;
import com.rsdp.entity.DesignOrderItem;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SchemeItem;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.DesignOrderItemMapper;
import com.rsdp.mapper.DesignOrderMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.SchemeItemMapper;
import com.rsdp.mapper.SchemeMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link OrderService} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private DesignOrderMapper designOrderMapper;

    @Mock
    private DesignOrderItemMapper designOrderItemMapper;

    @Mock
    private SchemeMapper schemeMapper;

    @Mock
    private SchemeItemMapper schemeItemMapper;

    @Mock
    private RskuSupplyMapper rskuSupplyMapper;

    @Mock
    private RspuMapper rspuMapper;

    @Mock
    private ImageAssetsMapper imageAssetsMapper;

    @Mock
    private com.rsdp.mapper.CategoryDictMapper categoryDictMapper;

    @Mock
    private ProjectService projectService;

    @Mock
    private ConfigService configService;

    @Mock
    private EffectivePriceRateResolver priceRateResolver;

    @Mock
    private PricingService pricingService;

    @Mock
    private OrderNoGenerator orderNoGenerator;

    @Mock
    private DataScopeHelper dataScopeHelper;

    @Mock
    private AuditLogService auditLogService;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private OrderService orderService;

    private Scheme ownedScheme() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-1");
        scheme.setSchemeName("客厅方案");
        scheme.setCreatedBy("designer1");
        return scheme;
    }

    private DesignOrder pendingOrder() {
        DesignOrder order = new DesignOrder();
        order.setOrderId("ORD-1");
        order.setOrderNo("DO-20260715-001");
        order.setStatus(OrderService.STATUS_PENDING);
        order.setCreatedBy("user-1");
        return order;
    }

    private void stubDataScope() {
        lenient().when(dataScopeHelper.canAccessFactory(anyString())).thenReturn(true);
    }

    @Test
    void createShouldSnapshotPricesWithPriceRate() {
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(ownedScheme());

        SchemeItem item = new SchemeItem();
        item.setSchemeId("SCHEME-1");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryCode("F001");
        item.setQuantity(2);
        item.setSpaceTag("LIVING");
        when(schemeItemMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(item));
        stubDataScope();

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        rsku.setFactorySku("FS-100");
        rsku.setFactoryPrice(new BigDecimal("1000.00"));
        rsku.setLeadTimeDays(25);
        when(rskuSupplyMapper.selectBatchIds(anyList())).thenReturn(List.of(rsku));

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("布艺沙发");
        rspu.setProductName("像素沙发");
        rspu.setRetailPrice(new BigDecimal("2500.00"));
        when(rspuMapper.selectBatchIds(anyList())).thenReturn(List.of(rspu));
        when(imageAssetsMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        com.rsdp.entity.CategoryDict living = new com.rsdp.entity.CategoryDict();
        living.setDictCode("LIVING");
        living.setDictName("客厅");
        when(categoryDictMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(living));
        when(priceRateResolver.resolve()).thenReturn(new BigDecimal("0.8"));
        // 标准售价：RSPU 建议销售价 2500 优先
        when(pricingService.resolveCatalogSalePrice(any(), any(), any())).thenReturn(new BigDecimal("2500.00"));
        when(orderNoGenerator.generate()).thenReturn("DO-20260715-001");

        AtomicReference<DesignOrder> insertedOrder = new AtomicReference<>();
        when(designOrderMapper.insert(any(DesignOrder.class))).thenAnswer(inv -> {
            insertedOrder.set(inv.getArgument(0));
            return 1;
        });
        when(designOrderMapper.selectById(anyString())).thenAnswer(inv -> {
            DesignOrder saved = insertedOrder.get();
            return saved != null && saved.getOrderId().equals(inv.getArgument(0)) ? saved : null;
        });
        AtomicReference<List<DesignOrderItem>> insertedItems = new AtomicReference<>(List.of());
        when(designOrderItemMapper.insertBatchSafe(anyList())).thenAnswer(inv -> {
            insertedItems.set(inv.getArgument(0));
            return 1;
        });
        when(designOrderItemMapper.selectList(any(QueryWrapper.class)))
            .thenAnswer(inv -> insertedItems.get());

        OrderCreateRequest request = new OrderCreateRequest();
        request.setSchemeId("SCHEME-1");
        request.setReceiverName("张三");

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.currentUsername()).thenReturn("designer1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            OrderDetailResponse response = orderService.create(request);

            // 成本快照：1000 × 2 = 2000；到手价 = 标准售价 2500 × 0.8 = 2000，数量 2
            assertThat(response.getOriginalTotalPrice()).isEqualByComparingTo("2000.00");
            assertThat(response.getFinalTotalPrice()).isEqualByComparingTo("4000.00");
            assertThat(response.getPriceRate()).isEqualByComparingTo("0.8");
            assertThat(response.getStatus()).isEqualTo(OrderService.STATUS_PENDING);
            assertThat(response.getItemCount()).isEqualTo(1);
            assertThat(response.getExpectedLeadTime()).isEqualTo(25);
            assertThat(response.getPriceWarning()).isNull();
            assertThat(response.getItems()).hasSize(1);
            assertThat(response.getItems().get(0).getOriginalPrice()).isEqualByComparingTo("1000.00");
            assertThat(response.getItems().get(0).getListPrice()).isEqualByComparingTo("2500.00");
            assertThat(response.getItems().get(0).getFinalPrice()).isEqualByComparingTo("2000.00");
            assertThat(response.getItems().get(0).isBelowCost()).isFalse();
            assertThat(response.getItems().get(0).getProductName()).isEqualTo("像素沙发");
            assertThat(response.getItems().get(0).getSubtotal()).isEqualByComparingTo("4000.00");
            // 空间快照：方案明细 space_tag 复制到订单项，显示名走场景字典翻译
            assertThat(response.getItems().get(0).getSpaceTag()).isEqualTo("LIVING");
            assertThat(response.getItems().get(0).getSpaceTagName()).isEqualTo("客厅");
        }
    }

    @Test
    void createShouldApplyAutoMarkupSalePrice() {
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(ownedScheme());

        SchemeItem item = new SchemeItem();
        item.setSchemeId("SCHEME-1");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryCode("F001");
        item.setQuantity(1);
        when(schemeItemMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(item));
        stubDataScope();

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        rsku.setFactoryPrice(new BigDecimal("1000.00"));
        when(rskuSupplyMapper.selectBatchIds(anyList())).thenReturn(List.of(rsku));
        // 无建议销售价：标准售价由 PricingService 自动加价（成本 1000 × 2.5）
        when(rspuMapper.selectBatchIds(anyList())).thenReturn(List.of(new RspuMaster()));
        when(imageAssetsMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        when(priceRateResolver.resolve()).thenReturn(BigDecimal.ONE);
        when(pricingService.resolveCatalogSalePrice(any(), any(), any())).thenReturn(new BigDecimal("2500.00"));
        when(orderNoGenerator.generate()).thenReturn("DO-20260715-003");

        AtomicReference<DesignOrder> insertedOrder = new AtomicReference<>();
        when(designOrderMapper.insert(any(DesignOrder.class))).thenAnswer(inv -> {
            insertedOrder.set(inv.getArgument(0));
            return 1;
        });
        when(designOrderMapper.selectById(anyString())).thenAnswer(inv -> {
            DesignOrder saved = insertedOrder.get();
            return saved != null && saved.getOrderId().equals(inv.getArgument(0)) ? saved : null;
        });
        AtomicReference<List<DesignOrderItem>> insertedItems = new AtomicReference<>(List.of());
        when(designOrderItemMapper.insertBatchSafe(anyList())).thenAnswer(inv -> {
            insertedItems.set(inv.getArgument(0));
            return 1;
        });
        when(designOrderItemMapper.selectList(any(QueryWrapper.class)))
            .thenAnswer(inv -> insertedItems.get());

        OrderCreateRequest request = new OrderCreateRequest();
        request.setSchemeId("SCHEME-1");

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.currentUsername()).thenReturn("designer1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            OrderDetailResponse response = orderService.create(request);

            // 自动加价：标准售价 2500，折扣率 1 → 到手 2500
            assertThat(response.getItems().get(0).getListPrice()).isEqualByComparingTo("2500.00");
            assertThat(response.getItems().get(0).getFinalPrice()).isEqualByComparingTo("2500.00");
            assertThat(response.getFinalTotalPrice()).isEqualByComparingTo("2500.00");
        }
    }

    @Test
    void createShouldRejectUnpricedRsku() {
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(ownedScheme());

        SchemeItem item = new SchemeItem();
        item.setSchemeId("SCHEME-1");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryCode("F001");
        item.setQuantity(1);
        when(schemeItemMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(item));
        stubDataScope();

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        when(rskuSupplyMapper.selectBatchIds(anyList())).thenReturn(List.of(rsku));
        when(rspuMapper.selectBatchIds(anyList())).thenReturn(List.of(new RspuMaster()));
        when(imageAssetsMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        when(priceRateResolver.resolve()).thenReturn(BigDecimal.ONE);
        // 无建议销售价且无出厂价：无法定价
        when(pricingService.resolveCatalogSalePrice(any(), any(), any())).thenReturn(null);

        OrderCreateRequest request = new OrderCreateRequest();
        request.setSchemeId("SCHEME-1");

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.currentUsername()).thenReturn("designer1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            assertThatThrownBy(() -> orderService.create(request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未定价")
                .hasMessageContaining("RSPU-001");
            verify(designOrderMapper, never()).insert(any(DesignOrder.class));
        }
    }

    @Test
    void createShouldWarnWhenSalePriceBelowCost() {
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(ownedScheme());

        SchemeItem item = new SchemeItem();
        item.setSchemeId("SCHEME-1");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryCode("F001");
        item.setQuantity(1);
        when(schemeItemMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(item));
        stubDataScope();

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        rsku.setFactoryPrice(new BigDecimal("1000.00"));
        when(rskuSupplyMapper.selectBatchIds(anyList())).thenReturn(List.of(rsku));

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-001");
        rspu.setPositioningLabel("布艺沙发");
        when(rspuMapper.selectBatchIds(anyList())).thenReturn(List.of(rspu));
        when(imageAssetsMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        when(priceRateResolver.resolve()).thenReturn(BigDecimal.ONE);
        // 清库存：建议销售价 800 低于成本 1000，允许继续但给出警告
        when(pricingService.resolveCatalogSalePrice(any(), any(), any())).thenReturn(new BigDecimal("800.00"));
        when(orderNoGenerator.generate()).thenReturn("DO-20260715-004");

        AtomicReference<DesignOrder> insertedOrder = new AtomicReference<>();
        when(designOrderMapper.insert(any(DesignOrder.class))).thenAnswer(inv -> {
            insertedOrder.set(inv.getArgument(0));
            return 1;
        });
        when(designOrderMapper.selectById(anyString())).thenAnswer(inv -> {
            DesignOrder saved = insertedOrder.get();
            return saved != null && saved.getOrderId().equals(inv.getArgument(0)) ? saved : null;
        });
        AtomicReference<List<DesignOrderItem>> insertedItems = new AtomicReference<>(List.of());
        when(designOrderItemMapper.insertBatchSafe(anyList())).thenAnswer(inv -> {
            insertedItems.set(inv.getArgument(0));
            return 1;
        });
        when(designOrderItemMapper.selectList(any(QueryWrapper.class)))
            .thenAnswer(inv -> insertedItems.get());

        OrderCreateRequest request = new OrderCreateRequest();
        request.setSchemeId("SCHEME-1");

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.currentUsername()).thenReturn("designer1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            OrderDetailResponse response = orderService.create(request);

            assertThat(response.getItems().get(0).isBelowCost()).isTrue();
            // 无完整商品名称时快照回退定位标签，priceWarning 同步使用
            assertThat(response.getItems().get(0).getProductName()).isEqualTo("布艺沙发");
            assertThat(response.getPriceWarning())
                .contains("售价低于成本")
                .contains("布艺沙发")
                .contains("清库存");
        }
    }

    @Test
    void createShouldUseCompanyPriceRatioWhenUserInCompany() {
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(ownedScheme());

        SchemeItem item = new SchemeItem();
        item.setSchemeId("SCHEME-1");
        item.setRspuId("RSPU-001");
        item.setRskuId("RSKU-001");
        item.setFactoryCode("F001");
        item.setQuantity(2);
        when(schemeItemMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(item));
        stubDataScope();

        RskuSupply rsku = new RskuSupply();
        rsku.setRskuId("RSKU-001");
        rsku.setRspuId("RSPU-001");
        rsku.setFactoryCode("F001");
        rsku.setFactorySku("FS-100");
        rsku.setFactoryPrice(new BigDecimal("1000.00"));
        when(rskuSupplyMapper.selectBatchIds(anyList())).thenReturn(List.of(rsku));
        when(rspuMapper.selectBatchIds(anyList())).thenReturn(List.of(new RspuMaster()));
        when(imageAssetsMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        // 企业折扣率 0.9 优先于全局 0.8（由 EffectivePriceRateResolver 收口）
        when(priceRateResolver.resolve()).thenReturn(new BigDecimal("0.9"));
        when(pricingService.resolveCatalogSalePrice(any(), any(), any())).thenReturn(new BigDecimal("1000.00"));
        when(orderNoGenerator.generate()).thenReturn("DO-20260715-002");

        AtomicReference<DesignOrder> insertedOrder = new AtomicReference<>();
        when(designOrderMapper.insert(any(DesignOrder.class))).thenAnswer(inv -> {
            insertedOrder.set(inv.getArgument(0));
            return 1;
        });
        when(designOrderMapper.selectById(anyString())).thenAnswer(inv -> {
            DesignOrder saved = insertedOrder.get();
            return saved != null && saved.getOrderId().equals(inv.getArgument(0)) ? saved : null;
        });
        AtomicReference<List<DesignOrderItem>> insertedItems = new AtomicReference<>(List.of());
        when(designOrderItemMapper.insertBatchSafe(anyList())).thenAnswer(inv -> {
            insertedItems.set(inv.getArgument(0));
            return 1;
        });
        when(designOrderItemMapper.selectList(any(QueryWrapper.class)))
            .thenAnswer(inv -> insertedItems.get());

        OrderCreateRequest request = new OrderCreateRequest();
        request.setSchemeId("SCHEME-1");
        request.setReceiverName("张三");

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.currentUsername()).thenReturn("designer1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            OrderDetailResponse response = orderService.create(request);

            // 到手价：标准售价 1000 × 0.9（企业折扣率）= 900，数量 2
            assertThat(response.getPriceRate()).isEqualByComparingTo("0.9");
            assertThat(response.getFinalTotalPrice()).isEqualByComparingTo("1800.00");
            assertThat(response.getItems().get(0).getFinalPrice()).isEqualByComparingTo("900.00");
        }
    }

    @Test
    void createShouldRejectMissingScheme() {
        when(schemeMapper.selectById("SCHEME-X")).thenReturn(null);

        OrderCreateRequest request = new OrderCreateRequest();
        request.setSchemeId("SCHEME-X");

        assertThatThrownBy(() -> orderService.create(request))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("方案不存在");
    }

    @Test
    void createShouldRejectNonOwnerScheme() {
        Scheme scheme = new Scheme();
        scheme.setSchemeId("SCHEME-1");
        scheme.setCreatedBy("other");
        when(schemeMapper.selectById("SCHEME-1")).thenReturn(scheme);

        OrderCreateRequest request = new OrderCreateRequest();
        request.setSchemeId("SCHEME-1");

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);
            when(SecurityOperatorContext.currentUsername()).thenReturn("designer1");

            assertThatThrownBy(() -> orderService.create(request))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("无权");
        }
    }

    @Test
    void adjustItemPriceShouldRecomputeOrderTotal() {
        DesignOrder order = pendingOrder();
        when(designOrderMapper.selectById("ORD-1")).thenReturn(order);

        DesignOrderItem item1 = new DesignOrderItem();
        item1.setId(1L);
        item1.setOrderId("ORD-1");
        item1.setRspuId("RSPU-001");
        item1.setFinalPrice(new BigDecimal("800.00"));
        item1.setQuantity(2);
        DesignOrderItem item2 = new DesignOrderItem();
        item2.setId(2L);
        item2.setOrderId("ORD-1");
        item2.setRspuId("RSPU-002");
        item2.setFinalPrice(new BigDecimal("800.00"));
        item2.setQuantity(1);
        when(designOrderItemMapper.selectById(1L)).thenReturn(item1);
        when(designOrderItemMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(item1, item2));

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.currentUsername()).thenReturn("designer1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            OrderDetailResponse response = orderService.adjustItemPrice("ORD-1", 1L, new BigDecimal("500.00"));

            // 总价联动：500×2 + 800×1 = 1800
            assertThat(order.getFinalTotalPrice()).isEqualByComparingTo("1800.00");
            verify(designOrderItemMapper).updateById(any(DesignOrderItem.class));
            verify(designOrderMapper).updateById(any(DesignOrder.class));
            verify(auditLogService).logUpdate(eq("design_order_item"), eq("1"), any(), any(DesignOrderItem.class), any());
            // 明细响应暴露改价与生效单价
            assertThat(response.getItems().get(0).getAdjustPrice()).isEqualByComparingTo("500.00");
            assertThat(response.getItems().get(0).getEffectivePrice()).isEqualByComparingTo("500.00");
            assertThat(response.getItems().get(0).getSubtotal()).isEqualByComparingTo("1000.00");
            assertThat(response.getItems().get(1).getEffectivePrice()).isEqualByComparingTo("800.00");
        }
    }

    @Test
    void adjustItemPriceShouldClearAndFallbackToSnapshot() {
        DesignOrder order = pendingOrder();
        when(designOrderMapper.selectById("ORD-1")).thenReturn(order);

        DesignOrderItem item = new DesignOrderItem();
        item.setId(1L);
        item.setOrderId("ORD-1");
        item.setRspuId("RSPU-001");
        item.setFinalPrice(new BigDecimal("800.00"));
        item.setAdjustPrice(new BigDecimal("500.00"));
        item.setQuantity(2);
        when(designOrderItemMapper.selectById(1L)).thenReturn(item);
        when(designOrderItemMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(item));

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            OrderDetailResponse response = orderService.adjustItemPrice("ORD-1", 1L, null);

            // 清除改价后回退快照价：800×2 = 1600
            assertThat(order.getFinalTotalPrice()).isEqualByComparingTo("1600.00");
            verify(designOrderItemMapper).update(any(), any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
            assertThat(response.getItems().get(0).getAdjustPrice()).isNull();
            assertThat(response.getItems().get(0).getEffectivePrice()).isEqualByComparingTo("800.00");
        }
    }

    @Test
    void adjustItemPriceShouldRejectNonPendingOrder() {
        DesignOrder order = pendingOrder();
        order.setStatus(OrderService.STATUS_CONFIRMED);
        when(designOrderMapper.selectById("ORD-1")).thenReturn(order);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            assertThatThrownBy(() -> orderService.adjustItemPrice("ORD-1", 1L, new BigDecimal("500")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("待确认");
            verify(designOrderItemMapper, never()).updateById(any(DesignOrderItem.class));
        }
    }

    @Test
    void adjustItemPriceShouldRejectItemNotInOrder() {
        DesignOrder order = pendingOrder();
        when(designOrderMapper.selectById("ORD-1")).thenReturn(order);
        DesignOrderItem other = new DesignOrderItem();
        other.setId(9L);
        other.setOrderId("ORD-2");
        when(designOrderItemMapper.selectById(9L)).thenReturn(other);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            assertThatThrownBy(() -> orderService.adjustItemPrice("ORD-1", 9L, new BigDecimal("500")))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("订单明细不存在");
        }
    }

    @Test
    void updateShouldRejectNonPendingOrder() {
        DesignOrder order = pendingOrder();
        order.setStatus(OrderService.STATUS_CONFIRMED);
        when(designOrderMapper.selectById("ORD-1")).thenReturn(order);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            assertThatThrownBy(() -> orderService.update("ORD-1", new OrderUpdateRequest()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("待确认");
        }
    }

    @Test
    void updateStatusShouldAllowLegalTransition() {
        when(designOrderMapper.selectById("ORD-1")).thenReturn(pendingOrder());
        when(designOrderMapper.update(any(DesignOrder.class), any(QueryWrapper.class))).thenReturn(1);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            OrderResponse response = orderService.updateStatus("ORD-1", OrderService.STATUS_CONFIRMED);

            assertThat(response.getStatus()).isEqualTo(OrderService.STATUS_CONFIRMED);
        }
        verify(designOrderMapper).update(any(DesignOrder.class), any(QueryWrapper.class));
    }

    @Test
    void updateStatusShouldFailWhenConcurrentlyModified() {
        when(designOrderMapper.selectById("ORD-1")).thenReturn(pendingOrder());
        when(designOrderMapper.update(any(DesignOrder.class), any(QueryWrapper.class))).thenReturn(0);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            assertThatThrownBy(() -> orderService.updateStatus("ORD-1", OrderService.STATUS_CONFIRMED))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被其他操作修改");
        }
    }

    @Test
    void updateStatusShouldRejectIllegalTransition() {
        when(designOrderMapper.selectById("ORD-1")).thenReturn(pendingOrder());

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            assertThatThrownBy(() -> orderService.updateStatus("ORD-1", OrderService.STATUS_COMPLETED))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许");
        }
    }

    @Test
    void updateStatusShouldRejectTerminalState() {
        DesignOrder order = pendingOrder();
        order.setStatus(OrderService.STATUS_CANCELLED);
        when(designOrderMapper.selectById("ORD-1")).thenReturn(order);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            assertThatThrownBy(() -> orderService.updateStatus("ORD-1", OrderService.STATUS_CONFIRMED))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许");
        }
    }

    @Test
    void listShouldReturnStatusCounts() {
        Page<DesignOrder> page = Page.of(1, 10);
        page.setRecords(List.of(pendingOrder()));
        page.setTotal(1);
        when(designOrderMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(page);
        when(designOrderMapper.selectMaps(any(QueryWrapper.class))).thenReturn(List.of(
            Map.of("status", "PENDING", "cnt", 1L)
        ));

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            when(SecurityOperatorContext.isCurrentUserAdmin()).thenReturn(false);

            OrderListResponse response = orderService.list(null, 1, 10);

            assertThat(response.getTotal()).isEqualTo(1);
            assertThat(response.getStatusCounts()).containsEntry("PENDING", 1L);
        }
    }
}
