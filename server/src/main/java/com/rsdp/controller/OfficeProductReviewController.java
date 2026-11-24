package com.rsdp.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.common.PageResult;
import com.rsdp.common.Result;
import com.rsdp.dto.request.OfficeProductIntakeRequest;
import com.rsdp.dto.request.OfficeProductReviewDecision;
import com.rsdp.dto.response.OfficeProductReviewResponse;
import com.rsdp.service.OfficeProductReviewService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Office 候选接入及 RSDP 商品审核管理接口。 */
@RestController
@RequestMapping("/api/v1")
public class OfficeProductReviewController {
    private static final int MAX_REQUEST_BYTES = 20 * 1024 * 1024;
    private static final String REVIEWER = "hasAnyRole('ADMIN','EDITOR') and hasAuthority('product:create')";

    private final OfficeProductReviewService reviews;
    private final ObjectMapper json;
    private final byte[] intakeKey;
    private final Map<String, Set<String>> bindings;

    public OfficeProductReviewController(OfficeProductReviewService reviews, ObjectMapper json,
            @Value("${RSDP_OFFICE_INTAKE_KEY:}") String key,
            @Value("${RSDP_OFFICE_INTAKE_BINDINGS:}") String bindings) {
        this.reviews = reviews;
        this.json = json;
        intakeKey = key.getBytes(StandardCharsets.UTF_8);
        Map<String, Set<String>> allowed = new HashMap<>();
        for (String pair : bindings.split(",")) {
            if (pair.isBlank()) continue;
            String[] assignment = pair.strip().split("=", -1);
            if (assignment.length != 2 || assignment[0].isBlank() || assignment[1].isBlank()) {
                throw new IllegalArgumentException("RSDP_OFFICE_INTAKE_BINDINGS 格式为 工作区ID=工厂编码|工厂编码");
            }
            Set<String> factories = Set.copyOf(Arrays.stream(assignment[1].split("\\|")).map(String::strip)
                .filter(code -> !code.isBlank()).toList());
            if (factories.isEmpty() || allowed.putIfAbsent(assignment[0].strip(), factories) != null) {
                throw new IllegalArgumentException("RSDP_OFFICE_INTAKE_BINDINGS 含空工厂范围或重复工作区");
            }
        }
        this.bindings = Map.copyOf(allowed);
    }

    /** 接收一轮 Office 保存的数据，接入密钥仅用于此入口。 */
    @PostMapping(value = "/integrations/office-product-intake", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Result<OfficeProductReviewResponse.Receipt>> receive(
            @RequestHeader(name = "X-Office-Intake-Key", defaultValue = "") String key, HttpServletRequest request) throws IOException {
        if (intakeKey.length < 32 || !MessageDigest.isEqual(intakeKey, key.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(403).body(Result.error(403, "接入未授权"));
        }
        byte[] body = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
        if (body.length > MAX_REQUEST_BYTES) {
            return ResponseEntity.status(413).body(Result.error(413, "批次请求过大"));
        }
        try {
            var payload = json.readValue(body, OfficeProductIntakeRequest.class);
            Set<String> factories = payload == null || payload.workspaceId() == null ? null : bindings.get(payload.workspaceId());
            if (factories == null) return ResponseEntity.status(403).body(Result.error(403, "工作区未授权接入"));
            return ResponseEntity.ok(Result.ok(reviews.receive(payload, factories)));
        } catch (JsonProcessingException e) {
            return ResponseEntity.badRequest().body(Result.badRequest("无法读取商品批次"));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Result.error(e.getStatusCode().value(), e.getReason()));
        }
    }

    /** 分页查询 Office 审核批次。 */
    @GetMapping("/office-product-reviews")
    @PreAuthorize(REVIEWER)
    public Result<PageResult<OfficeProductReviewResponse.Batch>> list(@RequestParam(defaultValue = "1") int page) {
        return Result.ok(reviews.list(page));
    }

    /** 查询一张审核单的所有商品和审核决定。 */
    @GetMapping("/office-product-reviews/{reviewId}")
    @PreAuthorize(REVIEWER)
    public Result<OfficeProductReviewResponse.Detail> detail(@PathVariable UUID reviewId) {
        return Result.ok(reviews.detail(reviewId));
    }

    /** 查看审核候选的受控附件。 */
    @GetMapping("/office-product-reviews/items/{itemId}/images/{imageId}")
    @PreAuthorize(REVIEWER)
    public ResponseEntity<byte[]> image(@PathVariable UUID itemId, @PathVariable UUID imageId) {
        var image = reviews.image(itemId, imageId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType()))
            .header("X-Content-Type-Options", "nosniff").cacheControl(CacheControl.noStore()).body(image.content());
    }

    /** 查询待审商品的同厂同型号正式记录。 */
    @GetMapping("/office-product-reviews/items/{itemId}/matches")
    @PreAuthorize(REVIEWER)
    public Result<List<OfficeProductReviewResponse.Match>> matches(@PathVariable UUID itemId) {
        return Result.ok(reviews.matches(itemId));
    }

    /** 处理一件商品，批次中其他商品继续等待各自的决定。 */
    @PostMapping("/office-product-reviews/items/{itemId}/decision")
    @PreAuthorize(REVIEWER)
    public Result<OfficeProductReviewResponse.Result> decide(@PathVariable UUID itemId,
            @RequestBody OfficeProductReviewDecision decision) throws IOException {
        return Result.ok(reviews.decide(itemId, decision));
    }
}
