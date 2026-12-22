package com.rsdp.service.scheme;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rsdp.common.PageResult;
import com.rsdp.dto.request.CopyFromTemplateRequest;
import com.rsdp.dto.request.SaveCanvasLayoutRequest;
import com.rsdp.dto.request.SchemeCreateRequest;
import com.rsdp.dto.request.SchemeItemReorderRequest;
import com.rsdp.dto.request.SchemeItemRequest;
import com.rsdp.dto.request.SchemeShareRequest;
import com.rsdp.dto.request.SchemeTemplateRequest;
import com.rsdp.dto.request.SchemeUpdateRequest;
import com.rsdp.dto.response.CopyFromTemplateResponse;
import com.rsdp.dto.response.QuoteResponse;
import com.rsdp.dto.response.SchemeResponse;
import com.rsdp.dto.response.SchemeSummaryResponse;
import com.rsdp.entity.Project;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SchemeItem;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.DesignOrderMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.SchemeItemMapper;
import com.rsdp.mapper.SchemeMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 搭配方案服务。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SchemeService {

    private final SchemeMapper schemeMapper;
    private final SchemeItemMapper schemeItemMapper;
    private final DesignOrderMapper designOrderMapper;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final DataScopeHelper dataScopeHelper;
    private final ProjectService projectService;
    private final SchemeSalePriceService schemeSalePriceService;
    private final AuditLogService auditLogService;
    private final SchemeLayout schemeLayout;
    private final SchemePresentation schemePresentation;
    private final SchemeQuotes schemeQuotes;
    private final SchemeTemplates schemeTemplates;

    /** 单个方案允许的最大明细项数量（性能与安全阈值）。 */
    public static final int MAX_SCHEME_ITEMS = 50;

    /**
     * 创建搭配方案。
     *
     * @param request 创建请求
     * @return 方案详情
     */
    @Transactional
    public SchemeResponse createScheme(SchemeCreateRequest request) {
        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new BusinessException("方案项不能为空");
        }
        if (request.getItems().size() > MAX_SCHEME_ITEMS) {
            throw new BusinessException("方案项数量不能超过 " + MAX_SCHEME_ITEMS + " 个");
        }
        if (!StringUtils.hasText(request.getSchemeName())) {
            throw new BusinessException("方案名称不能为空");
        }

        String schemeId = IdGenerator.schemeId();

        // 按 rskuId 去重并聚合数量，保留第一次出现的顺序
        Map<String, SchemeItemRequest> uniqueItemMap = new java.util.LinkedHashMap<>();
        Map<String, Integer> quantityMap = new java.util.LinkedHashMap<>();
        for (SchemeItemRequest item : request.getItems()) {
            if (item.getRskuId() == null) {
                continue;
            }
            int quantity = item.getQuantity() != null && item.getQuantity() > 0
                ? item.getQuantity()
                : 1;
            uniqueItemMap.putIfAbsent(item.getRskuId(), item);
            quantityMap.merge(item.getRskuId(), quantity, Integer::sum);
        }
        List<SchemeItemRequest> distinctItems = new java.util.ArrayList<>(uniqueItemMap.values());
        if (distinctItems.isEmpty()) {
            throw new BusinessException("没有有效的方案项");
        }

        BigDecimal totalPrice = BigDecimal.ZERO;
        int maxLeadTimeDays = 0;
        Set<String> factoryCodes = new HashSet<>();

        // 先校验并汇总，避免写入脏数据
        List<SchemeItem> schemeItems = new java.util.ArrayList<>();
        var supplies = SchemePrices.supplies(rskuSupplyMapper, uniqueItemMap.keySet());
        for (int i = 0; i < distinctItems.size(); i++) {
            SchemeItemRequest itemRequest = distinctItems.get(i);
            RskuSupply rsku = supplies.get(itemRequest.getRskuId());
            if (rsku == null) {
                throw new ResourceNotFoundException("RSKU 不存在: " + itemRequest.getRskuId());
            }
            if (!rsku.getRspuId().equals(itemRequest.getRspuId())) {
                throw new BusinessException(
                    "RSKU 与 RSPU 不匹配: " + itemRequest.getRskuId());
            }
            if (!dataScopeHelper.canAccessFactory(rsku.getFactoryCode())) {
                throw new BusinessException("无权使用该工厂报价: " + rsku.getFactoryCode());
            }

            int quantity = quantityMap.getOrDefault(itemRequest.getRskuId(), 1);

            if (rsku.getFactoryPrice() != null) {
                totalPrice = totalPrice.add(rsku.getFactoryPrice().multiply(BigDecimal.valueOf(quantity)));
            }
            if (rsku.getLeadTimeDays() != null && rsku.getLeadTimeDays() > maxLeadTimeDays) {
                maxLeadTimeDays = rsku.getLeadTimeDays();
            }
            if (rsku.getFactoryCode() != null) {
                factoryCodes.add(rsku.getFactoryCode());
            }

            SchemeItem schemeItem = new SchemeItem();
            schemeItem.setSchemeId(schemeId);
            schemeItem.setRspuId(itemRequest.getRspuId());
            schemeItem.setRskuId(itemRequest.getRskuId());
            schemeItem.setFactoryCode(rsku.getFactoryCode());
            schemeItem.setFactoryPrice(rsku.getFactoryPrice());
            schemeItem.setLeadTimeDays(rsku.getLeadTimeDays());
            schemeItem.setMoq(rsku.getMoq());
            schemeItem.setQuantity(quantity);
            schemeItem.setSortOrder(itemRequest.getSortOrder() != null ? itemRequest.getSortOrder() : i);
            schemeItem.setSpaceTag(StringUtils.hasText(itemRequest.getSpaceTag())
                ? itemRequest.getSpaceTag().trim() : null);
            schemeItem.setFloorPlanRoomId(StringUtils.hasText(itemRequest.getFloorPlanRoomId())
                ? itemRequest.getFloorPlanRoomId().trim() : null);
            schemeItem.setCreatedAt(LocalDateTime.now());
            schemeItems.add(schemeItem);
        }

        // 同一项目/用户下不允许存在同名活动方案
        assertSchemeNameUnique(request.getSchemeName().trim(), request.getProjectId(),
            SecurityOperatorContext.currentUsername(), null);

        // 先写入主表，再写入子表，避免外键约束异常
        Scheme scheme = new Scheme();
        scheme.setSchemeId(schemeId);
        scheme.setSchemeName(request.getSchemeName().trim());
        scheme.setRoomType(request.getRoomType());
        if (StringUtils.hasText(request.getProjectId())) {
            Project project = projectService.getAccessibleProject(request.getProjectId());
            scheme.setProjectId(project.getProjectId());
        }
        scheme.setBudgetLimit(request.getBudgetLimit());
        scheme.setTotalPrice(totalPrice);
        scheme.setFactoryCount(factoryCodes.size());
        scheme.setMaxLeadTimeDays(maxLeadTimeDays);
        scheme.setItemCount(distinctItems.size());
        scheme.setStatus("active");
        scheme.setCreatedBy(SchemeAccess.currentUsername());
        scheme.setCreatedAt(LocalDateTime.now());
        schemeMapper.insert(scheme);

        schemeItemMapper.insertBatchSafe(schemeItems);

        auditLogService.logCreate("scheme", schemeId, scheme, scheme.getCreatedBy());
        return schemePresentation.getSchemeDetail(schemeId);
    }

    /**
     * 更新搭配方案。
     * 采用"先删除旧子项、再写入新子项"的简单策略，保证幂等且避免脏数据。
     *
     * @param schemeId 方案 ID
     * @param request  更新请求
     * @return 更新后的方案详情
     */
    @Transactional
    public SchemeResponse updateScheme(String schemeId, SchemeUpdateRequest request) {
        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new BusinessException("方案项不能为空");
        }
        if (request.getItems().size() > MAX_SCHEME_ITEMS) {
            throw new BusinessException("方案项数量不能超过 " + MAX_SCHEME_ITEMS + " 个");
        }
        if (!StringUtils.hasText(request.getSchemeName())) {
            throw new BusinessException("方案名称不能为空");
        }

        Scheme scheme = schemeMapper.selectById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }
        SchemeAccess.assertSchemeOwnerOrAdmin(scheme);
        Scheme oldSnapshot = SchemeSnapshots.snapshot(scheme);

        // 按 rskuId 去重并聚合数量，保留第一次出现的顺序
        Map<String, SchemeItemRequest> uniqueItemMap = new java.util.LinkedHashMap<>();
        Map<String, Integer> quantityMap = new java.util.LinkedHashMap<>();
        for (SchemeItemRequest item : request.getItems()) {
            if (item.getRskuId() == null) {
                continue;
            }
            int quantity = item.getQuantity() != null && item.getQuantity() > 0
                ? item.getQuantity()
                : 1;
            uniqueItemMap.putIfAbsent(item.getRskuId(), item);
            quantityMap.merge(item.getRskuId(), quantity, Integer::sum);
        }
        List<SchemeItemRequest> distinctItems = new java.util.ArrayList<>(uniqueItemMap.values());
        if (distinctItems.isEmpty()) {
            throw new BusinessException("没有有效的方案项");
        }

        BigDecimal totalPrice = BigDecimal.ZERO;
        int maxLeadTimeDays = 0;
        Set<String> factoryCodes = new HashSet<>();

        List<SchemeItem> schemeItems = new java.util.ArrayList<>();
        var supplies = SchemePrices.supplies(rskuSupplyMapper, uniqueItemMap.keySet());
        for (int i = 0; i < distinctItems.size(); i++) {
            SchemeItemRequest itemRequest = distinctItems.get(i);
            RskuSupply rsku = supplies.get(itemRequest.getRskuId());
            if (rsku == null) {
                throw new ResourceNotFoundException("RSKU 不存在: " + itemRequest.getRskuId());
            }
            if (!rsku.getRspuId().equals(itemRequest.getRspuId())) {
                throw new BusinessException(
                    "RSKU 与 RSPU 不匹配: " + itemRequest.getRskuId());
            }
            if (!dataScopeHelper.canAccessFactory(rsku.getFactoryCode())) {
                throw new BusinessException("无权使用该工厂报价: " + rsku.getFactoryCode());
            }

            int quantity = quantityMap.getOrDefault(itemRequest.getRskuId(), 1);

            if (rsku.getFactoryPrice() != null) {
                totalPrice = totalPrice.add(rsku.getFactoryPrice().multiply(BigDecimal.valueOf(quantity)));
            }
            if (rsku.getLeadTimeDays() != null && rsku.getLeadTimeDays() > maxLeadTimeDays) {
                maxLeadTimeDays = rsku.getLeadTimeDays();
            }
            if (rsku.getFactoryCode() != null) {
                factoryCodes.add(rsku.getFactoryCode());
            }

            SchemeItem schemeItem = new SchemeItem();
            schemeItem.setSchemeId(schemeId);
            schemeItem.setRspuId(itemRequest.getRspuId());
            schemeItem.setRskuId(itemRequest.getRskuId());
            schemeItem.setFactoryCode(rsku.getFactoryCode());
            schemeItem.setFactoryPrice(rsku.getFactoryPrice());
            schemeItem.setLeadTimeDays(rsku.getLeadTimeDays());
            schemeItem.setMoq(rsku.getMoq());
            schemeItem.setQuantity(quantity);
            schemeItem.setSortOrder(itemRequest.getSortOrder() != null ? itemRequest.getSortOrder() : i);
            schemeItem.setSpaceTag(StringUtils.hasText(itemRequest.getSpaceTag())
                ? itemRequest.getSpaceTag().trim() : null);
            schemeItem.setFloorPlanRoomId(StringUtils.hasText(itemRequest.getFloorPlanRoomId())
                ? itemRequest.getFloorPlanRoomId().trim() : null);
            schemeItem.setCreatedAt(LocalDateTime.now());
            schemeItems.add(schemeItem);
        }

        // 同一项目/用户下不允许存在同名活动方案（排除当前方案自身）
        String effectiveProjectId = StringUtils.hasText(request.getProjectId())
            ? request.getProjectId()
            : scheme.getProjectId();
        assertSchemeNameUnique(request.getSchemeName().trim(), effectiveProjectId,
            scheme.getCreatedBy(), schemeId);

        // 物理删除旧子项
        schemeItemMapper.delete(
            new QueryWrapper<SchemeItem>().eq("scheme_id", schemeId)
        );
        // 联动清理画布布局（V41）：旧明细被整体替换、scheme_item_id 全部失效，剔除失效摆位键
        schemeLayout.pruneCanvasLayout(scheme, Collections.emptySet());

        scheme.setSchemeName(request.getSchemeName().trim());
        scheme.setRoomType(request.getRoomType());
        if (StringUtils.hasText(request.getProjectId())) {
            Project project = projectService.getAccessibleProject(request.getProjectId());
            scheme.setProjectId(project.getProjectId());
        }
        scheme.setBudgetLimit(request.getBudgetLimit());
        scheme.setTotalPrice(totalPrice);
        scheme.setFactoryCount(factoryCodes.size());
        scheme.setMaxLeadTimeDays(maxLeadTimeDays);
        scheme.setItemCount(distinctItems.size());
        scheme.setUpdatedAt(LocalDateTime.now());
        schemeMapper.updateById(scheme);
        auditLogService.logUpdate("scheme", schemeId, oldSnapshot, scheme, SchemeAccess.currentUsername());

        schemeItemMapper.insertBatchSafe(schemeItems);

        return schemePresentation.getSchemeDetail(schemeId);
    }

    /**
     * 校验同一项目/用户下是否存在同名活动方案。
     *
     * <p>存在项目 ID 时按项目维度去重；无项目 ID 时按创建人维度去重。</p>
     *
     * @param schemeName      方案名称
     * @param projectId       所属项目 ID（可为空）
     * @param owner           创建人用户名
     * @param excludeSchemeId 需要排除的方案 ID（更新时排除自身）
     */
    private void assertSchemeNameUnique(String schemeName, String projectId, String owner, String excludeSchemeId) {
        QueryWrapper<Scheme> wrapper = new QueryWrapper<Scheme>()
            .eq("scheme_name", schemeName)
            .eq("status", "active");
        if (StringUtils.hasText(projectId)) {
            wrapper.eq("project_id", projectId);
        } else {
            wrapper.eq("created_by", owner);
        }
        if (excludeSchemeId != null) {
            wrapper.ne("scheme_id", excludeSchemeId);
        }
        Long count = schemeMapper.selectCount(wrapper);
        if (count != null && count > 0) {
            throw new BusinessException("已存在同名方案：" + schemeName);
        }
    }

    /**
     * 分页查询方案列表（支持模板筛选与标签筛选）。
     *
     * @param isTemplate 是否仅查模板（可选）
     * @param tag        模板标签筛选（可选）
     * @param page       页码（从 1 开始）
     * @param size       每页条数
     * @return 方案摘要分页结果
     */
    public PageResult<SchemeSummaryResponse> listSchemes(Boolean isTemplate, String tag, long page, long size) {
        return schemePresentation.listSchemes(isTemplate, tag, page, size);
    }

    /**
     * 查询方案详情。
     *
     * @param schemeId 方案 ID
     * @return 方案详情
     */
    public SchemeResponse getSchemeDetail(String schemeId) {
        return schemePresentation.getSchemeDetail(schemeId);
    }

    /**
     * 软删除方案。
     *
     * @param schemeId 方案 ID
     */
    @Transactional
    public void deleteScheme(String schemeId) {
        Scheme scheme = schemeMapper.selectById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }
        SchemeAccess.assertSchemeOwnerOrAdmin(scheme);
        Scheme oldSnapshot = SchemeSnapshots.snapshot(scheme);
        int affected = schemeMapper.deleteById(schemeId);
        if (affected == 0) {
            throw new ResourceNotFoundException("方案不存在或已被删除: " + schemeId);
        }
        // 级联软删除方案明细（@TableLogic → UPDATE deleted_at），避免残留孤儿记录
        schemeItemMapper.delete(new QueryWrapper<SchemeItem>().eq("scheme_id", schemeId));
        auditLogService.logDelete("scheme", schemeId, oldSnapshot, SchemeAccess.currentUsername());
    }

    /**
     * 分页查询回收站中的方案（已软删除，绕过 @TableLogic 自动过滤）。
     *
     * @param page 页码（从 1 开始）
     * @param size 每页条数
     * @return 方案摘要分页结果（含 deletedAt）
     */
    public PageResult<SchemeSummaryResponse> listDeletedSchemes(long page, long size) {
        Page<Scheme> result = schemeMapper.selectDeletedPage(Page.of(page, size));
        // 售价合计口径与活动列表一致：批量实时换算，避免逐方案循环单查
        Map<String, BigDecimal> saleTotals = schemeSalePriceService.batchTotalSalePrices(
            result.getRecords().stream().map(Scheme::getSchemeId).toList());
        List<SchemeSummaryResponse> rows = result.getRecords().stream()
            .map(s -> schemePresentation.toSummary(s, saleTotals.getOrDefault(s.getSchemeId(), BigDecimal.ZERO)))
            .collect(Collectors.toList());
        return PageResult.of(result.getTotal(), page, size, rows);
    }

    /**
     * 彻底删除方案（物理删除）：先物理删除全部明细（含软删），再物理删除方案行，同事务。
     *
     * <p>前置约束：
     * ① 方案必须已软删除（回收站中），未软删的先走删除入口；
     * ② 被订单（design_order.scheme_id，含软删订单）引用时拒绝——订单是业务凭证；
     * ③ 仅方案创建人或 ADMIN（与软删除一致的归属校验）。
     * 项目内方案同样允许：project_id 仅逻辑关联，project 表无外键指向 scheme。</p>
     *
     * @param schemeId 方案 ID
     * @param operator 操作人用户名（审计日志）
     */
    @Transactional
    public void purgeScheme(String schemeId, String operator) {
        // selectById 受 @TableLogic 影响查不到软删行，须用含软删的自定义查询
        Scheme scheme = schemeMapper.selectAnyById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }
        SchemeAccess.assertSchemeOwnerOrAdmin(scheme);
        if (scheme.getDeletedAt() == null) {
            throw new BusinessException("仅回收站中的方案可彻底删除，请先执行删除: " + schemeId);
        }
        long orderRefs = designOrderMapper.countSchemeRefsAny(schemeId);
        if (orderRefs > 0) {
            throw new BusinessException("方案已生成订单，属于业务凭证，不能彻底删除: " + schemeId);
        }

        Scheme oldSnapshot = SchemeSnapshots.snapshot(scheme);
        schemeItemMapper.physicalDeleteBySchemeId(schemeId);
        schemeMapper.physicalDeleteById(schemeId);
        auditLogService.logDelete("scheme", schemeId, oldSnapshot, operator);
        log.info("方案已彻底删除（物理），schemeId={}，operator={}", schemeId, operator);
    }

    /**
     * 方案明细拖拽排序（阶段 9）：按给定顺序重写 sort_order。
     *
     * <p>itemIds 必须是该方案全部明细的完整列表，否则报错。
     * 可选的 spaceTags（明细 ID → 场景字典码）在同一事务内更新 scheme_item.space_tag
     * （排序 + 空间覆盖要么都成功要么整体回滚）：值为 {@code null} 表示清除覆盖恢复跟随产品；
     * 键不出现时不动该列；覆盖码不强制校验字典存在（允许先拖入后建字典的兜底）。</p>
     *
     * @param schemeId 方案 ID
     * @param request  排序请求（itemIds 按新顺序排列；spaceTags 可选空间覆盖）
     * @return 更新后的方案详情
     */
    @Transactional
    public SchemeResponse reorderItems(String schemeId, SchemeItemReorderRequest request) {
        return schemeLayout.reorderItems(schemeId, request);
    }

    /**
     * 保存方案画布布局（搭配画布，V41）：将前端画布摆位持久化到 scheme.canvas_layout。
     *
     * <p>layout 的每个 key 必须是该方案现存（未软删）的 scheme_item_id 字符串，
     * 否则整体报错不落库；layout 为 {@code null} 或空 Map 时清空画布布局。</p>
     *
     * @param schemeId 方案 ID
     * @param layout   画布布局（明细 ID 字符串 → 位置/缩放/层级；可空 = 清空）
     * @param operator 操作人用户名（审计日志）
     * @return 更新后的方案详情
     */
    @Transactional
    public SchemeResponse saveCanvasLayout(String schemeId,
                                           Map<String, SaveCanvasLayoutRequest.CanvasPosition> layout,
                                           String operator) {
        return schemeLayout.saveCanvasLayout(schemeId, layout, operator);
    }

    /**
     * 设置方案分享开关（V42）。仅方案创建人或 ADMIN。
     *
     * <p>开启时按 expireDays 计算 share_expire_at（为空=永久有效）；关闭时清空过期时间。
     * 字段语义与项目分享（ProjectService.updateShare）保持一致。</p>
     *
     * @param schemeId 方案 ID
     * @param request  分享请求（开关 + 有效期天数，空=永久）
     * @return 更新后的方案详情
     */
    @Transactional
    public SchemeResponse updateSchemeShare(String schemeId, SchemeShareRequest request) {
        Scheme scheme = schemeMapper.selectById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }
        SchemeAccess.assertSchemeOwnerOrAdmin(scheme);
        Scheme oldSnapshot = SchemeSnapshots.snapshot(scheme);

        scheme.setShareEnabled(request.getShareEnabled());
        if (Boolean.TRUE.equals(request.getShareEnabled()) && request.getExpireDays() != null) {
            scheme.setShareExpireAt(LocalDateTime.now().plusDays(request.getExpireDays()));
        } else {
            scheme.setShareExpireAt(null);
        }
        scheme.setUpdatedAt(LocalDateTime.now());
        schemeMapper.updateById(scheme);
        auditLogService.logUpdate("scheme", schemeId, oldSnapshot, scheme, SchemeAccess.currentUsername());
        return schemePresentation.getSchemeDetail(schemeId);
    }

    /**
     * 设为/取消方案模板。
     *
     * @param schemeId 方案 ID
     * @param request  模板设置请求
     * @return 更新后的方案详情
     */
    @Transactional
    public SchemeResponse setTemplate(String schemeId, SchemeTemplateRequest request) {
        return schemeTemplates.setTemplate(schemeId, request);
    }

    /**
     * 套用模板创建新方案：复制方案项并取 RSKU 当前最新价，模板自身不被修改。
     *
     * <p>复制内容包括数量、排序与空间覆盖标签（space_tag，模板价值 = 复用空间布局）。</p>
     *
     * @param schemeId 模板方案 ID
     * @param request  套用请求（目标项目 + 可选新方案名）
     * @return 新方案详情与价格变动对比
     */
    @Transactional
    public CopyFromTemplateResponse copyFromTemplate(String schemeId, CopyFromTemplateRequest request) {
        return schemeTemplates.copyFromTemplate(schemeId, request);
    }

    /**
     * 根据方案生成报价单（成本核价口径）。
     *
     * @param schemeId 方案 ID
     * @return 报价单
     */
    public QuoteResponse generateQuote(String schemeId) {
        return schemeQuotes.generateQuote(schemeId);
    }

    /**
     * 根据方案生成报价单。
     *
     * <p>报价项附方案空间信息（spaceTag/spaceTagName：方案明细覆盖码优先，
     * 回退产品场景推导），供前端按空间分组展示与导出空间列。</p>
     *
     * @param schemeId 方案 ID
     * @param mode     报价口径（可空，默认成本核价；sale=销售报价，透传给报价服务）
     * @return 报价单
     */
    public QuoteResponse generateQuote(String schemeId, String mode) {
        return schemeQuotes.generateQuote(schemeId, mode);
    }
}
