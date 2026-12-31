package com.rsdp.service.entry;

import com.rsdp.dto.request.*;
import com.rsdp.dto.response.PreviewDataGroup;
import com.rsdp.dto.response.PreviewDataVariant;
import com.rsdp.util.AesEncryptionUtil;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** 用合成报价表核对同序号的规格厂号、双档报价、独立商品图及合并商品图。仅用于隔离库。 */
final class EntryModelVariantChecks {
    private EntryModelVariantChecks() {}

    private record Line(int row, int serial, String model, String name, String category, int width, int price) {}

    private static final List<Line> LINES = List.of(
        new Line(2, 1, "B400101", "书桌", "DK", 1400, 5850),
        new Line(5, 1, "B400102", "书桌", "DK", 1600, 6300),
        new Line(8, 1, "B400103", "书桌", "DK", 1800, 6750),
        new Line(11, 1, "B400104", "书桌", "DK", 2000, 7200),
        new Line(12, 2, "B530401", "装饰柜", "FC", 1200, 5400),
        new Line(13, 2, "B530402", "装饰柜", "FC", 1500, 6300),
        new Line(14, 2, "B530403", "装饰柜", "FC", 1800, 7650),
        new Line(15, 3, "B5305", "装饰柜", "FC", 1000, 8250),
        new Line(16, 4, "B5306", "装饰柜", "FC", 800, 7200),
        new Line(17, 5, "B530801", "装饰桌", "TB", 1200, 2400),
        new Line(18, 5, "B530802", "装饰桌", "TB", 1400, 2700));

    static void verify(EntryExcelIT t) throws Exception {
        // 每次运行独立的工厂命名空间，原厂号保持不变。
        String factory = "V" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        t.db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES(?,?,'A')",
            factory, "规格回归工厂" + factory);
        var upload = t.service.upload(workbook(), 0);
        String id = upload.getBatchId();
        var settings = new ExcelAiMappingRequest();
        settings.setBatchId(id);
        settings.setExpectedRevision(upload.getPreviewRevision());
        settings.setDefaultFactoryCode(factory);
        settings.setDefaultProductLevel("A");
        settings.setDefaultMaterialCode("MT");
        settings.setMapping(Map.of("产品编号", "externalCode", "产品名称", "productName", "尺寸", "dimensions"));
        settings.setCategoryMode(CategoryMode.MIXED);
        settings.setCandidateCategoryCodes(List.of());
        settings.setRowCategorySelections(LINES.stream().collect(Collectors.toMap(Line::row, Line::category)));
        settings.setPriceColumnSelections(List.of(new PriceColumnSelection("木制面", "factory"),
            new PriceColumnSelection("岩板面", "factory")));

        var expected = List.of(List.of(2, 5, 8, 11), List.of(12, 13, 14), List.of(15), List.of(16), List.of(17, 18));
        var preview = t.excel.getPreviewData(id, settings.getMapping());
        assertEquals(expected, preview.getGroups().stream()
            .map(g -> g.getVariants().stream().map(PreviewDataVariant::getRowIndex).toList()).toList());
        assertEquals(Arrays.asList("B4001", "B5304", null, null, "B5308"),
            preview.getGroups().stream().map(PreviewDataGroup::getVariantModelPrefix).toList());
        var photos = preview.getRows().stream().collect(Collectors.toMap(r -> r.getRowIndex(),
            r -> r.getImages().getFirst().getContentHash()));
        assertEquals(4, expected.getFirst().stream().map(photos::get).distinct().count());
        assertEquals(1, expected.get(1).stream().map(photos::get).distinct().count());

        var saved = t.service.save(new EntryTaskRequest(0, settings, Map.of()));
        assertEquals(expected, saved.drafts().stream().map(ProductEntryLedger.Draft::rows).toList());
        saved.drafts().forEach(d -> assertEquals("ready", d.state(), d.note()));
        var ids = saved.drafts().stream().map(ProductEntryLedger.Draft::id).toList();
        var summary = t.service.preview(id, new EntryTaskRequest.Selection(saved.revision(), ids));
        assertEquals(expected.size(), summary.products());
        assertEquals(LINES.size(), summary.rows());
        assertEquals(LINES.stream().map(Line::model).toList(), summary.details().stream().map(EntryReview::model).toList());

        var done = t.service.confirm(id, new EntryTaskRequest.Confirm(summary.token(), UUID.randomUUID()));
        done.drafts().forEach(d -> assertEquals("done", d.state(), d.note()));
        assertEquals(expected.size(), done.drafts().stream().map(ProductEntryLedger.Draft::target).distinct().count());
        for (var draft : done.drafts()) {
            var lines = LINES.stream().filter(line -> draft.rows().contains(line.row())).toList();
            assertEquals(lines.stream().map(Line::model).toList(), t.db.queryForList("""
                SELECT source_product_code FROM supplier_product_ref
                WHERE rspu_id=? AND factory_code=? AND first_import_batch_id=? ORDER BY source_product_code
                """, String.class, draft.target(), factory, id));
            assertEquals(lines.size(), t.db.queryForObject(
                "SELECT count(*) FROM rspu_variant WHERE rspu_id=?", Integer.class, draft.target()));
            assertEquals(2 * lines.size(), t.db.queryForObject(
                "SELECT count(*) FROM rsku_supply WHERE rspu_id=?", Integer.class, draft.target()));
            for (var line : lines) verifyVariant(t, draft.target(), line, photos.get(line.row()), lines.size() > 1);
        }
    }

    private static void verifyVariant(EntryExcelIT t, String target, Line line, String photo, boolean grouped) {
        String variant = t.db.queryForObject("""
            SELECT variant_id FROM rspu_variant
            WHERE rspu_id=? AND (plan_evidence->0->>'row')::int=? AND (dimensions->>'w')::int=?
            """, String.class, target, line.row(), line.width());
        assertEquals(photo, t.db.queryForObject("""
            SELECT a.content_hash FROM product_image_binding b JOIN image_assets a USING(image_id)
            WHERE b.rspu_id=? AND b.variant_id=? AND b.role='variant'
            """, String.class, target, variant));
        var quotes = t.db.query("""
            SELECT supplier_material_grade_text, factory_price, factory_sku FROM rsku_supply WHERE rspu_id=? AND variant_id=?
            """, (rs, i) -> {
                if (grouped) assertEquals(line.model(), rs.getString("factory_sku"));
                return Map.entry(rs.getString(1), AesEncryptionUtil.decrypt(rs.getString(2)).intValueExact());
            }, target, variant);
        assertEquals(Set.of(Map.entry("木制面", line.price()), Map.entry("岩板面", line.price() + 600)), Set.copyOf(quotes));
    }

    private static MockMultipartFile workbook() throws Exception {
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("木制产品");
            var header = sheet.createRow(0);
            int column = 0;
            for (String label : List.of("序号", "产品编号", "产品名称", "尺寸", "木制面", "岩板面", "产品图片"))
                header.createCell(column++).setCellValue(label);
            int previous = 0;
            for (var line : LINES) {
                int index = line.row() - 1;
                var row = sheet.createRow(index);
                if (line.serial() != previous) {
                    row.createCell(0).setCellValue(line.serial());
                    row.createCell(2).setCellValue(line.name());
                    previous = line.serial();
                }
                row.createCell(1).setCellValue(line.model());
                row.createCell(3).setCellValue(line.width() + "*600*760mm");
                row.createCell(4).setCellValue(line.price());
                row.createCell(5).setCellValue(line.price() + 600);
                if (line.serial() != 2 || line.row() == 13) EntryMergedPhotoChecks.addPicture(sheet, index, 6, 360 + index);
            }
            for (int c : List.of(0, 2)) {
                sheet.addMergedRegion(new CellRangeAddress(1, 10, c, c));
                sheet.addMergedRegion(new CellRangeAddress(11, 13, c, c));
                sheet.addMergedRegion(new CellRangeAddress(16, 17, c, c));
            }
            sheet.addMergedRegion(new CellRangeAddress(11, 13, 6, 6));
            var out = new ByteArrayOutputStream();
            book.write(out);
            return new MockMultipartFile("file", "规格报价.xlsx", "application/octet-stream", out.toByteArray());
        }
    }
}
