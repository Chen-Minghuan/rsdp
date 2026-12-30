package com.rsdp.service.entry;

import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.entity.CategoryDict;
import com.rsdp.util.DictNormalizes;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** 款式材质只收录可确定的字典码。原行仍用于变体、报价和来源核对。 */
record ExcelProductMaterial(List<String> codes, String description, boolean complete) {
    static ExcelProductMaterial read(ProductImportRow row, List<CategoryDict> materials) {
        String description = ExcelRowFields.trim(row.getDescription());
        String raw = ExcelRowFields.trim(row.getMaterialTags());
        if (!StringUtils.hasText(raw)) {
            return new ExcelProductMaterial(List.of(), description, true);
        }
        // 统一录入的 EntryAttributes.description 已含原文，兼容旧批次仅映射材质列的情况。
        if (!StringUtils.hasText(description)) {
            description = "材质 · " + raw;
        } else if (!description.contains(raw)) {
            description += "\n材质 · " + raw;
        }
        var active = materials.stream()
            .filter(d -> d.getStatus() == null || "active".equals(d.getStatus()))
            .filter(d -> StringUtils.hasText(d.getDictCode())).toList();
        var codes = new LinkedHashSet<String>();
        boolean complete = true;
        for (String part : parts(raw, active)) {
            String code = DictNormalizes.normalizeOrNull(part, active);
            // 码优先。名称命中多个编码时，不能按字典顺序随意选一个。
            if (code == null || (!part.equalsIgnoreCase(code) && active.stream()
                    .anyMatch(d -> part.equals(d.getDictName()) && !code.equals(d.getDictCode())))) {
                complete = false;
            } else {
                codes.add(code);
            }
        }
        return new ExcelProductMaterial(List.copyOf(codes), description, complete);
    }

    private static List<String> parts(String raw, List<CategoryDict> active) {
        // 字典名称本身可带分隔符，如「金属/不锈钢/黄铜」。完整名称优先，不拆加号或做包含匹配。
        if (DictNormalizes.normalizeOrNull(raw, active) != null) return List.of(raw);
        var parts = new ArrayList<String>();
        for (String group : raw.split("[，,、]")) {
            String part = group.trim();
            if (DictNormalizes.normalizeOrNull(part, active) != null) parts.add(part);
            else parts.addAll(ExcelRowFields.splitCsv(part));
        }
        return parts;
    }
}
