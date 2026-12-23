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

    @Test void manualVetoIsScopedToOneModelCategoryAndField() {
        Map<String,Object> row=Map.of("model","test","category","FS");
        assertTrue(ProductAiFields.manual(" other/FS/type, test/FS/A ",row,"A"));
        assertFalse(ProductAiFields.manual("test/DT/A,test/FS/style",row,"A"));
        assertFalse(ProductAiFields.manual("",row,"A"));
    }
}
