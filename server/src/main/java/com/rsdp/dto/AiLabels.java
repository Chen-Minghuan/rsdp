package com.rsdp.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class AiLabels {
    private String style;
    /**
     * 备选风格（模型判断产品也可能适用的其他风格，不含主风格）。
     */
    private List<String> secondaryStyles;
    private Map<String, java.util.List<String>> sixDimTags;

    /** Reads A–F arrays and accepts legacy scalar input. */
    @com.fasterxml.jackson.annotation.JsonSetter("sixDimTags")
    public void setSixDimTags(Map<String, ?> tags) {
        this.sixDimTags = com.rsdp.util.SixDimTags.normalize(tags);
    }

    private Map<String, String> sixDimCertainty = Map.of();
    private Map<String, List<String>> sixDimAlternatives = Map.of();

    /** 只采信 A–F 的逐维判断。缺失或异常的说明不影响其余识别结果。 */
    @com.fasterxml.jackson.annotation.JsonSetter("sixDimCertainty")
    public void setSixDimCertainty(Object raw) {
        var levels = new java.util.LinkedHashMap<String, String>();
        if (raw instanceof Map<?, ?> fields) {
            fields.forEach((key, value) -> {
                if (key instanceof String name && value instanceof String text) {
                    String dim = name.trim().toUpperCase(java.util.Locale.ROOT);
                    String level = text.trim().toLowerCase(java.util.Locale.ROOT);
                    if (dim.matches("[A-F]") && List.of("clear", "inferred", "unknown").contains(level)) {
                        levels.put(dim, level);
                    }
                }
            });
        }
        this.sixDimCertainty = levels;
    }

    /** 每维最多接收两个有依据的备选，不与主选合并为多选。 */
    @com.fasterxml.jackson.annotation.JsonSetter("sixDimAlternatives")
    public void setSixDimAlternatives(Object raw) {
        var alternatives = new java.util.LinkedHashMap<String, List<String>>();
        if (raw instanceof Map<?, ?> fields) {
            fields.forEach((key, value) -> {
                if (key instanceof String name) {
                    String dim = name.trim().toUpperCase(java.util.Locale.ROOT);
                    var values = com.rsdp.util.SixDimTags.values(value);
                    if (dim.matches("[A-F]") && !values.isEmpty()) alternatives.put(dim, values.stream().limit(2).toList());
                }
            });
        }
        this.sixDimAlternatives = alternatives;
    }
    private String colorPrimaryName;
    private List<Double> colorPrimaryHsv;
    private List<String> materialTags;
    /**
     * 面料标签（沙发/床垫/椅子等软体商品的接触面面料，如 亚麻/科技布；与结构材质区分）。
     */
    private List<String> fabricTags;
    private List<String> sceneTags;
    private String confidence;

    /**
     * OCR 文字识别结果：型号、尺寸、材质、价格、工厂名等。
     */
    private OcrResult ocr;
}
