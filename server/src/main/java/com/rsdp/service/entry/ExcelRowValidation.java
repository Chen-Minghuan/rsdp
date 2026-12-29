package com.rsdp.service.entry;

import com.rsdp.service.dictionary.SixDimSelectionService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.util.DictNormalizes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
final class ExcelRowValidation {

    private final SixDimSelectionService sixDimSelectionService;
    private final ObjectMapper objectMapper;

    static String matchPositioning(ProductImportRow row, String value, Map<String, List<CategoryDict>> dictCache) {
        String style = DictNormalizes.normalizeOrNull(value, dictCache.getOrDefault("style", List.of()));
        if (style != null || !"OF".equalsIgnoreCase(row.getCategoryCode())) {
            return style;
        }
        return DictNormalizes.normalizeOrNull(value, dictCache.getOrDefault("grade", List.of()));
    }

    /**
     * 行级风格容错归一（2026-11-04）：逐个风格值做字典归一，
     * 全部可识别则原样保留；部分可识别则保留可识别值并记行级问题；
     * 全部未识别则置空（createRspu 统一兜底「待识别」，编码风格段 TBD，AI 看图识别后补风格）。
     * 取代此前「定位标签不存在」整行失败的硬校验。
     *
     * @param row        导入行
     * @param dictCache  字典缓存
     * @param rowIssues  行级问题收集器
     */
    static void normalizeRowStylesWithFallback(ProductImportRow row, Map<String, List<CategoryDict>> dictCache,
                                                List<String> rowIssues) {
        if (!StringUtils.hasText(row.getPositioningLabel())) {
            return;
        }
        List<String> valid = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        for (String styleName : ExcelRowFields.splitCsv(row.getPositioningLabel())) {
            if (matchPositioning(row, styleName, dictCache) != null) {
                valid.add(styleName.trim());
            } else {
                unresolved.add(styleName.trim());
            }
        }
        if (unresolved.isEmpty()) {
            return;
        }
        row.setPositioningLabel(valid.isEmpty() ? null : String.join(",", valid));
        rowIssues.add("风格未识别: " + String.join("、", unresolved) + "，已按待识别处理（AI 看图识别后补）");
    }

    static String validateRow(ProductImportRow row, Map<String, List<CategoryDict>> dictCache) {
        if (!StringUtils.hasText(row.getCategoryCode())) {
            return "品类码不能为空，请在 Excel 中提供品类字段或在导入时选择品类提示";
        }
        String categoryCode = row.getCategoryCode().trim().toUpperCase();
        if (categoryCode.length() > 16) {
            return "品类码长度不能超过 16";
        }
        if (!isValidDictCode(categoryCode, dictCache.get("category"))) {
            return "品类码不存在: " + categoryCode;
        }

        if (StringUtils.hasText(row.getPositioningLabel())) {
            // 逐项检查风格或办公职级。
            for (String styleName : ExcelRowFields.splitCsv(row.getPositioningLabel())) {
                if (matchPositioning(row, styleName, dictCache) == null) {
                    return "定位标签不存在: " + styleName;
                }
            }
        }
        if (StringUtils.hasText(row.getProductLevel())) {
            String levelCode = normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level"));
            if (!isValidDictCode(levelCode, dictCache.get("factory_level"))) {
                return "产品等级不存在: " + row.getProductLevel();
            }
        }
        if (StringUtils.hasText(row.getReferencePriceBand())) {
            String band = row.getReferencePriceBand().trim().toLowerCase();
            if (!List.of("low", "mid", "high").contains(band)) {
                return "参考价格带必须是 low/mid/high 之一";
            }
        }
        if (row.getWarrantyYears() != null && (row.getWarrantyYears() < 0 || row.getWarrantyYears() > 100)) {
            return "保修年限必须在 0~100 之间";
        }
        // 尺寸码/颜色码/材质码不再强制字典校验（V19：原文为主、码为辅）——
        // 由 prepareRow 中的 resolveVariantCodeFields 做"别名→字典"尽力解析，
        // 未识别值降级为原文保留（*_text）并采集待治理，不阻断导入
        return null;
    }

    /**
     * 解析行内尺寸/颜色/材质三码（V19 容错降级）。
     *
     * <p>尽力归一为字典码（别名 → 字典码 → 字典名）；未识别的值码置空、
     * 原文保留到 *_text 字段，记行级警告并采集到 dict_unresolved_value 待治理。</p>
     *
     * @param row       产品导入行（就地修改）
     * @param dictCache 字典缓存
     * @param rowIssues 行级问题收集器
     * @param batchId   导入批次 ID（采集上下文，可为 null）
     */
    static void resolveVariantCodeFields(ProductImportRow row, Map<String, List<CategoryDict>> dictCache,
                                          List<String> rowIssues, String batchId, BatchImportCache importCache) {
        resolveOneCodeField("size", "尺寸码", row.getSizeCode(), dictCache.get("size"), rowIssues, batchId,
            row::setSizeCode, row::setSizeText, importCache);
        resolveOneCodeField("color", "颜色码", row.getColorCode(), dictCache.get("color"), rowIssues, batchId,
            row::setColorCode, row::setColorText, importCache);
        resolveOneCodeField("material", "材质码", row.getMaterialCode(), dictCache.get("material"), rowIssues, batchId,
            row::setMaterialCode, row::setMaterialText, importCache);
    }

    private static void resolveOneCodeField(String dictType, String label, String raw, List<CategoryDict> dicts,
                                     List<String> rowIssues, String batchId,
                                     java.util.function.Consumer<String> codeSetter,
                                     java.util.function.Consumer<String> textSetter,
                                     BatchImportCache importCache) {
        if (!StringUtils.hasText(raw)) {
            return;
        }
        String resolved = normalizeDictCode(dictType, raw, dicts, importCache);
        if (isValidDictCode(resolved, dicts)) {
            codeSetter.accept(resolved);
            return;
        }
        String trimmed = raw.trim();
        codeSetter.accept(null);
        textSetter.accept(trimmed);
        rowIssues.add(label + "未识别: " + trimmed + "，已按原文保留，待治理归一");
        // 3.4：批次聚合采集（此处为事务外调用点，对齐原实时自动提交语义，直接并入已提交计数）
        importCache.recordUnresolved(dictType, trimmed, batchId, false);
    }

    static boolean isValidDictCode(String code, List<CategoryDict> dicts) {
        return DictNormalizes.isValidIgnoreCase(code, dicts);
    }

    static String normalizeDictCode(String input, List<CategoryDict> dicts) {
        return normalizeDictCode(null, input, dicts, null);
    }

    /**
     * 尽力将输入归一为字典码：别名（dict_alias 批次内存快照）→ 字典码（忽略大小写）→ 字典名；
     * 未命中返回原值。
     *
     * @param dictType    字典类型（提供时启用别名解析；为 null 时跳过别名）
     * @param input       原始输入
     * @param dicts       字典列表
     * @param importCache 批次导入缓存（别名内存快照；为 null 时跳过别名解析）
     * @return 归一后的字典码，未命中返回原值
     */
    static String normalizeDictCode(String dictType, String input, List<CategoryDict> dicts,
                                     BatchImportCache importCache) {
        if (!StringUtils.hasText(input)) {
            return null;
        }
        String trimmed = input.trim();
        if (StringUtils.hasText(dictType) && importCache != null) {
            String byAlias = importCache.resolveAlias(dictType, trimmed);
            if (StringUtils.hasText(byAlias)) {
                return byAlias;
            }
        }
        return DictNormalizes.normalize(trimmed, dicts);
    }

    void applyImportedSixDim(RspuMaster rspu, ProductImportRow row, boolean typeChanged) {
        rspu.setSixDimTags(normalizeImportedSixDim(rspu, row.getSixDimTags(), typeChanged));
        if (StringUtils.hasText(rspu.getSixDimTags())) {
            row.setSixDimWarning(sixDimSelectionService.reviewWarning(rspu));
        }
    }

    String normalizeImportedSixDim(RspuMaster rspu, String raw, boolean typeChanged) {
        if (!StringUtils.hasText(raw)) return null;
        try {
            var tags = com.rsdp.util.SixDimTags.input(com.rsdp.util.SixDimTags.parse(raw));
            var protectedFields = com.rsdp.util.ManualOverrideFields.activePointers(rspu.getManualOverrideFields());
            if (protectedFields.stream().anyMatch(key -> key.startsWith("/sixDimTags/"))) {
                var original = com.rsdp.util.SixDimTags.input(com.rsdp.util.SixDimTags.parse(rspu.getSixDimTags()));
                tags.keySet().removeIf(axis -> protectedFields.contains("/sixDimTags/" + axis));
                original.forEach((axis, values) -> {
                    if (protectedFields.contains("/sixDimTags/" + axis)) tags.put(axis, values);
                });
            }
            return objectMapper.writeValueAsString(sixDimSelectionService.validate(rspu, tags, typeChanged));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("无法保存六维标签");
        }
    }
}
