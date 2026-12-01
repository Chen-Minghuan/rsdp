package com.rsdp.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

/** 审核一个商品，建档和关联操作分别由审核员选择。 */
public record OfficeProductReviewDecision(String action, String reason, String productLevel, String existingRspuId,
    @Positive(message = "公共销售价须大于 0")
    @Digits(integer = 12, fraction = 2, message = "公共销售价最多 12 位整数及 2 位小数")
    BigDecimal retailPrice) {}
