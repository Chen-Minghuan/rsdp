package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;
import com.rsdp.service.dictionary.SixDimSelectionService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.KnowledgeProductType;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.KnowledgeProductTypeMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.mockito.Mockito.*;

/** 仅从本地字典快照和评审表回放，不启动应用、访问数据库或调用模型。 */
final class EntryEvidenceReplay {
    private final ObjectMapper json = new ObjectMapper();
    private final SixDimSelectionService service;
    private final Map<String, KnowledgeProductType> types = new HashMap<>();

    private EntryEvidenceReplay(Path catalog) throws Exception {
        var src = json.readTree(catalog.toFile());
        var dict = new HashMap<String, List<CategoryDict>>();
        var profiles = new HashMap<String, List<KnowledgeProductTypeService.TypeProfile>>();
        for (var row : src.required("dict")) {
            if (!"active".equals(row.path("status").asText())) continue;
            var d = json.treeToValue(row, CategoryDict.class);
            dict.computeIfAbsent(d.getDictType(), k -> new ArrayList<>()).add(d);
        }
        for (var row : src.required("types")) {
            var type = json.treeToValue(row, KnowledgeProductType.class);
            types.put(type.getTypeCode(), type);
        }
        for (var p : src.required("profiles")) {
            profiles.computeIfAbsent(p.required("product_type_code").asText(), k -> new ArrayList<>())
                .add(new KnowledgeProductTypeService.TypeProfile(p.required("profile_code").asText(),
                    p.path("profile_name").asText(), p.required("dims").toString(), p.path("layout_note").asText()));
        }
        var ds = mock(DictService.class, withSettings().stubOnly());
        var mapper = mock(KnowledgeProductTypeMapper.class, withSettings().stubOnly());
        var ts = spy(new KnowledgeProductTypeService(mapper, json, null));
        when(ds.listByType(anyString())).thenAnswer(i -> dict.get(i.getArgument(0)));
        when(mapper.selectById(anyString())).thenAnswer(i -> types.get(i.getArgument(0)));
        doAnswer(i -> profiles.get(ts.validateCode(i.getArgument(0), i.getArgument(1))))
            .when(ts).listProfiles(anyString(), anyString());
        service = new SixDimSelectionService(new DictResolverService(ds, json), ts, json);
    }

    private RspuMaster product(String type) {
        var r = new RspuMaster();
        r.setProductTypeCode(type);
        r.setCategoryCode(types.get(type).getSchemaCategoryCode());
        return r;
    }

    private static void require(boolean ok, Object detail) {
        if (!ok) throw new AssertionError(detail);
    }

    private SixDimSelectionService.Prediction predict(RspuMaster product, String axis, List<String> primary, List<String> alternatives,
                         String level, List<String> expected, String expectedLevel) {
        var labels = new AiLabels();
        labels.setSixDimTags(Map.of(axis, primary));
        labels.setSixDimAlternatives(Map.of(axis, alternatives));
        labels.setSixDimCertainty(Map.of(axis, level));
        var result = service.predict(product, labels);
        require(result.tags().getOrDefault(axis, List.of()).equals(expected)
            && expectedLevel.equals(result.certainty().get(axis)),
            List.of(product.getProductTypeCode(), axis, primary, alternatives, level, result));
        return result;
    }

    private void pairs(Path file) throws Exception {
        int pairs = 0, scopes = 0;
        var rows = Files.readAllLines(file);
        for (String line : rows.subList(1, rows.size())) {
            var a = line.split("\t");
            if (!a[1].startsWith("LT-") && !a[1].startsWith("DK-")) continue;
            if ("首批建议".equals(a[3])) continue;
            pairs++;
            var typesForPair = a[8].split(",");
            require(typesForPair.length == Integer.parseInt(a[4]), line);
            for (String type : typesForPair) {
                var r = product(type);
                scopes++;
                for (var ordered : List.of(List.of(a[1], a[2]), List.of(a[2], a[1]))) {
                    var first = List.of(ordered.getFirst());
                    var second = List.of(ordered.getLast());
                    require(service.validate(r, Map.of(a[0], first), false).get(a[0]).equals(first), line);
                    try {
                        service.validate(r, Map.of(a[0], ordered), false);
                        throw new AssertionError(line);
                    } catch (BusinessException expected) {
                        require(expected.getMessage().contains("不能同时选择"), expected);
                    }
                    for (var result : List.of(
                            predict(r, a[0], ordered, List.of(), "clear", first, "inferred"),
                            predict(r, a[0], List.of(), ordered, "clear", first, "inferred"),
                            predict(r, a[0], first, second, "clear", first, "inferred"),
                            predict(r, a[0], first, second, "inferred", first, "inferred"))) {
                        require(result.warning() != null && result.warning().contains("不能同选"), line);
                    }
                    require(predict(r, a[0], ordered, second, "unknown", List.of(), "unknown").warning() == null, line);
                }
            }
        }
        require(pairs == 30 && scopes == 381, scopes);
        System.out.printf("pairs=%d typePairs=%d orderings=%d predictions=%d%n", pairs, scopes, scopes*2, scopes*10);
    }

    private void materials(Path file, int offset) throws Exception {
        var lamp = product("FLOOR_LAMP");
        for (var input : List.of("亮度调节", "可调光", "调光", "LT-调光")) {
            var normalized = Map.of("F", List.of("LT-调光"));
            require(service.validate(lamp, Map.of("F", List.of(input)), false).equals(normalized), input);
            predict(lamp, "F", List.of(input), List.of(), "clear", normalized.get("F"), "clear");
        }
        predict(lamp, "F", List.of("恒亮"), List.of(), "clear", List.of(), "unknown");
        var rows = Files.readAllLines(file);
        require(rows.size() == 20, rows.size());
        for (String line : rows.subList(1, rows.size())) {
            var a = line.split("\t");
            var r = product("STOOL");
            var tags = json.readValue(a[1], new com.fasterxml.jackson.core.type.TypeReference<Map<String,List<String>>>() {});
            try {
                var actual = service.validate(r, tags, false);
                require(!a[offset].startsWith("拒绝") && json.valueToTree(actual).equals(json.readTree(a[offset])), line);
            } catch (BusinessException e) {
                require(("拒绝 " + e.getMessage()).equals(a[offset]), e);
            }
            var expected = json.readValue(a[offset+1], new com.fasterxml.jackson.core.type.TypeReference<Map<String,List<String>>>() {});
            predict(r, "E", tags.get("E"), List.of(), "clear", expected.getOrDefault("E", List.of()),
                json.readTree(a[offset+2]).required("E").asText());
        }
        System.out.println("material manual + prediction = 19");
    }

    private void checkConfiguration(RspuMaster r, Map<String,List<String>> tags) throws Exception {
        require(service.validate(r, tags, false).equals(tags), r.getProductTypeCode());
        var labels = new AiLabels();
        labels.setSixDimTags(tags);
        labels.setSixDimCertainty(Map.of("C", "clear", "D", "clear"));
        var result = service.predict(r, labels);
        require(result.tags().equals(tags) && result.warning() != null, r.getProductTypeCode());
        for (var dim : tags.keySet()) require("inferred".equals(result.certainty().get(dim)), result);
        String stored = json.writeValueAsString(tags);
        r.setSixDimTags(stored);
        require(result.warning().equals(service.reviewWarning(r)), result);
        require(stored.equals(r.getSixDimTags()), stored);
    }

    private void boundaries(Path file) throws Exception {
        var active = Files.readAllLines(file).stream().skip(1).map(s -> s.split("\t"))
            .filter(a -> a[3].equals("active")).map(a -> product(a[1])).toList();
        int desks = 0, bases = 0, cabinets = 0;
        for (var r : active) {
            var type = r.getProductTypeCode();
            switch (r.getCategoryCode()) {
                case "DK" -> {
                    var mixed = Map.of("C", List.of("DK-无明显侧件"), "D", List.of("DK-板式落地侧板"));
                    if (service.suggestions(r, mixed).equals(mixed)) {
                        checkConfiguration(r, mixed);
                        desks++;
                    }
                }
                case "OF" -> {
                    var mixed = Map.of("D", List.of("OF-三脚", "OF-五星滚轮"));
                    if (service.suggestions(r, mixed).equals(mixed)) {
                        checkConfiguration(r, mixed);
                        bases++;
                    }
                }
                case "FC" -> {
                    for (var term : List.of("柜式", "升降", "旋转", "收纳", "可拆托盘")) {
                        var tags = Map.of(term.equals("柜式") ? "A" : "F", List.of("FC-" + term));
                        if (type.equals("OPEN_SHELVING_UNIT")) {
                            require(service.suggestions(r, tags).isEmpty(), term);
                            continue;
                        }
                        require(service.validate(r, tags, false).equals(tags), type);
                        if (!type.equals("MOBILE_CART")) cabinets++;
                    }
                }
            }
        }
        System.out.printf("cross-dimension desks=%d same-axis bases=%d cabinet terms=%d%n", desks, bases, cabinets);
        require(desks == 10 && bases == 3 && cabinets == 95, "review changed scope or conflict handling");
        // 现状回放，用于追踪缺口，不把暂时可共存解释为正确的交付配置。
        for (var pair : List.of(List.of("LT-调光", "LT-可转向"), List.of("LT-可转向", "LT-调光"))) {
            var lamp = product("FLOOR_LAMP");
            require(service.validate(lamp, Map.of("F", pair), false).get("F").equals(pair), pair);
            require(predict(lamp, "F", pair, List.of(), "clear", pair, "clear").warning() == null, pair);
        }
        for (var test : List.of(List.of("STOOL", "D", "三脚支撑"), List.of("HANGING_CHAIR", "D", "单点悬挂"),
                List.of("TRAINING_CHAIR", "D", "滚轮脚"), List.of("BAMBOO_BLIND", "F", "CW-单向收帘"))) {
            var r = product(test.getFirst());
            var code = List.of(test.getLast());
            predict(r, test.get(1), code, List.of(), "clear", List.of(), "unknown");
            try {
                service.validate(r, Map.of(test.get(1), code), false);
                throw new AssertionError(test);
            } catch (BusinessException expected) {
                require(expected.getMessage().contains(test.getLast()), expected);
            }
        }
    }

    private void scenarios(Path file) throws Exception {
        var rows = Files.readAllLines(file);
        var counts = new TreeMap<String, Integer>();
        var ids = new HashSet<String>();
        for (String line : rows.subList(1, rows.size())) {
            var a = line.split("\t");
            require(a.length == 8 && Arrays.stream(a).noneMatch(String::isBlank) && ids.add(a[0]), line);
            var r = product(a[2]);
            require(a[0].startsWith(r.getCategoryCode() + "-"), line);
            String axis = a[3];
            var code = List.of(a[4]);
            require(service.validate(r, Map.of(axis, code), false).get(axis).equals(code), line);
            String expectation = switch (a[1]) {
                case "典型", "特殊", "配置" -> "明确保留";
                case "遮挡" -> "未知留空";
                case "冲突" -> "冲突待核";
                default -> throw new AssertionError(line);
            };
            require(expectation.equals(a[7]), line);
            if (!expectation.equals("明确保留")) {
                // 未知由评审人给出，不能把抑制候选计为自动发现遮挡或资料矛盾。
                predict(r, axis, code, code, "unknown", List.of(), "unknown");
            } else {
                predict(r, axis, code, List.of(), "clear", code, "clear");
            }
            counts.merge(r.getCategoryCode() + "/" + a[1], 1, Integer::sum);
        }
        require(ids.size() == 180 && counts.size() == 75, counts);
        counts.forEach((k, n) -> require(n == (k.endsWith("/典型") || k.endsWith("/特殊") ? 3 : 2), k));
        System.out.println("scenarios=" + ids.size());
    }

    private void stock(Path file) throws Exception {
        var entries = json.readTree(file.toFile());
        require(entries.isArray() && !entries.isEmpty(), "empty stock snapshot");
        int typed = 0, notes = 0;
        for (var row : entries) {
            var product = new RspuMaster();
            product.setCategoryCode(row.required("category").asText());
            product.setProductTypeCode(row.required("type").asText(null));
            String raw = row.required("tags").toString();
            var tags = com.rsdp.util.SixDimTags.read(raw);
            if (product.getProductTypeCode() != null) {
                require(service.validate(product, tags, false).equals(tags), row.get("code"));
                typed++;
            }
            product.setSixDimTags(raw);
            require(service.validate(product, tags, false).equals(tags), row.get("code"));
            if (service.reviewWarning(product) != null) notes++;
            require(raw.equals(product.getSixDimTags()), row.get("code"));
        }
        System.out.printf("stock=%d reentered=%d notes=%d%n", entries.size(), typed, notes);
    }

    /** 参数依次为本机快照、评审表目录、可选全新种子快照及商品快照。 */
    public static void main(String[] args) throws Exception {
        var replay = new EntryEvidenceReplay(Path.of(args[0]));
        var dir = Path.of(args[1]);
        replay.pairs(dir.resolve("entry-pairs.tsv"));
        replay.materials(dir.resolve("entry-material-diff.tsv"), 2);
        if (args.length >= 3) new EntryEvidenceReplay(Path.of(args[2])).materials(dir.resolve("entry-material-diff.tsv"), 5);
        replay.scenarios(dir.resolve("entry-evidence.tsv"));
        replay.boundaries(dir.resolve("entry-type-scopes.tsv"));
        if (args.length == 4) replay.stock(Path.of(args[3]));
    }
}
