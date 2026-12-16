package com.rsdp.util;

import com.rsdp.dto.Dimensions;
import com.rsdp.dto.OcrResult;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * OCR 结果后处理器。
 * 对 AI 返回的 OCR 结构化结果做清洗和规范化：
 * 1. 过滤无效型号（#、*、unknown 等）
 * 2. 过滤 slogan/标语类材质描述
 * 3. 从 dimensionText 中解析多组尺寸
 */
public class OcrPostProcessor {

    /**
     * 无效型号值集合。
     */
    private static final Set<String> INVALID_MODEL_NUMBERS = Set.of(
        "#", "*", "-", "—", "--", "///", "\\", "/", "无", "暂无", "unknown", "null", "", " ", "  "
    );

    /**
     * 常见 slogan/标语关键词。
     */
    private static final List<String> SLOGAN_KEYWORDS = List.of(
        "用真实木", "造好家具", "匠心", "品质生活", "专注", "传承", "极致",
        "每一刻", "让生活", "更美好", "追求", "因为专业", "所以卓越"
    );

    private OcrPostProcessor() {
        // 工具类禁止实例化
    }

    /**
     * 清洗整个 OCR 结果。
     *
     * @param ocr AI 返回的 OCR 结果
     */
    public static void clean(OcrResult ocr) {
        if (ocr == null) {
            return;
        }
        // 模型有时同时返回零部件文字和误提取的结构化尺寸。保留原文，后续只采信可解析的整件值。
        if (StringUtils.hasText(ocr.getDimensionText())
                && SizeSpecParser.excludedDimensionText(ocr.getDimensionText())) {
            ocr.setDimensions(null);
        }
        ocr.setModelNumber(cleanModelNumber(ocr.getModelNumber()));
        ocr.setMaterialDescription(cleanMaterialDescription(
            ocr.getMaterialDescription(), ocr.getBrand(), ocr.getFactoryName()
        ));
    }

    /**
     * 清洗型号：过滤无效符号和无意义值。
     *
     * @param modelNumber 原始型号
     * @return 清洗后的型号，无效时返回 null
     */
    public static String cleanModelNumber(String modelNumber) {
        if (!StringUtils.hasText(modelNumber)) {
            return null;
        }
        String trimmed = modelNumber.trim();
        if (INVALID_MODEL_NUMBERS.contains(trimmed)) {
            return null;
        }
        // 如果型号只是 1-2 个非字母数字字符（如 #、*），也视为无效
        if (trimmed.length() <= 2 && !trimmed.matches(".*[a-zA-Z0-9].*")) {
            return null;
        }
        return trimmed;
    }

    /**
     * 清洗材质描述：过滤 slogan、标语、品牌名、工厂名。
     *
     * @param materialDescription 原始材质描述
     * @param brand               品牌名
     * @param factoryName         工厂名
     * @return 清洗后的材质描述，无效时返回 null
     */
    public static String cleanMaterialDescription(String materialDescription, String brand, String factoryName) {
        if (!StringUtils.hasText(materialDescription)) {
            return null;
        }
        String trimmed = materialDescription.trim();

        // 与品牌名或工厂名相同，说明不是材质
        if (equalsIgnoreWhitespace(trimmed, brand) || equalsIgnoreWhitespace(trimmed, factoryName)) {
            return null;
        }

        // 包含 slogan 关键词
        for (String keyword : SLOGAN_KEYWORDS) {
            if (trimmed.contains(keyword)) {
                return null;
            }
        }

        // 过短且无材质关键词，认为无效
        if (trimmed.length() < 3) {
            return null;
        }

        return trimmed;
    }

    /**
     * 从 dimensionText 中解析多组尺寸。
     *
     * @param dimensionText 原始尺寸文字
     * @return 解析后的尺寸列表，解析失败返回空列表
     */
    public static List<Dimensions> parseDimensions(String dimensionText) {
        List<Dimensions> result = new ArrayList<>();
        if (!StringUtils.hasText(dimensionText)) {
            return result;
        }

        for (var spec : SizeSpecParser.dimensionalSpecs(dimensionText)) {
            Dimensions dims = spec.dimensions();
            if (dims.getW() == null || dims.getD() == null) continue;
            if (dims.getUnit() == null) dims.setUnit("mm");
            result.add(dims);
        }
        return result;
    }

    /**
     * 忽略空白字符比较两个字符串。
     */
    private static boolean equalsIgnoreWhitespace(String a, String b) {
        if (!StringUtils.hasText(a) || !StringUtils.hasText(b)) {
            return false;
        }
        return a.replaceAll("\\s+", "").equals(b.replaceAll("\\s+", ""));
    }

    /**
     * 解析材质列表。
     *
     * @param materialDescription OCR 材质描述
     * @return 材质名称列表
     */
    public static List<String> parseMaterials(String materialDescription) {
        return splitByDelimiter(materialDescription);
    }

    /**
     * 按常见分隔符分割字符串，并过滤无效值。
     */
    private static List<String> splitByDelimiter(String text) {
        List<String> result = new ArrayList<>();
        if (!StringUtils.hasText(text)) {
            return result;
        }

        String[] parts = text.split("[\\/、;；,，|+]");
        for (String part : parts) {
            String trimmed = part.trim();
            if (StringUtils.hasText(trimmed)
                && !"unknown".equalsIgnoreCase(trimmed)
                && !"null".equalsIgnoreCase(trimmed)) {
                result.add(trimmed);
            }
        }
        return result;
    }
}
