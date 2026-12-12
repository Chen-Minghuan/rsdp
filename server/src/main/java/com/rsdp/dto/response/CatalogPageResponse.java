package com.rsdp.dto.response;

import com.fasterxml.jackson.annotation.JsonRawValue;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Filtered page and counts for the visible catalog, with retail prices only. */
public record CatalogPageResponse(long total, long catalogTotal, long activeTotal, int page, int size,
                                  List<Card> rows) {
    public record Card(String rspuId, String rspuCode, String externalCode, String productName,
                       String colorPrimaryName, String categoryPath, @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = com.rsdp.util.SixDimTags.StoredSerializer.class) String sixDimTags,
                       String sourceChannel, boolean ownerVerified, String ownerFactoryCode, String sourceFactoryName,
                       String primaryImageUrl, BigDecimal retailPrice,
                       String status, LocalDateTime createdAt, LocalDateTime updatedAt) {}
}
