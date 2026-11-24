package com.rsdp.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** Read filters for the Office catalog. */
@Data
public class CatalogPageRequest {
    @Min(1)
    private int page = 1;

    @Min(1)
    @Max(100)
    private int size = 20;

    @Size(max = 120)
    private String search;

    @Pattern(regexp = "active|other")
    private String status;

    @Pattern(regexp = "full|managed")
    private String viewMode = "full";

    @Size(max = 16)
    private String factoryCode;

    @Size(max = 64)
    private String rspuId;
}
