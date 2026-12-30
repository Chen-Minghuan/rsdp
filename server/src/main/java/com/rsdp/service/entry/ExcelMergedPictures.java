package com.rsdp.service.entry;

import com.rsdp.service.entry.ExcelPhysicalLayout.PhysicalLayout;
import com.rsdp.service.entry.ExcelWorkbookReader.IndexedRow;
import com.rsdp.util.ExcelHeaderNormalizer;
import com.rsdp.util.ExcelImageExtractor.EmbeddedImage;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** 按原表中明确合并的商品图或色板格补图。布局只缓存行列和核对原因，不缓存单元格内容或图片。 */
final class ExcelMergedPictures {
    private static final Pattern PRODUCT_PHOTO = Pattern.compile(
        "(?i)^(?:商品|产品|款式|实物|product|item)?(?:主图|图片|图样|照片|图|image|picture|photo)s?$");
    private static final Pattern MODEL = Pattern.compile(
        "(?i)^(?:产品|商品|工厂|厂家|外部|厂内)?(?:编号|编码|型号|货号|款号|model|itemno\\.?)$");
    private static final Pattern SWATCH = Pattern.compile(
        "(?i)(?:(?:木色|木质颜色|木皮色|(?:木色|颜色|饰面|面料|材质)?(?:色板|色卡|色样|样板)|饰面|(?:colou?r)?swatch)"
            + "(?:参考)?(?:图片|照片|图样|图|images?|photos?)?|颜色(?:图片|照片|图样|图))");
    private static final Pattern SWATCH_CODE = Pattern.compile(
        "(?i)(?:色板|色卡|木色|颜色)(?:编号|编码|代码|号)?|色号|colou?rcode");

    private ExcelMergedPictures() {}

    /** 仅按原始表头的明确用途识别色板图，排除价格、混合商品图和链接列。 */
    static boolean isSwatchHeader(String header) {
        if (!StringUtils.hasText(header) || ExcelHeaderMapping.isUrlBearingHeader(header)) return false;
        String label = header.replaceAll("\\s+", "").replaceFirst("#\\d+$", "");
        return SWATCH.matcher(label).matches() || SWATCH.matcher(ExcelHeaderNormalizer.clean(label)).matches();
    }

    /** 色板文字列提供同一组内的色号依据，和色板图片按同一规则核对。 */
    static boolean isSwatchCodeHeader(String header) {
        if (!StringUtils.hasText(header) || ExcelHeaderMapping.isUrlBearingHeader(header)) return false;
        String label = ExcelHeaderNormalizer.clean(header.replaceFirst("#\\d+$", "")).replaceAll("\\s+", "");
        return SWATCH_CODE.matcher(label).matches();
    }

    /** 均为从零开始的物理行列。只给有独立型号的行补图，不把说明行和报价续行变成商品。 */
    record Block(int column, int first, int last, List<Integer> models, String issue) {}

    static List<Block> blocks(List<CellRangeAddress> regions, Map<Integer, String> headers,
                              List<IndexedRow> data, Set<Integer> imageColumns, Set<Integer> swatchColumns) {
        if ((imageColumns.isEmpty() && swatchColumns.isEmpty()) || regions.isEmpty() || data.isEmpty()) return List.of();
        var columns = new HashSet<>(swatchColumns);
        var swatchCodes = new HashSet<Integer>();
        var mapping = new LinkedHashMap<String, String>();
        headers.forEach((column, header) -> {
            if (!StringUtils.hasText(header)) return;
            String label = ExcelHeaderNormalizer.clean(header).replaceAll("\\s+", "");
            if (isSwatchCodeHeader(header)) swatchCodes.add(column);
            if (imageColumns.contains(column) && !ExcelHeaderMapping.isUrlBearingHeader(header)
                    && PRODUCT_PHOTO.matcher(label).matches()) columns.add(column);
            // 仅信任原表的商品标识。色板编号、材质名称等不能提供型号或品类证据。
            if (MODEL.matcher(label).matches()) mapping.put(header, "externalCode");
            else if (label.matches("型号[/、+]?品名|品名[/、+]?型号")) mapping.put(header, "externalCode,productName");
            else if (label.matches("(?i)(产品|商品)?(名称|品名|名)|(product|item)?name")) mapping.put(header, "productName");
            else if (label.matches("(?i)(产品|商品)?(类别|品类|分类|category)")) mapping.put(header, "categoryCode");
        });
        if (columns.isEmpty()) return List.of();
        var rows = new TreeMap<Integer, IndexedRow>();
        for (var row : data) rows.put(row.physicalRowIndex(), row);
        var inherited = mergedLabels(regions, headers, mapping, rows);
        var blocks = new ArrayList<Block>();
        for (var region : regions) {
            int column = region.getFirstColumn(), first = region.getFirstRow(), last = region.getLastRow();
            if (column != region.getLastColumn() || !columns.contains(column) || first >= last
                    || first < rows.firstKey()) continue;
            var members = rows.subMap(first, true, last, true).values();
            // 即使品名一致，不同色号也不能相互借用色板。多色组合共用一个原文时保留全套色板。
            if (swatchColumns.contains(column) && swatchCodes.stream().anyMatch(c ->
                    members.stream().map(r -> r.values().get(c)).filter(StringUtils::hasText)
                        .map(String::strip).distinct().limit(2).count() > 1)) continue;
            var models = new LinkedHashMap<Integer, String>();
            var names = new HashSet<String>();
            var categories = new HashSet<String>();
            boolean repeatedHeader = false;
            boolean allNamed = true, allCategorized = true;
            for (var member : members) {
                var row = ExcelSheetLayout.convertRowToKeyMap(member.values(), headers);
                if (ExcelSheetLayout.isRepeatedHeaderRow(row)) {
                    repeatedHeader = true;
                    break;
                }
                inherited.getOrDefault(member.physicalRowIndex(), Map.of()).forEach((header, value) -> {
                    if (!StringUtils.hasText(row.get(header))) row.put(header, value);
                });
                String model = ExcelRowFields.resolveRowExternalCode(row, mapping);
                String name = ExcelRowFields.resolveRowProductName(row, mapping);
                String category = ExcelRowRules.getMappedCellValue(row, mapping, "categoryCode");
                if (StringUtils.hasText(model)) {
                    models.put(member.physicalRowIndex(), model.strip());
                    allNamed &= StringUtils.hasText(name);
                    allCategorized &= StringUtils.hasText(category);
                }
                if (StringUtils.hasText(name)) names.add(name.strip());
                if (StringUtils.hasText(category)) categories.add(category.strip());
            }
            // 同一个型号的模块和跳过行已有款图选择流程，保留原来的归属及核对规则。
            if (repeatedHeader || new HashSet<>(models.values()).size() < 2) continue;
            String issue = null;
            if (names.size() > 1 || categories.size() > 1) issue = "合并区域内的品名或品类不同";
            else if (!allNamed && !allCategorized) issue = "缺少可核对的品名或品类";
            blocks.add(new Block(column, first, last, List.copyOf(models.keySet()), issue));
        }
        return List.copyOf(blocks);
    }

    /** 只继承同一纵向合并格的品名或品类。图片合并本身不能证明空白行的商品类型相同。 */
    private static Map<Integer, Map<String, String>> mergedLabels(List<CellRangeAddress> regions,
            Map<Integer, String> headers, Map<String, String> mapping, TreeMap<Integer, IndexedRow> rows) {
        var inherited = new HashMap<Integer, Map<String, String>>();
        for (var region : regions) {
            int column = region.getFirstColumn();
            if (column != region.getLastColumn() || region.getFirstRow() >= region.getLastRow()) continue;
            String header = headers.get(column);
            String field = mapping.get(header);
            if (!"productName".equals(field) && !"categoryCode".equals(field)) continue;
            var anchor = rows.get(region.getFirstRow());
            if (anchor == null) continue;
            String value = anchor.values().get(column);
            if (!StringUtils.hasText(value)) continue;
            for (int row : rows.subMap(region.getFirstRow(), false, region.getLastRow(), true).keySet()) {
                inherited.computeIfAbsent(row, ignored -> new HashMap<>()).put(header, value);
            }
        }
        return inherited;
    }

    /** 仅追加缺失的图片，原行图片保留原键。返回需核对商品主图的 Excel 行号（从 1 开始）。 */
    static Map<Integer, String> apply(Map<String, List<EmbeddedImage>> images, int sheet, PhysicalLayout layout) {
        if (layout == null || layout.photoBlocks().isEmpty() || images.isEmpty()) return Map.of();
        var originals = new TreeMap<Integer, List<EmbeddedImage>>();
        var swatches = new TreeMap<Integer, List<EmbeddedImage>>();
        for (var row : images.values()) {
            for (var image : row) {
                if (image.sheetIndex() != sheet) continue;
                if (layout.imageColumns().contains(image.colIndex())) {
                    originals.computeIfAbsent(image.rowIndex(), ignored -> new ArrayList<>()).add(image);
                } else if (layout.swatchColumns().contains(image.colIndex())) {
                    swatches.computeIfAbsent(image.rowIndex(), ignored -> new ArrayList<>()).add(image);
                }
            }
        }
        var hints = new HashMap<Integer, String>();
        var pending = new HashMap<Integer, EmbeddedImage>();
        for (Block block : layout.photoBlocks()) {
            if (layout.swatchColumns().contains(block.column())) {
                if (block.issue() == null) shareSwatches(images, sheet, block, swatches);
                continue;
            }
            var within = originals.subMap(block.first(), true, block.last(), true);
            var matches = within.values().stream().flatMap(List::stream)
                .filter(image -> image.colIndex() == block.column()).toList();
            if (matches.isEmpty()) continue;
            // 浮动图落在多行时，提取器对每个覆盖行复用同一个 byte[]。优先用有型号的行标注来源。
            var source = matches.stream().filter(img -> block.models().contains(img.rowIndex()))
                .findFirst().orElse(matches.getFirst());
            String issue = block.issue();
            if (within.values().stream().flatMap(List::stream)
                    .anyMatch(img -> img.colIndex() != block.column() || img.bytes() != source.bytes())) {
                issue = "合并区域内有多张商品图";
            } else if (overlaps(originals.get(block.first() - 1), source)
                    || overlaps(originals.get(block.last() + 1), source)) {
                issue = "商品图跨出了合并区域";
            }
            for (int row : block.models()) {
                if (originals.containsKey(row)) continue;
                if (issue != null) {
                    hints.put(row + 1, issue + "，请核对原表第 " + (block.first() + 1) + "–" + (block.last() + 1) + " 行");
                } else if (pending.putIfAbsent(row, source) != null) {
                    hints.put(row + 1, "有多个合并图片列可供选择，请核对原表第 " + (row + 1) + " 行");
                }
            }
        }
        // 多个图片列可能部分重叠。按原始锚点检查完所有区域后，才补入唯一、无冲突的候选。
        pending.forEach((row, source) -> {
            if (!hints.containsKey(row + 1)) {
                images.computeIfAbsent(sheet + "," + row, ignored -> new ArrayList<>()).add(source);
            }
        });
        return hints;
    }

    /** 同一合并色板格可有多张图。按内容去重复用，浮图跨界时保留原锚点并停止扩散。 */
    private static void shareSwatches(Map<String, List<EmbeddedImage>> images, int sheet, Block block,
                                      TreeMap<Integer, List<EmbeddedImage>> swatches) {
        var sources = new LinkedHashMap<String, EmbeddedImage>();
        var hashes = new IdentityHashMap<byte[], String>();
        for (var row : swatches.subMap(block.first(), true, block.last(), true).values()) {
            for (var image : row) {
                if (image.colIndex() != block.column() || hashes.containsKey(image.bytes())) continue;
                if (overlaps(swatches.get(block.first() - 1), image)
                        || overlaps(swatches.get(block.last() + 1), image)) return;
                var hash = ExcelPreviewImages.contentHash(image.bytes());
                hashes.put(image.bytes(), hash);
                sources.putIfAbsent(hash, image);
            }
        }
        if (sources.isEmpty()) return;
        for (int row : block.models()) {
            var target = images.computeIfAbsent(sheet + "," + row, ignored -> new ArrayList<>());
            var present = new HashSet<String>();
            for (var image : target) {
                if (hashes.containsKey(image.bytes())) present.add(hashes.get(image.bytes()));
            }
            sources.forEach((hash, image) -> {
                if (!present.contains(hash)) target.add(image);
            });
        }
    }

    private static boolean overlaps(List<EmbeddedImage> images, EmbeddedImage source) {
        return images != null && images.stream().anyMatch(img -> img.bytes() == source.bytes());
    }
}
