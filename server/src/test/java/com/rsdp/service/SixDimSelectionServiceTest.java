package com.rsdp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SixDimSelectionServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final DictService dictionary = mock(DictService.class);
    private final KnowledgeProductTypeService types = mock(KnowledgeProductTypeService.class);
    private final SixDimSelectionService service =
        new SixDimSelectionService(new DictResolverService(dictionary, mapper), types, mapper);
    private final RspuMaster product = new RspuMaster();

    private CategoryDict item(String code, String name, String... aliases) throws Exception {
        CategoryDict d = new CategoryDict();
        d.setDictCode(code);
        d.setDictName(name);
        d.setParentCode(code.contains("-") ? code.substring(0,2) : null);
        d.setAliases(mapper.writeValueAsString(aliases));
        return d;
    }

    @Test
    void typeChangePreservesHistoricalEButStillChecksStructure() throws Exception {
        chair();
        product.setSixDimTags("{\"E\":\"网布\",\"C\":\"OF-走线槽盒\"}");
        when(dictionary.listByType("material")).thenReturn(List.of(item("MESH","网布")));
        when(dictionary.listByType("fabric")).thenReturn(List.of(item("WB","网布")));
        assertThat(service.validate(product, Map.of("E", List.of("网布","fabric:WB")), true))
            .containsEntry("E",List.of("网布","fabric:WB"));
        assertThatThrownBy(() -> service.validate(product,Map.of("C","OF-走线槽盒"),true))
            .hasMessageContaining("走线槽盒");
    }

    @Test
    void genericOtherAndAmbiguousAliasMustNotInventSpecificShapes() throws Exception {
        product.setCategoryCode("BD");
        when(dictionary.listByType("six_dim_A")).thenReturn(List.of(
            item("BD-异形造型床","异形造型床","特殊床"), item("BD-圆床","圆床","特殊床")));
        for (String generic : List.of("其他","异形/其他","特殊床")) {
            assertThatThrownBy(() -> service.validate(product,Map.of("A",generic),false)).hasMessageContaining(generic);
        }
    }

    @Test
    void retainedAliasCannotBypassCrossDimensionChecks() throws Exception {
        product.setCategoryCode("FS");
        product.setSixDimTags("{\"B\":\"无背\"}");
        when(dictionary.listByType("six_dim_B")).thenReturn(List.of(item("FS-无靠背","无靠背","无背")));
        when(dictionary.listByType("six_dim_F")).thenReturn(List.of(item("FS-椅背升降","椅背升降")));
        assertThatThrownBy(() -> service.validate(product,Map.of("B","无背","F","椅背升降"), false))
            .hasMessageContaining("无靠背");
    }

    @Test
    void patchRejectsInvalidItemsAndDistinguishesOmittedFromExplicitClears() throws Exception {
        var dto = com.rsdp.dto.request.SixDimTagPatchRequest.class;
        assertThat(mapper.readValue("{}",dto).getValue()).isNull();
        for (String clear : List.of("null","[]")) {
            assertThat(mapper.readValue("{\"value\":" + clear + "}",dto).getValue()).isEmpty();
        }
        assertThat(mapper.readValue("{\"value\":\"腰靠\"}",dto).getValue()).containsExactly("腰靠");
        for (String bad : List.of("[null]", "[1]", "true", "{}")) {
            assertThatThrownBy(() -> mapper.readValue("{\"value\":" + bad + "}",dto))
                .hasRootCauseInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> com.rsdp.util.SixDimTags.parse("{} {}")).isInstanceOf(BusinessException.class);
    }

    private void chair() throws Exception {
        product.setCategoryCode("OF");
        product.setProductTypeCode("TRAINING_CHAIR");
        when(types.listProfiles("OF","TRAINING_CHAIR")).thenReturn(List.of(
            new KnowledgeProductTypeService.TypeProfile("one","主表",
                """
                {"A":{"maxSelections":1,"optionCodes":["OF-圆片座","OF-方座"]},
                 "C":{"optionCodes":["OF-无扶手","OF-固定扶手"]},
                 "F":{"optionCodes":["OF-头枕","OF-腰靠","OF-脚踏","OF-无功能件"]}}
                """,""),
            new KnowledgeProductTypeService.TypeProfile("two","补充",
                """
                {"C":{"optionCodes":["OF-摆入式写字板"]}}
                ""","")));
        when(dictionary.listByType("six_dim_A")).thenReturn(List.of(
            item("OF-圆片座","圆片座","圆座"),item("OF-方座","方座"),item("OF-办公椅","办公椅")));
        when(dictionary.listByType("six_dim_C")).thenReturn(List.of(
            item("OF-无扶手","无扶手"),item("OF-固定扶手","固定扶手"),
            item("OF-摆入式写字板","摆入式写字板","侧摆写字板"),item("OF-走线槽盒","走线槽盒")));
        when(dictionary.listByType("six_dim_F")).thenReturn(List.of(
            item("OF-头枕","头枕"),item("OF-腰靠","腰靠","腰托"),item("OF-脚踏","脚踏"),item("OF-无功能件","无功能件")));
    }

    @Test
    void mergesProfilesAndNormalizesBeforeCounting() throws Exception {
        chair();
        var tags = service.validate(product,Map.of("a",List.of("圆座","OF-圆片座"),
            "C",List.of("侧摆写字板","固定扶手"),"F",List.of("头枕","腰托","腰靠","脚踏")), false);
        assertThat(tags).containsEntry("A",List.of("OF-圆片座"))
            .containsEntry("C",List.of("OF-摆入式写字板","OF-固定扶手"))
            .containsEntry("F",List.of("OF-头枕","OF-腰靠","OF-脚踏"));
    }

    @Test
    void rejectsUnknownOutOfScopeAndWrongDimension() throws Exception {
        chair();
        for (String invalid : List.of("走线槽盒","SF-无扶手","头枕","停用值")) {
            assertThatThrownBy(() -> service.validate(product,Map.of("C",invalid),false))
                .isInstanceOf(BusinessException.class).hasMessageContaining(invalid);
        }
        assertThatThrownBy(() -> service.validate(product,Map.of("A",List.of("圆座","方座")),false))
            .hasMessageContaining("主轮廓");
        product.setProductTypeCode(null);
        assertThatThrownBy(() -> service.validate(product,Map.of("A","办公椅"),false))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void manualRejectsConflictAndAiRetainsIndependentEvidence() throws Exception {
        chair();
        var tags=Map.of("C",List.of("无扶手","固定扶手","侧摆写字板"),"F",List.of("头枕","未知"),
            "A",List.of("圆座","方座"));
        assertThatThrownBy(() -> service.validate(product,Map.of("C",tags.get("C")),false))
            .hasMessageContaining("无扶手").hasMessageContaining("固定扶手");
        assertThatThrownBy(() -> service.validate(product,Map.of("F",List.of("无功能件","脚踏")),false))
            .hasMessageContaining("不能同时选择");
        assertThat(service.suggestions(product,tags)).containsExactlyInAnyOrderEntriesOf(
            Map.of("C",List.of("OF-摆入式写字板"),"F",List.of("OF-头枕")));
    }

    @Test
    void oldValueSurvivesEditsButCannotBeReintroduced() throws Exception {
        chair();
        product.setSixDimTags("{\"C\":\"旧值\",\"F\":[\"OF-腰靠\"]}");
        var changed=Map.of("C",List.of("旧值","固定扶手"));
        assertThat(service.validate(product,changed,false)).containsEntry("C",List.of("旧值","OF-固定扶手"));
        assertThatThrownBy(() -> service.validate(product,changed,true)).hasMessageContaining("旧值");
        assertThat(service.validate(product,Map.of("C",List.of()),false)).containsEntry("C",List.of());
    }

    @Test
    void sameNameNeedsMaterialSourceAndInactiveCodesDoNotPass() throws Exception {
        chair();
        when(dictionary.listByType("material")).thenReturn(List.of(item("MESH","网布")));
        when(dictionary.listByType("fabric")).thenReturn(List.of(item("WB","网布")));
        assertThatThrownBy(() -> service.validate(product,Map.of("E","网布"),false)).hasMessageContaining("fabric:");
        assertThatThrownBy(() -> service.validate(product,Map.of("E","material:OLD"),false)).hasMessageContaining("OLD");
        assertThat(service.suggestions(product,Map.of("E",List.of("网布","fabric:WB"))))
            .containsEntry("E",List.of("fabric:WB"));
    }

    @Test
    void crossDimensionConflictAlsoAppliesToPredictions() throws Exception {
        product.setCategoryCode("FS");
        when(dictionary.listByType("six_dim_B")).thenReturn(List.of(item("FS-无靠背","无靠背")));
        when(dictionary.listByType("six_dim_F")).thenReturn(List.of(item("FS-椅背升降","椅背升降"),item("FS-移动","移动")));
        var tags = Map.of("B",List.of("无靠背"),"F",List.of("椅背升降","移动"));
        assertThatThrownBy(() -> service.validate(product,tags,false)).hasMessageContaining("B 维").hasMessageContaining("F 维");
        assertThat(service.suggestions(product,tags)).isEqualTo(Map.of("F",List.of("FS-移动")));
    }

    @Test
    void retiredEquivalentAndCurrentCodeResolveOnce() throws Exception {
        product.setCategoryCode("PD");
        when(dictionary.listByType("six_dim_C")).thenReturn(List.of(item("PD-片间铰链","片间铰链","合页铰接")));
        assertThat(service.validate(product,Map.of("C", List.of("PD-合页铰接","合页铰接","片间铰链")),false))
            .containsEntry("C", List.of("PD-片间铰链"));
    }
}
