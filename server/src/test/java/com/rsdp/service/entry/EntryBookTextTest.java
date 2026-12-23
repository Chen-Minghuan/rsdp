package com.rsdp.service.entry;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class EntryBookTextTest {
    @Test void onlySeparatesLatinNamePrefixesWhenTheModelHasAnExplicitBoundary() {
        var mapping=Map.of("型号品名","externalCode,productName");
        for (String raw:List.of("AB-C12\nWAVE床","AB-C12 \r\n WAVE床","AB-C12 WAVE床")) {
            var row=Map.of("型号品名",raw);
            assertEquals("AB-C12",ExcelRowFields.resolveRowExternalCode(row,mapping));
            assertEquals("WAVE床",ExcelRowFields.resolveRowProductName(row,mapping));
            assertEquals(Map.of("型号","AB-C12","品名","WAVE床"),EntryBookText.sheet(row,mapping,Set.of()));
        }
        assertEquals(Map.of("品名","AB-C12CC床"),
            EntryBookText.sheet(Map.of("型号品名","AB-C12CC床"),mapping,Set.of()));
        for (String raw:List.of("AB-C12\nWAVE床 299/套","AB-C12\nWAVE床\n其他","AB-C12\nWAVE床 13800001111")) {
            assertTrue(EntryBookText.sheet(Map.of("型号品名",raw),mapping,Set.of()).isEmpty());
        }
    }

    @Test void doesNotTreatShiftedDimensionsAsMaterialOrMoveThemToSize() {
        String size="产品尺寸(毫米)\nW*D*H\nSIZE（MM）";
        var mapping=Map.of(size,"dimensions","材质","materialTags");
        for(String v:List.of("2800*1040*780H","２２７×１３３×６３/８５H","120 x 80 x 75 cm","2.6米",
                "2400*1050*760-\n970H","2300*1200*810\n（此尺寸有误差）","内尺寸\n950*850*900H\n外展尺寸：\n1180*1050*900H")) {
            assertTrue(EntryBookText.sizeInMaterial(v));
            assertTrue(EntryBookText.sheet(Map.of("材质",v),mapping,Set.of()).isEmpty());
        }
        assertFalse(EntryBookText.sizeInMaterial("棉麻 2.6米"));
        assertEquals(Map.of("尺寸","2800*1040*780H","材质","橡木 20×40"),
            EntryBookText.sheet(Map.of(size,"2800*1040*780H","材质","橡木 20×40"),mapping,Set.of()));
        assertTrue(EntryBookText.sheet(Map.of(size,"2800*1040*780H"),mapping,Set.of(size)).isEmpty());
    }

    @Test void combinedColumnRetainsModelAndNameAsDistinctEvidence() {
        String h="型号品名\nITEM NO/DESCRIPTION";
        var mapping=Map.of(h,"externalCode,productName");
        for(String value:List.of("AB-S12 测试沙发","ＡＢ－Ｓ１２／测试沙发","AB-S12测试沙发",
                "AB-S12\n测试沙发","AB-S12 \r\n 测试沙发")) {
            assertEquals(Map.of("型号","AB-S12","品名","测试沙发"),EntryBookText.sheet(Map.of(h,value),mapping,Set.of()));
        }
        assertEquals(Map.of("型号","8123","品名","测试凳"),
            EntryBookText.sheet(Map.of(h,"8123 测试凳"),mapping,Set.of()));
        assertEquals(Map.of("品名","系列甲 测试沙发"),
            EntryBookText.sheet(Map.of(h,"系列甲 测试沙发"),mapping,Set.of()));
        assertEquals(Map.of("品名","AB-S12 测试沙发"),
            EntryBookText.sheet(Map.of("品名","AB-S12 测试沙发"),Map.of("品名","productName"),Set.of()));
        assertTrue(EntryBookText.sheet(Map.of("材质\n其他说明","内部"),
            Map.of("材质\n其他说明","materialTags"),Set.of()).isEmpty());
    }

    @Test void neverSplitsRejectedOrPriceCellsIntoExportablePieces() {
        for(String h:List.of("型号品名","型 号\n品 名")) {
            var mapping=Map.of(h,"productName,externalCode");
            for(String v:List.of("13800001111 测试凳","AB-1 测试凳 1999/套","AB-1 测试凳 138-0000-1234",
                    "13800001111\n测试凳","AB-1\n测试凳 1999/套","AB-1\n测试凳\n其他信息")) {
                assertTrue(EntryBookText.sheet(Map.of(h,v),mapping,Set.of()).isEmpty());
            }
            assertTrue(EntryBookText.sheet(Map.of(h,"AB-1 测试凳"),mapping,Set.of(h)).isEmpty());
        }
        assertTrue(EntryBookText.sheet(Map.of("客\n户名称","AB-1 测试凳"),
            Map.of("客\n户名称","externalCode,productName"),Set.of()).isEmpty());
    }

    @Test void importAndTextComparisonAgreeOnTwoLineIdentity() {
        var mapping=Map.of("型号品名","externalCode,productName");
        for(String sep:List.of("\n","\r\n"," \r\n ")) {
            var row=Map.of("型号品名","AB-S12"+sep+"测试沙发 双人位");
            var facts=EntryBookText.sheet(row,mapping,Set.of());
            assertEquals("AB-S12",ExcelRowFields.resolveRowExternalCode(row,mapping));
            assertEquals("测试沙发 双人位",ExcelRowFields.resolveRowProductName(row,mapping));
            assertEquals(Map.of("型号","AB-S12","品名","测试沙发 双人位"),facts);
        }
        for(String v:List.of("脚凳\n圆形","AB-1\nAB-2","AB-1\n测试凳\n多行描述")) {
            assertEquals(v,ExcelRowFields.resolveRowExternalCode(Map.of("型号品名",v),mapping));
        }
    }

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
