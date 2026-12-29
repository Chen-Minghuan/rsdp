package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SmartAdoptionTest {
    private final List<String> missing = List.of("type","style","A","B","C","D","E","F","color","material");
    private final ObjectNode result = new ObjectMapper().createObjectNode()
        .put("model","qwen3-vl-plus").put("categoryCode","FS")
        .put("confidence","high").put("typeConfidence","HIGH").put("ambiguous",false);

    @Test void onlyUnambiguousClearAxesAreSelected() {
        result.putObject("sixDimCertainty").put("A","clear").put("B","inferred").put("C","unknown")
            .put("D","clear").put("E","clear").put("F","clear");
        result.putArray("ambiguousDimensions").add("D");
        var policy = new SmartAdoption("qwen3-vl-plus/*", "qwen3-vl-plus/FS/E, qwen3-vl-plus/FS/style");
        assertEquals(List.of("A","F","type"),policy.select(result,missing,true));
        assertEquals(List.of("F"),policy.select(result,List.of("B","D","F"),false));
        assertTrue(policy.select(result,List.of("type","B","C","D","E"),true).isEmpty());
    }

    @Test void typeConfidenceScopeAndManualVetoAreEnforced() {
        result.putObject("sixDimCertainty").put("A","clear");
        for (String config : List.of("", "qwen3-vl-plus/DT", "other/*"))
            assertTrue(new SmartAdoption(config,"").select(result,missing,true).isEmpty());
        var forced = new SmartAdoption("qwen3-vl-plus/FS","qwen3-vl-plus/FS/type");
        assertTrue(forced.select(result,missing,true).isEmpty());
        var policy = new SmartAdoption("qwen3-vl-plus/FS","");
        result.put("typeConfidence","mid");
        assertTrue(policy.select(result,missing,true).isEmpty());
        assertEquals(List.of("A"),policy.select(result,List.of("A"),false));
        result.put("confidence","low");
        assertTrue(policy.select(result,missing,false).isEmpty());
        result.put("confidence","high").put("ambiguous",true);
        assertTrue(policy.select(result,missing,false).isEmpty());
    }
}
