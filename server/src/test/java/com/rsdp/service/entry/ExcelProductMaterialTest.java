package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.product.RspuCodeService;
import com.rsdp.service.system.AuditLogService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExcelProductMaterialTest {
    private static final String RAW = "烟熏欧橡木皮+碳素钢脚架";
    private static final Map<String, List<CategoryDict>> DICTS = Map.of("material", List.of(
        material("WO", "实木"), material("MT", "金属/不锈钢/黄铜"), material("GL", "玻璃")));
    private final ObjectMapper json = new ObjectMapper();
    private final RspuMapper products = mock(RspuMapper.class);
    private final ExcelProductWriter writer = new ExcelProductWriter(products, null, null,
        mock(AuditLogService.class), null, json, mock(DataScopeHelper.class), mock(RspuCodeService.class),
        null, null, new ExcelBatchCodec(json), new ExcelRowValidation(null, json));

    private static CategoryDict material(String code, String name) {
        var d = new CategoryDict();
        d.setDictType("material");
        d.setDictCode(code);
        d.setDictName(name);
        d.setStatus("active");
        return d;
    }

    private static ProductImportRow row(String material) {
        var row = new ProductImportRow();
        row.setCategoryCode("TB");
        row.setMaterialTags(material);
        return row;
    }

    private RspuMaster create(ProductImportRow row) {
        var cache = new ExcelBatchData.BatchImportCache();
        cache.entryActor = json.createObjectNode();
        writer.createRspu(row, DICTS, new ArrayList<>(), null, cache, false, null, null);
        var captured = ArgumentCaptor.forClass(RspuMaster.class);
        verify(products).insert(captured.capture());
        return captured.getValue();
    }

    @Test void compoundFactoryTextRemainsInDescriptionAndOriginalRowOnly() {
        var row = row(RAW);
        row.setDescription(EntryAttributes.description(Map.of("材质", RAW), Map.of("材质", "materialTags")));
        var created = create(row);
        assertEquals("[]", created.getMaterialTags());
        assertEquals("材质 · " + RAW, created.getDescription());
        assertEquals(RAW, row.getMaterialTags());
    }

    @Test void exactCodesAndUniqueNamesPreserveOrderAndWholeDictionaryNames() {
        var row = row("wo，实木、金属/不锈钢/黄铜，GL/WO，" + RAW);
        row.setDescription("原配置");
        var created = create(row);
        assertEquals("[\"WO\",\"MT\",\"GL\"]", created.getMaterialTags());
        assertEquals("原配置\n材质 · " + row.getMaterialTags(), created.getDescription());
    }

    @Test void ambiguousNamesDisabledCodesAndPartialMatchesAreNotTags() {
        var disabled = material("OLD", "已停用");
        disabled.setStatus("disabled");
        var result = ExcelProductMaterial.read(row("重名、OLD、已停用、金属、实木贴皮、A"),
            List.of(material("A", "重名"), material("B", "重名"), disabled, material("WO", "实木"),
                material("MT", "金属/不锈钢/黄铜")));
        assertEquals(List.of("A"), result.codes());
        assertFalse(result.complete());
    }

    @Test void onlyFullyMatchedImportCanReplaceUnprotectedTags() {
        var product = new RspuMaster();
        product.setDescription("原有说明");
        product.setMaterialTags("[\"GL\"]");
        for (String raw : List.of(RAW, "WO、" + RAW)) {
            writer.updateExistingRspu(product, row(raw), DICTS, new ArrayList<>());
            assertEquals("[\"GL\"]", product.getMaterialTags());
        }
        writer.updateExistingRspu(product, row("实木"), DICTS, new ArrayList<>());
        assertEquals("[\"WO\"]", product.getMaterialTags());
        assertEquals("原有说明", product.getDescription());
    }

    @Test void fillingGapsAcceptsEmptyArraysButDoesNotReplaceTagsOrDescriptions() {
        var product = new RspuMaster();
        product.setMaterialTags("[]");
        writer.fillExistingRspuGaps(product, row("实木、" + RAW), DICTS);
        assertEquals("[\"WO\"]", product.getMaterialTags());
        assertEquals("材质 · 实木、" + RAW, product.getDescription());
        writer.fillExistingRspuGaps(product, row("玻璃"), DICTS);
        assertEquals("[\"WO\"]", product.getMaterialTags());
        assertEquals("材质 · 实木、" + RAW, product.getDescription());
    }

    @Test void manuallyClearedFieldsStayEmptyOnUpdatesAndGapFilling() {
        var product = new RspuMaster();
        product.setManualOverrideFields("{\"/description\":{\"active\":true},\"/materialTags\":{\"active\":true}}");
        writer.updateExistingRspu(product, row("实木"), DICTS, new ArrayList<>());
        writer.fillExistingRspuGaps(product, row("玻璃"), DICTS);
        assertNull(product.getMaterialTags());
        assertNull(product.getDescription());
    }
}
