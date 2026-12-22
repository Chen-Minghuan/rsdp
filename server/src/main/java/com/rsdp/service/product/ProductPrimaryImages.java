package com.rsdp.service.product;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.entity.ImageAssets;
import com.rsdp.mapper.ImageAssetsMapper;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 为已通过业务权限校验的款式批量读取主图，不涉及候补封面、公开地址或特殊排序。 */
public final class ProductPrimaryImages {

    private ProductPrimaryImages() {
    }

    /** 按已鉴权的款式 ID 批量查询主图地址。 */
    public static Map<String, String> urls(ImageAssetsMapper mapper, List<String> rspuIds) {
        if (rspuIds.isEmpty()) {
            return Map.of();
        }
        var primaryImages = mapper.selectList(new QueryWrapper<ImageAssets>()
            .in("rspu_id", rspuIds)
            .eq("is_primary", true));
        return primaryImages.stream().collect(Collectors.toMap(
            ImageAssets::getRspuId,
            image -> "/api/v1/images/" + image.getImageId(),
            (first, ignored) -> first
        ));
    }
}
