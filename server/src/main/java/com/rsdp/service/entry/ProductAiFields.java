package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.util.SixDimTags;

import java.util.*;

/** 已校验的字段候选独立于主档空值。保存后仍可对照评价，未知维度不进入分母。 */
final class ProductAiFields {
    private ProductAiFields() {}

    static Map<String,List<String>> suggestions(ObjectNode result) {
        var out=new LinkedHashMap<String,List<String>>();
        var tags=SixDimTags.read(result.path("sixDimSuggestions").toString());
        for (String axis:ProductAiReview.AXES) {
            String certainty=result.path("sixDimCertainty").path(axis).asText("");
            if (Set.of("clear","inferred").contains(certainty) && !tags.getOrDefault(axis,List.of()).isEmpty())
                out.put(axis,tags.get(axis));
        }
        for (String field:List.of("type","style","color")) {
            String key=switch (field) {
                case "type" -> "suggestedType";
                case "style" -> "suggestedStyle";
                default -> field;
            };
            String value=result.path(key).textValue();
            if (ProductAiReview.usableColor(value)) out.put(field,List.of(value.strip()));
        }
        for (String key:List.of("material","fabric","scene")) {
            var values=new ArrayList<String>();
            if (result.path(key).isArray()) for (JsonNode item:result.path(key))
                if (ProductAiReview.usableColor(item.textValue())) values.add(item.textValue().strip());
            if (!values.isEmpty()) out.put(key,values);
        }
        return out;
    }

    static Set<String> conflicts(JsonNode result) {
        if (!result.hasNonNull("sixDimWarning")) return Set.of();
        var blocked = new HashSet<String>();
        result.path("conflictDimensions").forEach(axis -> blocked.add(axis.asText()));
        blocked.retainAll(ProductAiReview.AXES);
        // 老任务只有整组警告，不能据此推断其余维度安全。
        return blocked.isEmpty() ? Set.copyOf(ProductAiReview.AXES) : blocked;
    }
}
