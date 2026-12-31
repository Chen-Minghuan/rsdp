package com.rsdp.service.product;

import com.rsdp.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ProductImageUploadTest {
    private static byte[] bytes(String format) throws Exception {
        var output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(9, 12, BufferedImage.TYPE_INT_RGB), format, output));
        return output.toByteArray();
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpeg", "png", "gif", "bmp"})
    void keepsOriginalBytesAndDecodedDimensions(String format) throws Exception {
        var data = bytes(format);
        String name = "jpeg".equals(format) ? "商品.JPG" : "原图." + format;
        var image = ProductImageUpload.read(new MockMultipartFile("file", name, "image/" + format, data));
        assertArrayEquals(data, image.bytes());
        assertEquals(9, image.width());
        assertEquals(12, image.height());
        assertEquals(format, image.format());
    }

    @Test
    void rejectsTruncatedJpegEvenWhenImageIoCanDecodeItButKeepsTrailingData() throws Exception {
        byte[] jpeg = bytes("jpeg");
        var truncated = Arrays.copyOf(jpeg, jpeg.length - 2);
        assertThrows(BusinessException.class, () -> ProductImageUpload.read(
            new MockMultipartFile("file", "a.jpg", "image/jpeg", truncated)));
        var padded = Arrays.copyOf(jpeg, jpeg.length + 16);
        assertArrayEquals(padded, ProductImageUpload.read(
            new MockMultipartFile("file", "a.jpg", "image/jpeg", padded)).bytes());
    }

    @Test
    void rejectsWrongContentTypeWrongNameAndUnreadableFiles() throws Exception {
        byte[] png = bytes("png");
        assertThrows(BusinessException.class, () -> ProductImageUpload.read(
            new MockMultipartFile("file", "a.jpg", "image/jpeg", png)));
        assertThrows(BusinessException.class, () -> ProductImageUpload.read(
            new MockMultipartFile("file", "a.png", "image/jpeg", png)));
        assertThrows(BusinessException.class, () -> ProductImageUpload.read(
            new MockMultipartFile("file", "a.png", "image/png", new byte[]{1, 2, 3})));
    }

    @Test
    void rejectsExcessivePixelCountBeforeDecoding() throws Exception {
        byte[] png = bytes("png");
        ByteBuffer.wrap(png).putInt(16, 8000).putInt(20, 8000);
        var error = assertThrows(BusinessException.class, () -> ProductImageUpload.read(
            new MockMultipartFile("file", "a.png", "image/png", png)));
        assertTrue(error.getMessage().contains("3200"));
    }
}
