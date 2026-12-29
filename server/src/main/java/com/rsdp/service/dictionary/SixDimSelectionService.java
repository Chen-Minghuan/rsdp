package com.rsdp.service.dictionary;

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
    public static final Map<String, String> EQUIVALENTS = Map.of(
        "C:PD-合页铰接", "PD-片间铰链",
        "F:PD-声学吸音", "PD-吸声",
        "D:DT-落地箱式", "DT-落地箱体"
    );
    public static final Set<String> LEGACY_OFFICE_CATEGORIES = Set.of(
        "OF-办公椅", "OF-职员桌", "OF-屏风工位", "OF-文件柜", "OF-会议桌", "OF-班台",
        "OF-主管桌", "OF-培训折叠桌", "OF-洽谈桌", "OF-升降桌", "OF-其他");
    private static final Set<String> EXCLUSIVE = Set.of("无功能", "无功能件", "无明显功能", "无装饰");
    private static final Set<String> LIGHT_FUNCTIONS = Set.of(
        "LT-调光", "LT-可转向", "LT-可调焦", "LT-可充电", "LT-应急供电", "LT-模块更换",
        "LT-可调吊长", "LT-低压轨道供电", "LT-感应亮灭", "LT-色温可调", "LT-按标记裁剪", "LT-脱离外接电源照明");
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

    public record Prediction(Map<String,List<String>> tags, Map<String,String> certainty, String warning,
                             Set<String> conflicts) {
        /** 兼容没有逐维冲突记录的识别结果。 */
        public Prediction(Map<String,List<String>> tags, Map<String,String> certainty, String warning) {
            this(tags, certainty, warning, Set.of());
        }
    }
    private static final List<String> AXES = List.of("A", "B", "C", "D", "E", "F");
    private static final Set<String> MULTI_PANEL = Set.of(
        "PD-双片折屏", "PD-三片折屏", "PD-多片折屏", "PD-折叠串片");
    private static final Set<String> BETWEEN_PANELS = Set.of(
        "PD-片间铰链", "PD-隐藏连接", "PD-金属连接杆", "PD-绳索/吊线连接", "PD-片间密封条");
    private static final String SINGLE_PANEL = "PD-无连接单片";
    private static final Set<String> AMBIGUOUS_PANEL_TERMS = Set.of("直立隔断", "独立屏", "单片无铰");

    // 主档没有部件或配置归属。仅提示核实，保留原始值及现有保存规则。
    /** 检查款式六维标注是否需要人工复核。 */
    public String reviewWarning(RspuMaster product) {
        String category = product.getCategoryCode();
        if (!"PD".equals(category) && !"DK".equals(category) && !"OF".equals(category)) return null;
        var tags = SixDimTags.read(product.getSixDimTags());
        var dims = switch (category) {
            case "DK" -> List.of("C", "D");
            case "OF" -> List.of("D");
            default -> List.of("A", "C");
        };
        if (!tags.keySet().containsAll(dims) || ("OF".equals(category) && tags.get("D").size() < 2)) return null;
        for (String dim : dims) {
            tags.put(dim, tags.get(dim).stream().map(raw -> {
                String alias = EQUIVALENTS.getOrDefault(dim + ":" + raw, raw);
                return alias.startsWith(category + "-") ? alias : resolver.resolveSixDimCode(dim, category, alias);
            }).filter(Objects::nonNull).toList());
        }
        if (!"PD".equals(category)) return configurationWarning(category, tags);
        for (String shape : tags.get("A")) {
            String warning = partitionWarning("A", shape, tags);
            if (warning != null) return warning;
        }
        return null;
    }

    private static String configurationWarning(String category, Map<String,List<String>> tags) {
        var bases = tags.getOrDefault("D", List.of());
        if ("DK".equals(category) && bases.contains("DK-板式落地侧板")
                && tags.getOrDefault("C", List.of()).contains("DK-无明显侧件")) {
            return "C「无明显侧件」和 D「板式落地侧板」同时出现。请核对同一规格的侧板是否落地承重。";
        }
        if ("OF".equals(category) && bases.contains("OF-三脚") && bases.contains("OF-五星滚轮")) {
            return "D「三脚」和「五星滚轮」同时出现。请核对底架支脚数及末端轮组，不同底架版本请分开核实。";
        }
        return null;
    }

    private static String partitionWarning(String dim, String code, Map<String,List<String>> tags) {
        if (!dim.equals("A") && !dim.equals("C")) return null;
        boolean outline = dim.equals("A");
        for (String other : tags.getOrDefault(outline ? "C" : "A", List.of())) {
            String a = outline ? code : other, c = outline ? other : code;
            if ((MULTI_PANEL.contains(a) && c.equals(SINGLE_PANEL))
                    || (a.equals("PD-单片直立") && BETWEEN_PANELS.contains(c))) {
                return "同一屏体的 A「" + suffix(a) + "」与 C「" + suffix(c)
                    + "」矛盾。请核对片数和连接对象，套装或多配置请分别核实。";
            }
        }
        return null;
    }

    private record Candidate(String code, boolean ambiguous) {}

    private Candidate resolveCandidate(String category, String dim, String raw) {
        String alias = EQUIVALENTS.getOrDefault(dim + ":" + raw, raw);
        String code = "E".equals(dim) && alias.contains("=") ? resolver.resolveAiMaterial(alias)
            : resolver.resolveSixDimCode(dim, category, alias);
        boolean panel = ("A".equals(dim) && "PD-单片直立".equals(code))
            || ("C".equals(dim) && SINGLE_PANEL.equals(code));
        return new Candidate(code, panel && AMBIGUOUS_PANEL_TERMS.contains(raw.replaceAll("(?U)\\s+", "")));
    }

    // 在类型过滤前检查同一批主选或备选。超范围不能反过来成为另一项成立的证据。
    private static boolean mixedPanelConnections(List<Candidate> candidates) {
        boolean single = false, connection = false;
        for (var item : candidates) {
            if (SINGLE_PANEL.equals(item.code())) single = true;
            else if (item.code() != null) connection = true;
        }
        return single && connection;
    }

    // 主选按证据强弱排序。B 与 F 证据相同时先保留可见结构，备选永不挤掉已通过的主选。
    /** 根据品类规则生成六维候选、置信度与复核提示。 */
    public Prediction predict(RspuMaster product, AiLabels labels) {
        String category = product.getCategoryCode();
        var scope = scope(category, product.getProductTypeCode());
        var primary = SixDimTags.normalize(labels.getSixDimTags());
        var levels = labels.getSixDimCertainty();
        Map<String,List<String>> tags = new LinkedHashMap<>();
        Map<String,String> certainty = new LinkedHashMap<>();
        Set<String> needsReview = new HashSet<>();
        Set<String> conflicts = new LinkedHashSet<>();
        String warning = null;
        for (String dim : AXES) certainty.put(dim, "unknown");
        var order = AXES.stream().sorted(Comparator.comparing(dim -> !"clear".equals(levels.get(dim)))).toList();
        for (boolean fallback : List.of(false, true)) {
            var candidates = fallback ? labels.getSixDimAlternatives() : primary;
            for (String dim : order) {
                if (tags.containsKey(dim) || needsReview.contains(dim) || "unknown".equals(levels.get(dim))) continue;
                var rawTerms = candidates.getOrDefault(dim, List.of());
                if (rawTerms.isEmpty()) continue;
                var resolved = rawTerms.stream().map(raw -> resolveCandidate(category, dim, raw)).toList();
                // 有冲突时不能按返回顺序取第一项，也不能由类型过滤或备选决定实物结构。
                var codes = resolved.stream().map(Candidate::code).filter(Objects::nonNull).distinct().toList();
                if (StructureConflicts.ambiguous(dim, codes)) {
                    needsReview.add(dim);
                    if (warning == null) warning = dim + " 维结构候选相互矛盾，请对照同一规格的侧面或底部结构。";
                    continue;
                }
                boolean clear = !fallback && "clear".equals(levels.get(dim));
                boolean mixed = "PD".equals(category) && "C".equals(dim) && mixedPanelConnections(resolved);
                boolean multi = mixed && tags.getOrDefault("A", List.of()).stream().anyMatch(MULTI_PANEL::contains);
                // 已有多片轮廓时由下方跨维规则排除单片否定，保留独立接口和具体的矛盾提示。
                if (mixed && !multi) {
                    needsReview.add(dim);
                    if (warning == null) warning = "C「无连接单片」与连接候选冲突。请核对同一片组的片数、连接对象和交付配置。";
                    continue;
                }
                if (multi) {
                    conflicts.add("A");
                    needsReview.add(dim);
                    if (warning == null) warning = partitionWarning(dim, SINGLE_PANEL, tags);
                    if (clear) certainty.put("A", "inferred");
                    clear = false;
                } else if (resolved.stream().anyMatch(Candidate::ambiguous)) {
                    needsReview.add(dim);
                    clear = false;
                    if (warning == null) warning = "隔断称呼不足以确定片数和连接关系，请按同一交付配置核对。";
                }
                List<String> chosen = new ArrayList<>();
                for (var item : resolved) {
                    String code = item.code();
                    if (multi && SINGLE_PANEL.equals(code)) continue;
                    if (!scope.accepts(dim, code)) {
                        clear = false;
                        continue;
                    }
                    if (chosen.contains(code)) continue;
                    // 主选先于备选、明确先于推测。同级按 A 在前，降低置信度并提示人工核对。
                    // 在加入 chosen 之前过滤，避免被丢弃的否定项再排斥后续合法宿主接口。
                    if ("PD".equals(category)) {
                        String conflict = partitionWarning(dim, code, tags);
                        if (conflict != null) {
                            conflicts.addAll(List.of("A", "C"));
                            if (warning == null) warning = conflict;
                            if (!fallback && dim.equals("C") && "clear".equals(levels.get("C"))) {
                                certainty.put("A", "inferred");
                            }
                            clear = false;
                            continue;
                        }
                    }
                    if (item.ambiguous()) continue;
                    if (conflicts(dim, code, chosen, tags, scope.singleOutline())) {
                        clear = false;
                        continue;
                    }
                    chosen.add(code);
                    if (fallback) break;
                }
                if (!chosen.isEmpty()) {
                    tags.put(dim, List.copyOf(chosen));
                    String conflict = candidateWarning(category, dim, scope, chosen, resolved,
                        fallback ? List.of() : labels.getSixDimAlternatives().getOrDefault(dim, List.of()));
                    if (conflict != null) {
                        conflicts.add(dim);
                        warning = conflict;
                        clear = false;
                    }
                    certainty.put(dim, clear ? "clear" : "inferred");
                }
            }
        }
        String configuration = configurationWarning(category, tags);
        if (configuration != null) {
            conflicts.add("D");
            if ("DK".equals(category)) conflicts.add("C");
            certainty.put("D", "inferred");
            if ("DK".equals(category)) certainty.put("C", "inferred");
            warning = warning == null ? configuration : configuration + " " + warning;
        }
        conflicts.addAll(needsReview);
        return new Prediction(tags, certainty, warning, Set.copyOf(conflicts));
    }

    // 只检查本轮评审的否定词。备选仍不参与已选维度的回填，范围外候选也不能降低主选等级。
    private String candidateWarning(String category, String dim, Scope scope, List<String> chosen,
                                    List<Candidate> batch, List<String> alternatives) {
        String negative;
        if ("LT".equals(category) && "F".equals(dim)) negative = "LT-无装饰";
        else if ("DK".equals(category) && "C".equals(dim)) negative = "DK-无明显侧件";
        else return null;

        var others = new LinkedHashSet<String>();
        for (var item : batch) others.add(item.code());
        for (String raw : alternatives) others.add(resolveCandidate(category, dim, raw).code());
        others.removeAll(chosen);
        for (String other : others) {
            if (!scope.accepts(dim, other)) continue;
            for (String selected : chosen) {
                if ((negative.equals(selected) || negative.equals(other)) && pairConflicts(dim, selected, other)) {
                    return dim + "「" + suffix(selected) + "」与候选「" + suffix(other)
                        + "」当前不能同选。请按同一交付配置核实。";
                }
            }
        }
        return null;
    }

    private static boolean conflicts(String dim, String code, List<String> chosen,
                                     Map<String,List<String>> tags, boolean singleOutline) {
        if (singleOutline && dim.equals("A") && !chosen.isEmpty()) return true;
        for (String previous : chosen) {
            if (pairConflicts(dim, code, previous)) return true;
        }
        String name = suffix(code);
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
                    if (pairConflicts(dim, a, b)) {
                        throw new BusinessException(dim + " 维「" + suffix(a) + "」与「" + suffix(b) + "」不能同时选择");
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
            || (shape.equals("全软包") && (name.equals("无软包") || name.equals("无填充绷面")));
    }

    private String conflictName(String dim, String category, String value) {
        String code = value.startsWith(category + "-") ? value : resolver.resolveSixDimCode(dim, category, value);
        return code == null ? value : code.substring(code.indexOf('-') + 1);
    }

    private static boolean pairConflicts(String dim, String a, String b) {
        if (StructureConflicts.incompatible(dim, a, b)) return true;
        // 无装饰只说明没有附加饰件，灯光与供电功能单独确认。未知词沿用原校验。
        if ("F".equals(dim) && ((a.equals("LT-无装饰") && LIGHT_FUNCTIONS.contains(b))
            || (b.equals("LT-无装饰") && LIGHT_FUNCTIONS.contains(a)))) return false;
        if ("C".equals(dim) && isPair(a, b, "DK-无明显侧件", "DK-走线孔/线盒")) return false;
        String x = suffix(a), y = suffix(b);
        return excludes(dim, x, y) || excludes(dim, y, x);
    }

    private static boolean isPair(String a, String b, String first, String second) {
        return (a.equals(first) && b.equals(second)) || (a.equals(second) && b.equals(first));
    }

    private static boolean excludes(String dim, String a, String b) {
        if ("E".equals(dim)) return false;
        if (a.equals("其他") || a.equals("异形/其他")) return true;
        return switch (dim) {
            case "B" -> (NO_BACK.contains(a) && (b.contains("靠背") || BACK.contains(b) || b.equals("座背一体")))
                || (a.equals("无床头") && (b.contains("床头") || b.equals("折耳靠包") || b.equals("软包大靠包")))
                || a.equals("无框") && b.contains("框");
            case "C" -> (a.equals("无扶手") && b.contains("扶手"))
                || (a.equals("无拉手") && b.contains("拉手"))
                || (a.equals("无固定侧柜") && Set.of("承重落地副柜","非承重侧柜","副柜侧柜").contains(b))
                || a.equals("无连接单片") || a.equals("无明显侧件");
            case "F" -> EXCLUSIVE.contains(a) || (a.equals("无软包") && SOFT.contains(b))
                || (a.equals("无填充绷面") && (SOFT.contains(b) || b.equals("无软包")))
                || (a.equals("无储物") && Set.of("上掀储物","气压上掀储物","床体抽屉").contains(b))
                || (a.equals("固定式") && Set.of("伸缩式","单端加长","双端加长","折叠式","折起贴墙","折页展开","旋转展开").contains(b))
                || (a.equals("全遮光") && Set.of("普通遮光","高遮光","透光不透人").contains(b));
            default -> false;
        };
    }
}
