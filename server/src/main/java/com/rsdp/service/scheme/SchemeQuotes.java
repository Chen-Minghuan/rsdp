package com.rsdp.service.scheme;

import com.rsdp.service.quote.QuoteService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.request.QuoteItemRequest;
import com.rsdp.dto.response.PriceChangeResponse;
import com.rsdp.dto.response.QuoteResponse;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SchemeItem;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.SchemeItemMapper;
import com.rsdp.mapper.SchemeMapper;
import com.rsdp.security.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
final class SchemeQuotes {

    private final SchemeMapper schemeMapper;
    private final SchemeItemMapper schemeItemMapper;
    private final RskuSupplyMapper rskuSupplyMapper;
    private final RspuMapper rspuMapper;
    private final QuoteService quoteService;
    private final DataScopeHelper dataScopeHelper;
    private final SchemePresentation schemePresentation;

    QuoteResponse generateQuote(String schemeId) {
        return generateQuote(schemeId, null);
    }

    QuoteResponse generateQuote(String schemeId, String mode) {
        Scheme scheme = schemeMapper.selectById(schemeId);
        if (scheme == null) {
            throw new ResourceNotFoundException("方案不存在: " + schemeId);
        }

        List<SchemeItem> items = schemeItemMapper.selectList(
            new QueryWrapper<SchemeItem>().eq("scheme_id", schemeId)
        );

        // 数据权限过滤：无权限的 RSKU 不进入报价单
        List<SchemeItem> accessibleItems = items.stream()
            .filter(item -> dataScopeHelper.canAccessRskuFactory(item.getFactoryCode()))
            .collect(Collectors.toList());

        List<QuoteItemRequest> quoteItems = accessibleItems.stream()
            .map(item -> {
                QuoteItemRequest req = new QuoteItemRequest();
                req.setRskuId(item.getRskuId());
                int quantity = item.getQuantity() != null && item.getQuantity() > 0
                    ? item.getQuantity()
                    : 1;
                req.setQuantity(quantity);
                return req;
            })
            .collect(Collectors.toList());

        QuoteResponse quote = quoteService.generateQuote(quoteItems, mode);

        // 空间标签（方案 A 步骤 6）：报价项按方案明细附空间信息（覆盖码优先，回退产品场景推导）
        schemePresentation.attachSpaceTags(accessibleItems, quote.getItems());

        // 快照模式：对比方案保存时的价格与当前最新价格。
        // 出厂价可见性约束：无权限角色（设计师等）不返回变动条目，防止经 oldPrice/newPrice 旁路泄露
        var supplies = SchemePrices.supplies(rskuSupplyMapper,
            accessibleItems.stream().map(SchemeItem::getRskuId).toList());
        List<PriceChangeResponse> priceChanges = accessibleItems.stream()
            .map(item -> {
                RskuSupply currentRsku = supplies.get(item.getRskuId());
                if (currentRsku == null) {
                    return null;
                }
                if (!dataScopeHelper.canViewFactoryPrice(currentRsku.getFactoryCode())) {
                    return null;
                }
                BigDecimal oldPrice = item.getFactoryPrice();
                BigDecimal newPrice = currentRsku.getFactoryPrice();
                if (oldPrice == null || newPrice == null || oldPrice.compareTo(newPrice) == 0) {
                    return null;
                }
                PriceChangeResponse change = new PriceChangeResponse();
                change.setRspuId(item.getRspuId());
                change.setRskuId(item.getRskuId());
                change.setOldPrice(oldPrice);
                change.setNewPrice(newPrice);
                return change;
            })
            .filter(java.util.Objects::nonNull)
            .collect(Collectors.toList());

        SchemePrices.fillNames(rspuMapper, priceChanges);
        quote.setPriceChanges(priceChanges);
        return quote;
    }
}
