package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.dto.request.EntrySupplementRequest;
import com.rsdp.dto.response.EntrySupplementResult;
import com.rsdp.dto.response.EntrySupplementTarget;
import com.rsdp.service.entry.EntrySupplementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;

/** Excel 录入任务完成后，从新上传的图片和 PDF 中补充商品图。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/products/entry-tasks/{id}/supplement-images")
@PreAuthorize("hasAuthority('product:import') and hasAuthority('product:update')")
public class EntrySupplementController {
    private final EntrySupplementService supplements;

    /** 一次读取本批商品、主图和去重依据。 */
    @GetMapping
    public Result<List<EntrySupplementTarget>> targets(@PathVariable String id) {
        return Result.ok(supplements.targets(id));
    }

    /** 每张图片单独确认，失败时可以只重试这一张。 */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<EntrySupplementResult> add(@PathVariable String id,
            @Valid @ModelAttribute EntrySupplementRequest request) throws IOException {
        return Result.ok(supplements.add(id,request));
    }
}
