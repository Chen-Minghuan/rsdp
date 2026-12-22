package com.rsdp.service.entry;

import com.rsdp.service.ai.VisionService;
import com.rsdp.service.dictionary.DictAliasService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.system.AuditLogService;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.CategoryMappingItem;
import com.rsdp.entity.CategoryDict;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelCategorySuggestions {

    private final VisionService visionService;
    private final DictService dictService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final DictAliasService dictAliasService;
    private static final int MAX_CATEGORY_SUGGESTIONS = 50;

    /** MIXED 逐行品类分类单次 AI 调用承载的最大逻辑产品数（控制 prompt 长度与超时风险） */
    private static final int CATEGORY_CLASSIFY_CHUNK_SIZE = 20;

    /**
     * 生成品类映射建议（预览用）：收集映射到 categoryCode 的列的 distinct 非空值（截断 50 个），
     * 字典码/字典名/别名库可直接解析的标记 dict/alias；其余批量一次 AI 归一标记 ai，
     * AI 失败降级为 none，不阻断预览。
     *
     * @param mapping       AI 后处理的字段映射（表头 → 标准字段）
     * @param mergedHeaders 合并表头（列索引 → 表头）
     * @param dataRows      数据行（列索引 → 值）
     * @param sheetName     当前工作表名（品类线索，注入 AI 归一上下文）
     * @return 品类映射建议列表
     */
    List<CategoryMappingItem> suggestCategoryMappings(Map<String, String> mapping,
                                                              Map<Integer, String> mergedHeaders,
                                                              List<Map<Integer, String>> dataRows,
                                                              String sheetName) {
        try {
            // 找到映射到 categoryCode 的列（兼容复合映射）
            Set<Integer> categoryColumns = new HashSet<>();
            for (Map.Entry<Integer, String> entry : mergedHeaders.entrySet()) {
                String field = mapping.get(entry.getValue());
                if (field == null) {
                    continue;
                }
                for (String f : field.split(",")) {
                    if ("categoryCode".equals(f.trim())) {
                        categoryColumns.add(entry.getKey());
                    }
                }
            }
            if (categoryColumns.isEmpty()) {
                return List.of();
            }

            // distinct 非空值（保持出现顺序），截断到 50 个
            Set<String> seen = new LinkedHashSet<>();
            for (Map<Integer, String> row : dataRows) {
                for (Integer col : categoryColumns) {
                    String value = row.get(col);
                    if (StringUtils.hasText(value)) {
                        seen.add(value.trim());
                    }
                }
            }
            List<String> rawValues = new ArrayList<>(seen);
            if (rawValues.size() > MAX_CATEGORY_SUGGESTIONS) {
                rawValues = rawValues.subList(0, MAX_CATEGORY_SUGGESTIONS);
            }
            if (rawValues.isEmpty()) {
                return List.of();
            }

            List<CategoryDict> categories = ExcelBatchData.safeList(dictService.listByType("category"));
            Map<String, String> aliasMap = dictAliasService.resolveAliases("category", rawValues);

            List<CategoryMappingItem> items = new ArrayList<>();
            List<String> unresolved = new ArrayList<>();
            for (String raw : rawValues) {
                if (ExcelRowValidation.isValidDictCode(raw.toUpperCase(), categories)) {
                    items.add(new CategoryMappingItem(raw, raw.toUpperCase(), "dict"));
                    continue;
                }
                String byName = matchDictName(raw, categories);
                if (byName != null) {
                    items.add(new CategoryMappingItem(raw, byName, "dict"));
                    continue;
                }
                String byAlias = aliasMap.get(raw);
                if (StringUtils.hasText(byAlias) && ExcelRowValidation.isValidDictCode(byAlias.trim().toUpperCase(), categories)) {
                    items.add(new CategoryMappingItem(raw, byAlias.trim().toUpperCase(), "alias"));
                    continue;
                }
                unresolved.add(raw);
            }

            // 未解析词批量一次 AI 归一；AI 失败降级为 none，不阻断预览
            if (!unresolved.isEmpty()) {
                Map<String, String> aiResolved = tryResolveCategoriesByAi(unresolved, categories, sheetName);
                for (String raw : unresolved) {
                    String code = aiResolved.get(raw);
                    items.add(code != null
                        ? new CategoryMappingItem(raw, code, "ai")
                        : new CategoryMappingItem(raw, null, "none"));
                }
            }
            return items;
        } catch (Exception e) {
            log.warn("生成品类映射建议失败，降级为无建议", e);
            return List.of();
        }
    }

    /**
     * 字典中文名/英文名精确匹配（与 DictResolverService.resolveCodeByName 同语义，基于给定列表本地匹配）。
     */
    private static String matchDictName(String name, List<CategoryDict> categories) {
        for (CategoryDict d : categories) {
            if (name.equals(d.getDictName()) || (d.getDictNameEn() != null && name.equalsIgnoreCase(d.getDictNameEn()))) {
                return d.getDictCode();
            }
        }
        return null;
    }

    /**
     * 批量调用 AI 把无法解析的品类词归一到字典码；任何失败都降级为空结果。
     *
     * @param unknownValues 待归一的品类词
     * @param categories    品类字典
     * @param sheetName     当前工作表名（品类线索，注入 AI 上下文）
     * @return rawValue → dictCode（仅含成功归一的词条）
     */
    private Map<String, String> tryResolveCategoriesByAi(List<String> unknownValues,
                                                         List<CategoryDict> categories, String sheetName) {
        try {
            String systemPrompt = """
                你是家具品类归一专家。给定家具产品的中文品类叫法（可能是工厂方言/俗称），把它归一到给定的品类枚举字典码。
                输出 JSON 数组：[{"rawValue":"原始词","dictCode":"字典码"}]，每个输入词恰好一条；
                无法可靠判断时 dictCode 填 null。只输出 JSON，不要输出任何其他文字。
                """;
            String sheetHint = StringUtils.hasText(sheetName)
                ? "\n\n这批数据来自 Excel 工作表「" + sheetName + "」，工作表名可能暗示了品类。"
                : "";
            String userPrompt = "可选品类枚举：" + buildCategoryEnumText(categories)
                + "\n\n待归一品类词：\n"
                + unknownValues.stream().map(v -> "- " + v).collect(Collectors.joining("\n"))
                + sheetHint;
            String aiResponse = visionService.chatText(systemPrompt, userPrompt);
            return parseCategoryAiResponse(aiResponse, categories);
        } catch (Exception e) {
            log.warn("AI 品类归一失败，未解析词降级为 none", e);
            return Map.of();
        }
    }

    /**
     * 解析 AI 品类归一响应（JSON 数组 [{rawValue, dictCode}]），容错截取首个 '['；
     * 只接受合法字典码，非法/空码忽略。
     */
    private Map<String, String> parseCategoryAiResponse(String aiResponse, List<CategoryDict> categories) {
        if (!StringUtils.hasText(aiResponse)) {
            return Map.of();
        }
        String json = aiResponse.trim();
        int start = json.indexOf('[');
        if (start < 0) {
            return Map.of();
        }
        json = json.substring(start);
        try {
            List<Map<String, Object>> list = objectMapper.readValue(json, new TypeReference<>() {
            });
            Map<String, String> result = new HashMap<>();
            for (Map<String, Object> item : list) {
                Object raw = item.get("rawValue");
                Object code = item.get("dictCode");
                if (raw == null || code == null) {
                    continue;
                }
                String codeText = code.toString().trim().toUpperCase();
                if (StringUtils.hasText(raw.toString()) && ExcelRowValidation.isValidDictCode(codeText, categories)) {
                    result.put(raw.toString().trim(), codeText);
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("解析 AI 品类归一响应失败，response={}", aiResponse, e);
            return Map.of();
        }
    }

    /**
     * 品类枚举文本（与 VisionService.buildCategoryEnumText 同格式）：FS(沙发)、TB(茶桌)。
     */
    private static String buildCategoryEnumText(List<CategoryDict> categories) {
        return categories.stream()
            .filter(d -> d.getDictCode() != null && !d.getDictCode().isBlank())
            .map(d -> d.getDictCode() + "(" + (d.getDictName() != null ? d.getDictName() : "") + ")")
            .sorted()
            .collect(Collectors.joining("、"));
    }

    /**
     * 别名自学习：把用户在确认页提交/确认过的品类映射写回别名库。
     * 单个词条失败不影响其他词条与导入结果。
     *
     * @param request     确认导入请求（含 categoryMapping）
     * @param importCache 批次导入缓存（学到的新别名同步进内存 Map，与库保持一致）
     */
    void learnCategoryAliases(ExcelAiMappingRequest request, BatchImportCache importCache) {
        Map<String, String> categoryMapping = request.getCategoryMapping();
        if (categoryMapping == null || categoryMapping.isEmpty()) {
            return;
        }
        // 写回前校验目标码是合法 category 字典码，非法值跳过不写，避免污染别名库（P2-6）
        List<CategoryDict> categories = ExcelBatchData.safeList(dictService.listByType("category"));
        String operator = SecurityOperatorContext.currentUsername();
        Map<String, String> learned = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, String> entry : categoryMapping.entrySet()) {
            if (!StringUtils.hasText(entry.getKey()) || !StringUtils.hasText(entry.getValue())) {
                continue;
            }
            String code = entry.getValue().trim().toUpperCase();
            if (!ExcelRowValidation.isValidDictCode(code, categories)) {
                log.warn("品类映射目标码不是合法字典码，跳过写回别名库: {} -> {}", entry.getKey(), code);
                continue;
            }
            try {
                dictAliasService.saveAlias("category", entry.getKey().trim(), code, operator);
                learned.put(entry.getKey().trim(), code);
                // 学习成功同步进批次内存别名 Map（当前学习发生在行循环之后，同步主要为
                // 保证缓存与库的最终一致性，便于后续流程内复用）
                importCache.learnAlias("category", entry.getKey().trim(), code);
            } catch (Exception e) {
                log.warn("写回品类别名失败: {} -> {}", entry.getKey(), entry.getValue(), e);
            }
        }
        // 批次级汇总审计（P3-7）：一次确认导入学习的品类别名记一条，不逐条刷量
        if (!learned.isEmpty()) {
            auditLogService.logCreate("dict_alias", "category",
                Map.of("learnedCount", learned.size(), "mappings", learned), operator);
        }
    }

    /**
     * MIXED 候选集约束的 AI 逐行品类分类：按逻辑产品分批调用，
     * 输出必须 ∈ 候选集，超出或解析失败按未识别（null）处理；AI 整体失败不阻断（全部按未识别）。
     */
    void classifyGroupsByAi(List<String> aiGroupKeys, Map<String, List<Integer>> groupMembers,
                                    List<Map<String, String>> rows, Map<String, String> mapping,
                                    Set<String> candidateSet, List<CategoryDict> categories,
                                    String sheetName,
                                    Map<String, String> groupCategory, Map<String, String> groupSource) {
        List<CategoryDict> candidateDicts = categories.stream()
            .filter(d -> d.getDictCode() != null && candidateSet.contains(d.getDictCode().toUpperCase()))
            .toList();
        for (int from = 0; from < aiGroupKeys.size(); from += CATEGORY_CLASSIFY_CHUNK_SIZE) {
            List<String> chunk = aiGroupKeys.subList(from,
                Math.min(from + CATEGORY_CLASSIFY_CHUNK_SIZE, aiGroupKeys.size()));
            Map<String, String> resolved;
            try {
                String systemPrompt = """
                    你是家具品类分类专家。给定一批家具产品的文本信息和候选品类集合，判断每个产品属于候选集合中的哪个品类。
                    输出 JSON 数组：[{"index":1,"categoryCode":"字典码"}]，每个输入产品恰好一条；
                    categoryCode 只能使用候选品类集合中的字典码；
                    文本信息不足、无法可靠判断时 categoryCode 填 null，禁止强制猜测。
                    只输出 JSON，不要输出任何其他文字。
                    """;
                StringBuilder sb = new StringBuilder();
                sb.append("候选品类集合：").append(buildCategoryEnumText(candidateDicts)).append("\n");
                if (StringUtils.hasText(sheetName)) {
                    // Sheet 名仅作 AI 分类的上下文线索注入，不作每行直接品类来源（§26.8）
                    sb.append("工作表名（仅为上下文线索，不代表每个产品的品类）：「").append(sheetName.trim()).append("」\n");
                }
                sb.append("\n产品列表：\n");
                for (int i = 0; i < chunk.size(); i++) {
                    sb.append(i + 1).append(". ")
                        .append(buildGroupClassifyText(chunk.get(i), groupMembers, rows, mapping))
                        .append("\n");
                }
                resolved = parseCategoryClassifyResponse(
                    visionService.chatText(systemPrompt, sb.toString()), chunk, candidateSet);
            } catch (Exception e) {
                log.warn("AI 逐行品类分类失败，本批 {} 个逻辑产品按未识别处理", chunk.size(), e);
                resolved = Map.of();
            }
            for (String groupKey : chunk) {
                String code = resolved.get(groupKey);
                groupCategory.put(groupKey, code);
                groupSource.put(groupKey, code != null ? "ai" : "none");
            }
        }
    }

    /**
     * 组装逻辑产品的 AI 分类文本（V1 文本 only，§14）：
     * 产品名称 / 型号 / Excel 原始品类 / 规格模块名（组内去重）/ 尺寸 / 材质 / 描述。
     */
    private static String buildGroupClassifyText(String groupKey, Map<String, List<Integer>> groupMembers,
                                          List<Map<String, String>> rows, Map<String, String> mapping) {
        List<Integer> memberIndexes = groupMembers.get(groupKey);
        Map<String, String> firstRow = rows.get(memberIndexes.get(0));
        StringBuilder sb = new StringBuilder();
        appendClassifyField(sb, "型号", ExcelRowFields.resolveRowExternalCode(firstRow, mapping));
        appendClassifyField(sb, "品名", ExcelRowRules.getMappedCellValue(firstRow, mapping, "productName"));
        appendClassifyField(sb, "原始品类", ExcelRowRules.getMappedCellValue(firstRow, mapping, "categoryCode"));
        // 模块行（规格/模块列）的名称可能暗示品类（如「方凳」），组内去重拼接
        Set<String> variantNames = new LinkedHashSet<>();
        for (Integer idx : memberIndexes) {
            String name = ExcelRowRules.getMappedCellValue(rows.get(idx), mapping, "variantDisplayName");
            if (StringUtils.hasText(name)) {
                variantNames.add(name.trim());
            }
        }
        appendClassifyField(sb, "规格模块", variantNames.isEmpty() ? null : String.join("/", variantNames));
        appendClassifyField(sb, "尺寸", truncateText(ExcelRowRules.getMappedCellValue(firstRow, mapping, "dimensions"), 80));
        appendClassifyField(sb, "材质", truncateText(ExcelRowRules.getMappedCellValue(firstRow, mapping, "materialTags"), 80));
        appendClassifyField(sb, "描述", truncateText(ExcelRowRules.getMappedCellValue(firstRow, mapping, "description"), 200));
        return sb.toString();
    }

    private static void appendClassifyField(StringBuilder sb, String label, String value) {
        if (StringUtils.hasText(value)) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append(label).append("=").append(value.trim());
        }
    }

    /** 截断长文本，控制 AI prompt 长度。 */
    private static String truncateText(String value, int maxLength) {
        if (!StringUtils.hasText(value) || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength) + "…";
    }

    /**
     * 解析 AI 逐行分类响应（JSON 数组 [{index, categoryCode}]），容错截取首个 '['；
     * 只接受候选集内的字典码（§15：AI 不能创造候选集外的品类），越界/非法项忽略。
     *
     * @param aiResponse     AI 原始响应
     * @param chunkGroupKeys 本批逻辑产品 key（与 prompt 中的 index 一一对应）
     * @param candidateSet   候选品类码集合（大写）
     * @return groupKey → 品类码（仅含候选集内命中的组）
     */
    private Map<String, String> parseCategoryClassifyResponse(String aiResponse, List<String> chunkGroupKeys,
                                                              Set<String> candidateSet) {
        if (!StringUtils.hasText(aiResponse)) {
            return Map.of();
        }
        String json = aiResponse.trim();
        int start = json.indexOf('[');
        if (start < 0) {
            return Map.of();
        }
        try {
            List<Map<String, Object>> list = objectMapper.readValue(json.substring(start), new TypeReference<>() {
            });
            Map<String, String> result = new HashMap<>();
            for (Map<String, Object> item : list) {
                Object indexObj = item.get("index");
                Object codeObj = item.get("categoryCode");
                if (indexObj == null || codeObj == null) {
                    continue;
                }
                int index;
                try {
                    index = Integer.parseInt(indexObj.toString().trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                if (index < 1 || index > chunkGroupKeys.size()) {
                    continue;
                }
                String code = codeObj.toString().trim().toUpperCase();
                if (candidateSet.contains(code)) {
                    result.put(chunkGroupKeys.get(index - 1), code);
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("解析 AI 逐行品类分类响应失败，response={}", aiResponse, e);
            return Map.of();
        }
    }
}
