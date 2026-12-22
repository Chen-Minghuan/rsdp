package com.rsdp.service.entry;

import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ExcelImageExtractor.EmbeddedImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExcelPreviewImagesTest {

    @TempDir
    Path root;

    @Test
    void compareImageKeys_shouldSortNumericallyByComponents() {
        // 字典序会把 "0,1,10,0" 排在 "0,1,2,0" 前面，但数值序应相反
        assertTrue(ExcelPreviewImages.compareImageKeys("0,1,2,0", "0,1,10,0") < 0);
        assertTrue(ExcelPreviewImages.compareImageKeys("0,1,10,0", "0,1,2,0") > 0);
        assertEquals(0, ExcelPreviewImages.compareImageKeys("0,1,2,0", "0,1,2,0"));

        // 同一列内按 imageIndex 排序
        assertTrue(ExcelPreviewImages.compareImageKeys("0,1,5,0", "0,1,5,1") < 0);

        // sheet/行 不同也能正确比较
        assertTrue(ExcelPreviewImages.compareImageKeys("0,2,1,0", "1,1,1,0") < 0);
        assertTrue(ExcelPreviewImages.compareImageKeys("0,1,1,0", "0,2,1,0") < 0);
    }

    @Test
    void cacheHitAndWorkbookFallbackKeepTheSameKeysAndThumbnails() throws IOException {
        var images = new ExcelPreviewImages(root);
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(240, 80, BufferedImage.TYPE_INT_RGB), "png", out);
        byte[] bytes = out.toByteArray();
        var row = List.of(new EmbeddedImage(bytes, "wmf", 1, 4, 2),
            new EmbeddedImage(bytes, ".png", 2, 4, 2), new EmbeddedImage(bytes, "png", 10, 4, 2));
        images.cacheWorkbook("A", Map.of("2,4", row));
        var refs = images.list("A", 2, 4);
        var cached = images.cachedThumbnails("A", refs);
        assertEquals(List.of("2,4,2,1", "2,4,10,2"), refs.stream().map(ref -> ref.imageKey()).toList());
        assertEquals(images.embeddedThumbnails(2, 4, row), cached);
        assertEquals(2, cached.size());
        assertTrue(cached.getFirst().getThumbnailBase64().startsWith("data:image/png;base64,"));
        assertTrue(images.list("A", 2, 40).isEmpty());
        assertTrue(images.list("B", 2, 4).isEmpty());
    }

    @Test
    void storageFailureDoesNotBlockLocalCleanupOrAffectOtherBatches() throws IOException {
        var images = new ExcelPreviewImages(root);
        var storage = mock(StorageService.class);
        when(storage.deleteByPrefix("preview-images/A_1/")).thenThrow(new IOException("offline"));
        assertEquals("preview-images/A_1/a_b.jpeg", ExcelPreviewImages.uploadKey("A/1", "a.b", ".jpg"));
        var workbook = Map.of("0,0", List.of(new EmbeddedImage(new byte[]{1}, "jpg", 0, 0, 0)));
        images.cacheWorkbook("A/1", workbook);
        images.cacheWorkbook("A/10", workbook);
        assertTrue(Files.exists(root.resolve("A_1/0,0,0,0.jpeg")));
        images.cleanBatch(storage, "A/1");
        verify(storage).deleteByPrefix("preview-images/A_1/");
        assertFalse(Files.exists(root.resolve("A_1")));
        assertArrayEquals(new byte[]{1}, images.read("A/10", "0,0,0,0"));
    }

    @Test
    void startupOnlyRemovesExpiredBatchDirectories() throws IOException {
        var expired = Files.createDirectory(root.resolve("expired"));
        Files.writeString(expired.resolve("image"), "image");
        Files.setLastModifiedTime(expired, FileTime.from(Instant.now().minusSeconds(10800)));
        var current = Files.createDirectory(root.resolve("current"));
        new ExcelPreviewImages(root).cleanStale();
        assertFalse(Files.exists(expired));
        assertTrue(Files.exists(current));
    }
}
