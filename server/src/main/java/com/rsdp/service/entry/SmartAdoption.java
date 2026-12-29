package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 从本次可补字段中选出有明确证据的维度。类型决定适用词表，必须已知或可同时采纳。 */
@Component
final class SmartAdoption {
    private final Set<String> scopes;
    private final Set<String> manual;

    SmartAdoption(@Value("${rsdp.ai.auto-adopt-scopes:}") String scopes,
                  @Value("${rsdp.ai.auto-review-fields:}") String manual) {
        this.scopes = split(scopes);
        this.manual = split(manual);
    }

    private static Set<String> split(String value) {
        return Arrays.stream(value.split(",")).map(String::strip).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    List<String> select(JsonNode result, List<String> missing, boolean needsType) {
        String model = result.path("model").asText("");
        String category = result.path("categoryCode").asText("");
        String scope = model + "/" + category;
        if (model.isBlank() || category.isBlank() || "disabled".equalsIgnoreCase(model)
                || (!scopes.contains(scope) && !scopes.contains(model + "/*"))
                || !"high".equalsIgnoreCase(result.path("confidence").asText())) return List.of();

        var allowed = missing.stream().filter(key -> !manual.contains(scope + "/" + key)).toList();
        if (needsType && (!allowed.contains("type") || !"high".equalsIgnoreCase(result.path("typeConfidence").asText())))
            return List.of();

        var alternatives = result.path("ambiguousDimensions");
        if (!alternatives.isArray() && result.path("ambiguous").asBoolean(true)) return List.of();
        var fields = new ArrayList<String>();
        for (String axis : ProductAiReview.AXES) {
            if (allowed.contains(axis) && "clear".equals(result.path("sixDimCertainty").path(axis).asText()))
                fields.add(axis);
        }
        alternatives.forEach(axis -> fields.remove(axis.asText()));
        if (fields.isEmpty()) return List.of();
        if (needsType) fields.add("type");
        if (allowed.contains("style")) fields.add("style");
        for (String key : List.of("color", "fabric", "scene")) {
            if (allowed.contains(key) && scopes.contains(scope + "/" + key)) fields.add(key);
        }
        return fields;
    }
}
