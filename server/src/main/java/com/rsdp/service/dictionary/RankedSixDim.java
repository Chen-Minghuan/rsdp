package com.rsdp.service.dictionary;

import com.rsdp.dto.AiLabels;
import com.rsdp.util.SixDimTags;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

/** Excel 智能模式专用。按模型给出的匹配顺序选值，始终在当前品类及类型词表内判断。 */
@Service
@RequiredArgsConstructor
public class RankedSixDim {
    private static final List<String> AXES = List.of("A","B","C","D","E","F");
    private final SixDimSelectionService selection;

    public record Choices(Map<String,List<String>> tags, Map<String,List<String>> alternatives,
                          Map<String,String> certainty) {}

    /** 先选主项，再用备选、同一商品的辅助信息及词表兜底补空。原有标签只参与冲突判断。 */
    public Choices choose(String category, String type, AiLabels labels, Map<String,List<String>> existing,
                          Map<String,List<String>> hints) {
        var scope = selection.scope(category,type);
        var primary = SixDimTags.normalize(labels.getSixDimTags());
        var tags = new LinkedHashMap<String,List<String>>();
        var alternatives = new LinkedHashMap<String,List<String>>();
        var certainty = new LinkedHashMap<String,String>();
        var context = new LinkedHashMap<String,List<String>>();
        existing.forEach((dim,values) -> {
            if (!values.isEmpty()) context.put(dim,values.stream().map(raw -> raw.startsWith(category+"-")
                ? raw : Objects.requireNonNullElse(selection.resolveCandidate(category,dim,raw).code(),raw)).toList());
        });
        var order = AXES.stream().sorted(Comparator.comparing(dim -> !"clear".equals(labels.getSixDimCertainty().get(dim)))).toList();
        for (String dim : order) {
            var main = resolve(scope,category,dim,primary.getOrDefault(dim,List.of()));
            var other = resolve(scope,category,dim,labels.getSixDimAlternatives().getOrDefault(dim,List.of()));
            var selected = new ArrayList<String>();
            // 主项中允许不同部件共存。互斥项按证据顺序保留一个，未选中的合法项仅作备选。
            for (String code : main) {
                if (generic(code)) continue;
                if (compatible(category,dim,code,selected,context,scope)) selected.add(code);
            }
            boolean clear = !selected.isEmpty() && selected.size()==primary.get(dim).size()
                && "clear".equals(labels.getSixDimCertainty().get(dim));
            if (selected.isEmpty()) {
                var fallback = new LinkedHashSet<String>();
                other.stream().filter(code -> !generic(code)).forEach(fallback::add);
                fallback.addAll(resolve(scope,category,dim,hints.getOrDefault(dim,List.of())));
                var options = scope.allowed().getOrDefault(dim,Set.of());
                if (options.size()==1) fallback.addAll(resolve(scope,category,dim,List.copyOf(options)));
                main.stream().filter(RankedSixDim::generic).forEach(fallback::add);
                fallback.addAll(other);
                if (!"E".equals(dim)) fallback.addAll(resolve(scope,category,dim,List.of("其他")));
                for (String code : fallback) {
                    if (compatible(category,dim,code,selected,context,scope)) {
                        selected.add(code);
                        break;
                    }
                }
            }
            if (!selected.isEmpty()) {
                tags.put(dim,List.copyOf(selected));
                context.putIfAbsent(dim,selected);
            }
            var rest = new LinkedHashSet<>(main);
            rest.addAll(other);
            rest.removeAll(selected);
            rest.removeAll(existing.getOrDefault(dim,List.of()));
            if (!rest.isEmpty()) alternatives.put(dim,rest.stream().limit(2).toList());
            certainty.put(dim,selected.isEmpty() ? "unknown" : clear ? "clear" : "inferred");
        }
        return new Choices(tags,alternatives,certainty);
    }

    private static boolean generic(String code) {
        return code.endsWith("-其他") || code.endsWith("-异形/其他");
    }

    private List<String> resolve(SixDimSelectionService.Scope scope, String category, String dim, List<String> raw) {
        return raw.stream().map(term -> selection.resolveCandidate(category,dim,term))
            .filter(item -> !item.ambiguous() && scope.accepts(dim,item.code()))
            .map(SixDimSelectionService.Candidate::code).distinct().toList();
    }

    private static boolean compatible(String category, String dim, String code, List<String> chosen,
                                      Map<String,List<String>> context, SixDimSelectionService.Scope scope) {
        if (SixDimSelectionService.conflicts(dim,code,chosen,context,scope.singleOutline())) return false;
        if ("PD".equals(category) && SixDimSelectionService.partitionWarning(dim,code,context)!=null) return false;
        if (("DK".equals(category) || "OF".equals(category)) && ("C".equals(dim) || "D".equals(dim))) {
            var merged = new HashMap<>(context);
            var values = new ArrayList<>(chosen);
            values.add(code);
            merged.put(dim,values);
            if (SixDimSelectionService.configurationWarning(category,merged)!=null) return false;
        }
        return true;
    }
}
