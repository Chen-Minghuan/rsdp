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

class StructureConflictsTest {
    private final DictService dict = mock(DictService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final SixDimSelectionService service = new SixDimSelectionService(new DictResolverService(dict, mapper),
        mock(KnowledgeProductTypeService.class), mapper);
    private final RspuMaster product = new RspuMaster();

    private CategoryDict term(String name) {
        CategoryDict d = new CategoryDict();
        d.setParentCode(product.getCategoryCode());
        d.setDictName(name);
        d.setDictCode(d.getParentCode() + "-" + name);
        return d;
    }

    @ParameterizedTest
    @CsvSource({"DT,D,四直腿,双侧板脚", "DT,D,四直腿,开孔板脚", "TB,D,三脚底座,双侧板脚",
        "FS,D,三脚支撑,四直腿", "FS,C,无扶手,扶手软垫", "SF,C,无扶手,可调扶手", "BS,D,悬臂架,四脚底座",
        "FS,B,板面壳体靠背,张拉靠背", "FS,B,悬空靠背,连体座背", "FS,C,无扶手,框架扶手",
        "FS,D,单点悬挂,双点悬挂", "MT,A,二折垫,三折", "BS,D,闭合侧框,四直腿", "OF,D,双柱底座,中央柱底座"})
    void contradictionsRequireReviewInEitherOrder(String category, String dim, String a, String b) {
        product.setCategoryCode(category);
        when(dict.listByType("six_dim_" + dim)).thenReturn(List.of(term(a),term(b)));
        for (List<String> pair : List.of(List.of(a,b),List.of(b,a))) {
            assertThatThrownBy(() -> service.validate(product,Map.of(dim,pair),false))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能同时选择");
            var labels = new AiLabels();
            labels.setSixDimTags(Map.of(dim,pair));
            labels.setSixDimCertainty(Map.of(dim,"clear"));
            labels.setSixDimAlternatives(Map.of(dim,List.of(a)));
            var prediction = service.predict(product,labels);
            assertThat(prediction.tags()).doesNotContainKey(dim);
            assertThat(prediction.certainty()).containsEntry(dim,"unknown");
            assertThat(prediction.warning()).contains("矛盾");
        }
    }

    @Test
    void legCountAndLegDirectionCanBothBeCorrect() {
        assertThat(StructureConflicts.ambiguous("D", List.of("BS-四直腿","BS-四脚底座"))).isFalse();
        assertThat(StructureConflicts.ambiguous("D", List.of("FS-三脚支撑","FS-外撇腿"))).isFalse();
    }

    @Test
    void plateCountAndHoleMayCoexistAndAliasesResolveWithinCategory() {
        product.setCategoryCode("DT");
        var plate = term("双侧板脚");
        plate.setAliases("[\"双板腿\"]");
        when(dict.listByType("six_dim_D")).thenReturn(List.of(plate,term("开孔板脚")));
        assertThat(service.validate(product,Map.of("D",List.of("双板腿","开孔板脚")),false))
            .containsEntry("D",List.of("DT-双侧板脚","DT-开孔板脚"));
    }

    @Test
    void tensionedSeatDoesNotImplyBackOrUpholstery() {
        product.setCategoryCode("FS");
        when(dict.listByType("six_dim_B")).thenReturn(List.of(term("张拉座面"),term("无靠背"),term("张拉靠背")));
        when(dict.listByType("six_dim_F")).thenReturn(List.of(term("无填充绷面"),term("局部软包")));
        assertThat(service.validate(product, Map.of("B",List.of("无靠背","张拉座面")),false))
            .containsEntry("B",List.of("FS-无靠背","FS-张拉座面"));
        assertThatThrownBy(() -> service.validate(product,Map.of("B",List.of("无靠背","张拉靠背")),false))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.validate(product,Map.of("F",List.of("无填充绷面","局部软包")),false))
            .isInstanceOf(BusinessException.class);
    }
}
