package com.rsdp.service.entry;

import com.rsdp.service.entry.ExcelWorkbookReader.IndexedRow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExcelSheetLayoutTest {

    @Test
    void localPriceHeadingsKeepModelAndPhysicalRow() {
        var rows = new ArrayList<IndexedRow>();
        for (int i = 0; i < 3; i++) {
            rows.add(new IndexedRow(i * 3, Map.of(0, "MN" + i, 1, "名称", 2, "长*宽*高(mm)",
                3, i == 1 ? "真皮" : "棉麻", 4, "材质"), Map.of()));
            rows.add(new IndexedRow(i * 3 + 1, Map.of(1, "左扶手", 2, "1800", 3, "1300"), Map.of()));
        }
        var parts = ExcelSheetLayout.entrySections(rows);
        assertEquals(2, parts.size());
        assertEquals(4, parts.getFirst().size());
        assertEquals("型号", parts.getFirst().getFirst().values().get(0));
        assertEquals("价格-真皮", parts.getLast().getFirst().values().get(3));
        assertEquals("MN2", parts.getFirst().getLast().values().get(0));
        assertEquals(7, parts.getFirst().getLast().physicalRowIndex());
        assertFalse(rows.getLast().values().containsKey(0));
    }

    @Test
    void readsPhysicalRowsAndFormulasFromTheSelectedSheet() throws IOException {
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            workbook.createSheet("说明");
            var sheet = workbook.createSheet("报价");
            var header = sheet.createRow(2);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("价格");
            var data = sheet.createRow(6);
            data.createCell(0).setCellValue("A101");
            data.createCell(1).setCellFormula("100+30");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateAll();
            workbook.write(output);
            var rows = ExcelWorkbookReader.parseExcelRaw(output.toByteArray(), 1);
            assertEquals(List.of(2, 6), rows.stream().map(IndexedRow::physicalRowIndex).toList());
            assertEquals("100+30", rows.getLast().formulas().get(1));
            assertEquals("A101", rows.getLast().values().get(0));
            assertEquals(2, ExcelWorkbookReader.listSheets(output.toByteArray(), "sample.xlsx").size());
        }
    }

    @Test
    void fillsOnlyPopulatedColumnsAndDisambiguatesRepeatedHeaders() {
        List<Map<Integer, String>> rows = List.of(
            Map.of(0, "型号", 2, "价格", 3, "价格"),
            Map.of(0, "A01", 1, "左", 2, "100", 3, "200", 4, ""));
        var layout = ExcelSheetLayout.detectHeaderLayout(rows);
        assertEquals(Map.of(0, "型号", 1, "未命名列B", 2, "价格", 3, "价格#2"), layout.mergedHeaders(rows));
        assertTrue(ExcelSheetLayout.detectHeaderLayout(List.of()).mergedHeaders(List.of()).isEmpty());
    }
}
