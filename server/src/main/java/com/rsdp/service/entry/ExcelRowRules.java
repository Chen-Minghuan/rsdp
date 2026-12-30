package com.rsdp.service.entry;

import com.rsdp.util.ImageUrlValidator;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

final class ExcelRowRules {
    private ExcelRowRules() {}

    /**
     * 判断一行是否是说明/备注行或完全空行，应跳过不导入。
     *
     * <p>映射上下文校验（A13）：启发式词命中仅在「除命中列外没有任何已映射标准字段
     * （品名/编码/价格等）有值」时才判为备注行——有品名但某单元格含启发式词
     * （如描述里写「注意事项」）的正常行不再被误杀；备注文字写在首列（已映射列）
     * 且其余映射列皆空的经典备注行仍判为备注行。</p>
     *
     * @param dataRow 数据行（表头 → 值）
     * @param mapping 字段映射（表头 → 标准字段），可为 null（无映射信息时维持旧启发式）
     * @return true 表示应跳过
     */
    static boolean isNoteOrEmptyRow(Map<String, String> dataRow, Map<String, String> mapping) {
        if (dataRow == null || dataRow.isEmpty()) {
            return true;
        }
        if (dataRow.containsKey("__restored__") || dataRow.containsKey("__productEvidence__")) return false;
        if ("repeated_preamble".equals(dataRow.get("__sourceRowType__"))) {
            return true;
        }
        boolean hasAnyValue = false;
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            String value = entry.getValue();
            if (!StringUtils.hasText(value) || entry.getKey().startsWith("__")) {
                continue;
            }
            hasAnyValue = true;
            if (containsNoteWord(value) && !hasOtherMappedValue(dataRow, mapping, entry.getKey())) {
                return true;
            }
        }
        return !hasAnyValue;
    }

    /**
     * 备注行启发式词匹配（单元格值级别）。
     *
     * <p>下填（forward fill）会跳过命中启发式词的行，避免备注行被上一产品的型号/品名
     * 回填后逃脱 {@link #isNoteOrEmptyRow} 的映射上下文校验。</p>
     */
    private static boolean containsNoteWord(String value) {
        String v = value.trim();
        return v.contains("产品下单说明") || v.contains("注意事项") || v.contains("温馨提示")
            || v.startsWith("由于") || v.contains("特别声明") || v.contains("免责声明")
            || v.contains("更新日期") || v.contains("修订日期") || v.startsWith("更新：")
            || v.contains("公司") || v.contains("地址") || v.contains("电话") || v.contains("Tel")
            || v.contains("传真") || v.contains("Fax") || v.contains("官方微信") || v.contains("公众号")
            || v.contains("二维码") || v.contains("网址") || v.contains("邮箱") || v.contains("邮编")
            || v.contains("联系人") || v.contains("版权") || v.contains("备案") || v.contains("网址");
    }

    /**
     * 行内任一单元格命中备注启发式词（跳过 {@code __rowIndex__} 系统键）。
     */
    static boolean containsNoteWordInAnyCell(Map<String, String> row) {
        for (Map.Entry<String, String> entry : row.entrySet()) {
            if (entry.getKey().startsWith("__") || !StringUtils.hasText(entry.getValue())) {
                continue;
            }
            if (containsNoteWord(entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 除指定列外，是否存在其他已映射标准字段有值（备注行误判防护）。
     * 无映射信息时按没有处理，维持旧启发式行为。
     */
    private static boolean hasOtherMappedValue(Map<String, String> dataRow, Map<String, String> mapping,
                                        String excludeHeader) {
        if (mapping == null || mapping.isEmpty()) {
            return false;
        }
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            if (!StringUtils.hasText(entry.getValue()) || entry.getKey().equals(excludeHeader)) {
                continue;
            }
            if (StringUtils.hasText(dataRow.get(entry.getKey()))) {
                return true;
            }
        }
        return false;
    }

    static boolean isPriceGradeHeaderRow(Map<String, String> dataRow) {
        if (dataRow.entrySet().stream().anyMatch(entry ->
            (entry.getKey().contains("型号") || entry.getKey().contains("品名"))
                && StringUtils.hasText(entry.getValue()))) {
            return false;
        }
        List<String> values = dataRow.entrySet().stream()
            .filter(entry -> !entry.getKey().startsWith("__"))
            .map(Map.Entry::getValue).filter(StringUtils::hasText).map(String::trim).toList();
        return !values.isEmpty() && values.stream().allMatch(value ->
            value.matches("(?i)(?:[A-D]{1,2}级|[A-D]{1,2}类).*")
                || value.matches("(?:半皮|全皮|真皮|超纤皮|进口布|国产布).*") );
    }

    /**
     * 判断一行是否是「组合汇总价行」：工厂报价单常把「一桌三椅」「一桌三椅+茶盘+茶车」
     * 等组合套餐作为独立行列出，该行只有汇总价格和组合名，没有具体产品细节。
     *
     * <p>此类行若按普通产品导入，会生成无尺寸、无材质、无独立型号的「假产品」。
     * 识别特征：类别列值为组合/套餐名（含「一桌」「组合」「套餐」「套装」「搭配」或「+」），
     * 且缺少尺寸、尺寸码、材质码等可独立建产品的标识字段。
     * 注意：汇总行可能携带整组补充描述/材质标签，不应仅因存在描述就视为真实产品。</p>
     *
     * @param dataRow 数据行（表头 → 值）
     * @param mapping 确认后的字段映射（表头 → 标准字段）
     * @return true 表示应作为汇总价行跳过
     */
    static boolean isComboSummaryRow(Map<String, String> dataRow, Map<String, String> mapping) {
        // 新草稿保留整套候选，合计公式另行阻断，旧快照维持原过滤语义。
        if (dataRow.containsKey("__entrySection__")) return false;
        return isComboCandidate(dataRow,mapping);
    }

    private static boolean isComboCandidate(Map<String,String> dataRow, Map<String,String> mapping) {
        String categoryValue = getMappedCellValue(dataRow, mapping, "categoryCode");
        if (!StringUtils.hasText(categoryValue)) {
            return false;
        }
        String category = categoryValue.trim();
        boolean isComboName = category.contains("一桌")
            || category.contains("组合")
            || category.contains("套餐")
            || category.contains("套装")
            || category.contains("搭配")
            || category.contains("+");
        if (!isComboName) {
            return false;
        }
        // 组合汇总行通常只有价格/件数/描述补充，没有具体产品细节；
        // 判断核心是「缺少可独立建产品的标识」：尺寸、尺寸码、材质码。
        // 描述/材质标签可能作为整组补充说明分散在汇总行，不应因存在描述就视为真实产品。
        String dimensions = getMappedCellValue(dataRow, mapping, "dimensions");
        String sizeCode = getMappedCellValue(dataRow, mapping, "sizeCode");
        String materialCode = getMappedCellValue(dataRow, mapping, "materialCode");
        return !StringUtils.hasText(dimensions)
            && !StringUtils.hasText(sizeCode)
            && !StringUtils.hasText(materialCode);
    }

    /**
     * 根据字段映射从数据行中读取指定标准字段的值（兼容复合映射）。
     *
     * @param dataRow      数据行
     * @param mapping      字段映射
     * @param standardField 标准字段名
     * @return 第一个匹配列的值；无匹配或值为空时返回 null
     */
    static String getMappedCellValue(Map<String, String> dataRow, Map<String, String> mapping,
                                      String standardField) {
        String header = mappedHeader(dataRow, mapping, standardField);
        return header == null ? null : dataRow.get(header);
    }

    /** 多列映射到同一字段时，取值和单位必须来自本行同一列。 */
    static String mappedHeader(Map<String, String> dataRow, Map<String, String> mapping, String standardField) {
        if (mapping == null || dataRow == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            String mappedField = entry.getValue();
            if (!StringUtils.hasText(mappedField)) {
                continue;
            }
            if (("dimensions".equals(standardField) || "sizeCode".equals(standardField))
                    && ExcelHeaderMapping.nonProductDimensionHeader(entry.getKey())) continue;
            if (ExcelHeaderMapping.mapsField(mappedField, standardField)
                    && StringUtils.hasText(dataRow.get(entry.getKey()))) return entry.getKey();
        }
        return null;
    }

    /** 报价册分段标题占用首列图片格，且下一行重新列出表头，不应继承上一个商品的型号。 */
    static boolean isSectionTitleBeforeRepeatedHeader(List<Map<Integer, String>> rows, int index,
                                                       Map<Integer, String> headerMap) {
        if (index + 1 >= rows.size() || headerMap.isEmpty()) {
            return false;
        }
        int firstColumn = Collections.min(headerMap.keySet());
        if (!ExcelHeaderMapping.isEmbeddedImageHeader(headerMap.get(firstColumn))) {
            return false;
        }
        Map<Integer, String> row = rows.get(index);
        String title = row.get(firstColumn);
        if (!StringUtils.hasText(title) || title.stripLeading().startsWith("=") || looksLikeUrl(title)) {
            return false;
        }
        boolean hasOtherContent = row.entrySet().stream().anyMatch(cell -> cell.getKey() != firstColumn
            && StringUtils.hasText(cell.getValue()) && !"#N/A".equals(cell.getValue().trim()));
        return !hasOtherContent && ExcelSheetLayout.isRepeatedHeaderRow(ExcelSheetLayout.convertRowToKeyMap(rows.get(index + 1), headerMap));
    }

    /**
     * 逻辑产品分组（复用正式导入的 RSPU 归组规则，§14/§20 对齐结论 14）：
     * forward-fill 后连续相同 externalCode（含复合「型号品名」拆分语义，与
     * {@link ExcelRowFields#resolveRowExternalCode} 同口径）的行属同一逻辑产品；
     * 仅复合「型号品名」列在物理型号起始行明确重现相同型号和品名时，跨页复用既有组；
     * externalCode 为空的行各自独立成组并打断前后连续性（与导入循环 sameProduct 判定一致：
     * 空编码永不归组）；系统过滤行（说明行/重复表头行/组合汇总价行）不参与分组、
     * 也不打断前后行的连续性（导入循环中此类行提前跳过、不触碰当前组状态）。
     *
     * <p>供 MIXED 逐行 AI 分类去重与导入前置「同一逻辑产品品类唯一性」校验共同调用，
     * 不另建一套与正式导入不同的分组 key。</p>
     *
     * @param rows    数据行（应已完成 forward-fill / 预览编辑 / 跳过行过滤）
     * @param mapping 字段映射（表头 → 标准字段）
     * @return 与 rows 等长的分组 key 列表；系统过滤行位置为 null
     */
    static List<String> computeLogicalGroupKeys(List<Map<String, String>> rows, Map<String, String> mapping) {
        List<String> keys = new ArrayList<>(rows.size());
        Map<String, String> groupKeyByModelAndName = new HashMap<>();
        String lastCode = null;
        String lastIdentity = null;
        String lastGroupKey = null;
        int seq = 0;
        String section = null;
        for (Map<String, String> row : rows) {
            if (!Objects.equals(section,row.get("__entrySection__"))) {
                lastCode = null;
                if (!row.containsKey("__entrySection__")) groupKeyByModelAndName.clear();
                section = row.get("__entrySection__");
            }
            if ("heading".equals(row.get("__entryRole__"))) {
                keys.add(null);
                lastCode=null;
                continue;
            }
            if (("bundle".equals(row.get("__entryRole__")) && EntryAttributes.field(row,"类别").contains("一桌"))
                    || "total".equals(row.get("__entryRole__"))) {
                keys.add("SET-"+seq++);
                lastCode=null;
                continue;
            }
            if (isNoteOrEmptyRow(row, mapping) || ExcelSheetLayout.isRepeatedHeaderRow(row)
                || isPriceGradeHeaderRow(row) || isComboSummaryRow(row, mapping)) {
                keys.add(null);
                continue;
            }
            if (row.containsKey("__join__")) {
                if (keys.isEmpty() || keys.getLast()==null) throw new com.rsdp.exception.BusinessException("上一款不参与录入，请核对续行归属");
                keys.add(keys.getLast());
                continue;
            }
            String code = ExcelRowFields.resolveRowGroupingCode(row, mapping);
            if (!StringUtils.hasText(code)) {
                keys.add("EMPTY-" + (seq++));
                lastCode = null;
                lastIdentity = null;
                lastGroupKey = null;
                continue;
            }
            String identity = "true".equals(row.get("__modelStart__")) || !code.equals(lastCode)
                ? ExcelRowFields.modelAndNameIdentity(code, row, mapping)
                : lastIdentity;
            if (row.containsKey("__entrySection__") && "true".equals(row.get("__modelStart__"))) {
                String named=ExcelRowFields.resolveRowProductName(row,mapping);
                if (StringUtils.hasText(named) && !named.equals(code)) identity=code+"\u0000"+named;
            }
            boolean compositeStart = "true".equals(row.get("__modelStart__")) && !identity.equals(code);
            String currentGroupKey = code.equals(lastCode)
                && (!compositeStart || identity.equals(lastIdentity)) ? lastGroupKey : null;
            if (currentGroupKey == null && compositeStart && (!row.containsKey("__entrySection__")
                    || "module".equals(row.get("__entryRole__")) || EntryAttributes.structure(row,mapping).contains("模块"))) {
                currentGroupKey = groupKeyByModelAndName.get(identity);
            }
            if (currentGroupKey == null) {
                currentGroupKey = "G" + seq++;
            }
            if (compositeStart) {
                groupKeyByModelAndName.putIfAbsent(identity, currentGroupKey);
            }
            keys.add(currentGroupKey);
            lastCode = code;
            lastIdentity = identity;
            lastGroupKey = currentGroupKey;
        }
        return keys;
    }

    /**
     * 解析数据行的 Excel 展示行号（1-based 物理行号）：优先 previewRows 携带的
     * {@code __rowIndex__}，缺失时回退调用方给的序号换算（与失败明细口径一致）。
     */
    static int resolveDisplayRowIndex(Map<String, String> row, int fallback) {
        String rowIndexStr = row.get("__rowIndex__");
        if (StringUtils.hasText(rowIndexStr)) {
            try {
                return Integer.parseInt(rowIndexStr);
            } catch (NumberFormatException ignored) {
                // 落回序号换算
            }
        }
        return fallback;
    }

    /** 行号清单拼接（截断展示，避免超长错误消息）。 */
    static String joinRowIndexes(List<Integer> rowIndexes) {
        int limit = Math.min(rowIndexes.size(), 30);
        String joined = rowIndexes.subList(0, limit).stream()
            .map(String::valueOf)
            .collect(Collectors.joining("、"));
        return rowIndexes.size() > limit ? joined + " 等" : joined;
    }

    static boolean looksLikeUrl(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String v = value.trim().toLowerCase();
        // 与 ImageUrlValidator 白名单口径一致：仅放行 http/https
        return v.startsWith("http://") || v.startsWith("https://");
    }
}
