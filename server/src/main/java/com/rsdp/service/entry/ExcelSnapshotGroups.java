package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.dto.request.CategoryMode;
import com.rsdp.dto.response.ExcelAiCategoryRevisionResponse;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportProductGroup;
import com.rsdp.exception.BusinessException;
import com.rsdp.supplychain.hash.SnapshotHasher;
import com.rsdp.supplychain.hash.SnapshotTargetKeys;
import com.rsdp.supplychain.hash.VariantFingerprints;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 生成复核快照中的同款分组、变体标识与映射摘要。 */
@Component
@RequiredArgsConstructor
final class ExcelSnapshotGroups {

    private final DictService dictService;
    private final ObjectMapper objectMapper;
    private final ExcelCategoryCodes excelCategoryCodes;

    /** mapping_hash 协议版本（§47.1.4）：column mapping + 用户确认品类映射。 */
    private static final int MAPPING_HASH_VERSION = 1;

    /**
     * 构建 Snapshot 的 Product Group 输入与逐行最终品类清单。
     *
     * <p>分组复用 {@link #computeLogicalGroupKeys}（与正式导入同一 RSPU 归组规则）；
     * 系统过滤行（说明行/重复表头行/组合汇总价行）不进入任何组、不物化进 Snapshot。
     * 行级最终品类按 §26.1 收敛兜底链计算；组内按行号升序。</p>
     *
     * @param rows                  原始数据行（方法内自行 forward-fill，不污染调用方）
     * @param mapping               字段映射
     * @param selections            行级最终品类选择（可为 null）
     * @param categoryMapping       用户确认的品类映射（可为 null）
     * @param singleDefaultCategory SINGLE 默认品类（非 SINGLE 传 null）
     */
    SnapshotGroupsBuild buildSnapshotGroups(List<Map<String, String>> rows,
                                                    Map<String, String> mapping,
                                                    Map<Integer, String> selections,
                                                    Map<String, String> categoryMapping,
                                                    String singleDefaultCategory) {
        if (rows.isEmpty()) {
            return new SnapshotGroupsBuild(List.of(), List.of());
        }
        List<String> groupKeys = ExcelRowRules.computeLogicalGroupKeys(rows, mapping);
        // 仅在存在品类输入（行级选择或 SINGLE 默认品类）时才做归一解析；
        // 首版 Snapshot（无策略）所有行 finalCategoryCode 均为 null
        boolean resolveCategories = selections != null || singleDefaultCategory != null;
        Map<String, List<CategoryDict>> dictCache = resolveCategories
            ? Map.of("category", ExcelBatchData.safeList(dictService.listByType("category"))) : Map.of();

        // 逻辑产品组 → 成员行（保持行顺序）；系统过滤行不归组、不固化
        Map<String, List<Integer>> groupMembers = new LinkedHashMap<>();
        Map<String, String> groupExternalCode = new HashMap<>();
        List<ExcelAiCategoryRevisionResponse.RowFinalCategory> finalRows = new ArrayList<>();
        // P0-B3（§24.1）：逐行持久化 variantKey（v1 legacy 身份：尺寸/颜色/材质三段 COALESCE，
        // 与变体判重 uk_variant_attrs 同口径），供 Issue Target Protocol 的 VAR: owner 校验
        Map<Integer, RowVariantIdentity> rowVariants = new HashMap<>();
        Map<Integer, Map<String, String>> sourceRowsByIndex = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String groupKey = groupKeys.get(i);
            if (groupKey == null) {
                continue;
            }
            Map<String, String> row = rows.get(i);
            int displayRowIndex = ExcelRowRules.resolveDisplayRowIndex(row, i + 2);
            sourceRowsByIndex.put(displayRowIndex, row);
            groupMembers.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(displayRowIndex);
            groupExternalCode.putIfAbsent(groupKey, ExcelRowFields.trim(ExcelRowFields.resolveRowExternalCode(row, mapping)));
            String finalCode = resolveCategories
                ? excelCategoryCodes.resolveFinalCategoryCode(row, mapping,
                    selections != null ? selections.get(displayRowIndex) : null,
                    categoryMapping, dictCache, singleDefaultCategory, null)
                : null;
            finalRows.add(new ExcelAiCategoryRevisionResponse.RowFinalCategory(displayRowIndex, finalCode));
            RowVariantIdentity identity = resolveRowVariantIdentity(row, mapping);
            if (identity != null) {
                rowVariants.put(displayRowIndex, identity);
            }
        }
        Map<Integer, String> finalCodeByRow = new HashMap<>();
        for (ExcelAiCategoryRevisionResponse.RowFinalCategory r : finalRows) {
            finalCodeByRow.put(r.getRowIndex(), r.getFinalCategoryCode());
        }

        List<ExcelImportPreviewSnapshotService.GroupInput> groups = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> entry : groupMembers.entrySet()) {
            ObjectNode payload = objectMapper.createObjectNode();
            String externalCode = groupExternalCode.get(entry.getKey());
            if (StringUtils.hasText(externalCode)) {
                payload.put("externalCode", externalCode);
            }
            String productName = ExcelRowFields.resolveRowProductName(sourceRowsByIndex.get(entry.getValue().get(0)), mapping);
            if (StringUtils.hasText(productName)) {
                payload.put("productName", productName);
            }
            ArrayNode rowsNode = payload.putArray("rows");
            ArrayNode sourceRowsNode = objectMapper.createArrayNode();
            Map<String, ObjectNode> variantNodes = new LinkedHashMap<>();
            Set<String> distinctFinalCodes = new LinkedHashSet<>();
            int rowArrayIndex = 0;
            for (Integer rowIndex : entry.getValue()) {
                sourceRowsNode.add(objectMapper.valueToTree(sourceRowsByIndex.get(rowIndex)));
                ObjectNode rowNode = rowsNode.addObject();
                rowNode.put("sourceRowIndex", rowIndex);
                String finalCode = finalCodeByRow.get(rowIndex);
                if (StringUtils.hasText(finalCode)) {
                    rowNode.put("finalCategoryCode", finalCode);
                    distinctFinalCodes.add(finalCode);
                } else {
                    rowNode.putNull("finalCategoryCode");
                }
                RowVariantIdentity identity = rowVariants.get(rowIndex);
                if (identity != null) {
                    rowNode.put("variantKey", identity.key());
                    ObjectNode variantNode = variantNodes.computeIfAbsent(identity.key(), key -> {
                        ObjectNode node = objectMapper.createObjectNode();
                        node.put("variantKey", key);
                        ObjectNode identityNode = node.putObject("identity");
                        identityNode.put("size", identity.size());
                        identityNode.put("color", identity.color());
                        identityNode.put("material", identity.material());
                        node.putArray("sourceRowIndexes");
                        return node;
                    });
                    ((ArrayNode) variantNode.get("sourceRowIndexes")).add(rowIndex);
                }
                rowArrayIndex++;
            }
            if (!variantNodes.isEmpty()) {
                ArrayNode variantsArray = payload.putArray("variants");
                variantNodes.values().forEach(variantsArray::add);
            }
            groups.add(new ExcelImportPreviewSnapshotService.GroupInput(entry.getKey(), payload,
                List.of(), sourceRowsNode));
        }
        return new SnapshotGroupsBuild(groups, finalRows);
    }

    /**
     * 解析行级 variantKey（P0-B3，§24.1）：v1 legacy 身份 = 尺寸/颜色/材质三段
     * COALESCE(code, text)（{@link VariantFingerprints#coalesce} 同口径，不 trim/不大写——
     * 单元格原始值先经 trim 去空白再进入身份，与导入行内口径一致）。
     *
     * <p>三段身份全空时不生成 variantKey（身份缺失属「必备 Identity 缺失」问题域，
     * 由后续 Identity 校验链物化 Issue，不在此处凭空造键）。</p>
     *
     * @return 行身份（含稳定 variantKey）；无任何身份字段时返回 null
     */
    private static RowVariantIdentity resolveRowVariantIdentity(Map<String, String> row, Map<String, String> mapping) {
        String sizeCode = trimToNull(ExcelRowRules.getMappedCellValue(row, mapping, "sizeCode"));
        String sizeText = trimToNull(ExcelRowRules.getMappedCellValue(row, mapping, "dimensions"));
        String colorCode = trimToNull(ExcelRowRules.getMappedCellValue(row, mapping, "colorCode"));
        String colorText = trimToNull(ExcelRowRules.getMappedCellValue(row, mapping, "colorPrimaryName"));
        String materialCode = trimToNull(ExcelRowRules.getMappedCellValue(row, mapping, "materialCode"));
        String materialText = trimToNull(ExcelRowRules.getMappedCellValue(row, mapping, "materialTags"));
        String size = VariantFingerprints.coalesce(sizeCode, sizeText);
        String color = VariantFingerprints.coalesce(colorCode, colorText);
        String material = VariantFingerprints.coalesce(materialCode, materialText);
        if (size == null && color == null && material == null) {
            return null;
        }
        return new RowVariantIdentity(
            SnapshotTargetKeys.variantKeyV1(sizeCode, sizeText, colorCode, colorText, materialCode, materialText),
            size, color, material);
    }

    private static String trimToNull(String value) {
        String trimmed = ExcelRowFields.trim(value);
        return StringUtils.hasText(trimmed) ? trimmed : null;
    }

    /**
     * mapping_hash（§47.1.4）：column mapping + 用户确认品类映射的版本化摘要。
     * 品类策略不参与本哈希（其在 SnapshotHashMaterial 中独立固化）。
     */
    String computeMappingHash(Map<String, String> mapping, Map<String, String> categoryMapping) {
        ObjectNode material = objectMapper.createObjectNode();
        material.put("mappingHashVersion", MAPPING_HASH_VERSION);
        ObjectNode mappingNode = material.putObject("mapping");
        if (mapping != null) {
            mapping.forEach((k, v) -> mappingNode.put(k, v == null ? "" : v));
        }
        ObjectNode categoryMappingNode = material.putObject("categoryMapping");
        if (categoryMapping != null) {
            categoryMapping.forEach((k, v) -> categoryMappingNode.put(k, v == null ? "" : v));
        }
        return SnapshotHasher.hash(MAPPING_HASH_VERSION, material);
    }

    /**
     * 品类策略配置归一与校验（§22 后端口径，applyCategoryRevision 与 confirm 兜底共用）：
     * SINGLE 默认品类必填且为合法字典码；MIXED 候选集 ≥2 且全部合法。
     *
     * @return SINGLE 归一后的默认品类码（大写）；MIXED 返回 null
     */
    static String normalizeCategoryPolicy(CategoryMode mode, String categoryHint,
                                           List<String> candidateCategoryCodes,
                                           List<CategoryDict> categories) {
        if (mode == CategoryMode.SINGLE) {
            if (!StringUtils.hasText(categoryHint)) {
                throw new BusinessException("请选择默认商品品类");
            }
            String hint = categoryHint.trim().toUpperCase();
            if (!ExcelRowValidation.isValidDictCode(hint, categories)) {
                throw new BusinessException("默认商品品类不是合法品类码: " + categoryHint);
            }
            return hint;
        }
        if (candidateCategoryCodes == null || candidateCategoryCodes.size() < 2) {
            throw new BusinessException("混合品类导入请至少选择两个商品品类");
        }
        for (String code : candidateCategoryCodes) {
            if (!StringUtils.hasText(code) || !ExcelRowValidation.isValidDictCode(code.trim().toUpperCase(), categories)) {
                throw new BusinessException("候选品类包含非法品类码: " + code);
            }
        }
        return null;
    }

    /** 候选品类码归一（trim + 大写 + 去重，保持顺序）。 */
    static List<String> normalizeCandidates(List<String> candidateCategoryCodes) {
        if (candidateCategoryCodes == null) {
            return List.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String code : candidateCategoryCodes) {
            if (StringUtils.hasText(code)) {
                normalized.add(code.trim().toUpperCase());
            }
        }
        return List.copyOf(normalized);
    }

    /** 读取 Snapshot 组的 rows 数组；负载缺失/畸形时返回空（hash 校验已先行拦截篡改）。 */
    List<JsonNode> readSnapshotRows(ExcelImportProductGroup group) {
        try {
            JsonNode payload = objectMapper.readTree(group.getNormalizedPayload());
            JsonNode rowsNode = payload != null ? payload.get("rows") : null;
            if (rowsNode == null || !rowsNode.isArray()) {
                return List.of();
            }
            List<JsonNode> rows = new ArrayList<>();
            rowsNode.forEach(rows::add);
            return rows;
        } catch (Exception e) {
            throw new BusinessException("Preview Snapshot 负载解析失败: groupId=" + group.getGroupId());
        }
    }

    /** candidate_category_codes JSONB 文本 → 字符串列表。 */
    List<String> parseStringArray(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<String> values = new ArrayList<>();
            for (JsonNode node : objectMapper.readTree(json)) {
                values.add(node.isNull() ? null : node.asText());
            }
            return values;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** Snapshot 分组构建结果：GroupInput 列表 + 逐行最终品类（响应用）。 */
    record SnapshotGroupsBuild(List<ExcelImportPreviewSnapshotService.GroupInput> groups,
                                       List<ExcelAiCategoryRevisionResponse.RowFinalCategory> rows) {
    }

    /** 行级变体身份（P0-B3 §24.1）：稳定 variantKey + v1 三段 COALESCE 身份。 */
    private record RowVariantIdentity(String key, String size, String color, String material) {
    }
}
