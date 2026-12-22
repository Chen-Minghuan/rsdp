package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.service.entry.ProductAiService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** 使用商品维护权限处理主图识别，不开放原始导入资料。 */
@RestController
@RequestMapping("/api/v1/products/ai-review")
@PreAuthorize("hasAuthority('product:read') and hasAuthority('product:update')")
@RequiredArgsConstructor
public class ProductAiController {
    private final ProductAiService service;
    public record Preview(@NotEmpty @Size(max=500) List<@NotBlank @Size(max=64) String> ids) {}

    /** 管理中心商品、用量和人工抽检统计。 */
    @PostMapping("/report")
    public Result<com.rsdp.dto.response.AiReport> report(@Valid @RequestBody com.rsdp.dto.request.AiReportQuery query) {
        return Result.ok(service.report(query));
    }

    /** 提交当前有效建议的人工逐维评价。 */
    @PostMapping("/feedback")
    public Result<Boolean> feedback(@Valid @RequestBody ProductAiService.Feedback request) {
        return Result.ok(service.feedback(request));
    }

    /** 查询可维护商品的最新建议和采纳状态。 */
    @PostMapping("/preview")
    public Result<List<Map<String,Object>>> preview(@Valid @RequestBody Preview request) {
        return Result.ok(service.preview(request.ids()));
    }

    /** 单款或批量采纳、补识别、重试失败步骤。 */
    @PostMapping("/execute")
    public Result<ProductAiService.Outcome> execute(@Valid @RequestBody ProductAiService.Command command) {
        return Result.ok(service.execute(command));
    }
}
