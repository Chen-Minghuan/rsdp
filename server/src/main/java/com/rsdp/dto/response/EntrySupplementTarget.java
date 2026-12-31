package com.rsdp.dto.response;

import java.util.List;
import java.util.UUID;

/** 本批可以补图的商品。厂号只取当前工厂，图片指纹仅限未删除的图片。 */
public record EntrySupplementTarget(UUID draft, String target, String name, String code, List<String> models,
                                    String imageId, List<String> hashes) {}
