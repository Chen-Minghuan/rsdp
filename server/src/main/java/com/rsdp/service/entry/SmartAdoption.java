package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 六维与类型联动，风格仍需高置信度。主色、面料和场景按各自有效建议独立补空。 */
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

    boolean enabled(JsonNode result, String field) {
        String model = result.path("model").asText("");
        String category = result.path("categoryCode").asText("");
        String scope = model + "/" + category;
        return !model.isBlank() && !category.isBlank() && !"disabled".equalsIgnoreCase(model)
            && (scopes.contains(scope) || scopes.contains(model + "/*")) && !manual.contains(scope + "/" + field);
    }

    List<String> independent(JsonNode result, List<String> missing) {
        return List.of("color","fabric","scene").stream()
            .filter(key -> missing.contains(key) && enabled(result,key)).toList();
    }

    List<String> select(JsonNode result, List<String> missing, boolean needsType) {
        var allowed = missing.stream().filter(key -> enabled(result,key)).toList();
        var fields = new ArrayList<String>();
        if (!needsType || allowed.contains("type")) {
            for (String axis : ProductAiReview.AXES) {
                if (allowed.contains(axis) && Set.of("clear","inferred").contains(result.path("sixDimCertainty").path(axis).asText()))
                    fields.add(axis);
            }
        }
        if (!fields.isEmpty()) {
            if (needsType) fields.add("type");
            if (allowed.contains("style") && "high".equalsIgnoreCase(result.path("confidence").asText())
                    && (!needsType || "high".equalsIgnoreCase(result.path("typeConfidence").asText()))) fields.add("style");
        }
        fields.addAll(independent(result,missing));
        return fields;
    }
}
