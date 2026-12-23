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
    void pdfSummaryKeepsPhysicalCoordinatesAndSeparatesChangedPriceHeaders() {
        var envelope = new IndexedRow(0, Map.of(0, "品牌", 1, "来源PDF", 2, "页码", 3, "表序号",
            4, "页内行号", 5, "行类型", 6, "C1", 7, "C2", 8, "C3"), Map.of());
        var header = new IndexedRow(1, Map.of(0, "品牌甲", 1, "价格清单.pdf", 5, "表头",
            6, "产品型号", 7, "价格（单价）", 8, "产品规格"), Map.of());
        var unit = new IndexedRow(2, Map.of(0, "品牌甲", 1, "价格清单.pdf", 5, "分组/标题", 8, "W*D*H(cm）"), Map.of());
        var item = new IndexedRow(3, Map.of(0, "品牌甲", 1, "价格清单.pdf", 5, "数据",
            6, "A01", 7, "300", 8, "50*60*80"), Map.of(7, "100+200"));
        var other = new IndexedRow(6, Map.of(0, "品牌甲", 1, "价格清单.pdf", 5, "表头",
            6, "产品型号", 7, "零售价", 8, "产品规格"), Map.of());
        var parts = ExcelSheetLayout.entrySections(List.of(envelope, header, unit, item, other,
            new IndexedRow(7, item.values(), Map.of())));
        assertEquals(2, parts.size());
        var values = ExcelSheetLayout.valuesOf(parts.getFirst());
        var columns = ExcelSheetLayout.detectHeaderLayout(values).mergedHeaders(values);
        assertEquals(Map.of(6, "产品型号", 7, "价格（单价）", 8, "产品规格"), columns);
        assertFalse(ExcelSheetLayout.isRepeatedHeaderRow(ExcelSheetLayout.convertRowToKeyMap(values.get(1), columns)));
        assertEquals(3, parts.getFirst().getLast().physicalRowIndex());
        assertEquals("100+200", parts.getFirst().getLast().formulas().get(7));
        assertEquals("价格清单.pdf", item.values().get(1));

        var mixed = new IndexedRow(4, Map.of(0, "品牌甲", 1, "另一份.pdf", 5, "数据", 6, "B01"), Map.of());
        assertEquals(envelope, ExcelSheetLayout.entrySections(List.of(envelope, header, item, mixed)).getFirst().getFirst());
        var title = new IndexedRow(1, Map.of(0, "品牌甲", 1, "价格清单.pdf", 5, "数据", 7, "春季系列"), Map.of());
        var titled = ExcelSheetLayout.entrySections(List.of(envelope, title,
            new IndexedRow(2, header.values(), Map.of()), item)).getFirst();
        assertEquals(Map.of(7, "春季系列"), titled.getFirst().values());
        assertEquals(1, ExcelSheetLayout.detectHeaderLayout(ExcelSheetLayout.valuesOf(titled)).headerStartIndex());
        assertEquals(envelope, ExcelSheetLayout.entrySections(List.of(envelope, unit, item)).getFirst().getFirst());
        assertEquals(header, ExcelSheetLayout.entrySections(List.of(header, unit, item)).getFirst().getFirst());
    }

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
