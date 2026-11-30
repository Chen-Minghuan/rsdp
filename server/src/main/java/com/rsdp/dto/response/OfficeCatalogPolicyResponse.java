package com.rsdp.dto.response;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 只向指定 Office 工作区发送审核确认的关联和明确授权的展示价。 */
public record OfficeCatalogPolicyResponse(List<Link> links, List<Price> prices) {
    public record Link(String localProductId, String rspuId, Map<String, String> variants) {}
    public record Price(String rspuId, String variantId, BigDecimal amount) {}
}
