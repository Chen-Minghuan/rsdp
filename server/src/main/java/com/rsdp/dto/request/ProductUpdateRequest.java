package com.rsdp.dto.request;

import lombok.Data;

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 产品元数据更新请求。
 *
 * <p>所有字段均为可选，{@code null} 表示不更新该字段。
 */
@Data
public class ProductUpdateRequest {

    /** 可选。核对时回传详情的原始 updatedAt，避免覆盖打开表单后的并发修改。 */
    private java.time.LocalDateTime expectedUpdatedAt;

    /** 定位标签/风格字典码，如 MC。 */
    private String positioningLabel;

    /** 产品名称/商品名称。 */
    @Size(max = 256)
    private String productName;

    /** 长文本描述原文（材质解析/功能配置/配置说明等）。 */
    @Size(max = 4000)
    private String description;

    /** 风格字典码列表（多风格），第一个为主风格；提供时优先于 positioningLabel。 */
    private List<String> styleCodes;

    /** 主色名。 */
    private String colorPrimaryName;

    /** 主色 HSV，如 [30, 60, 80]。 */
    private List<Double> colorPrimaryHsv;

    /** 材质标签字典码列表。 */
    private List<String> materialTags;

    /** 面料标签字典码列表（软体类商品），如 ["LI","KJ"]。 */
    private List<String> fabricTags;

    /** 场景标签字典码列表。 */
    private List<String> sceneTags;

    /** 六维标签。 */
    private Map<String, java.util.List<String>> sixDimTags;

    private Map<String, List<String>> sixDimTagChanges;

    /** Sets only the submitted dimensions. Empty arrays clear their values. */
    @com.fasterxml.jackson.annotation.JsonSetter("sixDimTagChanges")
    public void setSixDimTagChanges(Map<String, ?> tags) {
        this.sixDimTagChanges = com.rsdp.util.SixDimTags.input(tags);
    }

    private String productTypeCode;

    /** Reads A–F arrays and accepts legacy scalar input. */
    @com.fasterxml.jackson.annotation.JsonSetter("sixDimTags")
    public void setSixDimTags(Map<String, ?> tags) {
        this.sixDimTags = com.rsdp.util.SixDimTags.input(tags);
    }

    /** 参考价格带。 */
    private String referencePriceBand;

    /** 零售参考价/销售价（不加密，官网对外展示口径），必须大于 0。 */
    @Positive
    private java.math.BigDecimal retailPrice;

    /** 产品等级，如 S/A/B/C。 */
    private String productLevel;

    /** 保修年限。 */
    private Integer warrantyYears;

    /** 关键规格。 */
    private Map<String, String> keySpecs;

    /** 销售状态：active=上架出售中、inactive=下架入仓库中。 */
    private String status;
}
