package com.rsdp.util;

import com.rsdp.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;

/**
 * PDF 文件校验器。
 */
@Slf4j
public final class PdfFileValidator {

    private PdfFileValidator() {
    }

    /** 已通过大小、签名和页数校验的原件，供后续计算摘要和保存时复用。 */
    public record ValidatedPdf(byte[] bytes, int pages) {}

    /**
     * 校验 PDF 文件。
     *
     * @param file        上传文件
     * @param maxSizeBytes 最大允许字节数
     * @param maxPages    最大允许页数
     * @return PDF 页数
     */
    public static int validate(MultipartFile file, long maxSizeBytes, int maxPages) {
        return readValidated(file, maxSizeBytes, maxPages).pages();
    }

    /** 先检查文件大小和签名，再按实际长度分配一份原件，避免校验后重新读取整份画册。 */
    public static ValidatedPdf readValidated(MultipartFile file, long maxSizeBytes, int maxPages) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("请上传 PDF 文件");
        }
        if (file.getSize() > maxSizeBytes) {
            throw new BusinessException("PDF 文件大小超过限制（最大 " + (maxSizeBytes / 1024 / 1024) + "MB）");
        }
        if (!isPdf(file)) {
            throw new BusinessException("仅支持 PDF 文件，请检查文件格式");
        }
        byte[] bytes = new byte[Math.toIntExact(file.getSize())];
        try (InputStream in = file.getInputStream()) {
            if (in.readNBytes(bytes, 0, bytes.length) != bytes.length || in.read() != -1) {
                throw new BusinessException("PDF 文件长度不符，请重新上传");
            }
        } catch (IOException e) {
            log.warn("读取 PDF 原件失败", e);
            throw new BusinessException("读取 PDF 文件失败，请重新上传");
        }
        int pages = countPages(bytes);
        if (pages > maxPages) {
            throw new BusinessException("PDF 页数不能超过 " + maxPages + " 页");
        }
        if (pages == 0) {
            throw new BusinessException("PDF 文件没有可读取的页面");
        }
        return new ValidatedPdf(bytes, pages);
    }

    /**
     * 通过文件魔数判断是否为 PDF。
     */
    public static boolean isPdf(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return false;
        }
        try (InputStream in = file.getInputStream()) {
            byte[] header = new byte[4];
            int read = in.read(header);
            if (read < 4) {
                return false;
            }
            return header[0] == '%' && header[1] == 'P' && header[2] == 'D' && header[3] == 'F';
        } catch (IOException e) {
            log.warn("读取 PDF 文件魔数失败", e);
            return false;
        }
    }

    /**
     * 读取 PDF 页数。
     */
    public static int countPages(MultipartFile file) {
        try {
            return countPages(file.getBytes());
        } catch (IOException e) {
            log.warn("读取 PDF 文件失败", e);
            return 0;
        }
    }

    private static int countPages(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            return document.getNumberOfPages();
        } catch (IOException e) {
            log.warn("读取 PDF 页数失败", e);
            return 0;
        }
    }
}
