package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.service.ProductEntryService;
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
