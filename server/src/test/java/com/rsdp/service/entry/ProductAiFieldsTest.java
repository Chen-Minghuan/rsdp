package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ProductAiFieldsTest {
    @Test void knownTypeAndUnknownCandidatesAreNotPredictions() throws Exception {
        var json=new ObjectMapper();
        var node=json.readTree("""
            {"knownType":"TABLE","suggestedStyle":"MC","color":"未知","material":["ST"],"fabric":["FB"],
             "scene":["LR"],"sixDimSuggestions":{"A":["a"],"B":["b"]},"sixDimCertainty":{"A":"clear","B":"unknown"}}
            """);
        assertEquals(Set.of("style","material","fabric","scene","A"),ProductAiFields.suggestions(
            (com.fasterxml.jackson.databind.node.ObjectNode)node).keySet());
    }

    @Test void conflictsAreScopedOnlyWithExplicitEvidence() throws Exception {
        var json=new ObjectMapper();
        var result=json.createObjectNode().put("sixDimWarning","结构冲突");
        assertEquals(Set.copyOf(ProductAiReview.AXES),ProductAiFields.conflicts(result));
        result.putArray("conflictDimensions").add("D");
        assertEquals(Set.of("D"),ProductAiFields.conflicts(result));
    }
}
