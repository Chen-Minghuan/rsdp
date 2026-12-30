package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ExcelImageExtractor.EmbeddedImage;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExcelMergedPicturesTest {
    @TempDir Path temp;
    private final ExcelPhysicalLayout layouts = new ExcelPhysicalLayout(null);
    private final ExcelWorkbookFiles files = new ExcelWorkbookFiles(null, null, null, null, layouts);

    @Test
    void multiRowPictureAndSwatchKeepIndependentKeysOnCacheMissAndHit() throws Exception {
        try (var book = new XSSFWorkbook()) {
            var other = sheet(book, "产品图片");
            picture(other, 0, 1, 1, 9);
            var sheet = sheet(book, "产品图片");
            sheet.addMergedRegion(new CellRangeAddress(1, 5, 0, 0));
            picture(sheet, 0, 2, 4, 1);
            picture(sheet, 4, 1, 1, 2);
            var bytes = serialize(book);
            var batch = batch(1);
            var result = files.loadEmbeddedImages(bytes, batch);
            assertTrue(result.imageReviewHints().isEmpty());
            var rows = result.images();
            assertNull(rows.get("0,5"));
            assertEquals(2, rows.get("1,1").size());
            EmbeddedImage source = rows.get("1,3").getFirst();
            assertSame(source, rows.get("1,1").getLast());
            assertEquals(List.of(source), rows.get("1,5"));
            assertEquals(1, rows.get("1,3").size());
            var previews = new ExcelPreviewImages(temp);
            var headers = List.of("产品图片", "产品编号", "产品名称", "品类", "木色");
            var meta = previews.rowMetadata("batch", 2, 1, headers, Set.of(0), Set.of(4), rows);
            assertEquals("1,1,0,1", meta.getFirst().getImageKey());
            assertEquals(4, meta.getFirst().getSharedFromRow());
            assertTrue(meta.getFirst().isPrimaryCandidate());
            assertFalse(meta.getFirst().isSwatch());
            assertEquals("1,1,4,0", meta.getLast().getImageKey());
            assertFalse(meta.getLast().isPrimaryCandidate());
            assertTrue(meta.getLast().isSwatch());
            assertNull(meta.getLast().getSharedFromRow());
            var cold = previews.embeddedThumbnails(1, 1, rows.get("1,1"));
            previews.cacheWorkbook("batch", files.loadEmbeddedImages(bytes, batch).images());
            assertEquals(cold, previews.cachedThumbnails("batch", previews.list("batch", 1, 1)));
            assertArrayEquals(source.bytes(), previews.read("batch", meta.getFirst().getImageKey()));
            var actual = ExcelRowImages.extractEmbeddedImagesForRow(rows, 2, 1,
                layouts.loadPhysicalLayout(bytes, batch), 1, new java.util.ArrayList<>());
            assertEquals(1, actual.stream().filter(img -> img.variantLevel()).count());
            assertEquals(1, actual.stream().filter(img -> img.primary()).count());
        }
    }

    @Test
    void onlyComparableModelRowsCanShareEvenWhenJustOneNameIsPresent() throws Exception {
        for (String evidence : List.of("未合并", "只合并前两款", "合并品类", "逐行品名")) {
            try (var book = new XSSFWorkbook()) {
                var sheet = sheet(book, "产品图片");
                sheet.removeMergedRegion(0);
                sheet.addMergedRegion(new CellRangeAddress(1, 5, 0, 0));
                picture(sheet, 0, 3, 3, 1);
                if (evidence.equals("只合并前两款")) sheet.addMergedRegion(new CellRangeAddress(1, 3, 2, 2));
                if (evidence.equals("合并品类")) sheet.addMergedRegion(new CellRangeAddress(1, 5, 3, 3));
                if (evidence.equals("逐行品名")) {
                    for (int row : List.of(3, 5)) sheet.getRow(row).createCell(2).setCellValue("书桌");
                }
                var result = files.loadEmbeddedImages(serialize(book), batch(0));
                if (evidence.equals("合并品类") || evidence.equals("逐行品名")) {
                    assertEquals(Set.of("0,1", "0,3", "0,5"), result.images().keySet(), evidence);
                    assertTrue(result.imageReviewHints().isEmpty());
                } else {
                    assertEquals(Set.of("0,3"), result.images().keySet(), evidence);
                    assertTrue(result.imageReviewHints().get(6).contains("缺少可核对"), evidence);
                }
            }
        }
    }

    @Test
    void swatchAndDetailColumnsDoNotBlockOrReplaceTheSharedProductPhoto() throws Exception {
        byte[] bytes = mixedPhotoSheet();
        var batch = batch(0);
        var result = files.loadEmbeddedImages(bytes, batch);
        var layout = layouts.loadPhysicalLayout(bytes, batch);
        assertEquals(Set.of(7), layout.imageColumns());
        assertTrue(result.imageReviewHints().isEmpty());
        assertEquals(3, result.images().get("0,1").size());
        var source = result.images().get("0,3").getFirst();
        assertSame(source, result.images().get("0,1").getLast());
        var previews = new ExcelPreviewImages(temp);
        var meta = previews.rowMetadata("batch", 2, 0, layout.orderedHeaders(),
            layout.imageColumns(), layout.swatchColumns(), result.images());
        assertEquals(List.of("0,1,7,2"), meta.stream().filter(i -> i.isPrimaryCandidate()).map(i -> i.getImageKey()).toList());
        assertEquals(List.of("0,1,0,0"), meta.stream().filter(i -> i.isSwatch()).map(i -> i.getImageKey()).toList());
        assertEquals(4, meta.getLast().getSharedFromRow());
        var actual = ExcelRowImages.extractEmbeddedImagesForRow(result.images(), 2, 1, layout, 0, new ArrayList<>());
        assertEquals(2, actual.stream().filter(img -> img.variantLevel()).count());
        assertEquals(List.of(source.bytes()), actual.stream().filter(img -> img.primary()).map(img -> img.bytes()).toList());
    }

    @Test
    void mergedSwatchesFollowEachModelWithoutDuplicatingOrReplacingItsProductPhoto() throws Exception {
        try (var book = new XSSFWorkbook()) {
            var sheet = sheet(book, "产品图片");
            mergeSwatches(sheet);
            sheet.addMergedRegion(new CellRangeAddress(1, 5, 0, 0));
            picture(sheet, 0, 3, 3, 1);
            picture(sheet, 4, 1, 2, 2);
            picture(sheet, 4, 3, 3, 2);
            picture(sheet, 4, 4, 5, 3);
            var bytes = serialize(book);
            var batch = batch(0);
            var layout = layouts.loadPhysicalLayout(bytes, batch);
            assertEquals(Set.of(4), layout.swatchColumns());
            var result = files.loadEmbeddedImages(bytes, batch);
            assertTrue(result.imageReviewHints().isEmpty());
            for (int row : List.of(1, 3, 5)) {
                var images = result.images().get("0," + row);
                assertEquals(3, images.size());
                assertEquals(3, images.stream().map(img -> ExcelPreviewImages.contentHash(img.bytes())).distinct().count());
                var actual = ExcelRowImages.extractEmbeddedImagesForRow(result.images(), row + 1, row, layout, 0, new ArrayList<>());
                assertEquals(2, actual.stream().filter(img -> img.variantLevel() && img.swatch()).count());
                assertEquals(1, actual.stream().filter(img -> img.primary()).count());
            }
        }
    }

    @Test
    void onlyExplicitSwatchesAreSharedAndNeverPromotedWithoutAProductPhoto() throws Exception {
        for (String header : List.of("木色", "色板图片", "色卡", "饰面图", "木色（参考）", "Color Swatch"))
            assertTrue(ExcelMergedPictures.isSwatchHeader(header), header);
        for (String header : List.of("色板编号", "色卡图片URL", "木色价格", "产品图片", "商品及色板图片", "详情图"))
            assertFalse(ExcelMergedPictures.isSwatchHeader(header), header);
        try (var book = new XSSFWorkbook()) {
            var sheet = sheet(book, "序号");
            mergeSwatches(sheet);
            picture(sheet, 4, 2, 2, 1);
            var bytes = serialize(book);
            var batch = batch(0);
            var layout = layouts.loadPhysicalLayout(bytes, batch);
            var result = files.loadEmbeddedImages(bytes, batch);
            var actual = ExcelRowImages.extractEmbeddedImagesForRow(result.images(), 2, 1, layout, 0, new ArrayList<>());
            assertEquals(1, actual.size());
            assertTrue(actual.getFirst().variantLevel());
            assertFalse(actual.getFirst().primary());
            assertTrue(actual.getFirst().swatch());
            var meta = new ExcelPreviewImages(temp).rowMetadata("batch", 2, 0, layout.orderedHeaders(),
                layout.imageColumns(), layout.swatchColumns(), result.images());
            assertTrue(meta.getFirst().isSwatch());
            assertFalse(meta.getFirst().isPrimaryCandidate());
            assertEquals(3, meta.getFirst().getSharedFromRow());
        }
    }

    @Test
    void aMergedSwatchCannotBorrowFromAnAdjacentEntrySection() throws Exception {
        try (var book = new XSSFWorkbook()) {
            var sheet = sheet(book, "产品图片");
            for (int row : List.of(3, 5)) sheet.getRow(row).getCell(6).setBlank();
            var header = sheet.createRow(6);
            header.createCell(1).setCellValue("型号");
            header.createCell(2).setCellValue("品名");
            header.createCell(3).setCellValue("规格");
            var sofa = sheet.createRow(7);
            sofa.createCell(1).setCellValue("S01");
            sofa.createCell(2).setCellValue("沙发");
            sheet.addMergedRegion(new CellRangeAddress(1, 7, 4, 4));
            picture(sheet, 4, 7, 7, 1);
            var bytes = serialize(book);
            var batch = batch(0);
            batch.setStatus("entry_draft");
            batch.setDataStartRow(2);
            batch.setTotalRows(3);
            var layout = layouts.loadPhysicalLayout(bytes, batch);
            assertEquals(List.of(1, 3, 5), layout.dataRowPhysicalIndexes());
            assertTrue(layout.photoBlocks().isEmpty());
            assertEquals(Set.of("0,7"), files.loadEmbeddedImages(bytes, batch).images().keySet());
        }
    }

    @Test
    void uncertainSwatchesStayOnTheirOriginalRows() throws Exception {
        for (String reason : List.of("未合并", "跨界", "品类不同", "品名不同", "重复表头")) {
            try (var book = new XSSFWorkbook()) {
                var sheet = sheet(book, "产品图片");
                mergeSwatches(sheet);
                if (reason.equals("未合并")) sheet.removeMergedRegion(1);
                if (reason.equals("品类不同")) sheet.getRow(5).createCell(3).setCellValue("椅类");
                if (reason.equals("品名不同")) {
                    sheet.removeMergedRegion(0);
                    sheet.getRow(3).createCell(2).setCellValue("书桌");
                    sheet.getRow(5).createCell(2).setCellValue("餐桌");
                }
                if (reason.equals("重复表头")) {
                    var header = sheet.createRow(4);
                    sheet.getRow(0).forEach(cell -> header.createCell(cell.getColumnIndex()).setCellValue(cell.getStringCellValue()));
                }
                picture(sheet, 4, 3, reason.equals("跨界") ? 6 : 3, 1);
                var result = files.loadEmbeddedImages(serialize(book), batch(0));
                assertNull(result.images().get("0,1"), reason);
                assertEquals(1, result.images().get("0,3").size(), reason);
                assertTrue(result.imageReviewHints().isEmpty(), reason);
            }
        }
    }

    private static void mergeSwatches(XSSFSheet sheet) {
        sheet.addMergedRegion(new CellRangeAddress(1, 5, 4, 4));
        sheet.getRow(1).getCell(6).setCellValue("CL08");
        for (int row : List.of(3, 5)) sheet.getRow(row).getCell(6).setBlank();
        sheet.addMergedRegion(new CellRangeAddress(1, 5, 6, 6));
    }

    @Test
    void cloneUsesTheSameProductFirstOrderWithAndWithoutCacheAndHonorsOverrides() throws Exception {
        byte[] bytes = mixedPhotoSheet();
        var batch = batch(0);
        batch.setStoragePath("original.xlsx");
        batch.setStatus("pending");
        var storage = mock(StorageService.class);
        when(storage.get(batch.getStoragePath())).thenAnswer(call -> new ByteArrayInputStream(bytes));
        var uploads = new HashMap<String, String>();
        when(storage.store(any(InputStream.class), anyString(), anyLong(), anyString())).thenAnswer(call -> {
            String key = call.getArgument(1);
            uploads.put(key, ExcelPreviewImages.contentHash(call.getArgument(0, InputStream.class).readAllBytes()));
            return key;
        });
        var mapper = mock(ExcelImportBatchMapper.class);
        when(mapper.selectById("batch")).thenReturn(batch);
        var rows = mock(ExcelImportRowService.class);
        when(rows.createPreviewPlaceholderRow("batch", 4)).thenReturn(42L);
        var previews = new ExcelPreviewImages(temp);
        var layout = new ExcelPhysicalLayout(storage);
        var workbook = new ExcelWorkbookFiles(mapper, storage, null, null, layout);
        var edits = new ExcelPreviewEdits(previews, mapper, storage, new ObjectMapper(), rows, workbook, layout);
        var images = files.loadEmbeddedImages(bytes, batch).images();
        var expected = List.of(images.get("0,3").getFirst(), images.get("0,1").getFirst(), images.get("0,1").get(1))
            .stream().map(img -> ExcelPreviewImages.contentHash(img.bytes())).toList();
        try (var security = mockStatic(SecurityOperatorContext.class)) {
            security.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(true);
            for (boolean cached : List.of(false, true)) {
                if (cached) previews.cacheWorkbook("batch", images);
                var keys = edits.cloneRowImages("batch", 2, 4, Set.of());
                assertEquals(expected, keys.stream().map(key -> uploads.get(ExcelPreviewImages.uploadKey("batch", key, "png"))).toList());
                verify(rows).updateImageOverrides(42L, keys);
            }
            verify(storage, times(1)).get(batch.getStoragePath());
            assertThrows(BusinessException.class, () -> edits.cloneRowImages("batch", 6, 4, Set.of()));
            assertThrows(BusinessException.class, () -> edits.cloneRowImages("batch", 2, 4, Set.of(expected.getFirst())));
            var kept = edits.cloneRowImages("batch", 2, 4, Set.of(expected.get(1)));
            assertEquals(List.of(expected.getFirst(), expected.getLast()), kept.stream()
                .map(key -> uploads.get(ExcelPreviewImages.uploadKey("batch", key, "png"))).toList());
            var source = new ExcelImportRow();
            source.setExcelRowNumber(2);
            source.setOverrideImageAssetIds("[\"IMG-REPLACEMENT\"]");
            when(rows.listByBatch("batch")).thenReturn(List.of(source));
            assertEquals(List.of("IMG-REPLACEMENT"), edits.cloneRowImages("batch", 2, 4, Set.of()));
            when(storage.get(ExcelPreviewImages.uploadKey("batch", "IMG-REPLACEMENT", "jpeg")))
                .thenAnswer(call -> new ByteArrayInputStream(bytes));
            assertThrows(BusinessException.class, () -> edits.cloneRowImages("batch", 2, 4,
                Set.of(ExcelPreviewImages.contentHash(bytes))));
            verify(rows, times(4)).updateImageOverrides(eq(42L), anyList());
            assertEquals(8, uploads.size());
        }
    }

    private static byte[] mixedPhotoSheet() throws IOException {
        try (var book = new XSSFWorkbook()) {
            var sheet = sheet(book, "色板图片");
            sheet.getRow(0).getCell(4).setCellValue("详情图");
            sheet.getRow(0).createCell(7).setCellValue("产品图片");
            sheet.addMergedRegion(new CellRangeAddress(1, 3, 7, 7));
            picture(sheet, 0, 1, 1, 1);
            picture(sheet, 4, 1, 1, 2);
            picture(sheet, 7, 3, 3, 3);
            picture(sheet, 0, 5, 5, 4);
            return serialize(book);
        }
    }

    @Test
    void uncertainOwnershipLeavesOriginalAnchorsAndExplainsMissingPictures() throws Exception {
        for (String reason : List.of("多张商品图", "品名或品类不同", "跨出了合并区域", "缺少可核对")) {
            try (var book = new XSSFWorkbook()) {
                var sheet = sheet(book, "产品图片");
                sheet.addMergedRegion(new CellRangeAddress(1, 5, 0, 0));
                picture(sheet, 0, 3, reason.equals("跨出了合并区域") ? 6 : 3, 1);
                if (reason.equals("多张商品图")) picture(sheet, 0, 5, 5, 2);
                if (reason.equals("品名或品类不同")) sheet.getRow(5).createCell(3).setCellValue("椅类");
                if (reason.equals("缺少可核对")) {
                    sheet.getRow(1).getCell(2).setBlank();
                    sheet.getRow(1).getCell(3).setBlank();
                }
                var result = files.loadEmbeddedImages(serialize(book), batch(0));
                assertNull(result.images().get("0,1"), reason);
                assertEquals(1, result.images().get("0,3").size());
                assertFalse(result.imageReviewHints().containsKey(4));
                assertTrue(result.imageReviewHints().get(2).contains(reason));
                assertTrue(result.imageReviewHints().get(2).contains("2–6 行"));
            }
        }
    }

    @Test
    void twoPartiallyOverlappingImageColumnsDoNotBothFillTheSameRow() throws Exception {
        try (var book = new XSSFWorkbook()) {
            var sheet = sheet(book, "产品图片");
            sheet.getRow(0).getCell(4).setCellValue("主图");
            sheet.addMergedRegion(new CellRangeAddress(1, 3, 0, 0));
            sheet.addMergedRegion(new CellRangeAddress(3, 5, 4, 4));
            sheet.getRow(3).createCell(3).setCellValue("桌类");
            picture(sheet, 0, 1, 1, 1);
            picture(sheet, 4, 5, 5, 2);
            var result = files.loadEmbeddedImages(serialize(book), batch(0));
            assertEquals(Set.of("0,1", "0,5"), result.images().keySet());
            assertTrue(result.imageReviewHints().get(4).contains("多个合并图片列"));
        }
    }

    @Test
    void unmergedImagesConflictingColorCodesAndSingleModelBlocksNeverBorrow() throws Exception {
        for (String header : List.of("未合并", "同一型号", "主图URL", "色板图片", "详情图", "模块图样", "木色")) {
            try (var book = new XSSFWorkbook()) {
                boolean single = header.equals("同一型号");
                boolean merged = !header.equals("未合并");
                var sheet = sheet(book, single || !merged ? "产品图片" : header);
                if (merged) sheet.addMergedRegion(new CellRangeAddress(1, 5, 0, 0));
                if (single) {
                    for (int row : List.of(1, 3, 5)) sheet.getRow(row).getCell(1).setCellValue("D01");
                }
                picture(sheet, 0, 3, 3, 1);
                var result = files.loadEmbeddedImages(serialize(book), batch(0));
                assertEquals(Set.of("0,3"), result.images().keySet(), header);
                assertTrue(result.imageReviewHints().isEmpty(), header);
            }
        }
    }

    private static XSSFSheet sheet(XSSFWorkbook book, String pictureHeader) {
        var sheet = book.createSheet();
        var header = sheet.createRow(0);
        int column = 0;
        for (String name : List.of(pictureHeader, "产品编号", "产品名称", "品类", "木色", "尺寸", "色板编号"))
            header.createCell(column++).setCellValue(name);
        for (int row : List.of(1, 3, 5)) {
            var data = sheet.createRow(row);
            data.createCell(1).setCellValue("D0" + row);
            data.createCell(5).setCellValue("1800*700*750mm");
            data.createCell(6).setCellValue("CL0" + row);
        }
        sheet.getRow(1).createCell(2).setCellValue("书桌");
        sheet.getRow(1).createCell(3).setCellValue("桌类");
        sheet.addMergedRegion(new CellRangeAddress(1, 5, 2, 2));
        return sheet;
    }

    private static void picture(XSSFSheet sheet, int col, int first, int last, int rgb) throws IOException {
        var photo = new BufferedImage(250, 230, BufferedImage.TYPE_INT_RGB);
        photo.setRGB(0, 0, rgb);
        var out = new ByteArrayOutputStream();
        ImageIO.write(photo, "png", out);
        var index = sheet.getWorkbook().addPicture(out.toByteArray(), XSSFWorkbook.PICTURE_TYPE_PNG);
        var drawing = sheet.createDrawingPatriarch();
        drawing.createPicture(drawing.createAnchor(0, 0, 100, 100, col, first, col, last), index);
    }

    private static byte[] serialize(XSSFWorkbook book) throws IOException {
        var out = new ByteArrayOutputStream();
        book.write(out);
        return out.toByteArray();
    }

    private static ExcelImportBatch batch(int sheet) {
        var batch = new ExcelImportBatch();
        batch.setSheetIndex(sheet);
        batch.setFileName("test.xlsx");
        batch.setBatchId("batch");
        return batch;
    }
}
