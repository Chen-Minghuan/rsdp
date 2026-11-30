package com.rsdp.dto.response;

/** Counts for the current encoding profile across active products and their eligible images. */
public record CatalogVectorCoverage(long activeProductCount, long productsWithImages,
                                    long productsWithCurrentVectors, long eligibleImageCount,
                                    long currentVectorCount) {
}
