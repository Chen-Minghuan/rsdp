package com.rsdp.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/** 以各商品最低有效出厂价为基准的批量定价请求。 */
public record ProductBatchSalePriceRequest(
    @NotEmpty(message = "请至少选择一个商品")
    @Size(max = 500, message = "单次最多为 500 个商品设置售价")
    List<@NotBlank(message = "商品 ID 不能为空") @Size(max = 64) String> rspuIds,
    @NotNull(message = "请输入售价系数")
    @Positive(message = "售价系数必须大于 0")
    @Digits(integer = 6, fraction = 4, message = "售价系数最多 6 位整数及 4 位小数")
    BigDecimal multiplier,
    boolean overwriteExisting
) {}
