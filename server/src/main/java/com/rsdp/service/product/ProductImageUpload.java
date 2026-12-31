package com.rsdp.service.product;

import com.rsdp.exception.BusinessException;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;

/** 校验实际图像格式和像素，保留上传原件。 */
public record ProductImageUpload(byte[] bytes, String format, int width, int height) {
    /** 对已校验文件大小和扩展名的上传图片执行像素与格式校验。 */
    public static ProductImageUpload read(MultipartFile file) throws IOException {
        byte[] bytes = file.getBytes();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new BusinessException("请上传可读取的 JPG、PNG、GIF 或 BMP 图片");
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                String name = file.getOriginalFilename().toLowerCase(Locale.ROOT);
                if (!Set.of("jpeg", "png", "gif", "bmp").contains(format)
                        || !("image/" + format).equalsIgnoreCase(file.getContentType())
                        || !(name.endsWith("." + format) || ("jpeg".equals(format) && name.endsWith(".jpg")))) {
                    throw new BusinessException("文件类型与实际图片格式不一致");
                }
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > 32_000_000) {
                    throw new BusinessException("图片不能超过 3200 万像素");
                }
                // JDK 的 JPEG 解码器会为截断文件补上结束标记，仍返回图像。只拦截缺少 EOI 的告警，
                // 不要求 EOI 位于文件末尾，保留带尾部元数据的原件。
                if ("jpeg".equals(format)) {
                    reader.addIIOReadWarningListener((source, warning) -> {
                        if (warning.contains("Missing EOI marker")) throw new BusinessException("JPEG 图片不完整，请更换图片");
                    });
                }
                // 只读取文件头无法发现被截断的图片。通过像素上限后再完整解码。
                reader.read(0).flush();
                return new ProductImageUpload(bytes, format, width, height);
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw new BusinessException("图片损坏或无法读取，请更换图片", ex);
        }
    }
}
