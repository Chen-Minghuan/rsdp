package com.rsdp.agent.tool;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.agent.domain.MarketingProductQueryService;
import com.rsdp.agent.domain.ProductSearchCriteria;
import com.rsdp.agent.domain.ProductSearchResult;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.RspuMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * {@link AgentReadTools} 实现：转发到领域查询层和产品主档（全部只读）。
 */
@Component
@RequiredArgsConstructor
public class AgentReadToolsImpl implements AgentReadTools {

    private final MarketingProductQueryService productQueryService;
    private final RspuMapper rspuMapper;

    @Override
    public ProductSearchResult searchProducts(ProductSearchCriteria criteria) {
        return productQueryService.search(criteria);
    }

    @Override
    public Map<String, RspuMaster> findProducts(Collection<String> rspuIds) {
        if (rspuIds == null || rspuIds.isEmpty()) {
            return Map.of();
        }
        return rspuMapper.selectList(new QueryWrapper<RspuMaster>().in("rspu_id", rspuIds))
            .stream()
            .collect(Collectors.toMap(RspuMaster::getRspuId, Function.identity(), (a, b) -> a));
    }
}
