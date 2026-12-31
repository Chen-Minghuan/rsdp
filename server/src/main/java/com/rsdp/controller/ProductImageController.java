package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.security.Permissions;
import com.rsdp.service.product.ProductImageService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** 已建档商品的图片维护。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/products/{rspuId}/images")
@PreAuthorize("hasAuthority('" + Permissions.PRODUCT_UPDATE + "')")
public class ProductImageController {
    private final ProductImageService images;

    /** 追加一张整款图片，返回正式图片 ID。 */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<String> add(@PathVariable String rspuId, @RequestPart("file") MultipartFile file) throws IOException {
        return Result.ok(images.add(rspuId, file));
    }

    /** 移除该款图片及其在本款所有规格上的绑定。 */
    @DeleteMapping("/{imageId}")
    public Result<Boolean> remove(@PathVariable String rspuId, @PathVariable String imageId) {
        images.remove(rspuId, imageId);
        return Result.ok(true);
    }
}
