package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.dto.request.SingleEntry.*;
import com.rsdp.service.entry.SingleEntryMedia;
import com.rsdp.service.entry.SingleEntryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/products/single-entry")
@PreAuthorize("hasAnyAuthority('product:create','product:update') and hasAnyRole('ADMIN','EDITOR','FACTORY_ADMIN')")
public class SingleEntryController {
    private final SingleEntryService service;
    private final SingleEntryMedia media;

    /** 加载可维护字段和并发版本。 */
    @GetMapping("/original/{target}")
    public Result<SingleEntryService.Original> original(@PathVariable String target,@RequestParam(required=false) String factory) {
        return Result.ok(service.original(target,factory));
    }

    /** 仅列出自己的未完成单品草稿。 */
    @GetMapping
    public Result<java.util.List<java.util.Map<String,Object>>> list() { return Result.ok(service.list()); }

    /** 暂存或修改草稿。 */
    @PostMapping
    public Result<SingleEntryService.Task> save(@RequestBody Save request) { return Result.ok(service.save(request)); }

    /** 续办或查询提交结果。 */
    @GetMapping("/{id}")
    public Result<SingleEntryService.Task> get(@PathVariable String id) { return Result.ok(service.get(id)); }

    /** 放弃单品草稿。 */
    @PostMapping("/{id}/discard")
    public Result<Boolean> discard(@PathVariable String id,@RequestParam long revision) {
        service.discard(id,revision);
        return Result.ok(true);
    }

    /** 清洗预检。 */
    @PostMapping("/{id}/preview")
    public Result<SingleEntryService.Summary> preview(@PathVariable String id,@RequestParam long revision) {
        return Result.ok(service.preview(id,revision));
    }

    /** 单次确认。 */
    @PostMapping("/{id}/confirm")
    public Result<String> confirm(@PathVariable String id,@RequestBody Confirm request) {
        return Result.ok(service.confirm(id,request));
    }

    /** 暂存图片。 */
    @PostMapping("/media")
    public Result<SingleEntryMedia.Temp> upload(@RequestPart MultipartFile file) throws IOException {
        return Result.ok(media.upload(file));
    }

    /** 仅预览本人的临时素材。 */
    @GetMapping("/media/{id}")
    public ResponseEntity<byte[]> data(@PathVariable UUID id) {
        var data=media.data(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(data.type())).body(data.bytes());
    }

    /** 按手动选区生成新临时素材。 */
    @PostMapping("/media/{id}/crop")
    public Result<SingleEntryMedia.Temp> crop(@PathVariable UUID id,@RequestBody ProductBoundingBox box) throws IOException {
        return Result.ok(media.crop(id,box));
    }

    /** 从图片填充，仅返回建议。 */
    @PostMapping("/media/{id}/suggest")
    public Result<?> suggest(@PathVariable UUID id,@RequestParam(required=false) String category,
                             @RequestParam(required=false) String type) {
        return Result.ok(media.suggest(id,category,type));
    }
}
