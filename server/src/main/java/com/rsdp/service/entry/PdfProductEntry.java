package com.rsdp.service.entry;

import com.rsdp.service.product.ProductService;

import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.dto.response.DocumentImportFailure;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.entry.PdfImportService.ImportAccumulator;
import com.rsdp.service.entry.PdfPageDetection.ProductSource;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.ImageWhitespaceTrimmer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

@Slf4j
@RequiredArgsConstructor
final class PdfProductEntry {

    private final ProductService productService;
    private final ImageAssetsMapper imageAssetsMapper;
    private final RspuMapper rspuMapper;
    private final float outputQuality;

    /**
     * 裁剪前 bbox 外扩比例（相对 bbox 自身宽高）。
     *
     * <p>注意：历史上该值是相对整页宽高的 0.03（200DPI A4 约 74~105px），
     * 对小产品框过度外扩、容易把旁边说明文字框进来；改为相对 bbox 后
     * 小框少扩、大框多扩。收紧/文字带重裁已锚定核心框（不切入 AI 原始框），
     * 外扩到 10% 以更好容忍 AI 框低估（浅色/深色产品底部被框小），
     * 多出来的边距由收紧和文字带重裁清掉。</p>
     */
    private static final double BOX_EXPAND_RATIO = 0.10;

    /**
     * 四边统一留白比例（相对内容最长边，产品居中重排）。
     */
    private static final double CROP_PAD_RATIO = 0.05;

    /**
     * 兜底品类码：AI 未检测出品类且用户未提供品类提示时的最终兜底。
     */
    private static final String DEFAULT_CATEGORY_CODE = "FS";

    /**
     * 提取产品图（嵌入原图直取 或 bbox 外扩裁剪 + 白边精修）并创建录入任务。
     *
     * <p>统一使用文档导入专用的收紧策略（{@link ImageWhitespaceTrimmer.TrimOptions#document()}）：
     * 保守收紧（每边限幅 + 细腿保护 + 场景背景不收）+ 内容重裁（纯色背景下裁掉卡片底部
     * 说明文字带与边缘相邻图切片），宁可多留边也绝不切到产品。</p>
     *
     * <p>建档前先按图片字节 contentHash 查 image_assets（未软删）查重（3.1）：命中即跳过建档，
     * 在批次明细中记"已存在跳过"，防重传同一 PDF 整批重复建档。</p>
     *
     * @return 录入信息，包含 RSPU ID 和任务 ID；查重命中跳过返回 null
     */
    EntryInfo createEntryFromSource(String batchId, BufferedImage pageImage, ProductSource source,
                                            String categoryHint, int pageIndex, ImportAccumulator acc,
                                            String entryCreatedBy)
        throws IOException {
        byte[] imageBytes;
        if (source.embeddedImage() != null) {
            // 嵌入原图：整图白边精修（去扫描边距 + 留白），不经任何渲染缩放；
            // 无 AI 框可锚定，用保守收紧、不开内容重裁（防浅色产品底部被误吃）
            imageBytes = ImageWhitespaceTrimmer.cropRefineToJpeg(source.embeddedImage(),
                new ProductBoundingBox(0.0, 0.0, 1.0, 1.0), 0.0, CROP_PAD_RATIO, outputQuality,
                ImageWhitespaceTrimmer.TrimOptions.conservative());
        } else {
            // AI bbox：先做裁切边外延恢复（框底/侧边低估时，把框外连续的产品内容并回核心框），
            // 再按恢复后的核心框外扩裁剪；锚定核心框收紧白边 + 文字带重裁（只清核心框外）+ 留白
            ProductBoundingBox core = PdfImageEdges.recoverCutEdges(pageImage, source.bbox(), source.siblingCores());
            ProductBoundingBox expanded = PdfImageEdges.expandBox(core, BOX_EXPAND_RATIO);
            imageBytes = ImageWhitespaceTrimmer.cropRefineToJpeg(pageImage, expanded,
                0.0, CROP_PAD_RATIO, outputQuality,
                ImageWhitespaceTrimmer.TrimOptions.document(), core);
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw new BusinessException("提取产品图失败");
        }

        // 图片内容查重（3.1）：同一产品图已入库（未软删）时跳过建档，防重传同一 PDF 整批重复。
        // 脱敏口径参照 1.5/2.5：异步线程无 SecurityContext，isPlatformStaff() 恒为 false，
        // 批次明细统一落中性文案（不含已有产品品名/编码）
        ImageAssets duplicate = imageAssetsMapper.selectByContentHash(ContentHashes.sha256Hex(imageBytes));
        if (duplicate != null) {
            acc.skipCount++;
            acc.failures.add(new DocumentImportFailure(pageIndex, buildDuplicateSkipMessage(duplicate)));
            log.info("产品图已存在（contentHash 命中），跳过建档，batchId={}，pageIndex={}，命中 imageId={}",
                batchId, pageIndex, duplicate.getImageId());
            return null;
        }

        String effectiveCategory = resolveCategory(source.estimatedCategory(), categoryHint);
        String filename = batchId + "_page_product.jpg";
        Map<String, Object> entryResult;
        try (InputStream in = new ByteArrayInputStream(imageBytes)) {
            entryResult = productService.createEntryFromStream(in, filename, imageBytes.length, effectiveCategory,
                source.nearbyText(), entryCreatedBy);
        }

        Object rspuId = entryResult.get("rspuId");
        Object taskId = entryResult.get("taskId");
        if (rspuId != null && taskId != null) {
            return new EntryInfo(rspuId.toString(), taskId.toString());
        }
        return null;
    }

    /**
     * 查重命中跳过建档的明细文案（脱敏口径对齐 ProductService.buildDuplicateEntryMessage：
     * 非平台员工不含已有产品品名/编码；批处理在异步线程执行时统一为中性文案）。
     */
    private String buildDuplicateSkipMessage(ImageAssets duplicate) {
        if (!SecurityOperatorContext.isPlatformStaff()) {
            return "产品图已存在，跳过建档（避免重复录入）";
        }
        return "产品图已存在（对应产品：" + describeDuplicateProduct(duplicate) + "），跳过建档";
    }

    /**
     * 描述图片查重命中的已有产品（品名 + 业务编码/RSPU ID），用于重复导入提示。
     */
    private String describeDuplicateProduct(ImageAssets duplicate) {
        if (duplicate.getRspuId() == null) {
            return "（图片 " + duplicate.getImageId() + "）";
        }
        RspuMaster rspu = rspuMapper.selectById(duplicate.getRspuId());
        if (rspu == null) {
            return "RSPU " + duplicate.getRspuId();
        }
        String name = StringUtils.hasText(rspu.getProductName()) ? rspu.getProductName() : rspu.getRspuId();
        String code = StringUtils.hasText(rspu.getRspuCode()) ? "（" + rspu.getRspuCode() + "）" : "";
        return "「" + name + "」" + code;
    }

    record EntryInfo(String rspuId, String taskId) {
    }

    /**
     * 解析最终品类码：优先使用 AI 检测出的品类，未检测出时使用用户提示，最后兜底 {@link #DEFAULT_CATEGORY_CODE}。
     */
    private static String resolveCategory(String detectedCategory, String categoryHint) {
        if (detectedCategory != null && !detectedCategory.isBlank()) {
            return detectedCategory.trim().toUpperCase();
        }
        if (categoryHint != null && !categoryHint.isBlank()) {
            return categoryHint.trim().toUpperCase();
        }
        return DEFAULT_CATEGORY_CODE;
    }
}
