package com.rsdp.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.util.SixDimTags;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

/** All input channels use the same category, active option and combination checks. */
@Service
@RequiredArgsConstructor
public class SixDimSelectionService {
    private final DictResolverService resolver;
    private final KnowledgeProductTypeService productTypes;
    private final ObjectMapper mapper;

    // Only equivalents belong here. A former combined tag is never evidence of every component.
    static final Map<String, String> EQUIVALENTS = Map.of(
        "C:PD-合页铰接", "PD-片间铰链",
        "F:PD-声学吸音", "PD-吸声",
        "D:DT-落地箱式", "DT-落地箱体"
    );
    static final Set<String> LEGACY_OFFICE_CATEGORIES = Set.of(
        "OF-办公椅", "OF-职员桌", "OF-屏风工位", "OF-文件柜", "OF-会议桌", "OF-班台",
        "OF-主管桌", "OF-培训折叠桌", "OF-洽谈桌", "OF-升降桌", "OF-其他");
    private static final Set<String> EXCLUSIVE = Set.of("无功能", "无功能件", "无明显功能", "无装饰");
    private static final Set<String> SOFT = Set.of("光面软包", "分块面包块", "局部软包", "饱满蓬松软包",
        "薄垫紧凑软包", "厚软包", "薄垫", "拉扣", "绗缝", "褶皱/抽褶", "软包坐垫");
    private static final Set<String> NO_BACK = Set.of("无靠背", "无背座面");
    private static final Set<String> BACK = Set.of("一体注塑壳背", "低围背", "高围背", "分档躺背", "可调高背",
        "圆弧半围背", "张拉网背", "薄壳背", "连体座背", "一体长靠", "头靠翻起", "一体壳背", "低腰靠",
        "可拆背", "可翻背", "分段靠包", "靠包可移动", "分体腰背", "独立背板", "头颈分段背");

    /** Resolve new input to canonical codes, keeping untouched historical values readable and editable. */
    public Map<String,List<String>> validate(RspuMaster product, Map<String,?> fields, boolean typeChanged) {
        if (fields == null) return null;
        var old = SixDimTags.read(product.getSixDimTags());
        // E shares the same dictionary across product types. A type change rechecks only type-specific dimensions.
        if (typeChanged) old.keySet().retainAll(Set.of("E"));
        return select(product, SixDimTags.input(fields), old);
    }

    /** 兼容只提供有序标签的调用方。没有逐维依据标记的合法候选按推测处理。 */
    public Map<String,List<String>> suggestions(RspuMaster product, Map<String,List<String>> fields) {
        AiLabels labels = new AiLabels();
        labels.setSixDimTags(fields);
        return predict(product, labels).tags();
    }

    record Prediction(Map<String,List<String>> tags, Map<String,String> certainty) {}
    private static final List<String> AXES = List.of("A", "B", "C", "D", "E", "F");

    // 主选按证据强弱排序。B 与 F 证据相同时先保留可见结构，备选永不挤掉已通过的主选。
    Prediction predict(RspuMaster product, AiLabels labels) {
        String category = product.getCategoryCode();
        var scope = scope(category, product.getProductTypeCode());
        var primary = SixDimTags.normalize(labels.getSixDimTags());
        var levels = labels.getSixDimCertainty();
        Map<String,List<String>> tags = new LinkedHashMap<>();
        Map<String,String> certainty = new LinkedHashMap<>();
        for (String dim : AXES) certainty.put(dim, "unknown");
        var order = AXES.stream().sorted(Comparator.comparing(dim -> !"clear".equals(levels.get(dim)))).toList();
        for (boolean fallback : List.of(false, true)) {
            var candidates = fallback ? labels.getSixDimAlternatives() : primary;
            for (String dim : order) {
                if (tags.containsKey(dim) || "unknown".equals(levels.get(dim))) continue;
                boolean clear = !fallback && "clear".equals(levels.get(dim));
                List<String> chosen = new ArrayList<>();
                for (String raw : candidates.getOrDefault(dim, List.of())) {
                    String alias = EQUIVALENTS.getOrDefault(dim + ":" + raw, raw);
                    String code = "E".equals(dim) && alias.contains("=") ? resolver.resolveAiMaterial(alias)
                        : resolver.resolveSixDimCode(dim, category, alias);
                    if (!scope.accepts(dim, code)) {
                        clear = false;
                        continue;
                    }
                    if (chosen.contains(code)) continue;
                    if (conflicts(dim, code, chosen, tags, scope.singleOutline())) {
                        clear = false;
                        continue;
                    }
                    chosen.add(code);
                    if (fallback) break;
                }
                if (!chosen.isEmpty()) {
                    tags.put(dim, List.copyOf(chosen));
                    certainty.put(dim, clear ? "clear" : "inferred");
                }
            }
        }
        return new Prediction(tags, certainty);
    }

    private static boolean conflicts(String dim, String code, List<String> chosen,
                                     Map<String,List<String>> tags, boolean singleOutline) {
        if (singleOutline && dim.equals("A") && !chosen.isEmpty()) return true;
        String name = suffix(code);
        for (String previous : chosen) {
            if (excludes(dim, name, suffix(previous)) || excludes(dim, suffix(previous), name)) return true;
        }
        return switch (dim) {
            case "B" -> tags.getOrDefault("F", List.of()).stream().anyMatch(f -> seatConflict(name, suffix(f)));
            case "F" -> tags.getOrDefault("B", List.of()).stream().anyMatch(b -> seatConflict(suffix(b), name));
            default -> false;
        };
    }

    private static String suffix(String code) {
        return code.substring(code.indexOf('-') + 1);
    }

    private record Scope(Map<String,Set<String>> allowed, boolean singleOutline) {
        boolean accepts(String dim, String code) {
            return code != null && !("A".equals(dim) && LEGACY_OFFICE_CATEGORIES.contains(code))
                && (!allowed.containsKey(dim) || allowed.get(dim).contains(code));
        }
    }

    private Scope scope(String category, String type) {
        Map<String,Set<String>> allowed = new HashMap<>();
        boolean singleOutline = false;
        if (type != null && !type.isBlank()) {
            for (var profile : productTypes.listProfiles(category, type)) {
                try {
                    var axes = mapper.readTree(profile.dims());
                    singleOutline |= axes.path("A").path("maxSelections").asInt() == 1;
                    for (String dim : List.of("A","B","C","D","F")) {
                        var codes = allowed.computeIfAbsent(dim, k -> new HashSet<>());
                        axes.path(dim).path("optionCodes").forEach(node -> codes.add(node.asText()));
                    }
                } catch (JsonProcessingException e) {
                    throw new BusinessException("二级品类词表格式错误，请检查 " + type);
                }
            }
        }
        return new Scope(allowed, singleOutline);
    }

    private Map<String,List<String>> select(RspuMaster product, Map<String,List<String>> input,
                                            Map<String,List<String>> old) {
        if (input.isEmpty()) return input;
        String category = product.getCategoryCode();
        var scope = scope(category, product.getProductTypeCode());
        Map<String,List<String>> result = new LinkedHashMap<>();
        for (var entry : input.entrySet()) {
            String dim = entry.getKey();
            List<String> previous = old.getOrDefault(dim, List.of());
            if (previous.containsAll(entry.getValue())) {
                result.put(dim, entry.getValue());
                continue;
            }
            // Keys are canonical for comparisons. The value preserves a historical spelling on an unchanged item.
            Map<String,String> values = new LinkedHashMap<>();
            Set<String> added = new HashSet<>();
            Set<String> retained = new HashSet<>();
            for (String raw : entry.getValue()) {
                boolean unchanged = previous.contains(raw);
                String alias = EQUIVALENTS.getOrDefault(dim + ":" + raw, raw);
                String code = resolver.resolveSixDimCode(dim, category, alias);
                if (!unchanged && !scope.accepts(dim, code)) {
                    String why = code == null ? ("E".equals(dim) ? "材质或面料未识别或重名，请使用 material:编码 或 fabric:编码"
                        : "未找到该品类的启用词条") : "不在当前类型的适用词表内";
                    throw new BusinessException(dim + " 维「" + raw + "」" + why);
                }
                String key = code == null ? raw : code;
                if (unchanged) {
                    values.put(key, raw);
                    retained.add(key);
                }
                else if (values.putIfAbsent(key, code) == null) added.add(key);
            }
            added.removeAll(retained);
            if ("A".equals(dim) && scope.singleOutline() && values.size() > 1 && !added.isEmpty()) {
                throw new BusinessException("该产品类型只允许一个主轮廓");
            }
            var codes = List.copyOf(values.keySet());
            for (int i = 0; i < codes.size(); i++) {
                for (int j = i + 1; j < codes.size(); j++) {
                    String a = codes.get(i), b = codes.get(j);
                    if (!added.contains(a) && !added.contains(b)) continue;
                    String x = suffix(a), y = suffix(b);
                    if (excludes(dim, x, y) || excludes(dim, y, x)) {
                        throw new BusinessException(dim + " 维「" + x + "」与「" + y + "」不能同时选择");
                    }
                }
            }
            result.put(dim, List.copyOf(values.values()));
        }
        checkSeatConflicts(category, result, old);
        return result;
    }

    private void checkSeatConflicts(String category, Map<String,List<String>> tags, Map<String,List<String>> old) {
        List<String> backs = tags.getOrDefault("B", List.of()), features = tags.getOrDefault("F", List.of());
        if (backs.isEmpty() || features.isEmpty()) return;
        for (String back : backs) {
            for (String feature : features) {
                if (old.getOrDefault("B", List.of()).contains(back) && old.getOrDefault("F", List.of()).contains(feature)) continue;
                String shape = conflictName("B", category, back);
                String name = conflictName("F", category, feature);
                if (seatConflict(shape, name)) {
                    throw new BusinessException("B 维「" + shape + "」与 F 维「" + name + "」不能同时选择");
                }
            }
        }
    }

    private static boolean seatConflict(String shape, String name) {
        return (NO_BACK.contains(shape) && Set.of("椅背升降","靠背后仰","后仰悬停","腰靠随动","头枕调节").contains(name))
            || (shape.equals("全软包") && name.equals("无软包"));
    }

    private String conflictName(String dim, String category, String value) {
        String code = value.startsWith(category + "-") ? value : resolver.resolveSixDimCode(dim, category, value);
        return code == null ? value : code.substring(code.indexOf('-') + 1);
    }

    private static boolean excludes(String dim, String a, String b) {
        if ("E".equals(dim)) return false;
        if (a.equals("其他") || a.equals("异形/其他")) return true;
        return switch (dim) {
            case "B" -> (NO_BACK.contains(a) && (b.contains("靠背") || BACK.contains(b)))
                || (a.equals("无床头") && (b.contains("床头") || b.equals("折耳靠包") || b.equals("软包大靠包")))
                || a.equals("无框") && b.contains("框");
            case "C" -> (a.equals("无扶手") && b.contains("扶手"))
                || (a.equals("无拉手") && b.contains("拉手"))
                || (a.equals("无固定侧柜") && Set.of("承重落地副柜","非承重侧柜","副柜侧柜").contains(b))
                || a.equals("无连接单片") || a.equals("无明显侧件");
            case "F" -> EXCLUSIVE.contains(a) || (a.equals("无软包") && SOFT.contains(b))
                || (a.equals("无储物") && Set.of("上掀储物","气压上掀储物","床体抽屉").contains(b))
                || (a.equals("固定式") && Set.of("伸缩式","单端加长","双端加长","折叠式","折起贴墙","折页展开","旋转展开").contains(b))
                || (a.equals("全遮光") && Set.of("普通遮光","高遮光","透光不透人").contains(b));
            default -> false;
        };
    }
}
