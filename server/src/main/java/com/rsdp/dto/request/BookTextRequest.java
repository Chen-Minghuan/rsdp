package com.rsdp.dto.request;

import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

/** 只接受已保存草稿的版本和标识。 */
public record BookTextRequest(@Positive long revision,@Positive long pdfRevision,@Positive int row,
                              @NotEmpty @Size(max=12) List<@NotNull UUID> candidates) {}
