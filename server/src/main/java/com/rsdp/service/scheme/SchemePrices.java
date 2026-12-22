package com.rsdp.service.scheme;

import com.rsdp.dto.response.PriceChangeResponse;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 一次方案操作内的报价快照。权限与失效项处理仍由各调用方按原顺序执行。 */
final class SchemePrices {
    private SchemePrices() {}

    static Map<String, RskuSupply> supplies(RskuSupplyMapper mapper, Collection<String> requested) {
        var ids = requested.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        return mapper.selectBatchIds(ids).stream()
            .collect(Collectors.toMap(RskuSupply::getRskuId, Function.identity()));
    }

    /** 只为已通过价格权限检查、且价格确实有变化的条目读取名称。 */
    static void fillNames(RspuMapper mapper, List<PriceChangeResponse> changes) {
        var ids = changes.stream().map(PriceChangeResponse::getRspuId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return;
        var products = mapper.selectBatchIds(ids).stream()
            .collect(Collectors.toMap(RspuMaster::getRspuId, Function.identity()));
        for (var change : changes) {
            var product = products.get(change.getRspuId());
            if (product != null) change.setRspuName(product.getPositioningLabel());
        }
    }
}
