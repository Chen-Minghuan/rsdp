package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.regex.Pattern;

/** 在统一录入的原表序号范围内识别规格厂号。原厂号仍用于逐行查重、供应商映射和报价。 */
final class EntryModelVariants {
    private static final Pattern SERIAL = Pattern.compile("(?i)序号|序號|项次|NO\\.?");
    private static final Pattern MODEL = Pattern.compile("(?i)([a-z]{1,6}[-_]?\\d{3,8})(\\d{2})");
    private static final String PREFIX = "__variantModelPrefix__";
    private static final String MATERIAL = "__variantMaterial__";

    private EntryModelVariants() {}

    static List<String> previewKeys(List<Map<String,String>> rows, Map<String,String> mapping,
                                    ExcelPhysicalLayout.PhysicalLayout layout) {
        var keys = ExcelRowRules.computeLogicalGroupKeys(rows, mapping);
        for (var row : rows) {
            row.remove(PREFIX);
            row.remove(MATERIAL);
        }
        if (layout == null) return keys;
        var serials = layout.orderedHeaders().stream()
            .filter(h -> SERIAL.matcher(h.replaceAll("\\s+", "")).matches()).toList();
        if (serials.size() != 1) return keys;
        String serial = serials.getFirst();
        var byPhysical = new TreeMap<Integer,Integer>();
        var counts = new HashMap<String,Integer>();
        for (int i = 0; i < rows.size(); i++) {
            byPhysical.put(ExcelRowRules.resolveDisplayRowIndex(rows.get(i), -1) - 1, i);
            counts.merge(keys.get(i), 1, Integer::sum);
        }
        for (var range : layout.mergedRangesByHeader().getOrDefault(serial, List.of())) {
            var indexes = byPhysical.subMap(range.startRow(), true, range.endRow(), true);
            if (indexes.size() < 2 || indexes.firstKey() != range.startRow()) continue;
            var first = rows.get(indexes.firstEntry().getValue());
            if (!Objects.toString(first.get(serial), "").strip().matches("\\d+")) continue;
            // 合并序号可能跨空白物理行，但不能越过分区、说明行或拆开原有的模块组。
            var candidates = new ArrayList<Integer>();
            for (int i : indexes.values()) {
                var row = rows.get(i);
                if (keys.get(i) == null || counts.get(keys.get(i)) != 1
                        || !first.containsKey("__entrySection__")
                        || !Objects.equals(first.get("__entrySection__"), row.get("__entrySection__"))
                        || !"single".equals(row.get("__entryRole__")) || row.containsKey("__entryHeaderChanged__")
                        || row != first && StringUtils.hasText(row.get(serial))) {
                    candidates.clear();
                    break;
                }
                candidates.add(i);
            }
            if (candidates.size() >= 2) combine(rows, mapping, keys, candidates, null);
        }
        return keys;
    }

    /** 只复核原表已识别的组。改成相同尺寸时保留组交给 Review，避免悄悄拆成多款。 */
    static List<String> revisedKeys(List<Map<String,String>> rows, Map<String,String> mapping,
                                    List<String> preview, EntryTaskRequest form, Set<Integer> executedSingles) {
        var keys = ExcelRowRules.computeLogicalGroupKeys(rows, mapping);
        if (rows.stream().noneMatch(row -> prefix(row) != null)) return keys;
        var counts = new HashMap<String,Integer>();
        for (var key : keys) counts.merge(key, 1, Integer::sum);
        record OriginalGroup(String key, String prefix) {}
        var candidates = new LinkedHashMap<OriginalGroup,List<Integer>>();
        var conflicts = new HashSet<OriginalGroup>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            String prefix = row.remove(PREFIX);
            row.remove(MATERIAL);
            if (i > 0 && row.containsKey("__join__") && keys.get(i) != null) {
                keys.set(i, keys.get(i - 1));
                continue;
            }
            if (prefix == null || keys.get(i) == null) continue;
            var group = new OriginalGroup(preview.get(i), prefix);
            // 改号撞到相邻规格时保留各行身份，交由原有的跨组厂号查重提示。
            if (counts.get(keys.get(i)) > 1) {
                keys.set(i, "MODEL-" + i);
                conflicts.add(group);
            }
            int n = ExcelRowRules.resolveDisplayRowIndex(row, -1);
            if (executedSingles.contains(n) || separate(form, n)) continue;
            candidates.computeIfAbsent(group, k -> new ArrayList<>()).add(i);
        }
        candidates.forEach((group, indexes) -> {
            if (indexes.size() >= 2 && !conflicts.contains(group))
                combine(rows, mapping, keys, indexes, group.prefix());
        });
        return keys;
    }

    private static boolean separate(EntryTaskRequest form, int n) {
        if (form == null) return false;
        if (form.references() != null && form.references().containsKey(n)) return true;
        var spec = form.specifications() == null ? null : form.specifications().get(n);
        return spec != null && (spec.pendingModel() || spec.missingModel() || spec.rowAction() != null
            || !"single".equals(spec.kind()));
    }

    private static void combine(List<Map<String,String>> rows, Map<String,String> mapping, List<String> keys,
                                List<Integer> indexes, String originalPrefix) {
        String prefix = null, name = null;
        var models = new HashSet<String>();
        var materials = new HashSet<String>();
        var specs = new HashSet<List<String>>();
        for (int i : indexes) {
            var row = rows.get(i);
            String code = Objects.toString(ExcelRowFields.resolveRowExternalCode(row, mapping), "").strip();
            String current = ExcelRowFields.resolveRowProductName(row, mapping);
            var match = MODEL.matcher(code);
            if (!match.matches() || !models.add(code) || !StringUtils.hasText(current)
                    || originalPrefix != null && !originalPrefix.equals(match.group(1))
                    || prefix != null && (!prefix.equals(match.group(1)) || !name.equals(current))) return;
            prefix = match.group(1);
            name = current;
            String material = material(row, mapping);
            materials.add(material);
            if (originalPrefix != null) continue;
            String dimensions = ExcelRowRules.getMappedCellValue(row, mapping, "dimensions");
            if (!StringUtils.hasText(dimensions) || !specs.add(Arrays.asList(dimensions.strip(), material,
                    ExcelRowRules.getMappedCellValue(row, mapping, "materialCode"),
                    ExcelRowRules.getMappedCellValue(row, mapping, "colorCode")))) return;
        }
        for (int i : indexes) {
            var row = rows.get(i);
            keys.set(i, keys.get(indexes.getFirst()));
            row.put(PREFIX, prefix);
            // 同尺寸不同材质的款，沿用已有的规格配置维度，避免价格档或默认材质掩盖实际差异。
            if (materials.size() > 1 && StringUtils.hasText(material(row, mapping)))
                row.put(MATERIAL, material(row, mapping));
        }
    }

    private static String material(Map<String,String> row, Map<String,String> mapping) {
        return Objects.toString(ExcelRowRules.getMappedCellValue(row, mapping, "materialTags"), "").strip();
    }

    static String prefix(Map<String,String> row) {
        return row.get(PREFIX);
    }

    static String finish(Map<String,String> row, EntryTaskRequest.Specification spec) {
        if (spec != null && spec.finish() != null) return spec.finish();
        return row.containsKey(MATERIAL) ? row.get(MATERIAL) : EntryAttributes.finish(row);
    }

    /** 厂号尾码不参与变体唯一键。原表不同写法换算后可能仍是同一规格，必须在预检前指出。 */
    static final class Review {
        private final Map<List<String>,Integer> owners = new HashMap<>();
        private final Set<String> names = new HashSet<>();

        void check(Map<String,String> row, Map<String,String> mapping, EntryTaskRequest.Specification spec,
                   EntryDimensions sizes, int number, Set<String> issues) {
            if (prefix(row) == null) return;
            if (!StringUtils.hasText(ExcelRowRules.getMappedCellValue(row,mapping,"dimensions")))
                issues.add("第 " + number + " 行缺少同款规格尺寸，请补充尺寸或独立建档");
            if (spec != null && StringUtils.hasText(spec.name())) names.add(spec.name().strip());
            if (names.size() > 1) issues.add("同款各行的入库名称不同，请统一名称或独立建档");
            String label = EntryVariantPlan.structureLabel(spec, EntryAttributes.structure(row, mapping), finish(row, spec));
            for (var size : sizes.products()) {
                var key = Arrays.asList(size == null ? ExcelRowRules.getMappedCellValue(row,mapping,"sizeCode") : size.sizeText(),
                    ExcelRowRules.getMappedCellValue(row,mapping,"colorCode"),
                    ExcelRowRules.getMappedCellValue(row,mapping,"materialCode"), label,
                    spec == null ? "" : Objects.toString(spec.direction(), "").strip());
                Integer owner = owners.putIfAbsent(key, number);
                if (owner != null && owner != number)
                    issues.add("第 " + number + " 行与第 " + owner + " 行厂号不同但规格相同，请核对尺寸、材质或独立建档");
            }
        }
    }

    static void checkDistinct(Map<String,String> row, Set<String> groupVariants, Set<String> variants, int number) {
        if (prefix(row) == null) return;
        for (String variant : variants) {
            if (!groupVariants.add(variant))
                throw new BusinessException("第 " + number + " 行不同厂号对应同一规格，请核对尺寸、材质或独立建档");
        }
    }
}
