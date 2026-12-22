package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.dto.request.RskuBatchCreateRequest;
import com.rsdp.dto.request.RskuCreateRequest;
import com.rsdp.dto.request.RskuPriceUpdateRequest;
import com.rsdp.dto.response.RskuBatchCreateResponse;
import com.rsdp.dto.response.RskuResponse;
import com.rsdp.security.Permissions;
import com.rsdp.service.product.ProductQueryService;
import com.rsdp.service.product.RskuService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * RSKU 报价接口。
 */
@RestController
@RequestMapping("/api/v1/products/{rspuId}/rsku")
@RequiredArgsConstructor
@Validated
public class RskuController {

    private final ProductQueryService productQueryService;
    private final RskuService rskuService;

    /**
     * 查询某 RSPU 下的 RSKU 报价列表。
     *
     * @param rspuId RSPU ID
     * @return RSKU 列表
     */
    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.RSKU_READ + "')")
    public Result<List<RskuResponse>> list(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId) {
        productQueryService.requireVisible(rspuId);
        return Result.ok(rskuService.listByRspu(rspuId));
    }

    /**
     * 查询单个 RSKU 报价详情。
     *
     * @param rspuId RSPU ID
     * @param rskuId RSKU ID
     * @return RSKU 详情
     */
    @GetMapping("/{rskuId}")
    @PreAuthorize("hasAuthority('" + Permissions.RSKU_READ + "')")
    public Result<RskuResponse> detail(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId,
                                       @PathVariable @NotBlank(message = "RSKU ID 不能为空") String rskuId) {
        productQueryService.requireVisible(rspuId);
        return Result.ok(rskuService.getRsku(rspuId, rskuId));
    }

    /**
     * 为 RSPU 新增 RSKU 报价。
     *
     * @param rspuId  RSPU ID
     * @param request 报价请求
     * @return 空结果
     */
    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.RSKU_CREATE + "')")
    public Result<Void> create(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId,
                               @Valid @RequestBody RskuCreateRequest request) {
        request.setRspuId(rspuId);
        rskuService.createRsku(request);
        return Result.ok();
    }

    /**
     * 批量为 RSPU 新增多家工厂报价。
     *
     * @param rspuId  RSPU ID
     * @param request 批量报价请求
     * @return 批量创建结果（成功数、失败明细）
     */
    @PostMapping("/batch")
    @PreAuthorize("hasAuthority('" + Permissions.RSKU_CREATE + "')")
    public Result<RskuBatchCreateResponse> batchCreate(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId,
                                                       @Valid @RequestBody RskuBatchCreateRequest request) {
        return Result.ok(rskuService.batchCreateRskus(rspuId, request));
    }

    /**
     * 更新 RSKU 出厂价。
     *
     * @param rspuId  RSPU ID
     * @param rskuId  RSKU ID
     * @param request 价格更新请求
     * @return 空结果
     */
    @PutMapping("/{rskuId}/price")
    @PreAuthorize("hasAuthority('" + Permissions.RSKU_UPDATE + "')")
    public Result<Void> updatePrice(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId,
                                    @PathVariable @NotBlank(message = "RSKU ID 不能为空") String rskuId,
                                    @Valid @RequestBody RskuPriceUpdateRequest request) {
        rskuService.updateRskuPrice(rspuId, rskuId, request.getFactoryPrice(), request.getChangeReason());
        return Result.ok();
    }
}
