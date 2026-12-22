package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictAliasService;
import com.rsdp.service.dictionary.DictResolverService;

import com.rsdp.entity.CategoryDict;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
final class ExcelCategoryCodes {

    private final DictResolverService dictResolverService;
    private final DictAliasService dictAliasService;

    /**
     * 品类值分层解析：①用户确认映射（最高优先）②字典码 ③字典中文名精确匹配 ④别名库。
     *
     * <p>工厂 Excel 品类列常是中文品名（茶桌/主椅/方凳），逐层归一为字典码；
     * 都无法解析时返回原值（{@code validateRow} 仍会报「品类码不存在」，行为兼容）。</p>
     *
     * @param value       Excel 原始品类值（或 categoryHint 兜底值）
     * @param userMapping 用户在确认页编辑的品类映射（rawValue → dictCode），可为 null
     * @param dictCache   字典缓存
     * @return 归一后的字典码；输入为空返回 null；无法解析返回原值
     */
    String normalizeCategoryCode(String value, Map<String, String> userMapping,
                                         Map<String, List<CategoryDict>> dictCache,
                                         BatchImportCache importCache) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        List<CategoryDict> categories = dictCache.get("category");
        // ① 用户确认映射（最高优先）
        if (userMapping != null) {
            String mapped = userMapping.get(trimmed);
            if (StringUtils.hasText(mapped) && ExcelRowValidation.isValidDictCode(mapped.trim().toUpperCase(), categories)) {
                return mapped.trim().toUpperCase();
            }
        }
        // ② 本身就是字典码
        if (ExcelRowValidation.isValidDictCode(trimmed.toUpperCase(), categories)) {
            return trimmed.toUpperCase();
        }
        // ③ 字典中文名精确匹配
        String byName = dictResolverService.resolveCodeByName("category", trimmed);
        if (StringUtils.hasText(byName)) {
            return byName.trim().toUpperCase();
        }
        // ④ 别名库（3.4：批次内走预载内存快照；批次外的预览/校验路径 importCache 为 null，回退逐值单查）
        String byAlias = importCache != null
            ? importCache.resolveAlias("category", trimmed)
            : dictAliasService.resolveAlias("category", trimmed);
        if (StringUtils.hasText(byAlias) && ExcelRowValidation.isValidDictCode(byAlias.trim().toUpperCase(), categories)) {
            return byAlias.trim().toUpperCase();
        }
        // ⑤ 无法解析：返回原值，由 validateRow 报错（行为兼容）
        return trimmed;
    }

    /**
     * 工作表名 → 品类字典码归一（无品类列的多 Sheet 文件常按品类分 sheet，如「茶几」「沙发」）。
     *
     * <p>归一顺序与行级品类一致：①字典码 ②字典中文名 ③别名库；都不命中返回 null，
     * 由调用方继续走用户品类提示/AI 猜测兜底，不报错。</p>
     *
     * @param sheetName 工作表名
     * @param dictCache 字典缓存
     * @return 归一后的品类字典码；无法归一为 null
     */
    String resolveCategoryBySheetName(String sheetName, Map<String, List<CategoryDict>> dictCache,
                                              BatchImportCache importCache) {
        if (!StringUtils.hasText(sheetName)) {
            return null;
        }
        String name = sheetName.trim();
        List<CategoryDict> categories = dictCache.get("category");
        // ① 本身就是字典码
        if (ExcelRowValidation.isValidDictCode(name.toUpperCase(), categories)) {
            return name.toUpperCase();
        }
        // ② 字典中文名精确匹配
        String byName = dictResolverService.resolveCodeByName("category", name);
        if (StringUtils.hasText(byName)) {
            return byName.trim().toUpperCase();
        }
        // ③ 别名库（3.4：走批次预载内存快照）
        String byAlias = importCache.resolveAlias("category", name);
        if (StringUtils.hasText(byAlias) && ExcelRowValidation.isValidDictCode(byAlias.trim().toUpperCase(), categories)) {
            return byAlias.trim().toUpperCase();
        }
        return null;
    }

    /**
     * 新模式（SINGLE/MIXED）行级最终品类解析（§26.1 收敛兜底链）：
     * 清洗页行级最终选择（rowCategorySelections，人工最终裁定） →
     * 行内类别列确定性归一命中（可超候选集） → SINGLE 默认品类（categoryHint，只补空值行）。
     *
     * <p>Sheet 名与 categoryGuess 不参与新模式兜底（Sheet 名仅作 AI prompt 上下文）；
     * MIXED 无更多兜底，缺失由导入前置校验整批拦截。行内类别值无法归一为合法字典码时
     * 不算命中（与旧路径「保留原值报错」不同，新模式下行内未识别只是无命中，继续向下兜底）。</p>
     *
     * @param dataRow               数据行（表头 → 值）
     * @param mapping               字段映射
     * @param rowCategorySelection  清洗页提交的行级最终品类（可为 null）
     * @param userCategoryMapping   用户确认的品类映射（rawValue → dictCode，可为 null）
     * @param dictCache             字典缓存
     * @param singleDefaultCategory SINGLE 默认品类（MIXED 传 null）
     * @return 最终品类字典码；无法确定为 null
     */
    String resolveFinalCategoryCode(Map<String, String> dataRow, Map<String, String> mapping,
                                            String rowCategorySelection, Map<String, String> userCategoryMapping,
                                            Map<String, List<CategoryDict>> dictCache, String singleDefaultCategory,
                                            BatchImportCache importCache) {
        if (StringUtils.hasText(rowCategorySelection)) {
            return rowCategorySelection.trim().toUpperCase();
        }
        String rowColumnValue = ExcelRowRules.getMappedCellValue(dataRow, mapping, "categoryCode");
        if (StringUtils.hasText(rowColumnValue)) {
            String normalized = normalizeCategoryCode(rowColumnValue, userCategoryMapping, dictCache, importCache);
            if (ExcelRowValidation.isValidDictCode(normalized, dictCache.get("category"))) {
                return normalized;
            }
        }
        return StringUtils.hasText(singleDefaultCategory) ? singleDefaultCategory.trim().toUpperCase() : null;
    }
}
