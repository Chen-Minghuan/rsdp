package com.rsdp.dto.response;

import com.rsdp.dto.request.OfficeProductIntakeRequest.Product;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Office 审核单与商品项的管理端响应。 */
public final class OfficeProductReviewResponse {
    private OfficeProductReviewResponse() {}

    public record Receipt(UUID id) {}
    public record Batch(UUID id, UUID batchId, String workspaceId, String actorName, OffsetDateTime createdAt,
                        long total, long pending, long accepted, long declined, long superseded) {}
    public record Item(UUID id, Product product, String state, String reviewerId, OffsetDateTime reviewedAt,
                       String reason, String rspuId, String linkedRspuId, boolean managed) {}
    public record Detail(Batch batch, List<Item> items) {}
    public record Match(String rspuId, String code, String name, String categoryCode, boolean deleted) {}
    public record Result(UUID id, String state, String rspuId) {}
    public record Published(String rspuId, Map<UUID, String> variants, Map<UUID, String> images) {}
}
