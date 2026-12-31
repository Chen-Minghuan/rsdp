package com.rsdp.dto.response;

/** 重试同款相同原件返回已有图片，保留原有用途与主图状态。 */
public record EntrySupplementResult(String imageId, boolean duplicate) {}
