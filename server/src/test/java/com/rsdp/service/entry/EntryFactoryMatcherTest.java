package com.rsdp.service.entry;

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
    void mergeTieredSellingPriceHeaderWithoutConsumingProduct() {
        var second = Map.of(1,"平面图",2,"原版图片色",3,"50元布艺",4,"100元布艺");
        var headers = ExcelHeaderNormalizer.mergeHeaderRows(List.of(Map.of(0,"型号",2,"销售价"),second));
        assertEquals("销售价-100元布艺",headers.get(4));
        assertFalse(ExcelHeaderNormalizer.looksLikeHeaderRow(Map.of(0,"JL1760",2,"2400",3,"50元布艺")));
    }
}
