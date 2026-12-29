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

    @Test void validInferencesAndFirstChoicesAreSavedExceptForcedManualFields() {
        result.putObject("sixDimCertainty").put("A","clear").put("B","inferred").put("C","unknown")
            .put("D","clear").put("E","clear").put("F","clear");
        result.putArray("ambiguousDimensions").add("D");
        var policy = new SmartAdoption("qwen3-vl-plus/*", "qwen3-vl-plus/FS/E, qwen3-vl-plus/FS/style");
        assertEquals(List.of("A","B","D","F","type","color"),policy.select(result,missing,true));
        assertEquals(List.of("B","D","F"),policy.select(result,List.of("B","D","F"),false));
        assertEquals(List.of("B","D","type"),policy.select(result,List.of("type","B","C","D","E"),true));
    }

    @Test void independentSuggestionsDoNotRequireAxesHighConfidenceOrType() {
        var fields=List.of("scene","color","fabric","material","style");
        var policy=new SmartAdoption("qwen3-vl-plus/*","");
        result.put("confidence","low");
        assertEquals(List.of("color","fabric","scene"),policy.select(result,fields,true));
        assertEquals(List.of("scene"),policy.select(result,List.of("scene"),false));
        var manual=new SmartAdoption("qwen3-vl-plus/*","qwen3-vl-plus/FS/scene,qwen3-vl-plus/FS/color");
        assertEquals(List.of("fabric"),manual.select(result,fields,false));
    }

    @Test void confidenceStillGuardsStyleAndRespectsOptOut() {
        result.putObject("sixDimCertainty").put("A","clear");
        for (String config : List.of("", "qwen3-vl-plus/DT", "other/*"))
            assertTrue(new SmartAdoption(config,"").select(result,missing,true).isEmpty());
        var forced = new SmartAdoption("qwen3-vl-plus/FS","qwen3-vl-plus/FS/type");
        assertEquals(List.of("color"),forced.select(result,missing,true));
        var policy = new SmartAdoption("qwen3-vl-plus/FS","");
        result.put("typeConfidence","mid");
        assertEquals(List.of("A","type","color"),policy.select(result,missing,true));
        assertEquals(List.of("A"),policy.select(result,List.of("A"),false));
        result.put("confidence","low");
        assertEquals(List.of("A","color"),policy.select(result,missing,false));
        result.put("confidence","high").put("typeConfidence","high");
        assertEquals(List.of("A","type","style","color"),policy.select(result,missing,true));
    }
}
