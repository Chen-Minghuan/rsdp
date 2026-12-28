package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/** 区分直接看到的扶手构造、只给出泛称的推测和无扶手。只判断识别证据，不改用户的标注。 */
final class SeatEvidence {
    private SeatEvidence() {}

    static boolean specificArms(List<String> sides, String certainty) {
        return "clear".equals(certainty) && sides != null && !sides.contains("FS-无扶手")
            && sides.stream().anyMatch(code -> code.startsWith("FS-") && code.endsWith("扶手")
                && !code.equals("FS-扶手"));
    }

    static boolean needsReview(JsonNode result, List<String> sides) {
        if (!"FS".equals(result.path("categoryCode").asText())) return false;
        String type = result.path("knownType").asText(result.path("suggestedType").asText());
        if ("ARMCHAIR".equals(type)) {
            return !specificArms(sides, result.path("sixDimCertainty").path("C").asText());
        }
        return sides != null && (sides.contains("FS-异形/其他") || sides.equals(List.of("FS-扶手")));
    }
}
