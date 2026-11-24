package com.rsdp.dto.request;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Office 商品提交协议，尺寸统一毫米。 */
public record OfficeProductIntakeRequest(int schemaVersion, UUID batchId, String workspaceId, String actorId,
                                         String actorName, List<Product> products) {
    public record Product(UUID id, int revision, String name, String categoryCode, String factoryCode,
                          String factoryModel, List<Variant> variants, List<Image> images) {}
    public record Variant(UUID id, String name, Dimensions dimensions, String sizeText, String color, String material) {}
    public record Dimensions(BigDecimal w, BigDecimal d, BigDecimal h, String unit) {}
    public record Image(UUID id, String mediaType, byte[] content) {}
}
