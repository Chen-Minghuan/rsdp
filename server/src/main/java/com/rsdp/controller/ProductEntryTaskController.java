package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.service.entry.ProductEntryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/products/entry-tasks")
@PreAuthorize("hasAuthority('product:import')")
public class ProductEntryTaskController {
    private final ProductEntryService service;

    /** 删除自己的单条录入记录，按列表版本防止误删新修订。 */
    @DeleteMapping("/{id}")
    public Result<Boolean> delete(@PathVariable String id, @RequestParam long revision) {
        service.delete(id,revision);
        return Result.ok(true);
    }

    /** 工作簿解析和工厂匹配，不写正式商品。 */
    @PostMapping("/excel")
    public Result<ExcelAiMappingResponse> excel(@RequestPart("file") MultipartFile file,
                                               @RequestParam(defaultValue="0") int sheetIndex,
                                               @RequestParam(defaultValue="0") int sectionIndex) {
        return Result.ok(service.upload(file,sheetIndex,sectionIndex));
    }

    /** 复用已上传的工作簿生成另一份独立预览。 */
    @PostMapping("/excel/{batchId}/sections")
    public Result<ExcelAiMappingResponse> switchSection(@PathVariable String batchId,
                                                        @RequestParam int sheetIndex,
                                                        @RequestParam(defaultValue="0") int sectionIndex) {
        return Result.ok(service.switchWorkbookSection(batchId,sheetIndex,sectionIndex));
    }

    /** 查看同厂跨表引用和组合建议，返回明细位置、可选供应及版本。 */
    @GetMapping("/{id}/suggestions")
    public Result<List<com.rsdp.service.entry.EntryRelations.Advice>> suggestions(@PathVariable String id) {
        return Result.ok(service.suggestions(id));
    }

    /** 只返回文字试点建议，最终选择仍由录入人员核实。 */
    @PostMapping("/{id}/book-text")
    @PreAuthorize("hasAuthority('product:import') and hasAuthority('product:create')")
    public Result<com.rsdp.dto.response.BookTextAdvice> compareBook(@PathVariable String id,
            @Valid @RequestBody com.rsdp.dto.request.BookTextRequest request) {
        return Result.ok(service.compareBook(id,request));
    }

    /** 本批次最新图片任务进度。 */
    @GetMapping("/{id}/analysis")
    public Result<List<Map<String,Object>>> analysis(@PathVariable String id) {
        return Result.ok(service.analysis(id));
    }

    /** 只提交已勾选商品当前主图的缺失任务。 */
    @PostMapping("/{id}/analysis/missing")
    @PreAuthorize("hasAuthority('product:import') and hasAuthority('product:update')")
    public Result<ProductEntryService.MediaResult> fillMissing(@PathVariable String id,
            @RequestBody ProductEntryService.MissingMedia request) {
        return Result.ok(service.fillMissing(id,request));
    }

    /** 确认指定任务中的可靠建议，已有标注不覆盖。 */
    @PostMapping("/{id}/analysis/adopt")
    @PreAuthorize("hasAuthority('product:import') and hasAuthority('product:update')")
    public Result<ProductEntryService.MediaResult> adoptAnalysis(@PathVariable String id,
            @RequestBody List<ProductEntryService.Adoption> selected) {
        return Result.ok(service.adoptAnalysis(id,selected));
    }

    /** 仅重试相同封面上未成功的步骤。 */
    @PostMapping("/{id}/analysis/{draft}/retry")
    @PreAuthorize("hasAuthority('product:import') and hasAuthority('product:update')")
    public Result<Boolean> retryAnalysis(@PathVariable String id,@PathVariable java.util.UUID draft,
                                         @RequestParam String previous) {
        service.retryAnalysis(id,draft,previous);
        return Result.ok(true);
    }

    /** 查询本任务仍在等待核实的原始厂号。 */
    @GetMapping("/{id}/reviews")
    public Result<List<Map<String,Object>>> reviews(@PathVariable String id) {
        return Result.ok(service.reviews(id));
    }

    /** 人工校正厂号，不更改已发编码。 */
    @PreAuthorize("hasAuthority('product:import') and hasAuthority('product:update')")
    @PostMapping("/{id}/reviews")
    public Result<Boolean> correct(@PathVariable String id,@RequestBody ProductEntryService.Correction correction) {
        service.correct(id,correction);
        return Result.ok(true);
    }

    /** 补图前取得已有图片指纹。 */
    @PreAuthorize("hasAuthority('product:import') and hasAuthority('product:update')")
    @GetMapping("/{id}/supplements")
    public Result<List<String>> inventory(@PathVariable String id,@RequestParam java.util.UUID draft,@RequestParam int row) {
        return Result.ok(service.inventory(id,draft,row));
    }

    /** 确认新增一张图片，不更改已有主图。 */
    @PreAuthorize("hasAuthority('product:import') and hasAuthority('product:update')")
    @PostMapping("/{id}/supplements")
    public Result<String> supplement(@PathVariable String id,@RequestBody ProductEntryService.Supplement choice) {
        return Result.ok(service.supplement(id,choice));
    }

    /** 选择套装明细，工厂由授权的任务确定。 */
    @GetMapping("/{id}/supplies")
    public Result<List<Map<String,Object>>> supplies(@PathVariable String id,@RequestParam(defaultValue="") String keyword) {
        return Result.ok(service.available(id,keyword));
    }

    /** 关联同厂预览并核对跨表依赖。 */
    @PostMapping("/collections")
    public Result<java.util.UUID> connect(@RequestParam String factory,@RequestBody List<String> ids) {
        return Result.ok(service.connect(factory,ids));
    }

    /** 恢复联合任务中尚未完成映射的文件。 */
    @GetMapping("/{id}/mapping")
    public Result<ExcelAiMappingResponse> mapping(@PathVariable String id) {
        return Result.ok(service.reopen(id));
    }

    /** 查询本人的录入任务。 */
    @GetMapping
    public Result<List<Map<String,Object>>> list() {
        return Result.ok(service.list());
    }

    /** 读取草稿及执行进度。 */
    @GetMapping("/{id}")
    public Result<ProductEntryService.Task> get(@PathVariable String id) {
        return Result.ok(service.get(id));
    }

    /** 保存清洗结果。 */
    @PostMapping("/drafts")
    public Result<ProductEntryService.Task> save(@RequestBody @Valid EntryTaskRequest form) {
        return Result.ok(service.save(form));
    }

    /** 预检本次清单。 */
    @PostMapping("/{id}/preview")
    public Result<ProductEntryService.Summary> preview(@PathVariable String id,
                                                       @RequestBody @Valid EntryTaskRequest.Selection request) {
        return Result.ok(service.preview(id,request));
    }

    /** 确认写入并返回累计结果。 */
    @PostMapping("/{id}/confirm")
    public Result<ProductEntryService.Task> confirm(@PathVariable String id,
                                                    @RequestBody @Valid EntryTaskRequest.Confirm request) {
        return Result.ok(service.confirm(id,request));
    }
}
