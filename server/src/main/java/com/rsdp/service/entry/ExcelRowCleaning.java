package com.rsdp.service.entry;

import com.rsdp.dto.request.PreviewEdit;
import com.rsdp.service.entry.ExcelPhysicalLayout.PhysicalLayout;
import com.rsdp.service.entry.ExcelPhysicalLayout.RowRange;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

@Slf4j
final class ExcelRowCleaning {
    private ExcelRowCleaning() {}

    /**
     * 型号/品名列向下填充（纵向合并单元格语义）。
     *
     * <p>工厂 Excel 常把「型号品名」做成纵向合并单元格：同一产品的多个模块行
     * 只有首行有型号，后续行该列为空。导入前把映射到 externalCode/productName
     * 的列向下填充，让模块行继承所属产品的型号品名。重复表头行不参与填充，
     * 避免表头文本污染。品类列（categoryCode）同样按合并单元格语义向下填充，
     * 修复合并「类别」单元格的后续行品类为空导致校验失败的问题。</p>
     *
     * <p>description/materialTags 自由文本字段的下填限定在各自列的合并单元格范围内（A9）：
     * 整列无差别下填会把上一产品的描述/材质污染到无关行；无合并单元格信息
     * （physicalLayout 为 null 或该列无合并区域）时不下填这两列，仅结构性字段下填。</p>
     *
     * @param dataRows       数据行列表（就地修改）
     * @param mapping        确认后的字段映射（表头 → 标准字段）
     * @param physicalLayout 物理布局（含各表头列的合并单元格范围），可为 null
     */
    static void forwardFillKeyColumns(List<Map<String, String>> dataRows, Map<String, String> mapping,
                                       PhysicalLayout physicalLayout) {
        if (!dataRows.isEmpty() && dataRows.getFirst().containsKey("__entrySection__")) {
            if (physicalLayout != null) fillEntryMerges(dataRows, mapping, physicalLayout);
            return;
        }
        List<String> structuralHeaders = mapping.entrySet().stream()
            .filter(e -> {
                String field = e.getValue();
                return field != null && (field.contains("externalCode") || field.contains("productName")
                    || field.contains("categoryCode"));
            })
            .map(Map.Entry::getKey)
            .toList();
        fillDownColumns(dataRows, structuralHeaders);

        List<String> freeTextHeaders = mapping.entrySet().stream()
            .filter(e -> {
                String field = e.getValue();
                return field != null && (field.contains("description") || field.contains("materialTags"));
            })
            .map(Map.Entry::getKey)
            .toList();
        if (physicalLayout == null) {
            return;
        }
        // 物理行号 -> 逻辑数据行索引（dataRowPhysicalIndexes 与 dataRows 顺序一一对应）
        Map<Integer, Integer> physicalToLogical = new LinkedHashMap<>();
        for (int i = 0; i < dataRows.size() && i < physicalLayout.dataRowPhysicalIndexes().size(); i++) {
            if (ExcelSheetLayout.isRepeatedHeaderRow(dataRows.get(i))) {
                continue;
            }
            physicalToLogical.put(physicalLayout.dataRowPhysicalIndexes().get(i), i);
        }
        for (String header : freeTextHeaders) {
            fillDownWithinMergedRanges(dataRows, physicalToLogical,
                physicalLayout.mergedRangesByHeader().getOrDefault(header, List.of()), header);
        }
        markMergedProductGroups(dataRows, mapping, physicalLayout, physicalToLogical);
    }

    /** 同一型号可能占数个物理行。只遍历合并区域内实际保留的行，跳过已过滤的空白行。 */
    private static void fillEntryMerges(List<Map<String, String>> rows, Map<String, String> mapping,
                                        PhysicalLayout layout) {
        var indexed = new TreeMap<Integer, Map<String, String>>();
        for (var row : rows) indexed.put(ExcelRowRules.resolveDisplayRowIndex(row, -1) - 1, row);
        for (String header : layout.orderedHeaders()) {
            var ranges = layout.mergedRangesByHeader().get(header);
            if (ranges == null) continue;
            String field = Objects.toString(mapping.get(header), "");
            String label = header.replaceAll("\\s+", "");
            if (label.matches("(?i).*(价|金额|费用|成本|price|amount|cost).*")
                || field.matches("(?i).*(price|amount|cost).*")) continue;
            boolean mapped = field.matches(".*(externalCode|productName|categoryCode|description|material|dimensions|color|size|leadTime|module).*");
            if (!mapped && !ExcelMergedPictures.isSwatchCodeHeader(header)
                && !label.matches(".*(颜色|台面|材质说明|配置|交期).*")) continue;
            for (var range : ranges) {
                var first = indexed.get(range.startRow());
                if (first == null || first.containsKey("__formula__" + header) || EntryAmounts.differs(first, header)) continue;
                String value = first.get(header);
                // 未映射的数字列仍可能被手工选为报价。明确映射的纯数字型号、尺寸等则保留。
                if (!StringUtils.hasText(value) || value.stripLeading().startsWith("=")) continue;
                if ((!mapped || value.matches(".*[¥￥元].*")) && ExcelPriceRules.parseEntryPrice(value) != null) continue;
                String group = ExcelHeaderMapping.mapsField(field, "productName") ? mergedGroupKey(range, header) : null;
                for (var row : indexed.subMap(range.startRow(), true, range.endRow(), true).values()) {
                    if (!Objects.equals(first.get("__entrySection__"), row.get("__entrySection__"))
                        || "heading".equals(row.get("__entryRole__")) || "repeated_preamble".equals(row.get("__sourceRowType__"))
                        || ExcelSheetLayout.isRepeatedHeaderRow(row)) break;
                    if (group != null) row.putIfAbsent("__mergedProductGroup__", group);
                    if (row == first || StringUtils.hasText(row.get(header)) || row.containsKey("__formula__" + header)) continue;
                    row.put(header, value);
                    row.put("__mergedFrom__" + header, Integer.toString(range.startRow() + 1));
                }
            }
        }
    }

    private static String mergedGroupKey(RowRange range, String header) {
        return "MERGED_NAME:" + range.startRow() + ":" + header;
    }

    private static void markMergedProductGroups(List<Map<String, String>> rows, Map<String, String> mapping,
                                         PhysicalLayout layout, Map<Integer, Integer> physicalToLogical) {
        for (String header : layout.orderedHeaders()) {
            if (!ExcelHeaderMapping.mapsField(mapping.get(header), "productName")) continue;
            for (RowRange range : layout.mergedRangesByHeader().getOrDefault(header, List.of())) {
                Integer first = physicalToLogical.get(range.startRow());
                if (first == null || !StringUtils.hasText(rows.get(first).get(header))) continue;
                String group = mergedGroupKey(range, header);
                for (int physicalRow = range.startRow(); physicalRow <= range.endRow(); physicalRow++) {
                    Integer index = physicalToLogical.get(physicalRow);
                    if (index != null) rows.get(index).putIfAbsent("__mergedProductGroup__", group);
                }
            }
        }
    }

    /**
     * 整列向下填充（纵向合并单元格语义；重复表头行不参与填充）。
     *
     * @param dataRows    数据行列表（就地修改）
     * @param fillHeaders 参与下填的表头列
     */
    private static void fillDownColumns(List<Map<String, String>> dataRows, List<String> fillHeaders) {
        if (fillHeaders.isEmpty()) {
            return;
        }
        Map<String, String> lastValues = new HashMap<>();
        for (Map<String, String> row : dataRows) {
            if (row.containsKey("__entrySection__") && ExcelSheetLayout.isRepeatedHeaderRow(row)) lastValues.clear();
            // 重复表头行与备注词命中行不参与填充：备注行若被上一产品的型号/品名回填，
            // 会带着「有映射字段值」的假象逃脱 isNoteOrEmptyRow 的映射上下文校验（A13）
            if ("repeated_preamble".equals(row.get("__sourceRowType__"))
                || ExcelSheetLayout.isRepeatedHeaderRow(row) || ExcelRowRules.isPriceGradeHeaderRow(row)
                || ExcelRowRules.containsNoteWordInAnyCell(row)) {
                continue;
            }
            for (String header : fillHeaders) {
                String value = row.get(header);
                if (StringUtils.hasText(value)) {
                    lastValues.put(header, value);
                } else {
                    String last = lastValues.get(header);
                    if (last != null) {
                        row.put(header, last);
                    }
                }
            }
        }
    }

    /**
     * 自由文本列的下填限定在合并单元格范围内：范围内空白行继承范围内首个非空值
     * （纵向合并单元格的值物理上落在首行），范围外的行一律不动。
     *
     * @param dataRows          数据行列表（就地修改）
     * @param physicalToLogical 物理行号 → 逻辑数据行索引
     * @param ranges            该表头列的合并单元格物理行范围
     * @param header            目标表头列
     */
    private static void fillDownWithinMergedRanges(List<Map<String, String>> dataRows,
                                            Map<Integer, Integer> physicalToLogical,
                                            List<RowRange> ranges, String header) {
        for (RowRange range : ranges) {
            String mergedValue = null;
            List<Integer> blankLogicalIndexes = new ArrayList<>();
            for (int physicalRow = range.startRow(); physicalRow <= range.endRow(); physicalRow++) {
                Integer logicalIndex = physicalToLogical.get(physicalRow);
                if (logicalIndex == null) {
                    continue;
                }
                String value = dataRows.get(logicalIndex).get(header);
                if (StringUtils.hasText(value)) {
                    if (mergedValue == null) {
                        mergedValue = value;
                    }
                } else {
                    blankLogicalIndexes.add(logicalIndex);
                }
            }
            if (mergedValue == null) {
                continue;
            }
            for (Integer logicalIndex : blankLogicalIndexes) {
                dataRows.get(logicalIndex).put(header, mergedValue);
            }
        }
    }

    /**
     * 应用用户在「导入前全量预览」中对原始单元格的编辑。
     *
     * <p>以原始表头为定位键，按 rowIndex 找到对应数据行后直接覆盖；找不到的行/列仅记日志跳过，
     * 不阻断导入。编辑优先级高于 forward fill。</p>
     *
     * @param dataRows     数据行列表（就地修改）
     * @param previewEdits 用户编辑项
     */
    static void applyPreviewEdits(List<Map<String, String>> dataRows, List<PreviewEdit> previewEdits) {
        if (previewEdits == null || previewEdits.isEmpty()) {
            return;
        }
        Map<Integer, Map<String, String>> rowByIndex = new LinkedHashMap<>();
        for (Map<String, String> row : dataRows) {
            String rowIndexStr = row.get("__rowIndex__");
            if (StringUtils.hasText(rowIndexStr)) {
                try {
                    rowByIndex.put(Integer.parseInt(rowIndexStr), row);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        for (PreviewEdit edit : previewEdits) {
            Map<String, String> row = rowByIndex.get(edit.getRowIndex());
            if (row == null) {
                log.warn("previewEdit 目标行不存在，rowIndex={}", edit.getRowIndex());
                continue;
            }
            if (!row.containsKey(edit.getHeader())) {
                log.warn("previewEdit 目标列不存在，rowIndex={}, header={}", edit.getRowIndex(), edit.getHeader());
                continue;
            }
            String header = edit.getHeader();
            if (row.containsKey("__entrySection__") && StringUtils.hasText(edit.getValue())) {
                boolean unchanged = Objects.equals(edit.getValue(), row.get(header));
                boolean formula = row.containsKey("__formula__" + header);
                boolean needsCheck = formula && !row.containsKey("__checked__" + header);
                if (unchanged && needsCheck) {
                    // 普通回填、批量确认显示差额均不能代替公式单独核价。
                    if (Boolean.TRUE.equals(edit.getConfirmedPrice()) && !row.containsKey("__sum__" + header)
                            && ExcelPriceRules.parseEntryPrice(edit.getValue()) != null)
                        row.put("__manual__" + header, "公式原值核实");
                } else if (EntryAmounts.differs(row, header) || (formula && !unchanged)) {
                    row.put("__manual__" + header, unchanged ? "原值核实" : "人工修订");
                }
            }
            row.put(header, edit.getValue());
        }
    }

    /**
     * 按图片列合并单元格分组，聚合组内描述/材质并回写到组内每一行。
     *
     * <p>工厂报价单里一张组合图常纵向覆盖 茶桌/主椅/方凳 多行，而「材质解析」只写在其中一行、
     * 甚至写在汇总行（如「一桌四椅」）。本方法把同一图片合并组内的非空 description/materialTags
     * 收集起来（去重、按出现顺序拼接），再写回组内每个成员行，保证每个独立 RSPU 都拿到完整描述。</p>
     *
     * @param dataRows       数据行列表（就地修改）
     * @param mapping        确认后的字段映射（表头 → 标准字段）
     * @param physicalLayout 物理布局（含图片合并组）
     */
    static void propagateGroupFields(List<Map<String, String>> dataRows, Map<String, String> mapping,
                                      PhysicalLayout physicalLayout) {
        if (!dataRows.isEmpty() && dataRows.getFirst().containsKey("__entrySection__")) return;
        if (physicalLayout == null || physicalLayout.imageMergedGroups().isEmpty()) {
            return;
        }
        String descriptionHeader = mapping.entrySet().stream()
            .filter(e -> "description".equals(e.getValue()))
            .map(Map.Entry::getKey)
            .findFirst()
            .orElse(null);
        String materialTagsHeader = mapping.entrySet().stream()
            .filter(e -> "materialTags".equals(e.getValue()))
            .map(Map.Entry::getKey)
            .findFirst()
            .orElse(null);
        if (descriptionHeader == null && materialTagsHeader == null) {
            return;
        }

        // 建立物理行号 -> 逻辑数据行索引的映射（dataRowPhysicalIndexes 与 dataRows 顺序一一对应）
        Map<Integer, Integer> physicalToLogical = new LinkedHashMap<>();
        for (int i = 0; i < dataRows.size() && i < physicalLayout.dataRowPhysicalIndexes().size(); i++) {
            Map<String, String> row = dataRows.get(i);
            if (ExcelSheetLayout.isRepeatedHeaderRow(row)) {
                continue;
            }
            physicalToLogical.put(physicalLayout.dataRowPhysicalIndexes().get(i), i);
        }

        for (RowRange group : physicalLayout.imageMergedGroups()) {
            List<String> descriptions = new ArrayList<>();
            List<String> materials = new ArrayList<>();
            List<Integer> logicalIndexes = new ArrayList<>();
            for (int physicalRow = group.startRow(); physicalRow <= group.endRow(); physicalRow++) {
                Integer logicalIndex = physicalToLogical.get(physicalRow);
                if (logicalIndex == null) {
                    continue;
                }
                logicalIndexes.add(logicalIndex);
                Map<String, String> row = dataRows.get(logicalIndex);
                collectIfPresent(row, descriptionHeader, descriptions);
                collectIfPresent(row, materialTagsHeader, materials);
            }
            if (logicalIndexes.isEmpty()) {
                continue;
            }
            String mergedDescription = joinUnique(descriptions, "\n");
            String mergedMaterial = joinUnique(materials, ",");
            for (int logicalIndex : logicalIndexes) {
                Map<String, String> row = dataRows.get(logicalIndex);
                if (descriptionHeader != null && StringUtils.hasText(mergedDescription)) {
                    row.put(descriptionHeader, mergedDescription);
                }
                if (materialTagsHeader != null && StringUtils.hasText(mergedMaterial)) {
                    row.put(materialTagsHeader, mergedMaterial);
                }
            }
        }
    }

    private static void collectIfPresent(Map<String, String> row, String header, List<String> collector) {
        if (header == null) {
            return;
        }
        String value = row.get(header);
        if (StringUtils.hasText(value)) {
            collector.add(value.trim());
        }
    }

    private static String joinUnique(List<String> parts, String delimiter) {
        Set<String> seen = new LinkedHashSet<>();
        for (String part : parts) {
            for (String token : part.split(delimiter.equals("\n") ? "\\r?\\n" : delimiter)) {
                String trimmed = token.trim();
                if (StringUtils.hasText(trimmed)) {
                    seen.add(trimmed);
                }
            }
        }
        return String.join(delimiter, seen);
    }
}
