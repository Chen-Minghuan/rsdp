package com.rsdp.util;

import com.rsdp.util.ImageWhitespaceTrimmer.TrimOptions;
import lombok.extern.slf4j.Slf4j;

import java.awt.image.BufferedImage;

/** 文档裁图的邻图切片检测，先于背景色估计执行。 */
@Slf4j
final class ImageEdgeSlices {
    private ImageEdgeSlices() {}

    /**
     * 内容重裁：边缘相邻图切片带的最大宽度占比。
     */
    private static final double SLICE_BAND_MAX_RATIO = 0.30;

    /**
     * 边缘切片切除：行向亮度梯度达到该值视为纹理行（照片纹理丰富；白底板/纯色产品几乎无梯度）。
     */
    private static final int COLUMN_TEXTURE_GRADIENT = 15;

    /**
     * 边缘切片切除：切片带列的纹理行平均占比下限（照片几乎逐行有纹理）。
     */
    private static final double SLICE_COLUMN_MIN_TEXTURE = 0.5;

    /**
     * 边缘切片切除：空白隔断列的纹理行占比上限（近乎纯色）。
     */
    private static final double GAP_COLUMN_MAX_TEXTURE = 0.02;

    /**
     * 边缘切片切除结果：切除后图像 + 左缘切除宽度（用于核心框左边距换算）。
     */
    record SliceResult(BufferedImage image, int leftCut) {
    }

    /**
     * 边缘邻图切片切除（document 模式，在背景估计之前执行）。
     *
     * <p>不依赖全局背景色，改用列纹理判据：逐列统计"行向亮度梯度行数"——
     * 照片切片几乎逐行有纹理，白底板/纯色产品/页边几乎无纹理。从左右边缘向内，
     * 跳过近纯色列（页边/底板），若遇到"高纹理带（≤30% 宽）+ 近纯色隔断 + 内侧仍有内容"
     * 的结构，判定为 AI 框越界带入的邻图切片并截断。纯色产品与图边缘相连时
     * 找不到隔断，纹理产品贴近边缘时带宽超限，均不会误切。</p>
     */
    static SliceResult removeEdgeSlices(BufferedImage image, TrimOptions options) {
        if (!options.recropContent()) {
            return new SliceResult(image, 0);
        }
        int width = image.getWidth();
        int height = image.getHeight();
        // 行采样加速：梯度统计按步长抽行，分辨率足够区分照片纹理与纯色
        int step = Math.max(1, height / 400);
        int samples = 0;
        double[] texture = new double[width];
        double[] colLumMean = new double[width];
        for (int y = step; y < height; y += step) {
            samples++;
            for (int x = 0; x < width; x++) {
                int lum = ImageWhitespaceTrimmer.luminance(image.getRGB(x, y));
                colLumMean[x] += lum;
                if (Math.abs(lum - ImageWhitespaceTrimmer.luminance(image.getRGB(x, y - step))) >= COLUMN_TEXTURE_GRADIENT) {
                    texture[x]++;
                }
            }
        }
        if (samples == 0) {
            return new SliceResult(image, 0);
        }
        for (int x = 0; x < width; x++) {
            colLumMean[x] /= samples;
        }

        int left = cutEdgeByTexture(texture, colLumMean, samples, width, true);
        int right = cutEdgeByTexture(texture, colLumMean, samples, width, false);
        // 防御：切除后宽度不足原图一半时放弃
        if (right - left + 1 < width / 2) {
            log.debug("边缘切片切除幅度异常，放弃");
            return new SliceResult(image, 0);
        }
        if (left == 0 && right == width - 1) {
            return new SliceResult(image, 0);
        }
        return new SliceResult(image.getSubimage(left, 0, right - left + 1, height), left);
    }

    /**
     * 单侧边缘切片截断列；无切片时返回原边缘（左 0 / 右 width-1）。
     *
     * @param texture  每列纹理行数（行向亮度梯度计数）
     * @param samples  行采样数，用于归一化
     * @param fromLeft true 处理左边缘，false 处理右边缘
     */
    private static int cutEdgeByTexture(double[] texture, double[] colLumMean, int samples, int width,
                                        boolean fromLeft) {
        int minGap = Math.max(3, (int) Math.round(width * 0.01));
        int edge = fromLeft ? 0 : width - 1;
        int step = fromLeft ? 1 : -1;
        double sliceMin = SLICE_COLUMN_MIN_TEXTURE * samples;
        double gapMax = GAP_COLUMN_MAX_TEXTURE * samples;

        // 跳过近纯色列（页边/白底板），定位最外侧纹理列
        int outer = edge;
        while (outer >= 0 && outer < width && texture[outer] <= gapMax) {
            outer += step;
        }
        if (outer < 0 || outer >= width) {
            return edge; // 整图近乎纯色，无切片
        }
        // 越过纹理带（候选切片）
        int x = outer;
        while (x >= 0 && x < width && texture[x] > gapMax) {
            x += step;
        }
        int bandEnd = x - step; // 纹理带内侧最后一列
        // 量出隔断：近纯色且颜色与隔断起始列一致（纯色产品列颜色不同，行走停止）
        double gapLum = x >= 0 && x < width ? colLumMean[x] : -1;
        int gap = 0;
        while (x >= 0 && x < width && texture[x] <= gapMax
            && Math.abs(colLumMean[x] - gapLum) <= COLUMN_TEXTURE_GRADIENT) {
            gap++;
            x += step;
        }
        if (x < 0 || x >= width || gap < minGap) {
            return edge; // 无隔断或隔断太窄：与主体相连或是纯色产品，不裁
        }
        int bandWidth = fromLeft ? bandEnd + 1 : width - bandEnd;
        if (bandWidth <= 0 || bandWidth > SLICE_BAND_MAX_RATIO * width) {
            return edge; // 带宽超限：是产品主体而非切片
        }
        // 切片带纹理校验：照片切片平均纹理行占比达标（只统计纹理带本身，不含外侧页边）
        int texFrom = Math.min(outer, bandEnd);
        int texTo = Math.max(outer, bandEnd);
        double bandTexture = 0;
        for (int bx = texFrom; bx <= texTo; bx++) {
            bandTexture += texture[bx];
        }
        if (bandTexture / (texTo - texFrom + 1) < sliceMin) {
            return edge;
        }
        log.debug("切除{}边缘邻图切片：宽 {}px", fromLeft ? "左" : "右", bandWidth);
        // x 指向隔断内侧（主内容侧）的第一列内容，即新的图边缘
        return x;
    }
}
