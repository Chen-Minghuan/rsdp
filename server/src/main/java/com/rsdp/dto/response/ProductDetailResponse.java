package com.rsdp.dto.response;

import com.rsdp.entity.AiRecognition;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import lombok.Data;

import java.util.List;

/**
 * 产品详情响应。
 */
@Data
public class ProductDetailResponse {

    private RspuMaster rspu;
    private String ownerFactoryName;
    private String sourceFactoryName;
    private com.fasterxml.jackson.databind.JsonNode entrySource;
    private List<ImageAssets> images;
    private List<ImageBinding> imageBindings;
    private List<BundlePart> bundleParts;

    /** 按真实工厂过滤的整套组成。只有整套报价时模块和数量为空。 */
    public record BundlePart(String variantId, String factoryCode, String pricingMode,
                             String moduleVariantId, Integer quantity) {}

    /** 授权图片的业务用途，不下发原件和证据路径。 */
    public record ImageBinding(String imageId, String variantId, String role, boolean primary) {}
    private List<AiRecognition> recognitions;
    private List<ProductStyleMatchResponse> styleMatches;

    /**
     * 风格字典码列表（主风格在前，其余为辅风格），供编辑表单回填。
     */
    private List<String> styleCodes;

    /**
     * 官方搭配：本产品搭配了哪些其他产品。
     */
    private List<RspuRelationResponse> officialMatches;

    /**
     * 适配来源：哪些其他产品把本产品作为搭配。
     */
    private List<RspuRelationResponse> matchedBy;
}
