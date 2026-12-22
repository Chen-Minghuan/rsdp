package com.rsdp.service.order;

import com.rsdp.service.pricing.EffectivePriceRateResolver;
import com.rsdp.service.pricing.PricingService;
import com.rsdp.service.scheme.ProjectService;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.service.system.ConfigService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.OrderCreateRequest;
import com.rsdp.dto.request.OrderUpdateRequest;
import com.rsdp.dto.response.OrderDetailResponse;
import com.rsdp.dto.response.OrderItemResponse;
import com.rsdp.dto.response.OrderListResponse;
import com.rsdp.dto.response.OrderResponse;
import com.rsdp.entity.DesignOrder;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.DesignOrderItem;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.Project;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SchemeItem;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.DesignOrderItemMapper;
import com.rsdp.mapper.CategoryDictMapper;
import com.rsdp.mapper.DesignOrderMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.SchemeItemMapper;
import com.rsdp.mapper.SchemeMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.rsdp.util.IdGenerator;

/**
 * 设计订单服务：由方案生成订单（标准售价 × 折扣率计价）、状态机迁移、归属校验。
 */
@Service
@RequiredArgsConstructor
public class OrderService {

    /** 待确认。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 已确认。 */
    public static final String STATUS_CONFIRMED = "CONFIRMED";
    /** 生产中。 */
    public static final String STATUS_PRODUCING = "PRODUCING";
    /** 已完成（终态）。 */
    public static final String STATUS_COMPLETED = "COMPLETED";
    /** 已取消（终态）。 */
    public static final String STATUS_CANCELLED = "CANCELLED";

    /** 状态机：当前状态 → 允许迁移的目标状态。 */
    private static final Map<String, List<String>> STATUS_TRANSITIONS = Map.of(
        STATUS_PENDING, List.of(STATUS_CONFIRMED, STATUS_CANCELLED),
        STATUS_CONFIRMED, List.of(STATUS_PRODUCING, STATUS_CANCELLED),
        STATUS_PRODUCING, List.of(STATUS_COMPLETED)
    );

    private final DesignOrderMapper designOrderMapper;
    private final DesignOrderItemMapper designOrderItemMapper;
    private final SchemeMapper schemeMapper;
    private final SchemeItemMapper schemeItemMapper;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final RspuMapper rspuMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final CategoryDictMapper categoryDictMapper;
    private final ProjectService projectService;
    private final ConfigService configService;
    private final PricingService pricingService;
    private final EffectivePriceRateResolver priceRateResolver;
    private final OrderNoGenerator orderNoGenerator;
    private final DataScopeHelper dataScopeHelper;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /**
     * 由方案生成订单：标准售价（RSPU 建议销售价优先，否则成本 × 全局加价倍率）× 折扣率
     * （企业 price_ratio 优先于全局 price_rate，语义为乘标准售价的客户折扣），订单生成后价格不可变。
     *
     * <p>RSKU 无法定价（无建议销售价且无出厂价）时整单拦截报错；售价低于成本的项不拦截
     * （清库存场景），在响应 priceWarning 中给出警告。</p>
     *
     * @param request 创建请求
     * @return 订单详情
     */
    @Transactional
    public OrderDetailResponse create(OrderCreateRequest request) {
        String currentUserId = SecurityOperatorContext.currentUserId();
        if (StringUtils.hasText(request.getIdempotencyKey()) && StringUtils.hasText(currentUserId)) {
            DesignOrder existing = designOrderMapper.selectOne(
                new QueryWrapper<DesignOrder>()
                    .eq("created_by", currentUserId)
                    .eq("idempotency_key", request.getIdempotencyKey())
                    .isNull("deleted_at")
            );
            if (existing != null) {
                return detail(existing.getOrderId());
            }
        }

        Scheme scheme = schemeMapper.selectById(request.getSchemeId());
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + request.getSchemeId());
        }
        assertSchemeOwnerOrAdmin(scheme);

        String projectId = null;
        if (StringUtils.hasText(request.getProjectId())) {
            Project project = projectService.getAccessibleProject(request.getProjectId());
            projectId = project.getProjectId();
        }

        List<SchemeItem> schemeItems = schemeItemMapper.selectList(new QueryWrapper<SchemeItem>()
            .eq("scheme_id", scheme.getSchemeId())
            .orderByAsc("sort_order"));
        if (schemeItems.isEmpty()) {
            throw new BusinessException("方案没有方案项，无法生成订单");
        }

        // 数据范围过滤（工厂管理员仅可见自己工厂的项）
        List<SchemeItem> filteredItems = schemeItems.stream()
            .filter(item -> !StringUtils.hasText(item.getFactoryCode())
                || dataScopeHelper.canAccessFactory(item.getFactoryCode()))
            .toList();
        if (filteredItems.isEmpty()) {
            throw new BusinessException("方案项均不在您的数据范围内，无法生成订单");
        }

        BigDecimal priceRate = resolveEffectivePriceRate();

        String orderId = IdGenerator.orderId();

        // 批量预加载 RSKU / RSPU / 主图，消除循环内 N+1
        List<String> rskuIds = filteredItems.stream().map(SchemeItem::getRskuId).distinct().toList();
        List<String> rspuIds = filteredItems.stream().map(SchemeItem::getRspuId).distinct().toList();
        Map<String, RskuSupply> rskuMap = rskuIds.isEmpty()
            ? Map.of()
            : rskuSupplyMapper.selectBatchIds(rskuIds).stream()
                .collect(java.util.stream.Collectors.toMap(RskuSupply::getRskuId, r -> r, (a, b) -> a));
        var variants = pricingService.loadSalePriceVariants(rskuMap.values());
        Map<String, RspuMaster> rspuMap = rspuIds.isEmpty()
            ? Map.of()
            : rspuMapper.selectBatchIds(rspuIds).stream()
                .collect(java.util.stream.Collectors.toMap(RspuMaster::getRspuId, r -> r, (a, b) -> a));
        Map<String, String> primaryImageMap = batchPrimaryImageIds(rspuIds);

        BigDecimal originalTotal = BigDecimal.ZERO;
        BigDecimal finalTotal = BigDecimal.ZERO;
        int maxLeadTime = 0;
        List<DesignOrderItem> items = new java.util.ArrayList<>();

        for (SchemeItem schemeItem : filteredItems) {
            RskuSupply rsku = rskuMap.get(schemeItem.getRskuId());
            if (rsku == null) {
                throw new BusinessException("方案项 RSKU 已失效: " + schemeItem.getRskuId());
            }
            RspuMaster rspu = rspuMap.get(schemeItem.getRspuId());
            int quantity = schemeItem.getQuantity() != null && schemeItem.getQuantity() > 0
                ? schemeItem.getQuantity()
                : 1;
            // 成本价快照（维持原逻辑：出厂价缺失记 0）
            BigDecimal originalPrice = rsku.getFactoryPrice() != null ? rsku.getFactoryPrice() : BigDecimal.ZERO;
            // 标准售价：RSPU 建议销售价优先，否则成本 × 全局加价倍率；无法定价则整单拦截
            BigDecimal salePrice = pricingService.resolveCatalogSalePrice(rspu, rsku, variants);
            if (salePrice == null) {
                throw new BusinessException("产品未定价，请先设置规格或商品销售价: " + schemeItem.getRspuId());
            }
            // 到手单价 = 标准售价 × 折扣率
            BigDecimal finalPrice = salePrice.multiply(priceRate).setScale(2, RoundingMode.HALF_UP);

            originalTotal = originalTotal.add(originalPrice.multiply(BigDecimal.valueOf(quantity)));
            finalTotal = finalTotal.add(finalPrice.multiply(BigDecimal.valueOf(quantity)));
            if (rsku.getLeadTimeDays() != null && rsku.getLeadTimeDays() > maxLeadTime) {
                maxLeadTime = rsku.getLeadTimeDays();
            }

            DesignOrderItem item = new DesignOrderItem();
            item.setOrderId(orderId);
            item.setRspuId(schemeItem.getRspuId());
            item.setRskuId(schemeItem.getRskuId());
            // 商品名称快照：完整商品名称（product_name）优先，空则回退定位标签（positioning_label）
            item.setProductName(rspu != null ? displayProductName(rspu) : null);
            // 空间快照：方案明细的覆盖标签原样冻结（null=跟随产品推导，步骤 5）
            item.setSpaceTag(schemeItem.getSpaceTag());
            item.setModel(rsku.getFactorySku());
            item.setImageId(primaryImageMap.get(schemeItem.getRspuId()));
            item.setQuantity(quantity);
            item.setOriginalPrice(originalPrice);
            item.setFinalPrice(finalPrice);
            item.setListPrice(salePrice);
            item.setFactoryCode(rsku.getFactoryCode());
            item.setSnapshotJson(buildSnapshotJson(rspu, rsku));
            item.setCreatedAt(LocalDateTime.now());
            items.add(item);
        }

        DesignOrder order = new DesignOrder();
        order.setOrderId(orderId);
        order.setProjectId(projectId);
        order.setSchemeId(scheme.getSchemeId());
        order.setReceiverName(request.getReceiverName());
        order.setReceiverPhone(request.getReceiverPhone());
        order.setReceiverArea(request.getReceiverArea());
        order.setReceiverAddress(request.getReceiverAddress());
        order.setOriginalTotalPrice(originalTotal);
        order.setPriceRate(priceRate);
        order.setFinalTotalPrice(finalTotal);
        order.setItemCount(items.size());
        order.setStatus(STATUS_PENDING);
        order.setExpectedLeadTime(maxLeadTime);
        order.setRemark(request.getRemark());
        order.setIdempotencyKey(request.getIdempotencyKey());
        order.setCreatedBy(currentUserId);
        order.setCreatedAt(LocalDateTime.now());
        order.setUpdatedAt(LocalDateTime.now());
        order.setOrderNo(orderNoGenerator.generate());
        designOrderMapper.insert(order);

        designOrderItemMapper.insertBatchSafe(items);

        return detail(orderId);
    }

    /**
     * 解析生效的订单折扣率（乘标准售价的客户折扣）：委托 {@link EffectivePriceRateResolver}
     * （口径单点，营销 Agent 报价共用）。
     *
     * @return 生效折扣率
     */
    private BigDecimal resolveEffectivePriceRate() {
        return priceRateResolver.resolve();
    }

    /**
     * 分页查询订单列表（含各状态计数）。
     *
     * @param status 状态筛选（可选）
     * @param page   页码
     * @param size   每页条数
     * @return 分页与状态计数
     */
    public OrderListResponse list(String status, long page, long size) {
        QueryWrapper<DesignOrder> scope = orderScope();
        if (StringUtils.hasText(status)) {
            scope.eq("status", status);
        }
        scope.orderByDesc("created_at");
        Page<DesignOrder> result = designOrderMapper.selectPage(Page.of(page, size), scope);

        Map<String, Long> statusCounts = new HashMap<>();
        designOrderMapper.selectMaps(orderScope()
                .select("status", "COUNT(*) AS cnt")
                .groupBy("status"))
            .forEach(row -> statusCounts.put((String) row.get("status"), ((Number) row.get("cnt")).longValue()));

        OrderListResponse response = new OrderListResponse();
        response.setTotal(result.getTotal());
        response.setPage(page);
        response.setRows(result.getRecords().stream().map(this::toResponse).toList());
        response.setStatusCounts(statusCounts);
        return response;
    }

    /**
     * 查询订单详情（含明细快照）。
     *
     * @param orderId 订单 ID
     * @return 订单详情
     */
    public OrderDetailResponse detail(String orderId) {
        DesignOrder order = getAccessibleOrder(orderId);
        List<DesignOrderItem> items = designOrderItemMapper.selectList(
            new QueryWrapper<DesignOrderItem>().eq("order_id", orderId).orderByAsc("id"));

        // 空间显示名批量翻译（场景字典；码已删回退码原文）
        Map<String, String> sceneNames = batchSceneNames(items.stream()
            .map(DesignOrderItem::getSpaceTag)
            .filter(StringUtils::hasText)
            .distinct()
            .toList());

        OrderDetailResponse response = new OrderDetailResponse();
        copyBaseFields(toResponse(order), response);
        response.setItems(items.stream().map(item -> toItemResponse(item, sceneNames)).toList());
        response.setPriceWarning(buildPriceWarning(items));
        return response;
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
        return categoryDictMapper.selectList(new QueryWrapper<CategoryDict>()
                .eq("dict_type", "scene")
                .in("dict_code", codes))
            .stream().collect(java.util.stream.Collectors.toMap(
                CategoryDict::getDictCode,
                CategoryDict::getDictName,
                (a, b) -> a));
    }

    /**
     * 汇总售价低于成本的明细为订单级警告（清库存场景提示；无则返回 {@code null}）。
     *
     * @param items 订单明细
     * @return 警告文案或 {@code null}
     */
    private static String buildPriceWarning(List<DesignOrderItem> items) {
        List<String> names = items.stream()
            .filter(item -> PricingService.isBelowCost(item.getListPrice(), item.getOriginalPrice()))
            .map(item -> StringUtils.hasText(item.getProductName()) ? item.getProductName() : item.getRspuId())
            .distinct()
            .toList();
        if (names.isEmpty()) {
            return null;
        }
        return "以下产品售价低于成本：" + String.join("、", names) + "（清库存场景请确认）";
    }

    /**
     * 更新订单收件信息与备注（仅 PENDING 可改）。
     *
     * @param orderId 订单 ID
     * @param request 更新请求
     * @return 更新后的订单
     */
    @Transactional
    public OrderResponse update(String orderId, OrderUpdateRequest request) {
        DesignOrder order = getAccessibleOrder(orderId);
        if (!STATUS_PENDING.equals(order.getStatus())) {
            throw new BusinessException("仅待确认状态的订单可以修改");
        }
        if (request.getReceiverName() != null) {
            order.setReceiverName(StringUtils.hasText(request.getReceiverName()) ? request.getReceiverName() : null);
        }
        if (request.getReceiverPhone() != null) {
            order.setReceiverPhone(StringUtils.hasText(request.getReceiverPhone()) ? request.getReceiverPhone() : null);
        }
        if (request.getReceiverArea() != null) {
            order.setReceiverArea(StringUtils.hasText(request.getReceiverArea()) ? request.getReceiverArea() : null);
        }
        if (request.getReceiverAddress() != null) {
            order.setReceiverAddress(StringUtils.hasText(request.getReceiverAddress()) ? request.getReceiverAddress() : null);
        }
        if (request.getRemark() != null) {
            order.setRemark(StringUtils.hasText(request.getRemark()) ? request.getRemark() : null);
        }
        order.setUpdatedAt(LocalDateTime.now());
        designOrderMapper.updateById(order);
        return toResponse(order);
    }

    /**
     * 订单明细行级改价（仅 PENDING；adjustPrice 为空表示清除改价）。
     *
     * <p>生效到手单价 = adjustPrice（非空优先）否则 finalPrice 快照；
     * 订单 final_total_price 按全部明细 生效单价 × 数量 联动重算。</p>
     *
     * @param orderId     订单 ID
     * @param itemId      明细 ID
     * @param adjustPrice 改价（到手单价，可空）
     * @return 更新后的订单详情
     */
    @Transactional
    public OrderDetailResponse adjustItemPrice(String orderId, Long itemId, BigDecimal adjustPrice) {
        DesignOrder order = getAccessibleOrder(orderId);
        if (!STATUS_PENDING.equals(order.getStatus())) {
            throw new BusinessException("仅待确认状态的订单可以改价");
        }
        DesignOrderItem item = designOrderItemMapper.selectById(itemId);
        if (item == null || !orderId.equals(item.getOrderId())) {
            throw new ResourceNotFoundException("订单明细不存在: " + itemId);
        }

        DesignOrderItem oldSnapshot = snapshotItem(item);
        item.setAdjustPrice(adjustPrice);
        if (adjustPrice != null) {
            // updateById 走 EncryptTypeHandler 加密写入
            designOrderItemMapper.updateById(item);
        } else {
            // 清除改价：显式置 null（updateById 忽略 null 字段）
            designOrderItemMapper.update(null, new UpdateWrapper<DesignOrderItem>()
                .eq("id", itemId)
                .set("adjust_price", null));
        }

        // 联动重算订单到手总价：Σ 生效单价 × 数量
        List<DesignOrderItem> items = designOrderItemMapper.selectList(
            new QueryWrapper<DesignOrderItem>().eq("order_id", orderId));
        BigDecimal finalTotal = BigDecimal.ZERO;
        for (DesignOrderItem orderItem : items) {
            BigDecimal effective = effectivePrice(orderItem);
            if (effective == null) {
                continue;
            }
            int quantity = orderItem.getQuantity() != null && orderItem.getQuantity() > 0
                ? orderItem.getQuantity() : 1;
            finalTotal = finalTotal.add(effective.multiply(BigDecimal.valueOf(quantity)));
        }
        order.setFinalTotalPrice(finalTotal);
        order.setUpdatedAt(LocalDateTime.now());
        designOrderMapper.updateById(order);

        auditLogService.logUpdate("design_order_item", String.valueOf(itemId), oldSnapshot, item,
            SecurityOperatorContext.currentUsername());
        return detail(orderId);
    }

    /**
     * 计算明细生效到手单价：行级改价优先，其次到手价快照。
     *
     * @param item 订单明细
     * @return 生效单价
     */
    private static BigDecimal effectivePrice(DesignOrderItem item) {
        return item.getAdjustPrice() != null ? item.getAdjustPrice() : item.getFinalPrice();
    }

    private DesignOrderItem snapshotItem(DesignOrderItem source) {
        DesignOrderItem copy = new DesignOrderItem();
        copy.setId(source.getId());
        copy.setOrderId(source.getOrderId());
        copy.setRspuId(source.getRspuId());
        copy.setRskuId(source.getRskuId());
        copy.setProductName(source.getProductName());
        copy.setQuantity(source.getQuantity());
        copy.setOriginalPrice(source.getOriginalPrice());
        copy.setFinalPrice(source.getFinalPrice());
        copy.setAdjustPrice(source.getAdjustPrice());
        copy.setFactoryCode(source.getFactoryCode());
        return copy;
    }

    /**
     * 订单状态迁移（状态机校验）。
     *
     * @param orderId     订单 ID
     * @param targetStatus 目标状态
     * @return 更新后的订单
     */
    @Transactional
    public OrderResponse updateStatus(String orderId, String targetStatus) {
        DesignOrder order = getAccessibleOrder(orderId);
        String currentStatus = order.getStatus();
        List<String> allowed = STATUS_TRANSITIONS.getOrDefault(currentStatus, List.of());
        if (!allowed.contains(targetStatus)) {
            throw new BusinessException(
                "订单状态不允许从「" + currentStatus + "」变更为「" + targetStatus + "」");
        }

        DesignOrder update = new DesignOrder();
        update.setStatus(targetStatus);
        update.setUpdatedAt(LocalDateTime.now());
        int affected = designOrderMapper.update(update, new QueryWrapper<DesignOrder>()
            .eq("order_id", orderId)
            .eq("status", currentStatus));
        if (affected == 0) {
            throw new BusinessException("订单状态已被其他操作修改，请刷新后重试");
        }

        order.setStatus(targetStatus);
        order.setUpdatedAt(update.getUpdatedAt());
        return toResponse(order);
    }

    /**
     * 校验订单存在且当前用户可访问（创建人或 ADMIN）。
     *
     * @param orderId 订单 ID
     * @return 订单实体
     */
    public DesignOrder getAccessibleOrder(String orderId) {
        DesignOrder order = designOrderMapper.selectById(orderId);
        if (order == null) {
            throw new ResourceNotFoundException("订单不存在: " + orderId);
        }
        if (!SecurityOperatorContext.isCurrentUserAdmin()
            && !order.getCreatedBy().equals(SecurityOperatorContext.currentUserId())) {
            throw new ForbiddenException("无权访问该订单: " + orderId);
        }
        return order;
    }

    private void assertSchemeOwnerOrAdmin(Scheme scheme) {
        if (!SecurityOperatorContext.isCurrentUserAdmin()
            && !SecurityOperatorContext.currentUsername().equals(scheme.getCreatedBy())) {
            throw new ForbiddenException("无权基于该方案创建订单: " + scheme.getSchemeId());
        }
    }

    private QueryWrapper<DesignOrder> orderScope() {
        QueryWrapper<DesignOrder> wrapper = new QueryWrapper<>();
        if (!SecurityOperatorContext.isCurrentUserAdmin()) {
            wrapper.eq("created_by", SecurityOperatorContext.currentUserId());
        }
        return wrapper;
    }

    /**
     * 批量查询指定 RSPU 的主图 ID。
     *
     * @param rspuIds RSPU ID 列表
     * @return RSPU ID → 主图 ID 映射
     */
    private Map<String, String> batchPrimaryImageIds(List<String> rspuIds) {
        if (rspuIds.isEmpty()) {
            return Map.of();
        }
        List<ImageAssets> images = imageAssetsMapper.selectList(new QueryWrapper<ImageAssets>()
            .in("rspu_id", rspuIds)
            .eq("is_primary", true));
        Map<String, String> result = new HashMap<>();
        for (ImageAssets image : images) {
            // 同一 RSPU 可能有多张主图（异常数据），取第一条即可
            result.putIfAbsent(image.getRspuId(), image.getImageId());
        }
        return result;
    }

    /**
     * 订单明细商品名称快照口径：完整商品名称（rspu_master.product_name）优先，
     * 为空时回退定位标签（positioning_label）。仅影响新订单，存量订单快照不变。
     *
     * @param rspu 产品主档
     * @return 商品名称快照
     */
    private static String displayProductName(RspuMaster rspu) {
        return StringUtils.hasText(rspu.getProductName()) ? rspu.getProductName() : rspu.getPositioningLabel();
    }

    private String buildSnapshotJson(RspuMaster rspu, RskuSupply rsku) {
        try {
            Map<String, Object> snapshot = new HashMap<>();
            if (rspu != null) {
                snapshot.put("positioningLabel", rspu.getPositioningLabel());
                snapshot.put("colorPrimaryName", rspu.getColorPrimaryName());
                snapshot.put("materialTags", rspu.getMaterialTags());
                snapshot.put("sceneTags", rspu.getSceneTags());
                snapshot.put("keySpecs", rspu.getKeySpecs());
            }
            snapshot.put("factorySku", rsku.getFactorySku());
            snapshot.put("materialCode", rsku.getMaterialCode());
            snapshot.put("leadTimeDays", rsku.getLeadTimeDays());
            snapshot.put("moq", rsku.getMoq());
            return objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException e) {
            throw new BusinessException("商品快照序列化失败: " + e.getMessage());
        }
    }

    private OrderResponse toResponse(DesignOrder order) {
        OrderResponse response = new OrderResponse();
        copyBaseFields(response, order);
        return response;
    }

    private void copyBaseFields(OrderResponse response, DesignOrder order) {
        response.setOrderId(order.getOrderId());
        response.setOrderNo(order.getOrderNo());
        response.setProjectId(order.getProjectId());
        response.setSchemeId(order.getSchemeId());
        response.setReceiverName(order.getReceiverName());
        response.setReceiverPhone(order.getReceiverPhone());
        response.setReceiverArea(order.getReceiverArea());
        response.setReceiverAddress(order.getReceiverAddress());
        response.setOriginalTotalPrice(order.getOriginalTotalPrice());
        response.setPriceRate(order.getPriceRate());
        response.setFinalTotalPrice(order.getFinalTotalPrice());
        response.setItemCount(order.getItemCount());
        response.setStatus(order.getStatus());
        response.setExpectedLeadTime(order.getExpectedLeadTime());
        response.setRemark(order.getRemark());
        response.setInviteExpireAt(order.getInviteExpireAt());
        response.setInviteConfirmedAt(order.getInviteConfirmedAt());
        response.setContractFileId(order.getContractFileId());
        response.setCreatedBy(order.getCreatedBy());
        response.setCreatedAt(order.getCreatedAt());
        response.setUpdatedAt(order.getUpdatedAt());
    }

    private void copyBaseFields(OrderResponse source, OrderDetailResponse target) {
        target.setOrderId(source.getOrderId());
        target.setOrderNo(source.getOrderNo());
        target.setProjectId(source.getProjectId());
        target.setSchemeId(source.getSchemeId());
        target.setReceiverName(source.getReceiverName());
        target.setReceiverPhone(source.getReceiverPhone());
        target.setReceiverArea(source.getReceiverArea());
        target.setReceiverAddress(source.getReceiverAddress());
        target.setOriginalTotalPrice(source.getOriginalTotalPrice());
        target.setPriceRate(source.getPriceRate());
        target.setFinalTotalPrice(source.getFinalTotalPrice());
        target.setItemCount(source.getItemCount());
        target.setStatus(source.getStatus());
        target.setExpectedLeadTime(source.getExpectedLeadTime());
        target.setRemark(source.getRemark());
        target.setInviteExpireAt(source.getInviteExpireAt());
        target.setInviteConfirmedAt(source.getInviteConfirmedAt());
        target.setContractFileId(source.getContractFileId());
        target.setCreatedBy(source.getCreatedBy());
        target.setCreatedAt(source.getCreatedAt());
        target.setUpdatedAt(source.getUpdatedAt());
    }

    private OrderItemResponse toItemResponse(DesignOrderItem item, Map<String, String> sceneNames) {
        OrderItemResponse response = new OrderItemResponse();
        response.setId(item.getId());
        response.setRspuId(item.getRspuId());
        response.setRskuId(item.getRskuId());
        response.setProductName(item.getProductName());
        response.setModel(item.getModel());
        response.setImageId(item.getImageId());
        response.setQuantity(item.getQuantity());
        if (StringUtils.hasText(item.getSpaceTag())) {
            response.setSpaceTag(item.getSpaceTag());
            response.setSpaceTagName(sceneNames.getOrDefault(item.getSpaceTag(), item.getSpaceTag()));
        }
        response.setOriginalPrice(item.getOriginalPrice());
        response.setFinalPrice(item.getFinalPrice());
        response.setAdjustPrice(item.getAdjustPrice());
        response.setListPrice(item.getListPrice());
        response.setBelowCost(PricingService.isBelowCost(item.getListPrice(), item.getOriginalPrice()));
        BigDecimal effective = effectivePrice(item);
        response.setEffectivePrice(effective);
        response.setFactoryCode(item.getFactoryCode());
        int quantity = item.getQuantity() != null && item.getQuantity() > 0 ? item.getQuantity() : 1;
        response.setSubtotal(effective != null
            ? effective.multiply(BigDecimal.valueOf(quantity))
            : null);
        return response;
    }
}
