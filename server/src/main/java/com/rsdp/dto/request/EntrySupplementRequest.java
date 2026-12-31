package com.rsdp.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

/** 确认一张配图。目标必须仍是指定成功组的商品，来源为上传文件或画册页内的资产。 */
public record EntrySupplementRequest(@NotNull UUID draft, @NotBlank String target, @NotBlank String role,
                                     MultipartFile file, String pdfTask, Integer page, UUID asset) {}
