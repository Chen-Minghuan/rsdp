package com.rsdp.service.entry;

import com.rsdp.service.entry.ExcelWorkbookReader.IndexedRow;
import com.rsdp.util.ExcelHeaderNormalizer;
import org.apache.poi.ss.util.CellReference;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 预览和导入使用同一套分段、表头合并与物理行对齐规则。 */
final class ExcelSheetLayout {
    /** 真表头行关键词密度阈值：含 ≥2 个表头关键词的行视为表头行 */
    private static final int HEADER_KEYWORD_THRESHOLD = 2;

    private ExcelSheetLayout() {
    }

    /**
     * 提取行的数据部分（丢弃物理行号）。
     *
     * @param rows 含物理行号的行列表
     * @return 数据行列表
     */
    static List<Map<Integer, String>> valuesOf(List<IndexedRow> rows) {
        return rows.stream().map(IndexedRow::values).toList();
    }

    /**
     * 定位表头布局：关键词密度扫描定位真表头行（跳过公司标题行），
     * 再区分单行表头 / 中文父子双行表头 / 中文表头 + 英文对照副表头行。
     *
     * <p>规则：</p>
     * <ul>
     *   <li>自首行起扫描，含 ≥2 个表头关键词（型号/价格/图片/序号/类别/ITEM/NO 等）的行为真表头行，
     *       其前的低密度行视为公司标题行跳过；无命中时回退首行（兼容既有行为）。</li>
     *   <li>表头行下一行为英文对照行（整行 ASCII 为主且与表头列对齐，如 SERIAL/PICTURE/SORT）时：
     *       中文行作为唯一表头（不做父子合并），英文行跳过不进数据区。</li>
     *   <li>表头行下一行为中文子表头（如 A级布/半皮）时：保持既有父子合并（价格-A级布）。</li>
     * </ul>
     *
     * @param rawValues 全部非空行（按物理顺序）
     * @return 表头布局
     */
    static HeaderLayout detectHeaderLayout(List<Map<Integer, String>> rawValues) {
        if (rawValues.isEmpty()) {
            return new HeaderLayout(0, 0, true);
        }
        // 1. 关键词密度扫描：定位真表头行，跳过公司标题/说明行
        int headerStart = 0;
        int scanLimit = Math.min(rawValues.size(), ExcelWorkbookReader.MAX_TITLE_SCAN_ROWS);
        for (int i = 0; i < scanLimit; i++) {
            if (ExcelHeaderNormalizer.countHeaderKeywordHits(rawValues.get(i)) >= HEADER_KEYWORD_THRESHOLD) {
                headerStart = i;
                break;
            }
        }
        // 2. 双行表头判定：英文对照副表头行（跳过不合并）优先于中文子表头（父子合并）
        Map<Integer, String> headerRow = rawValues.get(headerStart);
        if (headerStart + 1 < rawValues.size()) {
            Map<Integer, String> nextRow = rawValues.get(headerStart + 1);
            if (ExcelHeaderNormalizer.looksLikeEnglishMirrorRow(nextRow, headerRow)) {
                return new HeaderLayout(headerStart, 2, false);
            }
            if (ExcelHeaderNormalizer.looksLikeHeaderRow(nextRow)) {
                return new HeaderLayout(headerStart, 2, true);
            }
        }
        return new HeaderLayout(headerStart, 1, true);
    }

    /**
     * 表头布局：真表头行位置 + 表头行数 + 是否父子合并。
     *
     * @param headerStartIndex 真表头行在原始行列表中的下标（其前为公司标题行）
     * @param headerRowCount   表头占用行数（英文对照副表头行计入，数据从下标 headerStartIndex+headerRowCount 开始）
     * @param mergeSubHeader   是否父子合并双行表头（英文对照副表头场景为 false，中文行为唯一表头）
     */
    record HeaderLayout(int headerStartIndex, int headerRowCount, boolean mergeSubHeader) {
        /**
         * 数据区起始下标（原始行列表）。
         */
        int dataStartIndex() {
            return headerStartIndex + headerRowCount;
        }

        private Map<Integer, String> namedHeaders(List<Map<Integer, String>> rows) {
            if (headerRowCount == 0 || rows.size() <= headerStartIndex) {
                return Map.of();
            }
            var headerRows = mergeSubHeader
                ? rows.subList(headerStartIndex, dataStartIndex()) : List.of(rows.get(headerStartIndex));
            return ExcelHeaderNormalizer.mergeHeaderRows(headerRows);
        }

        /** 分段只比较有名列。生成导入映射时，再给有内容的空表头补名并消除重名。 */
        Map<Integer, String> mergedHeaders(List<Map<Integer, String>> rows) {
            var dataRows = rows.subList(dataStartIndex(), rows.size());
            var named = completeUnlabeledHeaders(namedHeaders(rows), dataRows);
            return ExcelHeaderNormalizer.disambiguateDuplicateHeaders(named);
        }
    }

    /** 同结构的重复页眉仍在原任务内。改变列用途时单独确定映射和价格角色。 */
    static List<List<IndexedRow>> entrySections(List<IndexedRow> input) {
        var rows = normalizeModelHeaders(productColumns(input));
        var values = valuesOf(rows);
        var layout = detectHeaderLayout(values);
        var sections = new ArrayList<List<IndexedRow>>();
        int start = 0;
        var headers = sectionHeaders(values, layout);
        for (int i = layout.dataStartIndex(); i + 1 < rows.size(); i++) {
            var cells = values.get(i);
            boolean hasIdentity = cells.values().stream().filter(Objects::nonNull)
                .map(ExcelHeaderNormalizer::clean)
                .anyMatch(v -> v.matches("(产品|商品|工厂)?(型号|货号|品名|编码|产品名称|商品名称|款号)"));
            if (!hasIdentity) continue;
            if (ExcelHeaderNormalizer.countHeaderKeywordHits(cells) < HEADER_KEYWORD_THRESHOLD
                    && !isRepeatedHeaderRow(convertRowToKeyMap(cells, headers))) {
                continue;
            }
            var tail = values.subList(i, values.size());
            var next = detectHeaderLayout(tail);
            if (next.headerStartIndex() != 0 || next.dataStartIndex() >= tail.size()) continue;
            var current = sectionHeaders(tail, next);
            if (!current.equals(headers)) {
                sections.add(rows.subList(start, i));
                start = i;
                headers = current;
            }
            i += next.headerRowCount() - 1;
        }
        sections.add(rows.subList(start, rows.size()));

        // 相同列定义的非连续区段只核对一次。保留重复表头以隔开向下填充及型号分组。
        var grouped = new LinkedHashMap<Map<Integer, String>, List<IndexedRow>>();
        for (var part : sections) {
            var partValues = valuesOf(part);
            var signature = sectionHeaders(partValues, detectHeaderLayout(partValues));
            grouped.computeIfAbsent(signature, key -> new ArrayList<>()).addAll(part);
        }
        return new ArrayList<>(grouped.values());
    }

    /** PDF 转表汇总的前六列记录出处。只在单一来源且有显式商品表头时投影，保留原行列坐标。 */
    private static List<IndexedRow> productColumns(List<IndexedRow> input) {
        if (input.size() < 3) return input;
        var prefix = List.of("品牌", "来源PDF", "页码", "表序号", "页内行号", "行类型");
        var first = input.getFirst().values();
        int start = prefix.size();
        for (int i = 0; i < start; i++) {
            if (!prefix.get(i).equals(first.get(i))) return input;
        }
        if (first.size() < start + 2) return input;
        for (int i = start; i < first.size(); i++) {
            if (!("C" + (i - start + 1)).equals(first.get(i))) return input;
        }
        var rows = input.subList(1, input.size());
        var source = rows.getFirst().values();
        if (!"pdf".equalsIgnoreCase(StringUtils.getFilenameExtension(source.get(1)))) return input;
        var projected = new ArrayList<IndexedRow>(rows.size());
        for (var row : rows) {
            var values = row.values();
            if (!Objects.equals(source.get(0), values.get(0)) || !source.get(1).equals(values.get(1))) return input;
            var cells = new LinkedHashMap<>(values);
            cells.keySet().removeIf(col -> col < start);
            projected.add(new IndexedRow(row.physicalRowIndex(), cells, row.formulas()));
        }
        // 转换工具有时把封面标题标为「数据」，用实际列名与行类型交叉确认表头。
        int header = detectHeaderLayout(valuesOf(projected)).headerStartIndex();
        return "表头".equals(rows.get(header).values().get(5)) ? projected : input;
    }

    /** 局部报价表将型号放在小表头首格时，把它移到下方空格，保留价格和图片坐标。 */
    private static List<IndexedRow> normalizeModelHeaders(List<IndexedRow> input) {
        var rows = new ArrayList<>(input);
        for (int i = 0; i + 1 < rows.size(); i++) {
            var head = rows.get(i);
            var next = rows.get(i + 1);
            var cells = head.values();
            String code = Objects.toString(cells.get(0), "").trim();
            String dimensions = cells.get(2);
            if (code.length() > 64 || !code.matches(".*[0-9].*")
                    || !"名称".equals(Objects.toString(cells.get(1), "").trim())
                    || dimensions == null || !dimensions.contains("长") || !dimensions.contains("宽")
                    || !cells.containsValue("材质") || StringUtils.hasText(next.values().get(0))) {
                continue;
            }

            var title = new LinkedHashMap<>(cells);
            title.put(0, "型号");
            title.put(2, "尺寸-" + dimensions);
            int materialColumn = cells.entrySet().stream().filter(e -> "材质".equals(e.getValue()))
                .mapToInt(Map.Entry::getKey).min().orElse(3);
            for (int c = 3; c < materialColumn; c++) {
                if (StringUtils.hasText(cells.get(c)) && !cells.get(c).contains("价")) {
                    title.put(c, "价格-" + cells.get(c));
                }
            }
            rows.set(i, new IndexedRow(head.physicalRowIndex(), title, head.formulas()));
            var first = new LinkedHashMap<>(next.values());
            first.put(0, code);
            rows.set(i + 1, new IndexedRow(next.physicalRowIndex(), first, next.formulas()));
        }
        return rows;
    }

    private static Map<Integer, String> sectionHeaders(List<Map<Integer, String>> rows, HeaderLayout layout) {
        var headers = new LinkedHashMap<>(layout.namedHeaders(rows));
        headers.values().removeIf(v -> !StringUtils.hasText(v));
        return headers;
    }

    private static Map<Integer, String> completeUnlabeledHeaders(Map<Integer, String> headers,
                                                           List<Map<Integer, String>> dataRows) {
        Map<Integer, String> completed = new LinkedHashMap<>();
        headers.forEach((index, name) -> {
            if (StringUtils.hasText(name)) {
                completed.put(index, name);
            }
        });
        for (Map<Integer, String> row : dataRows) {
            for (Map.Entry<Integer, String> cell : row.entrySet()) {
                if (!completed.containsKey(cell.getKey()) && StringUtils.hasText(cell.getValue())) {
                    completed.put(cell.getKey(), "未命名列" + CellReference.convertNumToColString(cell.getKey()));
                }
            }
        }
        return completed.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                (left, right) -> left, LinkedHashMap::new));
    }

    static Set<String> repeatedPreambleValues(List<Map<Integer, String>> rawRows,
                                                HeaderLayout layout, Map<Integer, String> headers) {
        Integer modelColumn = headers.entrySet().stream()
            .filter(entry -> entry.getValue().contains("型号") || entry.getValue().contains("品名"))
            .map(Map.Entry::getKey).findFirst().orElse(null);
        if (modelColumn == null) {
            return Set.of();
        }
        return rawRows.subList(0, layout.headerStartIndex()).stream()
            .map(row -> row.get(modelColumn))
            .filter(StringUtils::hasText)
            .map(String::trim)
            .collect(Collectors.toSet());
    }

    /**
     * 判断一行是否是「重复表头行」：工厂 Excel 常在每个品类区块前重复一次表头，
     * 此类行的单元格值与列名高度自指（如「价格-A级布」列的值为「A级布」、
     * 「型号品名」列的值为「型号品名」），而非真实产品数据。
     *
     * @param dataRow 数据行（表头 → 值）
     * @return 多数非空值均与各自列名自指时为 true
     */
    static boolean isRepeatedHeaderRow(Map<String, String> dataRow) {
        if (dataRow == null || dataRow.isEmpty()) {
            return false;
        }
        int nonBlank = 0;
        int selfRef = 0;
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            if (entry.getKey().startsWith("__")) {
                continue;
            }
            if (!StringUtils.hasText(entry.getValue())) {
                continue;
            }
            String value = ExcelHeaderNormalizer.clean(entry.getValue());
            if (!StringUtils.hasText(value) || value.length() < 2) {
                continue;
            }
            nonBlank++;
            String header = ExcelHeaderNormalizer.clean(entry.getKey());
            if (StringUtils.hasText(header) && (header.contains(value)
                || ExcelHeaderNormalizer.matchesEnglishHeader(header, value))) {
                selfRef++;
            }
        }
        return nonBlank >= 2 && selfRef >= 2 && selfRef * 2 >= nonBlank;
    }

    static Map<String, String> convertRowToKeyMap(Map<Integer, String> row, Map<Integer, String> headerMap) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : headerMap.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            String header = entry.getValue();
            if (!StringUtils.hasText(header)) {
                // 空表头单元格无法作为 JSON key，跳过
                continue;
            }
            String value = row.getOrDefault(entry.getKey(), "");
            result.put(header, value);
        }
        return result;
    }
}
