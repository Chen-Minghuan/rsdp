package com.rsdp.dto.response;

/** Visible variant metadata for selected goods; contains no supplier quote or cost. */
public record CatalogVariantResponse(String rspuId, String productName, String primaryImageUrl, String displayName,
                                     String sizeText, String colorText, String materialText) {}
