package com.rsdp.controller;

import com.rsdp.service.entry.PdfEntryService;
import com.rsdp.service.entry.PdfEntrySources;
import com.rsdp.service.entry.SingleEntryMedia;

import com.rsdp.common.Result;
import com.rsdp.dto.request.PdfEntry.*;
import com.rsdp.dto.request.SingleEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/products/pdf-entry")
@PreAuthorize("hasAnyRole('ADMIN','EDITOR') and hasAuthority('product:import') and hasAuthority('product:create')")
public class PdfEntryController {
    private final PdfEntrySources sources;
    private final PdfEntryService service;

    /** 创建来源任务。 */
    @PostMapping
    public Result<Task> upload(@RequestPart MultipartFile file) throws IOException {
        return Result.ok(service.get(sources.upload(file)));
    }

    /** 画册任务目录。 */
    @GetMapping
    public Result<List<Map<String,Object>>> list() { return Result.ok(service.list()); }

    /** 恢复任务。 */
    @GetMapping("/{id}")
    public Result<Task> get(@PathVariable String id) { return Result.ok(service.get(id)); }

    /** 每个成功响应递增一个修订号，包括已记录的失败页。 */
    @PostMapping("/{id}/pages/{page}")
    public Result<Page> parse(@PathVariable String id,@PathVariable int page,@RequestParam long revision,
                              @RequestParam(defaultValue="0") int correction,@RequestParam(defaultValue="false") boolean retry) {
        return Result.ok(sources.parse(id,revision,page,correction,retry));
    }

    /** 查看指定页图或内嵌位图。 */
    @GetMapping("/{id}/images/{source}")
    public ResponseEntity<byte[]> image(@PathVariable String id,@PathVariable UUID source) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(sources.image(id,source));
    }

    /** 批量比图只传小图，仍按原任务校验权限。 */
    @GetMapping(value="/{id}/images/{source}",params="thumbnail=true")
    public ResponseEntity<byte[]> thumbnail(@PathVariable String id,@PathVariable UUID source) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
            .body(sources.thumbnail(id,source));
    }

    /** 可选的场景主体识别。 */
    @PostMapping("/{id}/images/{source}/detect")
    public Result<Detection> detect(@PathVariable String id,@PathVariable UUID source) throws IOException {
        return Result.ok(sources.detect(id,source));
    }

    /** 裁剪临时图。 */
    @PostMapping("/{id}/crop")
    public Result<SingleEntryMedia.Temp> crop(@PathVariable String id,@RequestParam long revision,@RequestBody Crop input) throws IOException {
        return Result.ok(sources.crop(id,revision,input));
    }

    /** 暂存工作区和未完成组。 */
    @PostMapping("/{id}/save")
    public Result<Task> save(@PathVariable String id,@RequestBody Save input) { return Result.ok(service.save(id,input)); }

    /** 选择性预检。 */
    @PostMapping("/{id}/preview")
    public Result<Plan> preview(@PathVariable String id,@RequestBody Selection input) { return Result.ok(service.preview(id,input)); }

    /** 幂等确认或恢复执行，返回累计状态。 */
    @PostMapping("/{id}/confirm")
    public Result<Task> confirm(@PathVariable String id,@RequestBody SingleEntry.Confirm input) {
        service.confirm(id,input);
        return get(id);
    }

    /** 关闭任务。 */
    @PostMapping("/{id}/discard")
    public Result<Boolean> discard(@PathVariable String id,@RequestParam long revision) {
        service.discard(id,revision);
        return Result.ok(true);
    }
}
