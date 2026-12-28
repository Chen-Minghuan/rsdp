package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.dto.CategoryShadowPrediction;
import com.rsdp.entity.KnowledgeProductType;
import com.rsdp.service.ai.AiRecognitionPersistenceService;
import com.rsdp.service.ai.VisionService;
import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;
import com.rsdp.service.dictionary.SixDimSelectionService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SeatEvidenceTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void aTypeGuessMustNotExcludeNegativeEvidenceFromTheImage() {
        var vision = mock(VisionService.class);
        var types = mock(KnowledgeProductTypeService.class);
        var persistence = mock(AiRecognitionPersistenceService.class);
        var processor = new EntryMediaProcessor(null, null, null, null, mock(DictResolverService.class),
            vision, null, null, types, persistence, null, null, json);
        var type = new KnowledgeProductType();
        type.setBusinessCategoryCode("FS");
        type.setSchemaCategoryCode("FS");
        type.setTypeCode("ARMCHAIR");
        type.setTypeName("扶手椅");
        when(types.listActive()).thenReturn(List.of(type));
        when(types.validateCode("FS", "ARMCHAIR")).thenReturn("ARMCHAIR");
        when(vision.classifyCategoryShadow(any(), anySet(), anyList()))
            .thenReturn(new CategoryShadowPrediction("FS", "ARMCHAIR", "HIGH", ""));
        var labels = new AiLabels();
        labels.setSixDimCertainty(Map.of("C", "clear"));
        when(vision.recognizeTypedImage(any(), isNull(), eq("FS"), isNull())).thenReturn(labels);
        when(persistence.reviewSuggestions(argThat(p -> p.getProductTypeCode() == null), eq(labels)))
            .thenReturn(new SixDimSelectionService.Prediction(Map.of("C", List.of("FS-无扶手")), Map.of("C", "clear"), null));

        var result = json.createObjectNode();
        processor.analyze("job", "FS", null, 1L, new byte[]{1}, result);
        assertThat(result.has("suggestedType") || result.has("typeConfidence") || result.has("suggestedTypeName")).isFalse();
        assertThat(result.at("/sixDimSuggestions/C/0").asText()).isEqualTo("FS-无扶手");
        verify(vision).recognizeTypedImage(any(), isNull(), eq("FS"), isNull());
    }

    @Test
    void genericOrInferredTermsDoNotProveArmrestsEvenWithHighTypeConfidence() {
        var result = json.createObjectNode().put("categoryCode", "FS").put("suggestedType", "ARMCHAIR");
        var levels = result.putObject("sixDimCertainty").put("C", "clear");
        for (var tag : List.of("FS-无扶手", "FS-扶手", "FS-异形/其他", "FS-双侧突出翼", "FS-连排扣")) {
            assertThat(SeatEvidence.needsReview(result, List.of(tag))).as(tag).isTrue();
        }
        assertThat(SeatEvidence.needsReview(result, null)).isTrue();
        assertThat(SeatEvidence.needsReview(result, List.of("FS-木面扶手"))).isFalse();
        levels.put("C", "inferred");
        assertThat(SeatEvidence.needsReview(result, List.of("FS-木面扶手"))).isTrue();
        result.put("suggestedType", "DINING_CHAIR");
        assertThat(SeatEvidence.needsReview(result, List.of("FS-无扶手"))).isFalse();
        result.put("categoryCode", "DT");
        assertThat(SeatEvidence.needsReview(result, null)).isFalse();
    }
}
