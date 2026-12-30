package com.rsdp.service.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.ProductUpdateRequest;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.util.ManualOverrideFields;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductMaterialEditTest {
    private static final String SOURCE = "烟熏欧橡木皮+碳素钢脚架";
    private final RspuMaster product = new RspuMaster();
    private final RspuMapper mapper = mock(RspuMapper.class);
    private final DictService dict = mock(DictService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final ProductSnapshots snapshots = new ProductSnapshots(new ObjectMapper());
    private final ProductEditor editor = new ProductEditor(mapper, null, audit, null, dict, null, null,
        mock(DataScopeHelper.class), snapshots, mock(ProductAiEdits.class));

    @BeforeEach
    void prepare() {
        product.setRspuId("tea");
        product.setDescription("材质 · " + SOURCE);
        product.setMaterialTags(snapshots.writeJson(List.of(SOURCE, "WO")));
        when(mapper.selectForUpdate("tea")).thenReturn(product);
        var wood = new CategoryDict();
        wood.setDictCode("WO");
        when(dict.listByType("material")).thenReturn(List.of(wood));
    }

    @Test
    void renameDoesNotValidateOrMarkOmittedMaterials() {
        var change = new ProductUpdateRequest();
        change.setProductName("大小组合茶几");
        editor.updateProduct("tea", change);
        verifyNoInteractions(dict);
        assertThat(product.getProductName()).isEqualTo("大小组合茶几");
        assertThat(snapshots.materialTags(product)).containsExactly(SOURCE, "WO");
        assertThat(ManualOverrideFields.activePointers(product.getManualOverrideFields())).containsExactly("/productName");
    }

    @Test
    void exactLegacyEchoIsPreservedButNoNewFreeTextCanBeWritten() {
        var change = new ProductUpdateRequest();
        change.setProductName("大小组合茶几");
        change.setMaterialTags(List.of(SOURCE, "WO"));
        editor.updateProduct("tea", change);
        assertThat(product.getProductName()).isEqualTo("大小组合茶几");
        assertThat(ManualOverrideFields.activePointers(product.getManualOverrideFields())).containsExactly("/productName");
        assertThat(snapshots.materialTags(product)).containsExactly(SOURCE, "WO");
        change.setMaterialTags(List.of(SOURCE, "WO", "另一段说明"));
        assertThatThrownBy(() -> editor.updateProduct("tea", change)).isInstanceOf(BusinessException.class);
        change.setMaterialTags(List.of("UNKNOWN"));
        assertThatThrownBy(() -> editor.updateProduct("tea", change)).hasMessageContaining("材质标签不存在");
        verify(mapper, times(1)).updateById(any(RspuMaster.class));
    }

    @Test
    void replacingOrClearingLabelsDoesNotDuplicateExistingSource() {
        var change = new ProductUpdateRequest();
        change.setMaterialTags(List.of("wo"));
        editor.updateProduct("tea", change);
        assertThat(snapshots.materialTags(product)).containsExactly("WO");
        assertThat(product.getDescription()).isEqualTo("材质 · " + SOURCE);
        change.setMaterialTags(List.of());
        editor.updateProduct("tea", change);
        assertThat(snapshots.materialTags(product)).isEmpty();
        assertThat(product.getDescription()).isEqualTo("材质 · " + SOURCE);
        assertThat(ManualOverrideFields.activePointers(product.getManualOverrideFields())).containsExactly("/materialTags");
    }

    @Test
    void unifiedEditorPreservesOtherwiseLostSourceAndAuditsBeforeAndAfter() {
        product.setDescription("已核对外形");
        var change = new ProductUpdateRequest();
        change.setMaterialTags(List.of());
        editor.updateSingleProduct("tea", change, false);
        var saved = ArgumentCaptor.forClass(RspuMaster.class);
        verify(mapper).update(saved.capture(), any());
        assertThat(saved.getValue().getDescription()).isEqualTo("已核对外形\n材质原文 · " + SOURCE);
        assertThat(saved.getValue().getMaterialTags()).isEqualTo("[]");
        var before = ArgumentCaptor.forClass(RspuMaster.class);
        verify(audit).logUpdate(eq("rspu_master"), eq("tea"), before.capture(), same(product), any());
        assertThat(before.getValue().getDescription()).isEqualTo("已核对外形");
    }
}
