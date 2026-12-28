package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.entity.CategoryDict;
import com.rsdp.exception.BusinessException;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.util.SizeSpecParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelRowFields {

    private final ObjectMapper objectMapper;
    private final ExcelCategoryCodes excelCategoryCodes;

    /**
     * 预加载用：按 {@link #buildProductImportRow} 同款逻辑解析行 externalCode
     * （映射取值 + 复合「型号品名」拆分），仅供循环前收集编码，不影响行内真实解析；
     * 个别边界情形未收集到时由行内 miss 单查兜底，不影响正确性。
     *
     * @param dataRow 数据行（表头 → 值）
     * @param mapping 表头 → 标准字段映射
     * @return 行 externalCode（trim 后），无值时为 null
     */
    static String resolveRowExternalCode(Map<String, String> dataRow, Map<String, String> mapping) {
        Map<String, String> standardValues = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            String standardField = mapping.get(entry.getKey());
            if (!StringUtils.hasText(standardField)) {
                continue;
            }
            if (standardField.contains(",")) {
                for (String field : standardField.split(",")) {
                    putMappedValue(standardValues, field.trim(), entry.getValue());
                }
            } else {
                putMappedValue(standardValues, standardField, entry.getValue());
            }
        }
        String externalCode = getValue(standardValues, "externalCode");
        String productName = getValue(standardValues, "productName");
        var labelled=dataRow.containsKey("__entrySection__")?EntryAttributes.labelled(externalCode):null;
        if (labelled!=null) return labelled.code();
        // 与 splitExternalCodeAndProductName 同语义：复合列值等于品名时拆分取型号段
        if (externalCode != null && externalCode.equals(productName)) {
            int idx = findSplitIndex(externalCode);
            if (idx > 0) {
                externalCode = externalCode.substring(0, idx).trim();
            }
        }
        return externalCode;
    }

    private static void putMappedValue(Map<String, String> values, String field, String value) {
        if (StringUtils.hasText(value) || !values.containsKey(field)) {
            values.put(field, value);
        }
    }

    static String resolveRowProductName(Map<String, String> dataRow, Map<String, String> mapping) {
        if (dataRow == null) {
            return null;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            String fields = mapping.get(entry.getKey());
            if (StringUtils.hasText(fields)) {
                for (String field : fields.split(",")) {
                    putMappedValue(values, field.trim(), entry.getValue());
                }
            }
        }
        String name = getValue(values, "productName");
        String code = getValue(values, "externalCode");
        if (name != null && name.equals(code)) {
            var labelled=dataRow.containsKey("__entrySection__")?EntryAttributes.labelled(code):null;
            if (labelled!=null) return labelled.name();
            int index = findSplitIndex(name);
            if (index > 0) {
                return name.substring(nameStartIndex(name, index)).trim();
            }
        }
        return name;
    }

    static String resolveRowGroupingCode(Map<String, String> row, Map<String, String> mapping) {
        String externalCode = resolveRowExternalCode(row, mapping);
        return StringUtils.hasText(externalCode) ? externalCode : mergedProductKey(row, resolveRowProductName(row, mapping));
    }

    static String mergedProductKey(Map<String, String> row, String productName) {
        String marker = row.get("__mergedProductGroup__");
        return StringUtils.hasText(marker) && StringUtils.hasText(productName)
            ? marker + ":" + productName.trim() : null;
    }

    static String modelAndNameIdentity(String externalCode, Map<String, String> row,
                                        Map<String, String> mapping) {
        boolean combinedColumn = mapping.values().stream().anyMatch(fields -> fields != null
            && Arrays.stream(fields.split(",")).map(String::trim).anyMatch("externalCode"::equals)
            && Arrays.stream(fields.split(",")).map(String::trim).anyMatch("productName"::equals));
        return combinedColumn
            ? externalCode + "\u0000" + Objects.toString(resolveRowProductName(row, mapping), "")
            : externalCode;
    }

    static void validateSizePricing(String source, boolean hasPrice) {
        if (SizeSpecParser.hasAmbiguousHeight(source)) {
            throw new BusinessException("复合尺寸含义不明确，请区分成品宽深高与座高后再导入");
        }
        if (hasPrice && SizeSpecParser.hasSharedWidths(source)) {
            throw new BusinessException("多宽度共用深高，请拆行确认各规格的价格后再导入");
        }
    }

    ProductImportRow buildProductImportRow(Map<String, String> dataRow, Map<String, String> mapping,
                                                   String categoryHint, String categoryGuess, String sheetName,
                                                   Map<String, List<CategoryDict>> dictCache,
                                                   BatchImportCache importCache) {
        ProductImportRow row = new ProductImportRow();
        Map<String, String> standardValues = new LinkedHashMap<>();
        String sizeFallback = null;
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            String header = entry.getKey();
            String standardField = ExcelHeaderMapping.filterDimensionMapping(header, mapping.get(header));
            if (!StringUtils.hasText(standardField)) {
                continue;
            }
            // 原说明照常保存。仅允许非包装、非图纸列参与成品尺寸兜底。
            if (ExcelHeaderMapping.mapsField(standardField, "description") && !ExcelHeaderMapping.nonProductDimensionHeader(header)
                    && StringUtils.hasText(entry.getValue())) {
                sizeFallback = entry.getValue();
            }
            // 支持复合映射：一个原始列映射到多个标准字段
            if (standardField.contains(",")) {
                for (String field : standardField.split(",")) {
                    putMappedValue(standardValues, field.trim(), entry.getValue());
                }
            } else {
                putMappedValue(standardValues, standardField, entry.getValue());
            }
        }

        row.setExternalCode(getValue(standardValues, "externalCode"));
        // 「规格/模块」列由 prompt 引导映射为标准字段 variantDisplayName，优先读取；
        // 缺失时回退 productName（复合「型号品名」列场景）
        String productName = getValue(standardValues, "productName");
        String variantDisplayName = getValue(standardValues, "variantDisplayName");
        row.setProductName(productName);
        row.setVariantDisplayName(StringUtils.hasText(variantDisplayName) ? variantDisplayName : productName);

        if (importCache!=null && importCache.specification!=null) {
            // 录入清单、预检和写入共用同一套复合列拆分规则。
            var choice=importCache.specification;
            row.setProductName(resolveRowProductName(dataRow,mapping));
            String suggested=EntryAttributes.name(dataRow,row.getProductName(),importCache.sourceBatch.getFileName());
            if (StringUtils.hasText(choice.name())) row.setProductName(choice.name().strip());
            else if (StringUtils.hasText(suggested)) row.setProductName(suggested);
            row.setExternalCode(choice.pendingModel()?null:resolveRowExternalCode(dataRow,mapping));
            row.setVariantDisplayName(variantDisplayName);
        } else {
            splitExternalCodeAndProductName(row, productName);
        }
        row.setPositioningLabel(getValue(standardValues, "positioningLabel"));
        row.setColorPrimaryName(getValue(standardValues, "colorPrimaryName"));
        row.setMaterialTags(getValue(standardValues, "materialTags"));
        row.setSceneTags(getValue(standardValues, "sceneTags"));
        row.setProductLevel(getValue(standardValues, "productLevel"));
        row.setWarrantyYears(parseInt(getValue(standardValues, "warrantyYears")));
        row.setReferencePriceBand(getValue(standardValues, "referencePriceBand"));
        row.setProductTypeCode(getValue(standardValues, "productTypeCode"));
        row.setSixDimTags(getValue(standardValues, "sixDimTags"));
        row.setKeySpecs(getValue(standardValues, "keySpecs"));
        row.setPrimaryImageUrl(getValue(standardValues, "primaryImageUrl"));
        row.setDetailImageUrls(getValue(standardValues, "detailImageUrls"));
        row.setSizeCode(getValue(standardValues, "sizeCode"));
        row.setColorCode(getValue(standardValues, "colorCode"));
        row.setMaterialCode(getValue(standardValues, "materialCode"));
        row.setLeadTimeDays(parseDaysValue(getValue(standardValues, "leadTimeDays")));
        // 保留材质解析、功能配置和配置说明等长文本描述原文
        row.setDescription(importCache!=null && importCache.specification!=null
            ? EntryAttributes.description(dataRow,mapping) : getValue(standardValues, "description"));
        row.setQuantity(parseInt(getValue(standardValues, "quantity")));

        // 品类兜底链：行类别列 > sheet 名归一 > 用户品类提示 > AI 品类猜测
        String categoryCode = getValue(standardValues, "categoryCode");
        if (!StringUtils.hasText(categoryCode)) {
            categoryCode = excelCategoryCodes.resolveCategoryBySheetName(sheetName, dictCache, importCache);
        }
        if (!StringUtils.hasText(categoryCode)) {
            categoryCode = categoryHint;
        }
        if (!StringUtils.hasText(categoryCode)) {
            categoryCode = categoryGuess;
        }
        row.setCategoryCode(categoryCode);

        String dimensions = getValue(standardValues, "dimensions");
        if (dimensions != null && dimensions.toUpperCase(java.util.Locale.ROOT).contains("DISPIMG(")) {
            dimensions = null;
        }
        row.setDimensionsText(importCache!=null && importCache.specification!=null
            ? ExcelRowRules.getMappedCellValue(dataRow,mapping,"dimensions")
            : StringUtils.hasText(dimensions) ? dimensions : sizeFallback);
        if (StringUtils.hasText(dimensions) && !StringUtils.hasText(row.getKeySpecs())) {
            try {
                row.setKeySpecs(objectMapper.writeValueAsString(Map.of("dimensions", dimensions)));
            } catch (Exception e) {
                log.warn("序列化 dimensions 失败", e);
            }
        }

        return row;
    }

    private static void splitExternalCodeAndProductName(ProductImportRow row, String productName) {
        String externalCode = row.getExternalCode();
        if (!StringUtils.hasText(externalCode) || !externalCode.equals(productName)) {
            return;
        }
        // 常见分隔：空格、斜杠、竖线、中文斜杠
        String combined = externalCode;
        int idx = findSplitIndex(combined);
        if (idx > 0) {
            row.setExternalCode(combined.substring(0, idx).trim());
            String namePart = combined.substring(nameStartIndex(combined, idx)).trim();
            row.setProductName(namePart);
            // 仅当变体名同样来自该复合值（无独立「规格/模块」列）时才回填变体名，
            // 避免覆盖 variantDisplayName 标准字段读到的模块名
            if (combined.equals(row.getVariantDisplayName())) {
                row.setVariantDisplayName(namePart);
            }
        }
    }

    private static final java.util.regex.Pattern MODEL_LINE = java.util.regex.Pattern.compile(
        "^(?=[A-Za-z0-9_-]*[0-9])([A-Za-z0-9][A-Za-z0-9_-]{1,30})[ \\t]*\\R[ \\t]*[A-Za-z]{0,16}\\p{IsHan}.*$");

    /** 型号独占一行时，允许下一行中文品名以短英文词开头。无分隔的字母仍可能是型号后缀。 */
    static int modelLineBreak(String text) {
        var match = MODEL_LINE.matcher(text);
        return match.matches() ? match.end(1) : -1;
    }

    private static int findSplitIndex(String text) {
        int line = modelLineBreak(text);
        if (line > 0) return line;
        // 厂家型号与中文品名直接相连（如 MJ-S96欧拉沙发）时，型号尾部数字后即为边界。
        java.util.regex.Matcher modelAndName = java.util.regex.Pattern
            .compile("^[A-Za-z]{1,5}-[A-Za-z]{1,5}\\d{1,5}(?=\\p{IsHan})")
            .matcher(text);
        if (modelAndName.find()) {
            return modelAndName.end();
        }
        for (char sep : new char[]{' ', '/', '\\', '|', '／', '、'}) {
            int idx = text.indexOf(sep);
            if (idx > 0 && idx < text.length() - 1) {
                return idx;
            }
        }
        return -1;
    }

    private static int nameStartIndex(String combined, int splitIndex) {
        return splitIndex < combined.length()
            && Character.UnicodeScript.of(combined.charAt(splitIndex)) == Character.UnicodeScript.HAN
            ? splitIndex : splitIndex + 1;
    }

    private static String getValue(Map<String, String> map, String key) {
        String value = map.get(key);
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static Integer parseInt(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析天数类数值，容忍「30天」「约30天」「25-30天」等写法（取首个数字串）。
     *
     * @param value 原始文本
     * @return 天数，无法解析时为 null
     */
    private static Integer parseDaysValue(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\d+").matcher(value);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Integer.parseInt(matcher.group());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static List<String> splitCsv(String value) {
        List<String> result = new ArrayList<>();
        if (!StringUtils.hasText(value)) {
            return result;
        }
        for (String part : value.split("[，,/、／]")) {
            if (StringUtils.hasText(part)) {
                result.add(part.trim());
            }
        }
        return result;
    }

    static String trim(String value) {
        return value != null ? value.trim() : null;
    }
}
