package com.rsdp.service.dictionary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
    void rankedChoicesKeepCompatiblePartsAndPromoteOnlyTheBestValidAlternative() throws Exception {
        chair();
        var labels = new AiLabels();
        labels.setSixDimTags(Map.of("A",List.of("圆座","方座"),"C","走线槽盒","F",List.of("头枕","腰托","无功能件")));
        labels.setSixDimCertainty(Map.of("A","clear","C","unknown","F","clear"));
        labels.setSixDimAlternatives(Map.of("A",List.of("圆片座","方座"),"C",List.of("固定扶手","侧摆写字板")));
        var choices = new RankedSixDim(service).choose("OF","TRAINING_CHAIR",labels,Map.of(),Map.of());
        assertThat(choices.tags()).containsEntry("A",List.of("OF-圆片座")).containsEntry("C",List.of("OF-固定扶手"))
            .containsEntry("F",List.of("OF-头枕","OF-腰靠")).doesNotContainKey("E");
        assertThat(choices.alternatives()).containsEntry("A",List.of("OF-方座")).containsEntry("C",List.of("OF-摆入式写字板"))
            .containsEntry("F",List.of("OF-无功能件"));
        assertThat(choices.certainty()).containsEntry("C","inferred").containsEntry("F","inferred");
        assertThat(service.validate(product,choices.tags(),false)).isEqualTo(choices.tags());
    }

    @Test
    void rankedChoicesPreferSpecificEvidenceAndRespectExistingCrossAxisConstraints() throws Exception {
        when(dictionary.listByType("six_dim_B")).thenReturn(List.of(item("FS-无靠背","无靠背","无背")));
        when(dictionary.listByType("six_dim_F")).thenReturn(List.of(item("FS-椅背升降","椅背升降"),
            item("FS-局部软包","局部软包"),item("FS-异形/其他","异形/其他")));
        when(dictionary.listByType("six_dim_D")).thenReturn(List.of(item("FS-四直腿","四直腿"),item("FS-外撇腿","外撇腿")));
        var labels = new AiLabels();
        labels.setSixDimTags(Map.of("D",List.of("外撇腿","四直腿"),"F",List.of("其他","椅背升降")));
        labels.setSixDimAlternatives(Map.of("F",List.of("局部软包")));
        var choices = new RankedSixDim(service).choose("FS",null,labels,Map.of("B",List.of("无背")),Map.of());
        assertThat(choices.tags()).containsEntry("D",List.of("FS-外撇腿")).containsEntry("F",List.of("FS-局部软包"));
        assertThat(choices.alternatives()).containsEntry("D",List.of("FS-四直腿"));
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
            Map.of("A",List.of("OF-圆片座"),"C",List.of("OF-无扶手","OF-摆入式写字板"),"F",List.of("OF-头枕")));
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

    @ParameterizedTest
    @CsvSource({
        "LT,F,无装饰,调光,可调光,水晶挂饰",
        "LT,F,无装饰,可充电,支持充电,金属饰件",
        "LT,F,无装饰,色温可调,调色温,流苏穗边",
        "LT,F,无装饰,感应亮灭,感应开关,木珠串饰",
        "DK,C,无明显侧件,走线孔/线盒,过线孔,落地侧板"
    })
    void independentFeatureCanCoexistButDoesNotCancelOtherConflicts(
            String category, String dim, String negative, String feature, String alias, String conflicting) throws Exception {
        product.setCategoryCode(category);
        String absent = category + "-" + negative;
        String independent = category + "-" + feature;
        String opposite = category + "-" + conflicting;
        when(dictionary.listByType("six_dim_" + dim)).thenReturn(List.of(
            item(absent, negative), item(independent, feature, alias), item(opposite, conflicting)));

        var labels = new AiLabels();
        labels.setSixDimCertainty(Map.of(dim, "clear"));
        for (var pair : List.of(List.of(absent, independent), List.of(independent, absent))) {
            var tags = Map.of(dim, pair);
            assertThat(service.validate(product, tags, false)).isEqualTo(tags);
            labels.setSixDimTags(tags);
            var prediction = service.predict(product, labels);
            assertThat(prediction.tags()).isEqualTo(tags);
            assertThat(prediction.certainty()).containsEntry(dim, "clear");

            var mixed = Map.of(dim, List.of(pair.getFirst(), pair.getLast(), opposite));
            assertThatThrownBy(() -> service.validate(product, mixed, false))
                .isInstanceOf(BusinessException.class).hasMessageContaining(conflicting);
            labels.setSixDimTags(mixed);
            var filtered = service.predict(product, labels);
            assertThat(filtered.tags()).isEqualTo(tags);
            assertThat(filtered.certainty()).containsEntry(dim, "inferred");
        }

        product.setSixDimTags(mapper.writeValueAsString(Map.of(dim, List.of(absent))));
        assertThat(service.validate(product, Map.of(dim, List.of(absent, alias)), false))
            .containsEntry(dim, List.of(absent, independent));
    }

    @ParameterizedTest
    @CsvSource({
        "LT,F,无装饰,陶瓷花饰",
        "DK,C,无明显侧件,横梁拉杆",
        "XX,F,无装饰,调光",
        "XX,C,无明显侧件,走线孔/线盒"
    })
    void otherPairsAndIdenticalNamesInAnotherCategoryStayExclusive(
            String category, String dim, String negative, String feature) throws Exception {
        product.setCategoryCode(category);
        String a = category + "-" + negative, b = category + "-" + feature;
        when(dictionary.listByType("six_dim_" + dim)).thenReturn(List.of(item(a, negative), item(b, feature)));
        for (var pair : List.of(List.of(a, b), List.of(b, a))) {
            var tags = Map.of(dim, pair);
            assertThatThrownBy(() -> service.validate(product, tags, false)).hasMessageContaining("不能同时选择");
            assertThat(service.suggestions(product, tags)).containsEntry(dim, List.of(pair.getFirst()));
        }
    }

    @Test
    void deskSidePanelNeedsReviewWithoutBlockingOrRewritingHistory() throws Exception {
        product.setCategoryCode("DK");
        when(dictionary.listByType("six_dim_C")).thenReturn(List.of(
            item("DK-无明显侧件", "无明显侧件", "光身桌"), item("DK-落地侧板", "落地侧板")));
        when(dictionary.listByType("six_dim_D")).thenReturn(List.of(
            item("DK-板式落地侧板", "板式落地侧板", "板脚")));
        var raw = Map.of("C", List.of("光身桌"), "D", List.of("板脚"));
        var canonical = Map.of("C", List.of("DK-无明显侧件"), "D", List.of("DK-板式落地侧板"));
        assertThat(service.validate(product, raw, false)).isEqualTo(canonical);
        var old = mapper.writeValueAsString(raw);
        product.setSixDimTags(old);
        assertThat(service.reviewWarning(product)).contains("无明显侧件", "板式落地侧板");
        assertThat(service.validate(product, raw, false)).isEqualTo(raw);
        assertThat(product.getSixDimTags()).isEqualTo(old);

        var labels = new AiLabels();
        labels.setSixDimTags(raw);
        labels.setSixDimCertainty(Map.of("C","clear","D","clear"));
        var result = service.predict(product, labels);
        assertThat(result.tags()).isEqualTo(canonical);
        assertThat(result.warning()).isEqualTo(service.reviewWarning(product));
        assertThat(result.certainty()).containsEntry("C","inferred").containsEntry("D","inferred");
        product.setSixDimTags("{\"C\":\"DK-落地侧板\",\"D\":\"板脚\"}");
        assertThat(service.reviewWarning(product)).isNull();
    }

    @Test
    void officeBaseReviewDistinguishesWheelCountFromMobility() throws Exception {
        product.setCategoryCode("OF");
        when(dictionary.listByType("six_dim_D")).thenReturn(List.of(
            item("OF-三脚", "三脚", "三足支架"), item("OF-五星滚轮", "五星滚轮", "五爪带轮脚")));
        for (var pair : List.of(List.of("OF-三脚", "OF-五星滚轮"), List.of("OF-五星滚轮", "OF-三脚"))) {
            var raw = Map.of("D", pair);
            product.setSixDimTags(mapper.writeValueAsString(raw));
            assertThat(service.reviewWarning(product)).contains("三脚", "五星滚轮");
            var labels = new AiLabels();
            labels.setSixDimTags(raw);
            labels.setSixDimCertainty(Map.of("D", "clear"));
            var result = service.predict(product, labels);
            assertThat(result.tags()).isEqualTo(raw);
            assertThat(result.certainty()).containsEntry("D", "inferred");
            assertThat(result.warning()).isEqualTo(service.reviewWarning(product));
        }
        product.setSixDimTags("{\"D\":[\"三足支架\",\"五爪带轮脚\"]}");
        assertThat(service.reviewWarning(product)).contains("底架");
        product.setSixDimTags("{\"D\":\"OF-三脚\",\"F\":\"OF-移动\"}");
        assertThat(service.reviewWarning(product)).isNull();
        product.setCategoryCode("FS");
        product.setSixDimTags("{\"D\":[\"OF-三脚\",\"OF-五星滚轮\"]}");
        assertThat(service.reviewWarning(product)).isNull();
    }

    @ParameterizedTest
    @CsvSource({"LT,F,无装饰,水晶挂饰,调光", "DK,C,无明显侧件,落地侧板,走线孔/线盒"})
    void conflictingBackupGetsReviewWithoutChangingWinner(String cat, String dim, String negative,
            String positive, String independent) throws Exception {
        product.setCategoryCode(cat);
        String first = cat + "-" + negative, other = cat + "-" + positive;
        when(dictionary.listByType("six_dim_" + dim)).thenReturn(List.of(item(first, negative),
            item(other, positive, "有效别名"), item(cat + "-" + independent, independent)));
        var labels = new AiLabels();
        labels.setSixDimTags(Map.of(dim, List.of(first)));
        labels.setSixDimCertainty(Map.of(dim, "clear"));
        labels.setSixDimAlternatives(Map.of(dim, List.of("缺码", "有效别名")));
        var result = service.predict(product, labels);
        assertThat(result.tags()).containsEntry(dim, List.of(first));
        assertThat(result.warning()).contains(negative, positive);
        assertThat(result.conflicts()).containsExactly(dim);
        assertThat(result.certainty()).containsEntry(dim, "inferred");
        assertThat(labels.getSixDimCertainty()).containsEntry(dim, "clear");
        labels.setSixDimAlternatives(Map.of(dim, List.of(first, independent)));
        assertThat(service.predict(product, labels).warning()).isNull();
        labels.setSixDimAlternatives(Map.of(dim, List.of(other)));
        product.setProductTypeCode("LIMITED");
        when(types.listProfiles(cat, "LIMITED")).thenReturn(List.of(
            new KnowledgeProductTypeService.TypeProfile("test", "测试",
                mapper.writeValueAsString(Map.of(dim, Map.of("optionCodes", List.of(first)))), "")));
        var limited = service.predict(product, labels);
        assertThat(limited.warning()).isNull();
        assertThat(limited.certainty()).containsEntry(dim, "clear");
    }

    @Test
    void compatiblePairStillRequiresBothOptionsInTheCurrentType() throws Exception {
        product.setCategoryCode("LT");
        product.setProductTypeCode("LIMITED_LIGHT");
        when(dictionary.listByType("six_dim_F")).thenReturn(List.of(
            item("LT-无装饰", "无装饰"), item("LT-调光", "调光")));
        when(types.listProfiles("LT", "LIMITED_LIGHT")).thenReturn(List.of(
            new KnowledgeProductTypeService.TypeProfile("limited", "测试灯具", """
                {"F":{"optionCodes":["LT-无装饰"]}}
                """, "")));
        var tags = Map.of("F", List.of("LT-无装饰", "LT-调光"));
        product.setSixDimTags(mapper.writeValueAsString(tags));
        assertThat(service.validate(product, tags, false)).isEqualTo(tags);
        assertThatThrownBy(() -> service.validate(product, tags, true)).hasMessageContaining("适用词表");
        product.setSixDimTags("{}");
        assertThatThrownBy(() -> service.validate(product, tags, false)).hasMessageContaining("适用词表");
        assertThat(service.suggestions(product, tags)).containsEntry("F", List.of("LT-无装饰"));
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
        assertThat(service.suggestions(product,tags)).isEqualTo(Map.of("B",List.of("FS-无靠背"),"F",List.of("FS-移动")));
        var labels = new AiLabels();
        labels.setSixDimTags(tags);
        labels.setSixDimCertainty(Map.of("B","inferred","F","clear"));
        labels.setSixDimAlternatives(Map.of("B",List.of("无靠背")));
        var prediction = service.predict(product, labels);
        assertThat(prediction.tags()).containsOnlyKeys("F").containsEntry("F",List.of("FS-椅背升降","FS-移动"));
        assertThat(prediction.certainty()).containsEntry("B","unknown").containsEntry("F","clear");
    }

    @Test
    void fallbackRespectsScopeAndUnknownWhileCompatiblePrimaryValuesSurvive() throws Exception {
        chair();
        AiLabels labels = mapper.readValue("""
            {"sixDimTags":{"A":["办公椅"],"C":["固定扶手","无扶手","侧摆写字板"],"F":["腰托","脚踏"]},
             "sixDimCertainty":{"a":"CLEAR","C":"clear","F":"inferred"},
             "sixDimAlternatives":{"A":["旧词","方座","圆片座"],"C":["无扶手"],"F":["头枕"]}}
            """, AiLabels.class);
        var result = service.predict(product, labels);
        assertThat(result.tags()).containsEntry("A", List.of("OF-方座"))
            .containsEntry("C", List.of("OF-固定扶手","OF-摆入式写字板"))
            .containsEntry("F", List.of("OF-腰靠","OF-脚踏"));
        assertThat(result.certainty()).hasSize(6).containsEntry("A","inferred").containsEntry("C","inferred")
            .containsEntry("B","unknown").containsEntry("F","inferred");
        assertThat(labels.getSixDimAlternatives().get("A")).containsExactly("旧词","方座");
        labels.setSixDimCertainty(Map.of("F","unknown","A","unknown"));
        assertThat(service.predict(product, labels).tags()).doesNotContainKeys("F","A");
    }

    @Test
    void acceptsExactDisplayedMaterialPairsButRejectsWrongNameCodeAndSource() throws Exception {
        product.setCategoryCode("SF");
        when(dictionary.listByType("material")).thenReturn(List.of(item("WO","实木"),item("FABRIC","布艺"),item("MESH","网布")));
        when(dictionary.listByType("fabric")).thenReturn(List.of(item("WB","网布")));
        var labels = new AiLabels();
        labels.setSixDimTags(Map.of("E", List.of("实木=material:WO","布艺=material:FABRIC","网布=fabric:WB")));
        labels.setSixDimCertainty(Map.of("E","clear"));
        var result = service.predict(product, labels);
        assertThat(result.tags()).containsEntry("E",List.of("material:WO","material:FABRIC","fabric:WB"));
        assertThat(result.certainty()).containsEntry("E","clear");
        labels.setSixDimTags(Map.of("E", List.of("实木=material:FABRIC","实木=fabric:WO","网布","实木=material:REMOVED")));
        assertThat(service.predict(product, labels).certainty()).containsEntry("E","unknown");
        assertThat(service.predict(product, labels).tags()).isEmpty();
    }

    @Test
    void malformedAuxiliaryFieldsCannotTurnUnratedValuesIntoClearEvidence() throws Exception {
        chair();
        var labels = mapper.readValue("""
            {"sixDimTags":{"A":"圆座"},"sixDimCertainty":{"A":0.93,"B":"high"},"sixDimAlternatives":"没有"}
            """, AiLabels.class);
        var result = service.predict(product, labels);
        assertThat(result.tags()).containsEntry("A",List.of("OF-圆片座"));
        assertThat(result.certainty()).containsEntry("A","inferred").containsEntry("B","unknown");
    }

    @Test
    void retiredEquivalentAndCurrentCodeResolveOnce() throws Exception {
        product.setCategoryCode("PD");
        when(dictionary.listByType("six_dim_C")).thenReturn(List.of(item("PD-片间铰链","片间铰链","合页铰接")));
        assertThat(service.validate(product,Map.of("C", List.of("PD-合页铰接","合页铰接","片间铰链")),false))
            .containsEntry("C", List.of("PD-片间铰链"));
    }

    private void partition() throws Exception {
        product.setCategoryCode("PD");
        when(dictionary.listByType("six_dim_A")).thenReturn(List.of(
            item("PD-单片直立","单片直立","直立隔断"), item("PD-双片折屏","双片折屏")));
        when(dictionary.listByType("six_dim_C")).thenReturn(List.of(
            item("PD-无连接单片","无连接单片","独立屏","单片无铰"), item("PD-壁侧接头","壁侧接头"),
            item("PD-片间铰链","片间铰链"), item("PD-隐藏连接","隐藏连接","暗铰"),
            item("PD-轨道连接","轨道连接"), item("PD-墙端锁扣","墙端锁扣")));
    }

    @ParameterizedTest
    @CsvSource({"无连接单片,轨道连接", "独立屏,壁侧接头", "单片无铰,墙端锁扣",
        "PD-无连接单片,片间铰链", "无连接单片,暗铰"})
    void ambiguousConnectionPairIsHeldInBothOrdersEvenBeforeScopeFiltering(String negative, String other) throws Exception {
        partition();
        when(types.listProfiles("PD", "LIMITED")).thenReturn(List.of(
            new KnowledgeProductTypeService.TypeProfile("limited", "仅单片", """
                {"C":{"optionCodes":["PD-无连接单片"]}}
                """, "")));
        for (var pair : List.of(List.of(negative, other), List.of(other, negative))) {
            product.setProductTypeCode(null);
            var c = Map.of("C", pair);
            assertThatThrownBy(() -> service.validate(product, c, false)).hasMessageContaining("不能同时选择");
            for (String type : new String[]{null, "LIMITED"}) {
                product.setProductTypeCode(type);
                for (boolean fallback : List.of(false, true)) {
                    var labels = new AiLabels();
                    labels.setSixDimCertainty(Map.of("C", "clear"));
                    labels.setSixDimTags(fallback ? Map.of() : c);
                    labels.setSixDimAlternatives(fallback ? c : Map.of("C", List.of("无连接单片")));
                    var result = service.predict(product, labels);
                    assertThat(result.tags()).isEmpty();
                    assertThat(result.certainty()).containsEntry("C", "unknown");
                    assertThat(result.warning()).contains("无连接单片");
                    labels.setSixDimCertainty(Map.of("C", "unknown"));
                    assertThat(service.predict(product, labels).warning()).isNull();
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"A,直立隔断,PD-单片直立", "C,独立屏,PD-无连接单片", "C,单片 无铰,PD-无连接单片"})
    void ambiguousAliasHoldsAiOnlyAndDoesNotSuppressExplicitCode(String dim, String raw, String code) throws Exception {
        partition();
        var labels = new AiLabels();
        labels.setSixDimTags(Map.of(dim, raw));
        labels.setSixDimAlternatives(Map.of(dim, List.of(code)));
        labels.setSixDimCertainty(Map.of(dim, "clear"));
        var result = service.predict(product, labels);
        assertThat(result.tags()).isEmpty();
        assertThat(result.warning()).contains("片数");
        assertThat(service.validate(product, Map.of(dim, raw), false)).containsEntry(dim, List.of(code));
        labels.setSixDimTags(Map.of(dim, List.of(raw, code)));
        assertThat(service.predict(product, labels).tags()).containsEntry(dim, List.of(code));
        labels.setSixDimTags(Map.of(dim, code));
        assertThat(service.predict(product, labels).certainty()).containsEntry(dim, "clear");
    }

    @Test
    void manualReviewWarnsWithoutRewritingMixedConfigurationsOrHistory() throws Exception {
        partition();
        product.setSixDimTags("{\"A\":\"双片折屏\",\"C\":\"独立屏\"}");
        assertThat(service.reviewWarning(product)).contains("双片折屏", "无连接单片");
        assertThat(product.getSixDimTags()).contains("独立屏");
        var tags = service.validate(product, Map.of("A", "单片直立", "C", "暗铰"), true);
        assertThat(tags).containsEntry("C", List.of("PD-隐藏连接"));
        product.setSixDimTags(mapper.writeValueAsString(tags));
        assertThat(service.reviewWarning(product)).contains("单片直立", "隐藏连接");
        product.setSixDimTags("{\"A\":\"PD-单片直立\",\"C\":\"PD-合页铰接\"}");
        assertThat(service.reviewWarning(product)).contains("片间铰链");
        product.setCategoryCode("FS");
        assertThat(service.reviewWarning(product)).isNull();
    }

    @Test
    void equallyClearOutlineWinsWithReviewAndIndependentInterfaceSurvivesEitherOrder() throws Exception {
        partition();
        var labels = new AiLabels();
        labels.setSixDimCertainty(Map.of("A","clear","C","clear"));
        for (var contacts : List.of(List.of("独立屏","壁侧接头"), List.of("壁侧接头","独立屏"))) {
            labels.setSixDimTags(Map.of("A", List.of("双片折屏"), "C", contacts));
            var result = service.predict(product, labels);
            assertThat(result.tags()).containsEntry("A", List.of("PD-双片折屏"))
                .containsEntry("C", List.of("PD-壁侧接头"));
            assertThat(result.certainty()).containsEntry("A", "inferred").containsEntry("C", "inferred");
            assertThat(result.warning()).contains("双片折屏","无连接单片");
        }
        labels.setSixDimTags(Map.of("A",List.of("双片折屏"),"C",List.of("片间铰链","墙端锁扣")));
        var valid = service.predict(product,labels);
        assertThat(valid.warning()).isNull();
        assertThat(valid.certainty()).containsEntry("A","clear").containsEntry("C","clear");
    }

    @Test
    void strongerConnectionAndPrimaryValuesWinAndUnknownDoesNotWarn() throws Exception {
        partition();
        var labels = new AiLabels();
        labels.setSixDimTags(Map.of("A", List.of("单片直立"), "C", List.of("暗铰")));
        labels.setSixDimCertainty(Map.of("A","inferred","C","clear"));
        var result = service.predict(product, labels);
        assertThat(result.tags()).containsOnlyKeys("C").containsEntry("C",List.of("PD-隐藏连接"));
        assertThat(result.certainty()).containsEntry("A","unknown").containsEntry("C","clear");
        assertThat(result.warning()).contains("单片直立","隐藏连接");

        labels.setSixDimTags(Map.of("A",List.of("单片直立")));
        labels.setSixDimCertainty(Map.of("A","clear","C","clear"));
        labels.setSixDimAlternatives(Map.of("C",List.of("片间铰链","轨道连接")));
        result = service.predict(product,labels);
        assertThat(result.tags()).containsEntry("C",List.of("PD-轨道连接"));
        assertThat(result.certainty()).containsEntry("A","clear").containsEntry("C","inferred");
        labels.setSixDimCertainty(Map.of("A","clear","C","unknown"));
        result = service.predict(product,labels);
        assertThat(result.tags()).containsOnlyKeys("A");
        assertThat(result.warning()).isNull();
    }
}
