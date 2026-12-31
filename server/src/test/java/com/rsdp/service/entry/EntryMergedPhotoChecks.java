package com.rsdp.service.entry;

import com.rsdp.dto.request.*;
import com.rsdp.dto.response.PreviewDataRow.PreviewRowImage;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 三个厂号独立报价，共用品名、商品图、色板编号及木色图。两张浮图均锚定在中间行。 */
final class EntryMergedPhotoChecks {
    private EntryMergedPhotoChecks() {}

    static void verify(EntryExcelIT t) throws Exception {
        String prefix = "TV" + System.nanoTime();
        var upload = t.service.upload(workbook(prefix), 0);
        String id = upload.getBatchId();
        var settings = new ExcelAiMappingRequest();
        settings.setBatchId(id);
        settings.setDefaultFactoryCode("T001");
        settings.setDefaultProductLevel("A");
        settings.setDefaultMaterialCode("MT");
        settings.setMapping(Map.of("产品编号", "externalCode", "产品名称", "productName", "尺寸", "dimensions"));
        settings.setCategoryMode(CategoryMode.MIXED);
        settings.setCandidateCategoryCodes(List.of());
        var revision = new ExcelAiCategoryRevisionRequest();
        revision.setExpectedRevision(upload.getPreviewRevision());
        revision.setCategoryMode(CategoryMode.MIXED);
        revision.setCandidateCategoryCodes(List.of());
        revision.setMapping(settings.getMapping());
        settings.setExpectedRevision(t.excel.applyCategoryRevision(id, revision).getPreviewRevision());
        // 清洗页已按品名补齐每个型号，全程未手选优先品类。
        settings.setRowCategorySelections(Map.of(2, "FC", 3, "FC", 4, "FC"));
        settings.setPriceColumnSelections(List.of(new PriceColumnSelection("出厂价", "factory")));

        var preview = t.excel.getPreviewData(id, settings.getMapping());
        var groups = preview.getGroups();
        assertEquals(3, groups.size());
        assertEquals(3, preview.getRows().size());
        String hash = groups.get(1).getImages().getFirst().getContentHash();
        String swatchHash = preview.getRows().get(1).getImages().stream().filter(PreviewRowImage::isSwatch)
            .findFirst().orElseThrow().getContentHash();
        assertNotEquals(hash, swatchHash);
        for (int i = 0; i < 3; i++) {
            var group = groups.get(i);
            assertEquals(prefix + "0" + (i + 1), group.getExternalCode());
            assertEquals(i + 2, group.getImageRowIndex());
            assertEquals(1, group.getImages().size());
            var photo = group.getImages().getFirst();
            assertEquals(i == 1 ? null : Integer.valueOf(3), photo.getSharedFromRow());
            assertEquals(hash, photo.getContentHash());
            assertEquals(hash, ExcelPreviewImages.contentHash(t.excel.loadPreviewImage(id, photo.getImageKey()).bytes()));

            var row = preview.getRows().get(i);
            assertEquals("CL08", row.getSwatchCode());
            var swatches = row.getImages().stream().filter(PreviewRowImage::isSwatch).toList();
            assertEquals(1, swatches.size());
            var swatch = swatches.getFirst();
            assertEquals("木色", swatch.getColumnHeader());
            assertFalse(swatch.isPrimaryCandidate());
            assertEquals(swatchHash, swatch.getContentHash());
            assertEquals(swatchHash, ExcelPreviewImages.contentHash(t.excel.loadPreviewImage(id, swatch.getImageKey()).bytes()));
        }

        // 仅第一款排除商品图，保留木色细节图。另两款各自保留商品图及木色图。
        var exclude = new EntryTaskRequest.Specification(null, null, "mm", "variant", List.of(), false, "single",
            List.of(), Map.of(hash, new EntryTaskRequest.Picture("scene", List.of(), false)));
        var saved = t.service.save(new EntryTaskRequest(0, settings, Map.of(2, exclude)));
        var ids = saved.drafts().stream().map(ProductEntryLedger.Draft::id).toList();
        assertEquals(3, ids.size());
        var summary = t.service.preview(id, new EntryTaskRequest.Selection(saved.revision(), ids));
        var done = t.service.confirm(id, new EntryTaskRequest.Confirm(summary.token(), UUID.randomUUID()));
        assertEquals(3, done.drafts().stream().map(ProductEntryLedger.Draft::target).distinct().count());
        for (int i = 0; i < 3; i++) {
            var draft = done.drafts().get(i);
            assertEquals("done", draft.state(), draft.note());
            assertEquals(i == 0 ? 1 : 2, t.bindings.bindings(draft.target()).size());
            assertEquals(swatchHash, t.db.queryForObject("""
                SELECT a.content_hash FROM product_image_binding b
                JOIN image_assets a ON a.image_id=b.image_id
                JOIN rspu_variant v ON v.variant_id=b.variant_id AND v.rspu_id=b.rspu_id
                WHERE b.rspu_id=? AND b.role='detail' AND NOT b.is_primary AND NOT a.is_primary
                    AND v.plan_evidence->0->>'swatchCode'='CL08'
                """, String.class, draft.target()));
            assertEquals(String.valueOf(1800 + i * 100), t.db.queryForObject(
                "SELECT dimensions->>'w' FROM rspu_variant WHERE rspu_id=?", String.class, draft.target()));
            t.assertAmount(draft.target(), String.valueOf(4000 + i));
        }
    }

    private static MockMultipartFile workbook(String prefix) throws Exception {
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("木制产品");
            var header = sheet.createRow(0);
            int col = 0;
            for (String h : List.of("产品图片", "产品编号", "产品名称", "尺寸", "出厂价", "色板", "木色"))
                header.createCell(col++).setCellValue(h);
            for (int i = 0; i < 3; i++) {
                var row = sheet.createRow(i + 1);
                row.createCell(1).setCellValue(prefix + "0" + (i + 1));
                if (i == 0) {
                    row.createCell(2).setCellValue("电视柜");
                    row.createCell(5).setCellValue("CL08");
                }
                row.createCell(3).setCellValue((1800 + i * 100) + "*460*390mm");
                row.createCell(4).setCellValue(4000 + i);
            }
            for (int c : List.of(0, 2, 5, 6)) sheet.addMergedRegion(new CellRangeAddress(1, 3, c, c));
            addPicture(sheet, 2, 0, 420);
            addPicture(sheet, 2, 6, 240);
            var out = new ByteArrayOutputStream();
            book.write(out);
            return new MockMultipartFile("file", "合并图片.xlsx", "application/octet-stream", out.toByteArray());
        }
    }

    static void addPicture(XSSFSheet sheet, int row, int column, int width) throws Exception {
        var book = sheet.getWorkbook();
        var picture = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 240, BufferedImage.TYPE_INT_RGB), "png", picture);
        var anchor = book.getCreationHelper().createClientAnchor();
        anchor.setCol1(column);
        anchor.setCol2(column + 1);
        anchor.setRow1(row);
        anchor.setRow2(row);
        anchor.setDy2(140000);
        sheet.createDrawingPatriarch().createPicture(anchor, book.addPicture(picture.toByteArray(), XSSFWorkbook.PICTURE_TYPE_PNG));
    }
}
