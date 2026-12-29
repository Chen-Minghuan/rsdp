package com.rsdp.agent.skill.livingroom;

import com.rsdp.agent.config.MarketingAgentProperties;
import com.rsdp.agent.domain.ProductSearchCriteria;
import com.rsdp.agent.domain.ProductSearchItem;
import com.rsdp.agent.domain.ProductSearchResult;
import com.rsdp.agent.entity.AgentConfirmedItem;
import com.rsdp.agent.patch.RequirementConstraints;
import com.rsdp.agent.skill.AgentSkill;
import com.rsdp.agent.skill.SkillContext;
import com.rsdp.agent.skill.SkillMetadata;
import com.rsdp.agent.skill.SkillResult;
import com.rsdp.agent.tool.AgentReadTools;
import com.rsdp.entity.RspuMaster;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * LV2 客厅配套搭配 Skill（living-room-matching）。
 *
 * <p>根据会话内最新确认的产品和品类规则检索候选。沿用需求中的风格、颜色和材质，
 * 按权重分配剩余预算，跳过已确认的产品。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LivingRoomMatchingSkill implements AgentSkill {

    public static final String SKILL_ID = "living-room-matching";
    public static final String SKILL_VERSION = "1.1.0";

    private static final SkillMetadata METADATA = new SkillMetadata(
        SKILL_ID, SKILL_VERSION,
        "LV2 客厅配套搭配：以已确认主体产品为锚点，推荐茶几/柜类/休闲椅等配套产品",
        "LOW",
        Set.of(AgentReadTools.TOOL_SEARCH_PRODUCTS, AgentReadTools.TOOL_FIND_PRODUCTS),
        Set.of("agent:use"),
        Map.of("anchor", "最新确认项（confirmedItem）", "constraints", "需求约束（风格/颜色/材质/预算）"),
        Map.of("groups", "按品类分组的配套候选", "trace", "锚点/预算切片留痕"),
        4);

    private final MarketingAgentProperties properties;

    @Override
    public SkillMetadata metadata() {
        return METADATA;
    }

    @Override
    public SkillResult execute(SkillContext ctx) {
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("skillId", SKILL_ID);
        trace.put("skillVersion", SKILL_VERSION);

        List<AgentConfirmedItem> confirmed = ctx.confirmedItems() != null ? ctx.confirmedItems() : List.of();
        if (confirmed.isEmpty()) {
            trace.put("reason", "no_confirmed_item");
            return SkillResult.empty(trace);
        }

        // 1. 锚点 = 最新确认项（列表按创建时间升序，取末尾）
        AgentConfirmedItem anchor = confirmed.get(confirmed.size() - 1);
        trace.put("anchorRspuId", anchor.getRspuId());
        RspuMaster anchorProduct = ctx.tools().findProducts(List.of(anchor.getRspuId())).get(anchor.getRspuId());
        if (anchorProduct == null || !StringUtils.hasText(anchorProduct.getCategoryCode())) {
            trace.put("reason", "anchor_not_found");
            return SkillResult.empty(trace);
        }
        String anchorCategory = anchorProduct.getCategoryCode().trim();
        trace.put("anchorCategory", anchorCategory);

        // 2. 品类规则：锚点品类无规则 → 空结果（由节点给兜底文案）
        List<MarketingAgentProperties.CompanionRule> rules =
            properties.getCompanionRules().getOrDefault(anchorCategory, List.of());
        if (rules.isEmpty()) {
            trace.put("reason", "no_rule_for_category");
            return SkillResult.empty(trace);
        }

        Set<String> confirmedIds = confirmed.stream().map(AgentConfirmedItem::getRspuId)
            .collect(Collectors.toSet());

        // 3. 预算切片：剩余预算（budgetMax − 锚点零售参考价）按规则权重分配
        RequirementConstraints constraints = ctx.constraints();
        Map<String, BigDecimal> budgetSplit = splitBudget(
            constraints != null ? constraints.getBudgetMax() : null,
            anchorProduct.getRetailPrice(), rules);
        trace.put("budgetSplit", budgetSplit.isEmpty() ? null : budgetSplit.toString());

        // 4. 逐品类检索，保留每组数量上限
        List<SkillResult.CompanionGroup> groups = new ArrayList<>();
        int steps = 0;
        for (MarketingAgentProperties.CompanionRule rule : rules) {
            if (steps >= METADATA.maxSteps()) {
                trace.put("truncated", "max_steps_reached");
                break;
            }
            if (!StringUtils.hasText(rule.getCategoryCode())) {
                continue;
            }
            String categoryCode = rule.getCategoryCode().trim();

            ProductSearchCriteria criteria = new ProductSearchCriteria();
            criteria.setCategoryCode(categoryCode);
            criteria.setSearchText(ctx.userMessage());
            if (constraints != null) {
                criteria.setStyle(constraints.getStyle());
                criteria.setMaterial(constraints.getMaterial());
                criteria.setColor(constraints.getColor());
            }
            BigDecimal slice = budgetSplit.get(categoryCode);
            if (slice != null) {
                criteria.setBudgetMax(slice);
            }
            int max = Math.max(rule.getMax(), 1);
            criteria.setTopN(max);

            steps++;
            ProductSearchResult result;
            try {
                result = ctx.tools().searchProducts(criteria);
            } catch (Exception e) {
                log.warn("配套品类检索失败，跳过该品类，category={}, runId={}", categoryCode, ctx.runId(), e);
                continue;
            }
            List<ProductSearchItem> searched = result != null && result.getItems() != null
                ? result.getItems() : List.of();
            List<ProductSearchItem> items = searched.stream()
                .filter(item -> !confirmedIds.contains(item.getRspuId()))
                .limit(max)
                .sorted(Comparator.comparing(ProductSearchItem::isNameMatched).reversed())
                .toList();
            if (items.isEmpty()) {
                continue;
            }
            groups.add(new SkillResult.CompanionGroup(
                categoryCode,
                StringUtils.hasText(rule.getCategoryName()) ? rule.getCategoryName() : categoryCode,
                items));
        }
        trace.put("steps", steps);
        return new SkillResult(groups, trace);
    }

    /**
     * 预算切片：剩余预算（budgetMax − 锚点价）按规则权重比例分配到各品类。
     * 预算或锚点价缺失、剩余预算非正时返回空 Map（不下发预算过滤）。
     */
    private Map<String, BigDecimal> splitBudget(BigDecimal budgetMax, BigDecimal anchorPrice,
                                                List<MarketingAgentProperties.CompanionRule> rules) {
        if (budgetMax == null || anchorPrice == null) {
            return Map.of();
        }
        BigDecimal remaining = budgetMax.subtract(anchorPrice);
        if (remaining.signum() <= 0) {
            return Map.of();
        }
        double totalWeight = rules.stream().mapToDouble(MarketingAgentProperties.CompanionRule::getWeight).sum();
        if (totalWeight <= 0) {
            return Map.of();
        }
        Map<String, BigDecimal> split = new LinkedHashMap<>();
        for (MarketingAgentProperties.CompanionRule rule : rules) {
            if (!StringUtils.hasText(rule.getCategoryCode())) {
                continue;
            }
            BigDecimal slice = remaining
                .multiply(BigDecimal.valueOf(rule.getWeight() / totalWeight))
                .setScale(0, RoundingMode.DOWN);
            if (slice.signum() > 0) {
                split.put(rule.getCategoryCode().trim(), slice);
            }
        }
        return split;
    }
}
