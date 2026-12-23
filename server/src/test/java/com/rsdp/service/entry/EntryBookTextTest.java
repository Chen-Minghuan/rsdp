package com.rsdp.service.entry;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class EntryBookTextTest {
    @Test void allowlistNeverExportsPriceOrFreeText() {
        var row=Map.of("规格","双人位","客户名称","张三","产品名称","手机13888888888","尺寸","2400×800",
            "材质","橡木","型号","Ａ-123","系列","1234","备注","收件人");
        var mapping=Map.of("客户名称","productName","产品名称","productName","尺寸","dimensions","型号","externalCode",
            "规格","sizeCode","材质","materialTags");
        assertEquals(Map.of("尺寸","2400×800","型号","A-123","材质","橡木"),EntryBookText.sheet(row,mapping,Set.of("规格")));
    }

    @Test void onlyExplicitlyMappedProductColumnsMayLeaveTheWorkbook() {
        var row=Map.of("品名","茶几","规格","内部特供","系列名称","定制系列","材质","供应商备注");
        assertEquals(Map.of("品名","茶几"),EntryBookText.sheet(row,
            Map.of("品名","productName","系列名称","description","材质",""),Set.of()));
        assertTrue(EntryBookText.sheet(row,null,Set.of()).isEmpty());
        assertEquals(Map.of("品名","茶几","系列","定制系列"),EntryBookText.sheet(row,
            Map.of("品名","productName","系列名称","productName"),Set.of()));
    }

    @Test void rejectsMixedContactAndUnitPricesAfterNormalization() {
        for (String value:List.of("白蜡木椅 138-0000-1234","茶几 138 0000 1234","椅（０２１）１２３４５６７８",
            "餐桌 2999/套","椅 １，２００．００ ／ 把","桌 98.50/pc","茶几 2900 一套",
            "桌 abcdabcd-abcd-abcd-abcd-abcdabcdabcd")) {
            assertTrue(EntryBookText.sheet(Map.of("品名",value),Map.of("品名","productName"),Set.of()).isEmpty(),value);
        }
    }
}
