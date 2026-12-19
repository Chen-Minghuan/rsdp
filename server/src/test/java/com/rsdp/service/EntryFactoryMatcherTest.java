package com.rsdp.service;

import com.rsdp.entity.FactoryMaster;
import com.rsdp.util.ExcelHeaderNormalizer;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class EntryFactoryMatcherTest {
    private FactoryMaster factory(String code, String name) {
        var f = new FactoryMaster();
        f.setFactoryCode(code);
        f.setFactoryName(name);
        return f;
    }

    @Test
    void acceptExplicitSupplierRejectAmbiguousOrModelOnly() {
        var factories = List.of(factory("T001","甲家具"),factory("T002","乙家具"));
        assertEquals("T001",EntryFactoryMatcher.match(List.of(Map.of(0,"甲家具报价表"),Map.of(0,"型号",1,"工厂价",2,"厂家型号")),1,factories));
        assertEquals("T002",EntryFactoryMatcher.match(List.of(Map.of(0,"厂家编号"),Map.of(0," t002 ")),0,factories));
        assertNull(EntryFactoryMatcher.match(List.of(Map.of(0,"型号"),Map.of(0,"T001")),0,factories));
        assertNull(EntryFactoryMatcher.match(List.of(Map.of(0,"工厂"),Map.of(0,"T001"),Map.of(0,"T002")),0,factories));
        assertNull(EntryFactoryMatcher.match(List.of(Map.of(0,"厂家：甲家具")),0,
            List.of(factory("T001","甲家具"),factory("T003","甲家具"))));
    }

    @Test
    void localPriceHeadingsKeepModelAndPhysicalRow() {
        var service=org.mockito.Mockito.mock(ExcelAiImportService.class,org.mockito.Mockito.CALLS_REAL_METHODS);
        var rows=new java.util.ArrayList<ExcelAiImportService.IndexedRow>();
        for (int i=0;i<3;i++) {
            rows.add(new ExcelAiImportService.IndexedRow(i*3,
                Map.of(0,"MN"+i,1,"名称",2,"长*宽*高(mm)",3,i==1?"真皮":"棉麻",4,"材质"),Map.of()));
            rows.add(new ExcelAiImportService.IndexedRow(i*3+1,Map.of(1,"左扶手",2,"1800",3,"1300"),Map.of()));
        }
        var parts=service.entrySections(rows);
        assertEquals(2,parts.size());
        assertEquals(4,parts.getFirst().size());
        assertEquals("型号",parts.getFirst().getFirst().values().get(0));
        assertEquals("价格-真皮",parts.getLast().getFirst().values().get(3));
        assertEquals("MN2",parts.getFirst().getLast().values().get(0));
        assertEquals(7,parts.getFirst().getLast().physicalRowIndex());
        assertFalse(rows.getLast().values().containsKey(0));
    }

    @Test
    void mergeTieredSellingPriceHeaderWithoutConsumingProduct() {
        var second = Map.of(1,"平面图",2,"原版图片色",3,"50元布艺",4,"100元布艺");
        var headers = ExcelHeaderNormalizer.mergeHeaderRows(List.of(Map.of(0,"型号",2,"销售价"),second));
        assertEquals("销售价-100元布艺",headers.get(4));
        assertFalse(ExcelHeaderNormalizer.looksLikeHeaderRow(Map.of(0,"JL1760",2,"2400",3,"50元布艺")));
    }
}
