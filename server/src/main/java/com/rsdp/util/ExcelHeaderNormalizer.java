package com.rsdp.util;

import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Excel 表头清洗与多行表头合并工具。
 *
 * <p>用于处理工厂报价单等复杂表头：中英双语、括号单位、多行父子表头。</p>
 */
public final class ExcelHeaderNormalizer {

    private ExcelHeaderNormalizer() {
    }

    // 匹配括号及其中内容（中文/英文括号）
    private static final Pattern PARENTHESIS_PATTERN = Pattern.compile("[（(][^）)]*[）)]");
    // 匹配连续空白
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
    // 真表头行关键词（标题行密度扫描用）：中英文常见表头词
    private static final String[] HEADER_ROW_KEYWORDS = {
        "型号", "价格", "出厂价", "销售价", "单价", "图片", "图样", "序号", "类别", "品类",
        "名称", "品名", "规格", "尺寸", "材质", "数量", "颜色", "风格", "货号", "编码",
        "item", "serial", "picture", "price", "image", "description", "sort", "no."
    };

    private static final Map<String, Pattern> ENGLISH_HEADER_COLUMNS = Map.ofEntries(
        Map.entry("picture", Pattern.compile("图片|图形|图样|配图")),
        Map.entry("image", Pattern.compile("图片|图形|图样|配图")),
        Map.entry("item no", Pattern.compile("编号|型号|货号|编码")),
        Map.entry("item name", Pattern.compile("品名|名称")),
        Map.entry("color", Pattern.compile("颜色|色号|主色|配色")),
        Map.entry("spec", Pattern.compile("规格|尺寸")),
        Map.entry("size", Pattern.compile("规格|尺寸")),
        Map.entry("remark", Pattern.compile("说明|描述|备注")),
        Map.entry("remarks", Pattern.compile("说明|描述|备注")),
        Map.entry("pkg", Pattern.compile("包数|件数|包装")),
        Map.entry("cbm", Pattern.compile("体积|方数")),
        Map.entry("gw", Pattern.compile("重量|毛重")),
        Map.entry("price", Pattern.compile("价格|单价|报价|售价|出厂价"))
    );

    /** 匹配数据区中英文重复表头与本列的中文含义。 */
    public static boolean matchesEnglishHeader(String columnHeader, String value) {
        String key = WHITESPACE_PATTERN.matcher(value.toLowerCase(Locale.ROOT).replace(".", "")).replaceAll(" ");
        Pattern chineseColumn = ENGLISH_HEADER_COLUMNS.get(key.strip());
        return chineseColumn != null && chineseColumn.matcher(columnHeader).find();
    }

    /**
     * 合并并清洗多行表头。
     *
     * <p>除纵向合并（同一列上下两行）外，还会横向推断父表头的覆盖范围，
     * 解决工厂报价单中常见的价格列合并单元格场景：第一行只有第一列写了"价格（PRICE）"，
     * 下方多列分别写"A级布"、"AA级布"等子表头。</p>
     *
     * @param headerRows 从 Excel 读取的原始表头行（通常 1~2 行）
     * @return 合并后的表头：key=列索引，value=原始合并表头（用于展示）
     */
    public static Map<Integer, String> mergeHeaderRows(List<Map<Integer, String>> headerRows) {
        if (headerRows == null || headerRows.isEmpty()) {
            return Map.of();
        }
        Map<Integer, String> primary = headerRows.get(0);
        if (headerRows.size() < 2) {
            return new LinkedHashMap<>(primary);
        }
        Map<Integer, String> secondary = headerRows.get(1);
        if (!looksLikeHeaderRow(secondary)) {
            return new LinkedHashMap<>(primary);
        }

        // 推断父表头的横向覆盖范围，处理合并单元格导致的父表头只出现在首列的问题
        Map<Integer, String> inferredParents = inferParentHeaderSpans(primary, secondary);

        Map<Integer, String> merged = new LinkedHashMap<>();
        int maxKey = inferredParents.keySet().stream().max(Integer::compareTo).orElse(0);
        maxKey = Math.max(maxKey, secondary.keySet().stream().max(Integer::compareTo).orElse(0));
        for (int i = 0; i <= maxKey; i++) {
            String parent = inferredParents.getOrDefault(i, "");
            String child = secondary.getOrDefault(i, "");
            String result = mergeTwoLevelHeader(parent, child);
            if (StringUtils.hasText(result)) {
                merged.put(i, result);
            }
        }
        return merged;
    }

    /**
     * 推断父表头的横向覆盖范围。
     *
     * <p>当父表头行中某个分组表头（如"价格"）只出现在连续子表头的第一列时，
     * 把它向右扩展到下一个非空父表头之前，使后续子表头能正确合并为"价格-A级布"、"价格-AA级布"等。</p>
     */
    private static Map<Integer, String> inferParentHeaderSpans(Map<Integer, String> primary,
                                                                 Map<Integer, String> secondary) {
        int maxKey = primary.keySet().stream().max(Integer::compareTo).orElse(0);
        maxKey = Math.max(maxKey, secondary.keySet().stream().max(Integer::compareTo).orElse(0));

        Map<Integer, String> result = new LinkedHashMap<>();
        for (int i = 0; i <= maxKey; i++) {
            result.put(i, primary.getOrDefault(i, ""));
        }

        for (int i = 0; i <= maxKey; i++) {
            String parent = result.getOrDefault(i, "");
            if (!StringUtils.hasText(parent) || !isGroupHeader(parent)) {
                continue;
            }
            // 向右扩展到下一个非空父表头之前
            for (int j = i + 1; j <= maxKey; j++) {
                String nextParent = primary.getOrDefault(j, "");
                if (StringUtils.hasText(nextParent)) {
                    break;
                }
                // 只有存在子表头的列才需要继承父表头
                if (StringUtils.hasText(secondary.getOrDefault(j, ""))) {
                    result.put(j, parent);
                }
            }
        }
        return result;
    }

    /**
     * 判断一个表头是否是分组父表头（需要向右扩展覆盖子表头）。
     */
    private static boolean isGroupHeader(String header) {
        if (!StringUtils.hasText(header)) {
            return false;
        }
        String h = header.toLowerCase();
        return h.contains("价格") || h.contains("price")
            || h.contains("售价") || h.contains("出厂价") || h.contains("单价");
    }

    /**
     * 同名表头消歧：重复出现的表头从第 2 次起追加「#序号」后缀（如两个「价格」→「价格」「价格#2」），
     * 避免以表头为 key 时同名列互相覆盖、前一列数据静默丢失。统一在合并表头出口处消歧，
     * 保证 preview 与 confirm 两侧走同一份表头结果一致。
     *
     * @param headers 合并后的表头（列索引 → 表头名）
     * @return 消歧后的表头（保持原有列顺序）
     */
    public static Map<Integer, String> disambiguateDuplicateHeaders(Map<Integer, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return headers;
        }
        Map<String, Integer> seen = new LinkedHashMap<>();
        Map<Integer, String> result = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : headers.entrySet()) {
            String name = entry.getValue();
            if (!StringUtils.hasText(name)) {
                result.put(entry.getKey(), name);
                continue;
            }
            int count = seen.getOrDefault(name, 0) + 1;
            seen.put(name, count);
            result.put(entry.getKey(), count == 1 ? name : name + "#" + count);
        }
        return result;
    }

    /**
     * 清洗单个表头文本：去除英文备注、括号单位、多余空格。
     *
     * <p>如果清洗后为空，则返回原始文本兜底。</p>
     */
    public static String clean(String header) {
        if (!StringUtils.hasText(header)) {
            return header;
        }
        String original = header.trim();
        String cleaned = original;

        // 1. 去除括号及内容
        cleaned = PARENTHESIS_PATTERN.matcher(cleaned).replaceAll("").trim();

        // 2. 去除末尾的英文/数字/符号备注（保留中文核心词）
        if (containsChinese(cleaned)) {
            int end = cleaned.length();
            while (end > 0 && isAsciiSuffixCharacter(cleaned.charAt(end - 1))) end--;
            cleaned = cleaned.substring(0, end).trim();
        }

        // 3. 统一空白
        cleaned = WHITESPACE_PATTERN.matcher(cleaned).replaceAll(" ").trim();

        // 兜底：如果清洗后为空，返回原始值
        return StringUtils.hasText(cleaned) ? cleaned : original;
    }

    private static boolean isAsciiSuffixCharacter(char ch) {
        // 单元格也可能是很长的商品说明。倒序扫描后缀，避免整段 ASCII 或空白触发正则回溯。
        return ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9'
            || ch == '/' || ch == '-' || ch == '_' || ch == '.' || ch == ' ' || ch >= '\t' && ch <= '\r';
    }

    /**
     * 判断一行是否更像表头（尤其是多行表头中的子表头行）而非数据。
     *
     * <p>启发式规则：
     * - 非空单元格数量 >= 2
     * - 所有非空单元格都是短文本（<=15 字符）
     * - 所有非空单元格不包含阿拉伯数字
     * - 至少有一个单元格包含常见子表头关键词（布、皮、级、价格、规格等）</p>
     */
    public static boolean looksLikeHeaderRow(Map<Integer, String> row) {
        if (row == null || row.isEmpty()) {
            return false;
        }
        // 报价档位含数字，须同时有明确的副表头证据，避免把第一行商品当成标题。
        List<String> labels = row.values().stream().filter(StringUtils::hasText).map(String::trim).toList();
        if (labels.stream().filter(v -> v.matches("[0-9]+元(?:布艺?|皮|面料)")).count() >= 2
            && labels.stream().anyMatch(v -> v.equals("平面图") || v.equals("原版图片色"))
            && labels.stream().noneMatch(v -> v.matches("[0-9]+"))) return true;
        int nonEmptyCount = 0;
        boolean hasHeaderKeyword = false;
        for (String value : row.values()) {
            if (!StringUtils.hasText(value)) {
                continue;
            }
            nonEmptyCount++;
            String trimmed = value.trim();
            if (trimmed.length() > 15) {
                return false;
            }
            if (containsDigit(trimmed)) {
                return false;
            }
            // 纯英文对照由带列语义的判断负责，NOVA、CODE 等型号不能触发中文父子合并。
            if (containsHeaderKeyword(trimmed)) {
                hasHeaderKeyword = true;
            }
        }
        return nonEmptyCount >= 2 && hasHeaderKeyword;
    }

    private static String mergeTwoLevelHeader(String parent, String child) {
        String p = parent == null ? "" : parent.trim();
        String c = child == null ? "" : child.trim();
        if (!StringUtils.hasText(p) && !StringUtils.hasText(c)) {
            return "";
        }
        if (!StringUtils.hasText(p)) {
            return c;
        }
        if (!StringUtils.hasText(c) || p.equals(c)) {
            return p;
        }
        return p + "-" + c;
    }

    /**
     * 判断「表头行的下一行」是否是英文对照副表头行（如 SERIAL/PICTURE/SORT/ITEM NO.）。
     *
     * <p>工厂报价单常在中文表头下紧跟一行英文对照：该行应视为表头的一部分跳过，
     * 不能与中文行做父子合并（避免拼出「类别-SORT」），也不能进数据区。
     * 区分数据行的关键约束：
     * - 候选行不能有中文字符；
     * - 候选行不能包含阿拉伯数字或以左花括号开头的单元格（型号、尺寸或六维 JSON）；
     * - 至少两列且过半数非空列与中文表头含义对应。</p>
     *
     * @param row       候选英文副表头行
     * @param headerRow 已确认的中文表头行（用于列位置对齐校验）
     * @return 满足英文对照副表头特征时为 true
     */
    public static boolean looksLikeEnglishMirrorRow(Map<Integer, String> row, Map<Integer, String> headerRow) {
        if (row == null || row.isEmpty()) {
            return false;
        }
        int nonEmpty = 0;
        int matched = 0;
        for (Map.Entry<Integer, String> entry : row.entrySet()) {
            String value = entry.getValue();
            if (!StringUtils.hasText(value)) {
                continue;
            }
            nonEmpty++;
            // 品类、类型和等级等短码可能占多数，不能盖过型号、尺寸或六维 JSON 等数据证据。
            String trimmed = value.trim();
            if (containsDigit(trimmed) || containsChinese(trimmed) || trimmed.startsWith("{")) {
                return false;
            }
            String column = headerRow == null ? null : headerRow.get(entry.getKey());
            if (StringUtils.hasText(column) && matchesMirrorColumn(column, trimmed)) {
                matched++;
            }
        }
        return matched >= 2 && matched * 2 > nonEmpty;
    }

    /**
     * 统计一行中包含表头关键词的非空单元格数量（关键词密度）。
     *
     * <p>用于定位真正的表头行：公司标题/备注行通常只有 0~1 个关键词，
     * 真表头行（型号/价格/图片/序号/类别/ITEM/NO 等）一般 ≥2 个。</p>
     *
     * @param row 候选行
     * @return 含表头关键词的非空单元格数
     */
    public static int countHeaderKeywordHits(Map<Integer, String> row) {
        if (row == null || row.isEmpty()) {
            return 0;
        }
        int hits = 0;
        for (String value : row.values()) {
            if (!StringUtils.hasText(value)) {
                continue;
            }
            String cell = value.trim().toLowerCase();
            for (String keyword : HEADER_ROW_KEYWORDS) {
                if (cell.contains(keyword)) {
                    hits++;
                    break;
                }
            }
        }
        return hits;
    }

    // 仅用于中文表头下一行，不扩展数据区的重复表头过滤条件。
    private static boolean matchesMirrorColumn(String column, String value) {
        if (matchesEnglishHeader(column, value)) return true;
        return switch (value.toLowerCase(Locale.ROOT).replace(".", "")) {
            case "serial", "serial no", "no" -> column.contains("序号") || column.contains("编号");
            case "sort", "category", "type" -> column.contains("类别") || column.contains("品类") || column.contains("类型");
            case "model", "model no", "code", "item code" -> column.contains("型号") || column.contains("货号") || column.contains("编码");
            case "name", "product name", "description" -> column.contains("品名") || column.contains("名称") || column.contains("描述");
            case "style" -> column.contains("风格");
            case "grade", "level" -> column.contains("等级");
            case "material" -> column.contains("材质") || column.contains("材料");
            case "qty", "quantity" -> column.contains("数量");
            case "exw", "sales", "unit price" -> column.contains("价");
            default -> false;
        };
    }

    private static boolean containsChinese(String text) {
        if (text == null) {
            return false;
        }
        for (char c : text.toCharArray()) {
            if (Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsDigit(String text) {
        if (text == null) {
            return false;
        }
        for (char c : text.toCharArray()) {
            if (Character.isDigit(c)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsHeaderKeyword(String text) {
        String[] keywords = {"布", "皮", "革", "级", "价", "规格", "尺寸", "材质", "颜色"};
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }
}
