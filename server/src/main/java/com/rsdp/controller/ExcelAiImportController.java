package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.config.ExcelAiStandardFields;
import com.rsdp.dto.request.ExcelAiCategoryRevisionRequest;
import com.rsdp.dto.request.ExcelAiClassifyCategoriesRequest;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiCategoryRevisionResponse;
import com.rsdp.dto.response.ExcelAiClassifyCategoriesResponse;
import com.rsdp.dto.response.ExcelAiImportStatusResponse;
import com.rsdp.dto.response.ExcelAiImportSubmitResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.ExcelAiPreviewDataResponse;
import com.rsdp.dto.response.PreviewDataRow;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.service.entry.ExcelAiImportService;
import com.rsdp.service.entry.ExcelImportRowService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Excel AI 辅助导入接口。
 */
@RestController
@RequestMapping("/api/v1/products/excel-ai-import")
@RequiredArgsConstructor
@Validated
public class ExcelAiImportController {

    private final ExcelAiImportService excelAiImportService;
    private final ExcelImportRowService excelImportRowService;

    /**
     * 上传 Excel 并预览 AI 识别的字段映射。
     *
     * @param file       Excel 文件
     * @param sheetIndex 待解析的工作表索引（可选，默认 0；多 Sheet 文件逐一导入用）
     */
    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<ExcelAiMappingResponse> preview(
        @RequestPart("file") MultipartFile file,
        @RequestParam(value = "sheetIndex", required = false, defaultValue = "0") int sheetIndex) {
        ExcelAiMappingResponse response = excelAiImportService.previewMapping(file, sheetIndex);
        // 可映射标准字段清单一并下发（清单定义见 ExcelAiStandardFields，含与映射提示词的同步义务）
        response.setStandardFields(ExcelAiStandardFields.MAPPABLE_FIELDS);
        return Result.ok(response);
    }

    /**
     * 确认字段映射并受理导入（阶段 3.2 异步化：立即返回受理状态，导入在后台批次执行，
     * 客户端凭 batchId 轮询 {@link #getStatus} 获取最终结果）。
     */
    @PostMapping("/import")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<ExcelAiImportSubmitResult> importExcel(
        @RequestBody @Valid ExcelAiMappingRequest request) {
        excelAiImportService.getAccessibleBatch(request.getBatchId());
        return Result.ok(excelAiImportService.confirmAndImport(request));
    }

    /**
     * 查询导入批次状态。
     */
    @GetMapping("/{batchId}")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<ExcelAiImportStatusResponse> getStatus(
        @PathVariable @NotBlank String batchId) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelAiImportService.getStatus(batchId));
    }

    /**
     * 查询导入批次全量预览数据（导入前数据清洗用）。
     */
    @GetMapping("/{batchId}/preview-data")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<ExcelAiPreviewDataResponse> getPreviewData(
        @PathVariable @NotBlank String batchId) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelAiImportService.getPreviewData(batchId));
    }

    /** 按确认映射计算清洗页分组，不改写批次的初始映射。 */
    @PostMapping("/{batchId}/preview-data")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<ExcelAiPreviewDataResponse> previewWithMapping(
        @PathVariable @NotBlank String batchId, @RequestBody Map<String, String> mapping) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelAiImportService.getPreviewData(batchId, mapping));
    }

    /**
     * 行级品类预分类（进入数据清洗页时调用，幂等）。
     *
     * <p>SINGLE 按行内品类归一后用默认品类补空。MIXED 优先采用行内品类，
     * 新录入任务由管理端继续按品名匹配，旧批次按候选集进行 AI 分类。
     * 返回的建议仅作前端预填展示，最终品类以确认导入请求的 rowCategorySelections 为准。</p>
     */
    @PostMapping("/{batchId}/classify-categories")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<ExcelAiClassifyCategoriesResponse> classifyCategories(
        @PathVariable @NotBlank String batchId,
        @RequestBody @Valid ExcelAiClassifyCategoriesRequest request) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelAiImportService.classifyRowCategories(batchId, request));
    }

    /**
     * 品类 Preview Edit 命令（P0-B2，09 方案 v2.3 + v3.3 §46/§47）：
     * 导入方式 / 默认品类 / 候选品类 / 行级最终品类的修改物化为新的 immutable Revision。
     *
     * <p>携带 {@code expectedRevision} 乐观锁；冲突返回 409 preview_revision_conflict，
     * 客户端需重新读取最新 Snapshot 后重试。返回新 Revision 号与逐行最终品类。</p>
     */
    @PostMapping("/{batchId}/category-revision")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<ExcelAiCategoryRevisionResponse> applyCategoryRevision(
        @PathVariable @NotBlank String batchId,
        @RequestBody @Valid ExcelAiCategoryRevisionRequest request) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelAiImportService.applyCategoryRevision(batchId, request));
    }

    /**
     * 查询导入批次下所有行级记录。
     */
    @GetMapping("/{batchId}/rows")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<List<ExcelImportRow>> listRows(
        @PathVariable @NotBlank String batchId) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelImportRowService.listByBatch(batchId));
    }

    /**
     * 懒加载指定预览行的内嵌图片缩略图（Base64 data URL）。
     *
     * <p>全量预览接口只返回图片元数据，前端按行进入可视区域时再调用本接口，
     * 避免大文件因一次性生成全部缩略图而超时。</p>
     *
     * @param batchId  导入批次 ID
     * @param rowIndex Excel 展示行号（1-based）
     */
    @GetMapping("/{batchId}/preview-data/rows/{rowIndex}/images")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<List<PreviewDataRow.PreviewRowImage>> getPreviewRowImages(
        @PathVariable @NotBlank String batchId,
        @PathVariable int rowIndex) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelAiImportService.getPreviewRowImages(batchId, rowIndex));
    }

    /**
     * 上传本地图片作为某行的覆盖图片（数据清洗阶段）。
     *
     * @param batchId 导入批次 ID
     * @param file    图片文件
     * @return 临时图片 key
     */
    @PostMapping("/{batchId}/preview-images")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<String> uploadPreviewImage(
        @PathVariable @NotBlank String batchId,
        @RequestPart("file") MultipartFile file) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelAiImportService.uploadPreviewImage(batchId, file));
    }

    /**
     * 读取数据清洗阶段上传的临时图片。
     *
     * <p>Content-Type 按实际存储扩展名解析（临时 key 本身不带扩展名，不能按 key 后缀猜），
     * 并附带 {@code X-Content-Type-Options: nosniff} 防 MIME 嗅探（A5）。</p>
     *
     * @param batchId      导入批次 ID
     * @param tempImageKey 临时图片 key
     */
    @GetMapping("/{batchId}/preview-images/{tempImageKey}")
    @PreAuthorize("hasAuthority('product:import')")
    public ResponseEntity<byte[]> getPreviewImage(
        @PathVariable @NotBlank String batchId,
        @PathVariable @NotBlank String tempImageKey) {
        excelAiImportService.getAccessibleBatch(batchId);
        ExcelAiImportService.PreviewImageContent image = excelAiImportService.loadPreviewImage(batchId, tempImageKey);
        if (image == null || image.bytes() == null || image.bytes().length == 0) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_TYPE, image.contentType())
            .header("X-Content-Type-Options", "nosniff")
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + tempImageKey + "\"")
            .body(image.bytes());
    }

    /**
     * 设置某行的用户覆盖图片列表（覆盖 Excel 内嵌图片）。
     *
     * @param batchId  导入批次 ID
     * @param rowIndex Excel 展示行号（1-based）
     * @param request  临时图片 key 列表
     */
    @PutMapping("/{batchId}/rows/{rowIndex}/images")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<Void> setRowImageOverrides(
        @PathVariable @NotBlank String batchId,
        @PathVariable int rowIndex,
        @RequestBody Map<String, List<String>> request) {
        excelAiImportService.getAccessibleBatch(batchId);
        excelAiImportService.setRowImageOverrides(batchId, rowIndex, request.get("tempImageKeys"));
        return Result.ok();
    }

    /**
     * 将源行生效的图片克隆到目标行。已换图时复用覆盖图，否则按商品主图优先复制内嵌图。
     *
     * @param batchId        导入批次 ID
     * @param sourceRowIndex 源行号（1-based）
     * @param targetRowIndex 目标行号（1-based）
     * @param excludedHashes 清洗时已排除的图片内容哈希，可省略
     */
    @PostMapping("/{batchId}/rows/{sourceRowIndex}/clone-images-to/{targetRowIndex}")
    @PreAuthorize("hasAuthority('product:import')")
    public Result<List<String>> cloneRowImages(
        @PathVariable @NotBlank String batchId,
        @PathVariable int sourceRowIndex,
        @PathVariable int targetRowIndex,
        @RequestBody(required = false) Set<String> excludedHashes) {
        excelAiImportService.getAccessibleBatch(batchId);
        return Result.ok(excelAiImportService.cloneRowImages(batchId, sourceRowIndex, targetRowIndex,
            excludedHashes == null ? Set.of() : excludedHashes));
    }
}
