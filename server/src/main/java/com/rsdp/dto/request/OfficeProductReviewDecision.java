package com.rsdp.dto.request;

/** 审核一个商品，建档和关联操作分别由审核员选择。 */
public record OfficeProductReviewDecision(String action, String reason, String productLevel, String existingRspuId) {}
