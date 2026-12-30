package com.rsdp.service.entry;

import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.util.ExcelHeaderNormalizer;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 将表头和 AI 建议转换为导入字段，保留原始列名供预览、模板及历史批次复用。 */
final class ExcelHeaderMapping {

    private ExcelHeaderMapping() {
    }

    record ProcessedMapping(Map<String, String> mapping, List<PriceColumnInfo> priceColumns) {
    }

    static ProcessedMapping postProcessMapping(Map<String, String> aiMapping,
                                               Map<Integer, String> cleanHeaders,
                                               Map<Integer, String> mergedHeaders) {
        Map<String, String> result = new LinkedHashMap<>();
        List<PriceColumnInfo> priceColumns = new ArrayList<>();
        for (Map.Entry<Integer, String> entry : cleanHeaders.entrySet()) {
            Integer index = entry.getKey();
            String cleanHeader = entry.getValue();
            String mergedHeader = mergedHeaders.get(index);
            if (!StringUtils.hasText(mergedHeader)) {
                continue;
            }
            String standardField = aiMapping.get(cleanHeader);
            String fallbackField = fuzzyMatchStandardField(cleanHeader);
            // 模板的单位影响含义，按原始表头精确匹配，避免把箱数或月数当成件数、年数。
            if (fallbackField == null) {
                fallbackField = switch (mergedHeader) {
                    case "数量（件）" -> "quantity";
                    case "保修年限（年）" -> "warrantyYears";
                    default -> null;
                };
            }
            if (!StringUtils.hasText(standardField)) {
                standardField = fallbackField;
            }
            if (!StringUtils.hasText(standardField)) {
                continue;
            }
            standardField = filterDimensionMapping(mergedHeader, standardField);
            if (!StringUtils.hasText(standardField)) continue;
            boolean priceColumn = fallbackField != null && fallbackField.startsWith("__PRICE__:");
            if ((priceColumn || "retailPrice".equals(standardField)) && !standardField.startsWith("__PRICE__:")) {
                standardField = priceColumn ? fallbackField : "__PRICE__:" + cleanHeader;
            }

            // 丢弃纯内嵌图片列被 AI 误映射的 URL 字段：含内嵌图片的列应走图片提取，
            // 不要尝试当 URL 下载；URL 承载表头（主图URL/图片链接等混合列）除外——
            // 单元格可能同时存在链接文字，URL 映射必须保留（混合列：内嵌提取 + URL 下载并行）
            if (isImageUrlField(standardField) && isEmbeddedImageHeader(mergedHeader)
                && !isUrlBearingHeader(mergedHeader)) {
                continue;
            }

            // 识别价格列特殊字段：__PRICE__:材质名
            if (standardField.startsWith("__PRICE__:")) {
                String materialName = standardField.substring("__PRICE__:".length()).trim();
                if (!StringUtils.hasText(materialName) || materialName.equals(cleanHeader)) {
                    // 从合并表头兜底提取材质名
                    materialName = extractMaterialNameFromPriceHeader(mergedHeader);
                }
                // 价格词本身不是材质名（单列「出厂价」等普通价格表头）：置空，
                // 避免污染变体显示名「尺寸-出厂价」、材质原文与未归一采集
                if (!StringUtils.hasText(materialName) || isPriceWord(materialName)) {
                    materialName = null;
                }
                PriceColumnInfo info = new PriceColumnInfo();
                info.setHeader(mergedHeader);
                info.setMaterialName(materialName);
                info.setSuggestedField(standardField);
                info.setRole(ExcelPriceRules.resolvePriceRole(mergedHeader));
                priceColumns.add(info);
                continue;
            }

            result.put(mergedHeader, standardField);
        }
        return new ProcessedMapping(result, priceColumns);
    }

    private static String extractMaterialNameFromPriceHeader(String header) {
        if (!StringUtils.hasText(header)) {
            return header;
        }
        String cleaned = ExcelHeaderNormalizer.clean(header);
        return cleaned.replaceFirst("^(含税出厂价|出厂含税价|含税价|出厂价|工厂价|供货价|价格)[\\s:/：-]*", "");
    }

    /** 价格词集合：这些词出现在价格列「材质名」位置时一律视为无材质名。 */
    private static final Set<String> PRICE_WORDS = Set.of(
        "价格", "出厂价", "单价", "售价", "销售价", "零售价", "市场价", "含税价", "含税出厂价", "批发价",
        "price", "cost", "factory price");

    /**
     * 判断文本是否为价格词（忽略大小写与空白）。
     *
     * @param text 待判定文本（可空）
     * @return true 表示是价格词而非材质名
     */
    private static boolean isPriceWord(String text) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        return PRICE_WORDS.contains(text.trim().toLowerCase());
    }

    private static boolean isImageUrlField(String standardField) {
        return "primaryImageUrl".equals(standardField) || "detailImageUrls".equals(standardField);
    }

    /**
     * 判断原始表头是否明显是 Excel 内嵌图片列（而非 URL 图片列）。
     */
    static boolean isEmbeddedImageHeader(String header) {
        if (!StringUtils.hasText(header)) {
            return false;
        }
        String h = header.toLowerCase();
        return h.contains("图样") || h.contains("picture") || h.contains("image")
            || h.contains("photo") || h.contains("产品图")
            || h.contains("主图") || h.contains("附图") || h.contains("详情图")
            || h.contains("图片") || h.contains("照片") || h.contains("效果图");
    }

    private static final Pattern AUXILIARY_IMAGE = Pattern.compile(
        "(?i)色板|色卡|色样|木色|颜色|面料|材质|模块|变体|规格|尺寸|包装|详情|细节|局部|附图|场景"
            + "|swatch|colou?r|fabric|material|module|variant|dimension|detail|scene");

    /** 识别图片列不代表能当商品主图。检查原表头，避免清洗掉括号内的「色板」等用途。 */
    static boolean isPrimaryImageHeader(String header) {
        return isEmbeddedImageHeader(header) && !AUXILIARY_IMAGE.matcher(header.replaceAll("\\s+", "")).find();
    }

    /**
     * URL 承载表头（含 url/链接 特征）：单元格内容是链接文字而非（或同时是）内嵌图片。
     * 与 {@link #isEmbeddedImageHeader} 共同用于「混合图片列」判定——
     * 这类列既要做内嵌图片提取，也要保留 URL 字段映射。
     */
    static boolean isUrlBearingHeader(String header) {
        if (!StringUtils.hasText(header)) {
            return false;
        }
        String h = header.toLowerCase();
        return h.contains("url") || h.contains("链接");
    }

    static boolean nonProductDimensionHeader(String header) {
        if (header == null) return false;
        String h = header.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", "");
        return h.matches(".*(包装|外箱|装箱|纸箱|箱规|体积|尺寸图|尺寸示意|尺寸图片|座板|内空|钢架规格|"
            + "carton|packing|packaging|packagesize|packagedimension|volume|dimensiondrawing).*");
    }

    // 兼容历史的复合映射，只移除误指向尺寸的部分。
    static String filterDimensionMapping(String header, String fields) {
        if (!nonProductDimensionHeader(header) || fields == null || fields.startsWith("__PRICE__:")) return fields;
        return Arrays.stream(fields.split(",")).map(String::trim)
            .filter(field -> !"dimensions".equals(field) && !"sizeCode".equals(field))
            .collect(Collectors.joining(","));
    }

    static Map<String, String> sanitizeMapping(Map<String, String> mapping) {
        if (mapping == null) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            if (isImageUrlField(entry.getValue()) && isEmbeddedImageHeader(entry.getKey())) {
                continue;
            }
            String fields = filterDimensionMapping(entry.getKey(), entry.getValue());
            if (StringUtils.hasText(fields)) result.put(entry.getKey(), fields);
        }
        return result;
    }

    static void refineProductColumnMappings(Map<String, String> mapping, Map<Integer, String> cleanHeaders,
                                             Map<Integer, String> originalHeaders,
                                             List<Map<Integer, String>> dataRows) {
        boolean hasLevel = mapping.values().stream().anyMatch(fields -> mapsField(fields, "productLevel"));
        Integer seriesColumn = null;
        Integer modelColumn = null;
        for (var entry : cleanHeaders.entrySet()) {
            int column = entry.getKey();
            String original = originalHeaders.get(column);
            String clean = entry.getValue();
            if (!hasLevel && Set.of("产品定位", "产品等级", "等级").contains(clean)) {
                List<String> values = dataRows.stream().map(row -> row.get(column))
                    .filter(StringUtils::hasText).map(String::trim).filter(value -> !clean.equals(value)).distinct().toList();
                if (!values.isEmpty() && values.stream().allMatch(value -> value.matches("(?i)[SABC]"))) {
                    mapping.put(original, "productLevel");
                    hasLevel = true;
                }
            }
            if (Set.of("系列名", "系列名称").contains(clean)
                && dataRows.stream().anyMatch(row -> StringUtils.hasText(row.get(column)))) {
                seriesColumn = column;
            }
            if (Set.of("产品型号", "商品型号").contains(clean)
                && dataRows.stream().anyMatch(row -> StringUtils.hasText(row.get(column)))) {
                modelColumn = column;
            }
        }
        if (seriesColumn == null || mapping.values().stream().anyMatch(fields -> mapsField(fields, "productName"))) {
            return;
        }
        String seriesHeader = originalHeaders.get(seriesColumn);
        if (modelColumn == null) {
            mapping.put(seriesHeader, "productName");
            return;
        }
        String modelHeader = originalHeaders.get(modelColumn);
        boolean modelProvidesCode = mapsField(mapping.get(modelHeader), "externalCode");
        boolean hasCode = mapping.values().stream().anyMatch(fields -> mapsField(fields, "externalCode"));
        mapping.put(modelHeader, modelProvidesCode || !hasCode
            ? "externalCode,productName" : "productName");
        mapping.remove(seriesHeader, "categoryCode");
    }

    static boolean mapsField(String fields, String target) {
        return fields != null && Arrays.stream(fields.split(",")).map(String::trim).anyMatch(target::equals);
    }

    static String fuzzyMatchStandardField(String cleanHeader) {
        String h = cleanHeader.toLowerCase();
        if (h.contains("型号") && h.contains("品名")) {
            return "externalCode,productName";
        }
        if (h.contains("型号") || h.contains("编码") || h.contains("编号") || h.contains("item no")) {
            return "externalCode";
        }
        if (h.contains("品名") || h.contains("名称") || h.contains("产品名") || h.contains("description")) {
            return "productName";
        }
        if (h.contains("品类") || h.contains("分类") || h.contains("category")) {
            return "categoryCode";
        }
        if (h.contains("风格") || h.contains("style")) {
            return "positioningLabel";
        }
        // 码类窄匹配必须先于颜色/尺寸宽匹配，否则「颜色码/尺寸码/size code/color code」
        // 会被宽匹配截获成主色/尺寸文字，窄匹配分支成为死代码（P1-3）
        if (h.contains("颜色码") || h.contains("color code")) {
            return "colorCode";
        }
        if (h.contains("尺寸码") || h.contains("尺码") || h.contains("size code")) {
            return "sizeCode";
        }
        if (h.contains("主色") || h.contains("颜色") || h.contains("color")) {
            return "colorPrimaryName";
        }
        if (h.contains("材质码") || h.contains("面料码") || h.contains("material code")) {
            return "materialCode";
        }
        if (h.contains("材质") || h.contains("面料") || h.contains("布料") || h.contains("皮质") || h.contains("material")) {
            return "materialTags";
        }
        if (h.contains("场景") || h.contains("空间") || h.contains("scene") || h.contains("room")) {
            return "sceneTags";
        }
        // 长文本描述类表头：原文写 rspu_master.description；
        // 必须先于「材质」宽匹配，否则「材质解析」会被截获为材质标签
        if (h.contains("材质解析") || h.contains("功能配置") || h.contains("配置说明")
            || h.contains("备注") || h.contains("产品说明")
            || h.contains("dispose") || h.contains("描述")) {
            return "description";
        }
        // 「规格/模块」类表头优先映射为变体显示名（prompt 约定的标准字段）；
        // 必须先于「规格」→ dimensions 宽匹配，「规格」单独出现时仍走 dimensions（P1-3）
        if (h.contains("变体") || h.contains("模块") || h.contains("module") || h.contains("component")) {
            return "variantDisplayName";
        }
        if (h.contains("尺寸") || h.contains("规格") || h.contains("size") || h.contains("dimension")) {
            return nonProductDimensionHeader(h) ? null : "dimensions";
        }
        if (h.contains("交期") || h.contains("货期") || h.contains("生产周期") || h.contains("交货期")
            || h.contains("lead time") || h.contains("cycle")) {
            return "leadTimeDays";
        }
        if (h.contains("价格带") || h.contains("价格区间") || h.contains("价位")) {
            return "referencePriceBand";
        }
        // 价格类表头走价格列通道（由用户在向导中勾选启用），不要误映射为参考价格带
        if (h.contains("价格") || h.contains("price") || h.contains("出厂价") || h.contains("工厂价") || h.contains("供货价") || h.contains("exw")
            || h.contains("售价") || h.contains("销售价") || h.contains("单价") || h.contains("批发价") || h.contains("含税价")
            || h.contains("零售价") || h.contains("市场价") || h.contains("未税价")) {
            return "__PRICE__:" + cleanHeader;
        }
        // 图片列语义（含清洗后 URL 后缀被剥离的「主图/详情图/附图」形态）：
        // 映射为图片 URL 字段后，postProcessMapping 会按 mergedHeader 再判一次——
        // 混合列（主图URL，URL 承载）保留映射，纯内嵌列（主图/附图）仍被丢弃走内嵌提取
        if (h.contains("详情图") || h.contains("附图")) {
            return "detailImageUrls";
        }
        if (h.contains("主图")) {
            return "primaryImageUrl";
        }
        // 图片 URL/链接列：表头同时含「图」与「url/链接」特征，说明单元格是链接文字
        // 而非内嵌图片，必须映射为图片 URL 字段（否则会落进"含图不映射"分支丢链接）
        if ((h.contains("图") || h.contains("picture") || h.contains("image") || h.contains("photo"))
            && (h.contains("url") || h.contains("链接"))) {
            return "primaryImageUrl";
        }
        if (h.contains("图") || h.contains("picture") || h.contains("image") || h.contains("photo")) {
            return null; // 图片列不映射，由内嵌图片提取处理
        }
        return null;
    }

    static void inferSplitModuleColumn(Map<String, String> mapping, Map<Integer, String> headers,
                                        List<Map<Integer, String>> dataRows) {
        for (Map.Entry<Integer, String> entry : headers.entrySet()) {
            int column = entry.getKey();
            if (!entry.getValue().startsWith("未命名列") || mapping.containsKey(entry.getValue())) {
                continue;
            }
            String modelHeader = headers.get(column - 1);
            String moduleHeader = headers.get(column + 1);
            if (modelHeader == null || moduleHeader == null
                || !String.valueOf(mapping.get(modelHeader)).contains("externalCode")
                || !"variantDisplayName".equals(mapping.get(moduleHeader))) {
                continue;
            }
            long populated = dataRows.stream().filter(row -> StringUtils.hasText(row.get(column))).count();
            boolean disjoint = dataRows.stream().noneMatch(row ->
                StringUtils.hasText(row.get(column)) && StringUtils.hasText(row.get(column + 1)));
            if (populated > 0 && disjoint) {
                mapping.put(entry.getValue(), "variantDisplayName");
            }
        }
    }
}
