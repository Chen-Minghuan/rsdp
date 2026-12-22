package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.security.Permissions;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.product.ScopedCatalogSearchService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/products/catalog-search")
@PreAuthorize("hasAuthority('" + Permissions.PRODUCT_READ + "')")
@RequiredArgsConstructor
public class ScopedCatalogSearchController {
    private final ScopedCatalogSearchService search;

    /** Starts a temporary scoped catalog query from text or an uploaded reference image. */
    @PostMapping(value = "/queries", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ScopedCatalogSearchService.Started> start(@RequestParam String scope,
            @RequestParam(required = false) String description, @RequestParam(required = false) MultipartFile image) {
        return Result.ok(search.start(SecurityOperatorContext.currentUserId(), scope, description, image));
    }

    /** Scores the supplied catalog candidates after rechecking the caller's read permissions. */
    @PostMapping("/rank")
    public Result<List<ScopedCatalogSearchService.Hit>> rank(@Valid @RequestBody RankRequest request) {
        return Result.ok(search.rank(SecurityOperatorContext.currentUserId(), request.scope(),
            request.searchId(), request.candidateIds()));
    }

    public record RankRequest(@NotNull @Pattern(regexp = "[a-f0-9]{64}") String scope,
                             @NotNull @Pattern(regexp = "[a-f0-9-]{36}") String searchId,
                             @NotNull @Size(max = 500) List<@NotNull @Size(min = 1, max = 64) String> candidateIds) {}
}
