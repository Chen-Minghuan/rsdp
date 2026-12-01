package com.rsdp.dto.response;

import java.math.BigDecimal;
import java.util.List;

/** 单个商品的批量售价预览或保存结果。 */
public record ProductBatchSalePriceRow(
    String rspuId,
    String rspuCode,
    String productName,
    BigDecimal minFactoryPrice,
    BigDecimal currentSalePrice,
    BigDecimal newSalePrice,
    Status status,
    List<VariantPrice> variants
) {
    /** 单个有效规格独立试算的结果。 */
    public record VariantPrice(String variantId, String displayName, BigDecimal minFactoryPrice,
                               BigDecimal currentSalePrice, BigDecimal newSalePrice, Status status) {}

    /** 处理结果。 */
    public enum Status {
        READY, UPDATED, EXISTING, UNCHANGED, NO_COST, INVALID_PRICE, UNAVAILABLE
    }
}
