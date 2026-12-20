package com.rsdp.service;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import static org.junit.jupiter.api.Assertions.*;

class EntrySheetFactsTest {
    @Test void verifiesDependenciesAndRejectsStaleMissingAndTotals() throws Exception {
        try (var book=new XSSFWorkbook()) {
            var sheet=book.createSheet();
            var row=sheet.createRow(0);
            row.createCell(0).setCellValue(100);
            row.createCell(1).setCellValue(.4);
            row.createCell(2).setCellFormula("A1*$B$1");
            row.createCell(3).setCellFormula("SUM(A1:B1)");
            row.createCell(4).setCellFormula("A1*F1");
            book.getCreationHelper().createFormulaEvaluator().evaluateAll();
            var data=new HashMap<>(Map.of("出厂价","40","总计","100.4","另一列","0"));
            var headers=Map.of(2,"出厂价",3,"总计",4,"另一列");
            new EntrySheetFacts(sheet).annotate(0,headers,data);
            assertEquals("C1",data.get("__checked__出厂价"));
            assertTrue(data.containsKey("__sum__总计"));
            assertFalse(data.containsKey("__checked__另一列"));
            row.getCell(0).setCellValue(200);
            data.remove("__checked__出厂价");
            new EntrySheetFacts(sheet).annotate(0,headers,data);
            assertFalse(data.containsKey("__checked__出厂价"));
        }
    }

    @Test void recognizesOnlyMaterialHeadersSupportedByNumericCells() {
        var prices=List.of("100","200","320");
        assertEquals("常规面料",ExcelAiImportService.entryGradeHeader("常规面料单价（元）",prices));
        assertEquals("布艺/西皮",ExcelAiImportService.entryGradeHeader("布艺/西皮",prices));
        assertNull(ExcelAiImportService.entryGradeHeader("超常规面料另行报价",prices));
        assertNull(ExcelAiImportService.entryGradeHeader("布艺/西皮",List.of("红","蓝","白")));
    }

    @Test void infersCompositionFromCompleteSameColumnFormulaOnly() {
        assertEquals(Map.of(5,1,6,1,7,3),EntryRelations.quantities("$G$5+G6+G7*3",8));
        assertEquals(Map.of(5,1,6,1),EntryRelations.quantities("SUM(G5:G6)",7));
        assertEquals(Map.of(5,2,6,1),EntryRelations.quantities("G5+G6+G5",8));
        for(String bad:List.of("G5+G8","G6+I7","G5+G7*0","G5+G7*1000","G5*0.8","SUM(G1:G99)"))
            assertTrue(EntryRelations.quantities(bad,8).isEmpty(),bad);
        assertEquals(Set.of(new EntryRelations.Cell("座椅",16)),EntryRelations.links(Map.of("__formula__单价","'[1]座椅'!$F$16")));
    }

    @Test void distinguishesRows() {
        assertEquals("bundle",EntrySheetFacts.role(Map.of("类别","超晶石：一桌三椅")));
        assertEquals("module",EntrySheetFacts.role(Map.of("规格","模块03")));
        assertEquals("total",EntrySheetFacts.role(Map.of("品名","合计")));
        assertEquals("single",EntrySheetFacts.role(Map.of("材质","模块03")));
    }
}
