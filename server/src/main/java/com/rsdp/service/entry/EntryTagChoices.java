package com.rsdp.service.entry;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.dto.AiLabels;
import com.rsdp.service.dictionary.RankedSixDim;
import com.rsdp.util.SixDimTags;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

/** 在商品锁内将当前主图的证据整理成可写首选。历史识别原文始终保留，接口只返回校验后的编码。 */
@Component
@RequiredArgsConstructor
final class EntryTagChoices {
    private final RankedSixDim ranked;
    private final ObjectMapper json;
    private final JdbcTemplate db;

    ObjectNode prepare(Map<String,Object> row, ObjectNode result, Map<String,List<String>> originals,
                       boolean automatic) throws JsonProcessingException {
        String category = result.path("categoryCode").asText();
        String type = result.path("knownType").asText(result.path("suggestedType").asText(""));
        var evidence = db.query("""
            SELECT jsonb_build_object('sixDimTags',ar.output_data->'sixDimTags',
                'sixDimAlternatives',ar.output_data->'sixDimAlternatives',
                'material',p.material_tags,'fabric',p.fabric_tags)::text
            FROM ai_recognition ar JOIN rspu_master p ON p.rspu_id=ar.rspu_id
            WHERE ar.task_id=? AND ar.rspu_id=? AND ar.image_id=? AND ar.status='success'
            ORDER BY ar.created_at DESC LIMIT 1
            """,(rs,n)->rs.getString(1),row.get("visionTaskId"),row.get("rspuId"),row.get("imageId"));
        var raw = json.readTree(evidence.isEmpty() ? "{}" : evidence.getFirst());
        var labels = new AiLabels();
        var main = SixDimTags.read(raw.path("sixDimTags").isObject()
            ? raw.path("sixDimTags").toString() : "{}");
        // 旧任务只有已归一的主选时仍可补空。原始有序候选用于恢复被 unknown 或组合冲突整维排除的值。
        SixDimTags.read(result.path("sixDimSuggestions").toString()).forEach((axis,values) -> {
            if (!values.isEmpty()) main.put(axis,values);
        });
        labels.setSixDimTags(main);
        labels.setSixDimAlternatives(json.convertValue(raw.path("sixDimAlternatives"),Object.class));
        labels.setSixDimCertainty(json.convertValue(result.path("sixDimCertainty"),Object.class));
        var surfaces = new ArrayList<String>();
        for (var source : List.of(raw,result)) {
            for (String key : List.of("material","fabric")) {
                source.path(key).forEach(value -> {
                    if (value.isTextual()) surfaces.add(key+":"+value.asText());
                });
            }
        }
        var hints = Map.of("A",List.of(result.path("suggestedTypeName").asText(""),Objects.toString(row.get("name"),"")),
                           "E",List.copyOf(surfaces));
        var choices = ranked.choose(category,type,labels,originals,hints);
        var patch = json.createObjectNode();
        patch.set("alternatives",json.valueToTree(choices.alternatives()));
        patch.set("ambiguousDimensions",json.valueToTree(choices.alternatives().keySet()));
        if (automatic) {
            patch.set("sixDimSuggestions",json.valueToTree(choices.tags()));
            patch.set("sixDimCertainty",json.valueToTree(choices.certainty()));
            result.remove(List.of("sixDimWarning","conflictDimensions"));
        }
        result.setAll(patch);
        if (automatic) patch.set("fieldSuggestions",json.valueToTree(ProductAiFields.suggestions(result)));
        return patch;
    }
}
