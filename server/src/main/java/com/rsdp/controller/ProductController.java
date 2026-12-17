package com.rsdp.controller;

import com.rsdp.common.PageResult;
import com.rsdp.common.Result;
import com.rsdp.dto.request.CatalogPageRequest;
import com.rsdp.dto.request.FactoryProductEntryRequest;
import com.rsdp.dto.request.ManualProductEntryRequest;
import com.rsdp.dto.request.ProductBatchDeleteRequest;
import com.rsdp.dto.request.ProductBatchSalePriceRequest;
import com.rsdp.dto.request.ProductListRequest;
import com.rsdp.dto.request.RspuMergeBatchRequest;
import com.rsdp.dto.request.RspuMergeRequest;
import com.rsdp.dto.request.VariantMergeRequest;
import com.rsdp.dto.request.ProductUpdateRequest;
import com.rsdp.dto.request.SixDimTagPatchRequest;
import com.rsdp.dto.response.CatalogPageResponse;
import com.rsdp.dto.response.CatalogVariantResponse;
import com.rsdp.dto.response.ProductBatchDeleteResponse;
import com.rsdp.dto.response.ProductBatchSalePriceRow;
import com.rsdp.dto.response.ProductDetailResponse;
import com.rsdp.dto.response.ProductStatusCountsResponse;
import com.rsdp.dto.response.ProductSummaryResponse;
import com.rsdp.security.Permissions;
import com.rsdp.service.ProductQueryService;
import com.rsdp.service.ProductService;
import com.rsdp.service.RspuMergeService;
import com.rsdp.util.ImageUploadValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 产品相关接口。
 */
@RestController
@RequestMapping("/api/v1/products")
@RequiredArgsConstructor
@Validated
public class ProductController {

    private static final long MAX_IMAGE_SIZE_BYTES = 10 * 1024 * 1024;

    private final ProductService productService;
    private final com.rsdp.service.FactoryProductEntrySubmission factorySubmission;
    private final ProductQueryService productQueryService;
    private final RspuMergeService rspuMergeService;
    private final ImageUploadValidator imageUploadValidator;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    private final jakarta.validation.Validator validator;

    /**
     * 新品录入，支持为一个 RSPU 上传多张图片。
     *
     * @param images       产品图片列表，第一张为主图
     * @param categoryCode 品类码，如 FS/DT/CB；为空时默认 FS
     * @param force        强制导入：跳过图片内容查重（用户确认"仍然导入"时传 true）
     * @param description  本款商品的可选说明
     * @param dimensions   单一成品规格（毫米）
     * @param subjectImage 从首图手动框选并确认的主体图（可选）
     * @return 任务信息
     * @throws IOException 文件保存失败
     */
    @PostMapping("/entry")
    public Result<Map<String, Object>> entry(@RequestParam("images") List<MultipartFile> images,
                                             @RequestParam(value = "categoryCode", required = false) String categoryCode,
                                             @RequestParam(value = "force", defaultValue = "false") boolean force,
                                             @RequestParam(required = false) @Size(max = 2000) String description,
                                             @RequestParam(required = false) @Size(max = 64) String dimensions,
                                             @RequestParam(required = false) MultipartFile subjectImage) throws IOException {
        validateImages(images);
        if (subjectImage != null) imageUploadValidator.validate(subjectImage, MAX_IMAGE_SIZE_BYTES);
        Map<String, Object> result = productService.createEntry(images, categoryCode, force, description, dimensions, subjectImage);
        return Result.ok(result);
    }

    /**
     * 一图多产品区域检测：AI 检测图内每个产品的位置框、预估品类与产品旁说明文字。
     *
     * @param image 单张产品图片
     * @return 检测到的产品区域列表
     * @throws IOException 文件读取失败
     */
    @PostMapping("/entry/detect-regions")
    public Result<List<com.rsdp.dto.DocumentProductRegion.PageProduct>> detectRegions(
        @RequestParam("image") MultipartFile image) throws IOException {
        imageUploadValidator.validate(image, MAX_IMAGE_SIZE_BYTES);
        return Result.ok(productService.detectRegionsInImage(image.getBytes()));
    }

    /**
     * 按选中的产品区域拆分建档：每个区域裁剪后独立创建产品与异步识别任务。
     *
     * @param image       原图（与 detect-regions 同一张）
     * @param regionsJson 选中的产品区域 JSON（RegionEntryRequest 结构）
     * @return 每个区域的录入结果（与传入顺序一致）
     * @throws IOException 文件读取或裁剪失败
     */
    @PostMapping("/entry/by-regions")
    public Result<List<Map<String, Object>>> entryByRegions(
        @RequestParam("image") MultipartFile image,
        @RequestParam("regions") String regionsJson) throws IOException {
        imageUploadValidator.validate(image, MAX_IMAGE_SIZE_BYTES);
        com.rsdp.dto.request.RegionEntryRequest request = objectMapper.readValue(
            regionsJson, com.rsdp.dto.request.RegionEntryRequest.class);
        // 手动 JSON 解析不触发 @Valid，这里显式走 Bean Validation（@NotEmpty/@NotNull/嵌套 @Valid）
        var violations = validator.validate(request);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                .map(jakarta.validation.ConstraintViolation::getMessage)
                .distinct()
                .collect(java.util.stream.Collectors.joining("；"));
            throw new com.rsdp.exception.BusinessException(message);
        }
        return Result.ok(productService.createEntriesFromRegions(image.getBytes(), request.regions()));
    }

    private void validateImages(List<MultipartFile> images) {
        if (images == null || images.isEmpty()) {
            throw new IllegalArgumentException("请至少上传一张图片");
        }
        for (MultipartFile image : images) {
            imageUploadValidator.validate(image, MAX_IMAGE_SIZE_BYTES);
        }
    }

    /**
     * 工厂单条录入新产品（事务内不调用 AI；主图 AI 裁剪在事务提交后异步执行）。
     *
     * @param requestId 幂等请求编号
     * @param request 录入请求
     * @param images  产品图片，可选
     * @return 创建结果
     * @throws IOException 文件保存失败
     */
    @PostMapping("/factory-entry")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_CREATE + "') and hasRole('FACTORY_ADMIN')")
    public Result<Map<String, Object>> factoryEntry(
        @RequestHeader("Idempotency-Key") String requestId,
        @Valid @RequestPart("request") FactoryProductEntryRequest request,
        @RequestParam(value = "images", required = false) List<MultipartFile> images) throws IOException {
        if (images != null && !images.isEmpty()) {
            validateImages(images);
        }
        return Result.ok(factorySubmission.create(request, images, requestId));
    }

    /**
     * 传统手工录入新产品（不关联工厂报价；主图 AI 裁剪在事务提交后异步执行）。
     *
     * @param request 录入请求（RSPU + 默认变体信息）
     * @param images  产品图片，可选
     * @return 创建结果
     * @throws IOException 文件保存失败
     */
    @PostMapping("/manual-entry")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_CREATE + "')")
    public Result<Map<String, Object>> manualEntry(
        @Valid @RequestPart("request") ManualProductEntryRequest request,
        @RequestParam(value = "images", required = false) List<MultipartFile> images) throws IOException {
        if (images != null && !images.isEmpty()) {
            validateImages(images);
        }
        return Result.ok(productService.createManualEntry(request, images));
    }

    /**
     * 产品列表分页查询。
     *
     * @param request 查询条件
     * @return 分页结果
     */
    @GetMapping
    public Result<PageResult<ProductSummaryResponse>> list(@Valid ProductListRequest request) {
        return Result.ok(productQueryService.listProducts(request));
    }

    /** 按可见目录分页读取商品卡片和统计数量。 */
    @GetMapping("/catalog-page")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_READ + "')")
    public Result<CatalogPageResponse> catalogPage(@Valid CatalogPageRequest request) {
        return Result.ok(productQueryService.listCatalogPage(request));
    }

    /** 按规格 ID 批量读取当前可见且在售商品的零售参考价。 */
    @GetMapping("/variants/retail-prices")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_READ + "')")
    public Result<Map<String, BigDecimal>> variantRetailPrices(
        @RequestParam @Size(min = 1, max = 50) List<@NotBlank @Size(max = 64) String> variantId,
        @RequestParam(defaultValue = "full") @Pattern(regexp = "full|managed") String viewMode,
        @RequestParam(required = false) @Size(max = 16) String factoryCode) {
        return Result.ok(productQueryService.variantRetailPrices(variantId, viewMode, factoryCode));
    }

    /** 按规格 ID 读取报价清单展示所需的可见商品资料。 */
    @GetMapping("/variants/catalog-items")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_READ + "')")
    public Result<Map<String, CatalogVariantResponse>> variantCatalogItems(
        @RequestParam @Size(min = 1, max = 50) List<@NotBlank @Size(max = 64) String> variantId) {
        return Result.ok(productQueryService.variantCatalogItems(variantId));
    }

    /**
     * 商城商品列表状态页签统计（出售中/仓库中/已售罄/回收站）。
     *
     * @param request 查询条件（statusTab 忽略）
     * @return 各页签数量
     */
    @GetMapping("/status-counts")
    public Result<ProductStatusCountsResponse> statusCounts(@Valid ProductListRequest request) {
        return Result.ok(productQueryService.statusCounts(request));
    }

    /**
     * 产品详情。
     *
     * @param rspuId RSPU ID
     * @return 产品详情
     */
    @GetMapping("/{rspuId}")
    public Result<ProductDetailResponse> detail(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId) {
        return Result.ok(productQueryService.getProductDetail(rspuId));
    }

    /**
     * 重新触发产品 AI 识别（识别中产品的手动重试入口）。
     *
     * @param rspuId RSPU ID
     * @return 新建任务信息（taskId）
     */
    @PostMapping("/{rspuId}/re-recognize")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<Map<String, Object>> reRecognize(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId) {
        return Result.ok(productService.reRecognize(rspuId));
    }

    /**
     * 查询产品的 pending 疑似同款配对（合并候选，供合并向导使用）。
     *
     * @param rspuId RSPU ID
     * @return 配对列表（含命中产品的编码与品名）
     */
    @GetMapping("/{rspuId}/duplicate-suspects")
    public Result<List<Map<String, Object>>> listDuplicateSuspects(
            @PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId) {
        return Result.ok(rspuMergeService.listPendingSuspects(rspuId));
    }

    /**
     * 合并预览（只读）：字段差异 + 变体映射计划 + RSKU 冲突清单，供合并向导展示。
     *
     * @param request 仅需 sourceRspuId/targetRspuId
     * @return 预览结果（fieldDiffs/conflicts/movedVariantCount/rskuCount/imageCount）
     */
    @PostMapping("/merge/preview")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<Map<String, Object>> mergePreview(@Valid @RequestBody RspuMergeRequest request) {
        return Result.ok(rspuMergeService.preview(request));
    }

    /**
     * 同款产品合并（决策点②共享主档模型）：把重复副本合并到目标 RSPU，
     * 副本在全部数据迁出后软删（回收站可见）。仅平台员工可执行（服务内强制）。
     *
     * @param request 合并请求（副本/目标 + 字段覆盖选择 + RSKU 冲突裁决）
     * @return 合并结果统计
     */
    @PostMapping("/merge")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<Map<String, Object>> merge(@Valid @RequestBody RspuMergeRequest request) {
        return Result.ok(rspuMergeService.merge(request));
    }

    /**
     * 全局待归类队列（归类工作台数据源）：所有 pending 疑似同款配对，按相似度降序。
     *
     * @return 配对列表（含双侧产品编码/品名/相似度）
     */
    @GetMapping("/merge/suspects")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<List<Map<String, Object>>> listAllPendingSuspects() {
        return Result.ok(rspuMergeService.listAllPendingSuspects());
    }

    /**
     * 疑似同款组聚合（归类工作台 V2）：pending 配对按连通性并查集分组，
     * 多个互为同款的产品聚成一组，供组内一键合并到选定目标。
     *
     * @return 同款组列表（members/maxSimilarity/pairCount，按最高相似度降序）
     */
    @GetMapping("/merge/suspect-clusters")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<List<Map<String, Object>>> listSuspectClusters() {
        return Result.ok(rspuMergeService.listSuspectClusters());
    }

    /**
     * 人工排除疑似同款配对（确认不是同款）。仅平台员工可执行（服务内强制）。
     *
     * @param suspectId 配对记录 ID
     * @return 空结果
     */
    @PostMapping("/merge/suspects/{suspectId}/dismiss")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<Void> dismissSuspect(@PathVariable Long suspectId) {
        rspuMergeService.dismissSuspect(suspectId);
        return Result.ok();
    }

    /**
     * 批量同款合并（归类工作台）：逐项执行既有单对合并（每项独立事务，
     * 单项失败不影响其余项），返回逐项结果。
     *
     * @param request 合并项列表
     * @return 汇总（succeeded/failed/results）
     */
    @PostMapping("/merge/batch")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<Map<String, Object>> mergeBatch(@Valid @RequestBody RspuMergeBatchRequest request) {
        List<Map<String, Object>> results = new java.util.ArrayList<>();
        int succeeded = 0;
        for (RspuMergeRequest item : request.getItems()) {
            Map<String, Object> itemResult = new java.util.LinkedHashMap<>();
            itemResult.put("sourceRspuId", item.getSourceRspuId());
            itemResult.put("targetRspuId", item.getTargetRspuId());
            try {
                rspuMergeService.merge(item);
                itemResult.put("ok", true);
                succeeded++;
            } catch (RuntimeException e) {
                // 单项失败（冲突未裁决/守卫拦截等）不中断批量：记录原因继续
                itemResult.put("ok", false);
                itemResult.put("message", e.getMessage());
            }
            results.add(itemResult);
        }
        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("succeeded", succeeded);
        summary.put("failed", results.size() - succeeded);
        summary.put("results", results);
        return Result.ok(summary);
    }

    /**
     * 合并历史（归类工作台「合并历史」）：audit_log 中 action=merge 的记录，新→旧。
     *
     * @return 合并历史列表（副本/目标/迁移统计/操作人/时间/是否已回滚）
     */
    @GetMapping("/merge/history")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<List<Map<String, Object>>> listMergeHistory() {
        return Result.ok(rspuMergeService.listMergeHistory());
    }

    /**
     * 取消合并（回滚）：按合并审计记录的迁移明细精确逆向，副本从回收站恢复、
     * 变体/报价/图片/供应商身份等改挂回副本，目标被字段归并覆盖的值还原。
     * 仅平台员工可执行（服务内强制）；已回滚过的记录重复回滚返回 400。
     *
     * @param mergeAuditId 合并审计记录 ID
     * @return 回滚结果
     */
    @PostMapping("/merge/{mergeAuditId}/rollback")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<Map<String, Object>> rollbackMerge(@PathVariable long mergeAuditId) {
        return Result.ok(rspuMergeService.rollbackMerge(mergeAuditId));
    }

    /**
     * 变体归并（同一 RSPU 下语义重复变体收口）：源变体报价/图片改挂目标变体，
     * 冲突需逐条裁决，源变体软删。仅平台员工可执行（服务内强制）。
     *
     * @param rspuId  所属产品 ID
     * @param request 源/目标变体 + RSKU 冲突裁决
     * @return 归并结果统计
     */
    @PostMapping("/{rspuId}/variants/merge")
    @PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<Map<String, Object>> mergeVariants(
            @PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId,
            @Valid @RequestBody VariantMergeRequest request) {
        return Result.ok(rspuMergeService.mergeVariants(rspuId, request));
    }

    /**
     * 更新产品元数据。
     *
     * @param rspuId  RSPU ID
     * @param request 更新请求
     * @return 空结果
     */
    @PutMapping("/{rspuId}")
    public Result<Void> update(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId,
                               @Valid @RequestBody ProductUpdateRequest request) {
        return savedProduct(productQueryService.updateProduct(rspuId, request));
    }

    /**
     * 预览所选商品按系数计算的销售价。
     *
     * @param request 商品、系数及是否覆盖已有销售价
     * @return 逐商品预览结果
     */
    @PostMapping("/batch-sale-price/preview")
    @PreAuthorize("hasAnyRole('ADMIN', 'EDITOR') and hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<List<ProductBatchSalePriceRow>> previewBatchSalePrice(
        @Valid @RequestBody ProductBatchSalePriceRequest request) {
        return Result.ok(productQueryService.previewBatchSalePrice(request));
    }

    /**
     * 按当前有效报价计算并保存所选商品的销售价。
     *
     * @param request 商品、系数及是否覆盖已有销售价
     * @return 逐商品保存结果
     */
    @PutMapping("/batch-sale-price")
    @PreAuthorize("hasAnyRole('ADMIN', 'EDITOR') and hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
    public Result<List<ProductBatchSalePriceRow>> applyBatchSalePrice(
        @Valid @RequestBody ProductBatchSalePriceRequest request) {
        return Result.ok(productQueryService.applyBatchSalePrice(request));
    }

    /**
     * 六维标签单维度修正（替代整对象读-改-写 PUT，缩小并发 lost update 窗口）。
     *
     * @param rspuId  RSPU ID
     * @param request 修正请求（dimKey + value，value 为 null 表示清除该维度）
     * @return 空结果
     */
    @PatchMapping("/{rspuId}/six-dim-tags")
    public Result<Void> patchSixDimTag(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId,
                                       @Valid @RequestBody SixDimTagPatchRequest request) {
        return savedProduct(productQueryService.updateSixDimTag(rspuId, request.getDimKey(), request.getValue()));
    }

    private static Result<Void> savedProduct(String warning) {
        Result<Void> result = Result.ok();
        if (warning != null) result.setMessage("已保存。" + warning);
        return result;
    }

    /**
     * 软删除产品。
     *
     * @param rspuId RSPU ID
     * @return 空结果
     */
    @DeleteMapping("/{rspuId}")
    public Result<Void> delete(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId) {
        productQueryService.deleteProduct(rspuId);
        return Result.ok();
    }

    /**
     * 批量软删除产品。
     *
     * <p>每个产品在独立事务中删除，单个失败不影响其他产品，失败明细逐个返回。</p>
     *
     * @param request 批量删除请求（RSPU ID 列表，单次最多 100 个）
     * @return 删除结果（成功数 + 失败明细）
     */
    @PostMapping("/batch-delete")
    public Result<ProductBatchDeleteResponse> batchDelete(@Valid @RequestBody ProductBatchDeleteRequest request) {
        return Result.ok(productQueryService.batchDeleteProducts(request.getRspuIds()));
    }

    /**
     * 从回收站恢复产品（连带恢复级联软删的变体/报价/图片/搭配关系）。
     *
     * @param rspuId RSPU ID
     * @return 空结果
     */
    @PostMapping("/{rspuId}/restore")
    public Result<Void> restore(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId) {
        productQueryService.restoreProduct(rspuId);
        return Result.ok();
    }

    /**
     * 彻底删除回收站中的产品（物理删除 + 清理存储文件与残留向量，仅 ADMIN）。
     *
     * @param rspuId RSPU ID
     * @return 空结果
     */
    @DeleteMapping("/{rspuId}/permanent")
    public Result<Void> permanentDelete(@PathVariable @NotBlank(message = "RSPU ID 不能为空") String rspuId) {
        productQueryService.permanentDeleteProduct(rspuId);
        return Result.ok();
    }
}
