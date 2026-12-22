package com.rsdp.dto.request;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

/** 商品范围、待办页和用量日期。日期按北京时间自然日。 */
public record AiReportQuery(@Size(max=16) String factory,@Size(max=64) String batch,
                            @Size(max=32) String category,@Size(max=100) String keyword,
                            @Size(max=128) String model,LocalDate from,LocalDate to,
                            @Size(max=20) String state,@Min(1) @Max(1000000) int page,
                            @Min(1) @Max(500) int size) {}
