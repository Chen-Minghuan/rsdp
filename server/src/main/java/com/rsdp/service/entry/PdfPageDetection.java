package com.rsdp.service.entry;

import com.rsdp.service.ai.VisionService;

import com.rsdp.dto.DocumentProductRegion;
import com.rsdp.dto.OcrResult;
import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.util.ImageBackgroundAnalyzer;
import com.rsdp.util.ProductBoxRefiner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

@Slf4j
@RequiredArgsConstructor
final class PdfPageDetection {

    private final VisionService visionService;
    private final int detectBatchSize;

    /**
     * AI 检测用图长边上限。qwen-vl 支持高分辨率输入，
     * 2688px 相比 1568px 能显著提升大幅面页面（4000px+）上
     * 白色/浅色产品（白底低对比）的 bbox 边界精度，代价是检测耗时与流量增加。
     */
    private static final int DETECT_IMAGE_MAX_EDGE = 2688;

    // ==================== 页面检测（块内批量 + 单页重试，逻辑与同步版一致） ====================

    /**
     * 按 pageType 判断产品页（不要求 products 非空，容忍 AI 漏检 bbox 的情况）。
     */
    static boolean isProductPageType(DocumentProductRegion region) {
        return "product".equalsIgnoreCase(region.getPageType());
    }

    /**
     * 单个产品的图片来源：嵌入原图（embeddedImage 非空）或页面 bbox 裁剪（bbox 非空）。
     * nearbyText 为页面级检测时提取的产品旁说明文字，随录入任务传递，作为裁剪图 OCR 的补充。
     * siblingCores 为同页其他产品的核心框，裁切边外延恢复时用于限制外延不侵占兄弟产品区域。
     */
    record ProductSource(String estimatedCategory, ProductBoundingBox bbox, BufferedImage embeddedImage,
                                 OcrResult nearbyText, List<ProductBoundingBox> siblingCores) {
    }

    /**
     * 构建一页的产品来源列表。
     *
     * <p>决策规则：页面含大面积嵌入图且数量不少于 AI 检出的有效产品时，
     * 直接使用嵌入原图（零渲染损失、天然完整）；否则走 AI bbox 裁剪路径
     * （bbox 先经 {@link ProductBoxRefiner} 清洗去重）。</p>
     *
     * <p>场景图（效果图）甄别：AI 标记 imageKind=scene 且无产品说明文字（nearbyText 为空）
     * 的框视为场景中的点缀产品，直接剔除；场景中完整可见且带说明文字的产品保留，走 bbox
     * 裁剪录入。嵌入图经 {@link ImageBackgroundAnalyzer} 边框带规则判别，疑似场景图不直取
     * （场景照片不是干净的单品主图），由 AI bbox 路径按上述规则处理。</p>
     */
    static List<ProductSource> buildProductSources(DocumentProductRegion region,
                                                    List<BufferedImage> embeddedImages,
                                                    int pageWidth, int pageHeight) {
        List<ProductBoxRefiner.Refined<DocumentProductRegion.PageProduct>> refined = new ArrayList<>(
            ProductBoxRefiner.refineAll(region.getProducts(),
                DocumentProductRegion.PageProduct::getBbox, pageWidth, pageHeight));
        // 剔除"场景中且无文字说明"的产品框；场景中完整且带说明文字的产品保留录入
        int sceneBoxCount = 0;
        for (int i = refined.size() - 1; i >= 0; i--) {
            DocumentProductRegion.PageProduct product = refined.get(i).source();
            if (isSceneImage(product) && !hasProductText(product.getNearbyText())) {
                refined.remove(i);
                sceneBoxCount++;
            }
        }
        if (sceneBoxCount > 0) {
            log.info("剔除场景中无说明文字的产品框 {} 个，pageIndex={}", sceneBoxCount, region.getPageIndex());
        }

        // 疑似场景图的嵌入图不直取（场景照片不是干净的单品主图）：
        // 场景中完整且带说明文字的产品由上方保留的 AI bbox 框裁剪录入
        List<BufferedImage> standaloneEmbedded = null;
        if (embeddedImages != null && !embeddedImages.isEmpty()) {
            standaloneEmbedded = new ArrayList<>(embeddedImages.size());
            for (BufferedImage embedded : embeddedImages) {
                if (ImageBackgroundAnalyzer.looksLikeSceneImage(embedded)) {
                    log.info("疑似场景嵌入图不直取，交 AI bbox 路径处理，pageIndex={}", region.getPageIndex());
                } else {
                    standaloneEmbedded.add(embedded);
                }
            }
        }

        if (standaloneEmbedded != null && !standaloneEmbedded.isEmpty()
            && standaloneEmbedded.size() >= refined.size()) {
            List<ProductSource> sources = new ArrayList<>(standaloneEmbedded.size());
            for (int i = 0; i < standaloneEmbedded.size(); i++) {
                // 品类与文字按检出顺序映射，嵌入图多于 AI 产品时映射不到则交给 hint 兜底
                String category = i < refined.size() ? refined.get(i).source().getEstimatedCategory() : null;
                OcrResult nearbyText = i < refined.size() ? refined.get(i).source().getNearbyText() : null;
                sources.add(new ProductSource(category, null, standaloneEmbedded.get(i), nearbyText, List.of()));
            }
            return sources;
        }

        List<ProductSource> sources = new ArrayList<>(refined.size());
        for (int i = 0; i < refined.size(); i++) {
            ProductBoxRefiner.Refined<DocumentProductRegion.PageProduct> r = refined.get(i);
            // 同页其他产品的核心框（外延恢复时不侵占这些区域）
            List<ProductBoundingBox> siblings = new ArrayList<>(refined.size() - 1);
            for (int j = 0; j < refined.size(); j++) {
                if (j != i) {
                    siblings.add(refined.get(j).box());
                }
            }
            sources.add(new ProductSource(r.source().getEstimatedCategory(), r.box(), null,
                r.source().getNearbyText(), siblings));
        }
        return sources;
    }

    /**
     * AI 是否把该产品图标记为场景图（imageKind=scene）。为 null 按单品图处理（兼容旧结果）。
     */
    private static boolean isSceneImage(DocumentProductRegion.PageProduct product) {
        return "scene".equalsIgnoreCase(product.getImageKind());
    }

    /**
     * 产品旁是否提取到任何说明文字（品名/型号/尺寸/价格/材质/原文任一项非空）。
     * 场景图中的产品只有带说明文字时才值得建档——文字是"该场景产品在画册中正式售卖"的信号。
     */
    private static boolean hasProductText(OcrResult nearbyText) {
        if (nearbyText == null) {
            return false;
        }
        return isNotBlank(nearbyText.getProductName())
            || isNotBlank(nearbyText.getModelNumber())
            || isNotBlank(nearbyText.getDimensionText())
            || isNotBlank(nearbyText.getPriceText())
            || isNotBlank(nearbyText.getMaterialDescription())
            || isNotBlank(nearbyText.getRawText());
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * 分批检测一个页块的产品区域（输入仅为本块页位图，region.pageIndex 为块内相对序号）。
     */
    List<DocumentProductRegion> detectProductRegions(List<BufferedImage> pageImages) {
        List<DocumentProductRegion> allRegions = new ArrayList<>(pageImages.size());
        for (int i = 0; i < pageImages.size(); i++) {
            allRegions.add(null);
        }

        int totalPages = pageImages.size();
        for (int start = 0; start < totalPages; start += detectBatchSize) {
            int end = Math.min(start + detectBatchSize, totalPages);
            List<BufferedImage> batchImages = pageImages.subList(start, end);

            try {
                List<InputStream> compressedStreams = new ArrayList<>(batchImages.size());
                for (BufferedImage image : batchImages) {
                    compressedStreams.add(compressForDetection(image));
                }
                List<DocumentProductRegion> batchRegions = visionService.detectPageRegions(compressedStreams, null);
                for (int i = 0; i < batchRegions.size(); i++) {
                    DocumentProductRegion region = batchRegions.get(i);
                    region.setPageIndex(start + i);
                    allRegions.set(start + i, region);
                }
            } catch (Exception e) {
                log.error("页面区域检测失败，pageRange={}-{}，降级为单页 unknown", start, end - 1, e);
                for (int i = start; i < end; i++) {
                    DocumentProductRegion fallback = new DocumentProductRegion();
                    fallback.setPageIndex(i);
                    fallback.setPageType("unknown");
                    allRegions.set(i, fallback);
                }
            }
        }

        retryFailedPages(pageImages, allRegions);
        return allRegions;
    }

    /**
     * 对检测失败的页逐页单独重试一次，避免整批失败或模型输出格式抖动导致产品整体丢失：
     * <ul>
     *   <li>unknown 页（批检测失败或 JSON 截断降级）；</li>
     *   <li>pageType=product 但所有产品 bbox 解析为 null 的页（模型偶发不输出位置框，
     *   实测整批 5 页集体出现，单页重试通常能恢复正常输出）。</li>
     * </ul>
     */
    private void retryFailedPages(List<BufferedImage> pageImages, List<DocumentProductRegion> allRegions) {
        for (int i = 0; i < allRegions.size(); i++) {
            DocumentProductRegion region = allRegions.get(i);
            if (region == null || !needsRetry(region)) {
                continue;
            }
            try {
                List<DocumentProductRegion> retried = visionService.detectPageRegions(
                    List.of(compressForDetection(pageImages.get(i))), null);
                if (!retried.isEmpty() && retried.get(0) != null && !needsRetry(retried.get(0))) {
                    DocumentProductRegion recovered = retried.get(0);
                    recovered.setPageIndex(i);
                    allRegions.set(i, recovered);
                    log.info("检测失败页单页重试成功，pageIndex={}，pageType={}", i, recovered.getPageType());
                } else {
                    log.warn("检测失败页单页重试仍无效，pageIndex={}", i);
                }
            } catch (Exception e) {
                log.warn("检测失败页单页重试失败，pageIndex={}", i, e);
            }
        }
    }

    /**
     * 判断该页检测结果是否需要单页重试：unknown 页，或产品页但产品 bbox 全为 null。
     */
    private static boolean needsRetry(DocumentProductRegion region) {
        if ("unknown".equals(region.getPageType())) {
            return true;
        }
        return "product".equalsIgnoreCase(region.getPageType())
            && region.getProducts() != null && !region.getProducts().isEmpty()
            && region.getProducts().stream().allMatch(p -> p.getBbox() == null);
    }

    /**
     * 将页面图压缩为适合 AI 检测的大小。
     */
    private static InputStream compressForDetection(BufferedImage source) throws IOException {
        int width = source.getWidth();
        int height = source.getHeight();
        if (Math.max(width, height) <= DETECT_IMAGE_MAX_EDGE) {
            return encodeJpeg(source);
        }

        double ratio = (double) DETECT_IMAGE_MAX_EDGE / Math.max(width, height);
        int newWidth = (int) Math.round(width * ratio);
        int newHeight = (int) Math.round(height * ratio);

        Image scaled = source.getScaledInstance(newWidth, newHeight, Image.SCALE_SMOOTH);
        BufferedImage output = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = output.createGraphics();
        g.drawImage(scaled, 0, 0, null);
        g.dispose();
        return encodeJpeg(output);
    }

    private static InputStream encodeJpeg(BufferedImage image) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        ImageIO.write(image, "jpg", out);
        return new ByteArrayInputStream(out.toByteArray());
    }
}
