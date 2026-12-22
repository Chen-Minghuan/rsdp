package com.rsdp.service.entry;

import com.rsdp.config.ExcelAiStandardFields;
import com.rsdp.dto.response.PreviewDataGroup;
import com.rsdp.dto.response.PreviewDataRow;
import com.rsdp.dto.response.PreviewDataVariant;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class ExcelPreviewGroups {
    private ExcelPreviewGroups() {}

    /**
     * 按型号或纵向合并的商品名称把预览行聚合成商品组。
     *
     * <p>没有 externalCode 且被判定为说明/空行的数据不进入商品组，避免页脚、空白行、重复表头行
     * 在清洗页显示为「第 X 行」商品。</p>
     */
    static List<PreviewDataGroup> buildPreviewDataGroups(List<PreviewDataRow> rows, Map<String, String> mapping,
                                                          List<String> headers, Map<Integer, String> groupingCodes) {
        Map<String, List<PreviewDataRow>> grouped = new LinkedHashMap<>();
        Map<String, String> groupKeyByModelAndName = new HashMap<>();
        String lastCode = null;
        String lastIdentity = null;
        String lastGroupKey = null;
        int sequence = 0;
        for (PreviewDataRow row : rows) {
            if (row.isSystemExcluded()) {
                continue;
            }
            if (row.getEntryGroup()!=null) {
                grouped.computeIfAbsent(row.getEntryGroup(),key -> new ArrayList<>()).add(row);
                continue;
            }
            String externalCode = groupingCodes.get(row.getRowIndex());
            boolean hasCode = StringUtils.hasText(externalCode);
            if (!StringUtils.hasText(externalCode)) {
                // 无外部编码的行：若是说明/空行/重复表头，直接跳过；否则按行号兜底保留
                if (ExcelRowRules.isNoteOrEmptyRow(row.getRawValues(), mapping) || ExcelSheetLayout.isRepeatedHeaderRow(row.getRawValues())) {
                    continue;
                }
                externalCode = "__ROW_" + row.getRowIndex() + "__";
            }
            String identity = row.isModelStart() || !externalCode.equals(lastCode)
                ? ExcelRowFields.modelAndNameIdentity(externalCode, row.getRawValues(), mapping)
                : lastIdentity;
            boolean compositeStart = row.isModelStart() && !identity.equals(externalCode);
            String currentKey = hasCode && externalCode.equals(lastCode)
                && (!compositeStart || identity.equals(lastIdentity)) ? lastGroupKey : null;
            if (currentKey == null && compositeStart) {
                currentKey = groupKeyByModelAndName.get(identity);
            }
            if (currentKey == null) {
                currentKey = "G" + sequence++;
            }
            if (compositeStart) {
                groupKeyByModelAndName.putIfAbsent(identity, currentKey);
            }
            grouped.computeIfAbsent(currentKey, k -> new ArrayList<>()).add(row);
            lastCode = hasCode ? externalCode : null;
            lastIdentity = hasCode ? identity : null;
            lastGroupKey = hasCode ? currentKey : null;
        }

        List<PreviewDataGroup> groups = new ArrayList<>();
        for (List<PreviewDataRow> members : grouped.values()) {
            PreviewDataRow representative = members.get(0);
            PreviewDataGroup group = new PreviewDataGroup();
            setPreviewProductIdentity(group, representative.getRawValues(), mapping);
            group.setRepresentativeRowIndex(representative.getRowIndex());
            // Excel 浮动图片的锚点不一定在型号首行：合并的产品图样跨多行时，
            // 首行可能只有模块示例图。商品卡片只选图片列的主图候选。
            members.stream()
                .filter(member -> member.getImages().stream().anyMatch(PreviewDataRow.PreviewRowImage::isPrimaryCandidate))
                .findFirst()
                .ifPresent(imageRow -> {
                    group.setImageRowIndex(imageRow.getRowIndex());
                    group.setImages(imageRow.getImages().stream()
                        .filter(PreviewDataRow.PreviewRowImage::isPrimaryCandidate).toList());
                });
            group.setOverrideImageAssetIds(representative.getOverrideImageAssetIds());

            Map<String, String> productRawValues = new LinkedHashMap<>();
            Map<String, String> productMappedFieldByHeader = new LinkedHashMap<>();
            for (String header : headers) {
                if (isProductLevelHeader(header, mapping)) {
                    productRawValues.put(header, representative.getRawValues().getOrDefault(header, ""));
                    productMappedFieldByHeader.put(header, mapping.get(header));
                }
            }
            group.setProductRawValues(productRawValues);
            group.setProductMappedFieldByHeader(productMappedFieldByHeader);

            List<PreviewDataVariant> variants = new ArrayList<>();
            for (PreviewDataRow member : members) {
                PreviewDataVariant variant = new PreviewDataVariant();
                variant.setRowIndex(member.getRowIndex());
                variant.setImages(member.getImages().stream()
                    .filter(image -> !image.isPrimaryCandidate()).toList());
                Map<String, String> variantRawValues = new LinkedHashMap<>();
                Map<String, String> variantMappedFieldByHeader = new LinkedHashMap<>();
                for (String header : headers) {
                    if (!isProductLevelHeader(header, mapping)) {
                        variantRawValues.put(header, member.getRawValues().getOrDefault(header, ""));
                        variantMappedFieldByHeader.put(header, mapping.get(header));
                    }
                }
                variant.setRawValues(variantRawValues);
                variant.setMappedFieldByHeader(variantMappedFieldByHeader);
                variants.add(variant);
            }
            group.setVariants(variants);
            groups.add(group);
        }
        return groups;
    }

    private static void setPreviewProductIdentity(PreviewDataGroup group, Map<String, String> rawValues,
                                           Map<String, String> mapping) {
        Map<String, String> displayValues = new LinkedHashMap<>(rawValues);
        for (Map.Entry<String, String> entry : displayValues.entrySet()) {
            String fields = mapping.get(entry.getKey());
            if (entry.getValue() != null && ExcelHeaderMapping.mapsField(fields, "externalCode") && ExcelHeaderMapping.mapsField(fields, "productName")) {
                // 用空格表达复合列中的换行分隔，保留原单元格供清洗编辑。
                entry.setValue(entry.getValue().strip().replaceFirst("\\R", " "));
            }
        }
        String model = ExcelRowFields.resolveRowExternalCode(displayValues, mapping);
        String name = ExcelRowFields.resolveRowProductName(displayValues, mapping);
        group.setExternalCode(Objects.toString(model, ""));
        group.setProductName(Objects.equals(name, model) ? null : name);
    }

    static boolean isProductLevelHeader(String header, Map<String, String> mapping) {
        String field = mapping.get(header);
        if (!StringUtils.hasText(field)) {
            return false;
        }
        return List.of(field.split(",")).stream()
            .map(String::trim)
            .anyMatch(ExcelAiStandardFields.PRODUCT_LEVEL_FIELDS::contains);
    }
}
