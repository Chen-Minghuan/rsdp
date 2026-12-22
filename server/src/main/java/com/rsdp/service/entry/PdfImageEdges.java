package com.rsdp.service.entry;

import com.rsdp.dto.ProductBoundingBox;
import lombok.extern.slf4j.Slf4j;

import java.awt.image.BufferedImage;
import java.util.List;

@Slf4j
final class PdfImageEdges {
    private PdfImageEdges() {}

    static ProductBoundingBox expandBox(ProductBoundingBox box, double ratio) {
        double dx = box.getWidth() * ratio;
        double dy = box.getHeight() * ratio;
        double x = Math.max(0.0, box.getX() - dx);
        double y = Math.max(0.0, box.getY() - dy);
        double width = Math.min(1.0 - x, box.getWidth() + 2 * dx);
        double height = Math.min(1.0 - y, box.getHeight() + 2 * dy);
        return new ProductBoundingBox(x, y, width, height);
    }

    /**
     * 外延恢复最大比例（相对核心框该方向尺寸）。
     */
    private static final double RECOVER_MAX_RATIO = 0.25;

    /**
     * 外延扫描时判定内容终止的连续空白行/列数。
     */
    private static final int RECOVER_BLANK_RUN = 3;

    static ProductBoundingBox recoverCutEdges(BufferedImage page, ProductBoundingBox core,
                                              List<ProductBoundingBox> siblings) {
        if (page == null || core == null || !core.isValid()) {
            return core;
        }
        int bgLum = pageBackgroundLuminance(page);
        double x0 = core.getX();
        double y0 = core.getY();
        double x1 = x0 + core.getWidth();
        double y1 = y0 + core.getHeight();
        List<ProductBoundingBox> safeSiblings = siblings != null ? siblings : List.of();

        double newY1 = recoverEdge(page, safeSiblings, bgLum, true, 1, x0, x1, y1, core.getHeight());
        double newX1 = recoverEdge(page, safeSiblings, bgLum, false, 1, y0, y1, x1, core.getWidth());
        double newY0 = recoverEdge(page, safeSiblings, bgLum, true, -1, x0, x1, y0, core.getHeight());
        double newX0 = recoverEdge(page, safeSiblings, bgLum, false, -1, y0, y1, x0, core.getWidth());

        if (newX0 == x0 && newY0 == y0 && newX1 == x1 && newY1 == y1) {
            return core;
        }
        double nx0 = Math.max(0.0, Math.min(newX0, newX1));
        double ny0 = Math.max(0.0, Math.min(newY0, newY1));
        double nx1 = Math.min(1.0, Math.max(newX0, newX1));
        double ny1 = Math.min(1.0, Math.max(newY0, newY1));
        log.info("裁切边外延恢复：底边 {}→{}，右边 {}→{}，顶边 {}→{}，左边 {}→{}",
            y1, newY1, x1, newX1, y0, newY0, x0, newX0);
        return new ProductBoundingBox(nx0, ny0, nx1 - nx0, ny1 - ny0);
    }

    /**
     * 单方向外延恢复，返回该方向新的边缘坐标（相对值）。
     *
     * @param isRow        true=垂直方向（上/下，扫行），false=水平方向（左/右，扫列）
     * @param sign         +1=下/右边缘，-1=上/左边缘
     * @param rangeFrom    扫描跨度的起始（相对坐标：垂直方向为 x0，水平方向为 y0）
     * @param rangeTo      扫描跨度的结束（相对坐标）
     * @param edgeRel      核心框该方向的边缘（相对坐标）
     * @param coreSizeRel  核心框该方向的尺寸（相对坐标，用于外延上限）
     */
    private static double recoverEdge(BufferedImage page, List<ProductBoundingBox> siblings, int bgLum,
                                      boolean isRow, int sign, double rangeFrom, double rangeTo,
                                      double edgeRel, double coreSizeRel) {
        int pageW = page.getWidth();
        int pageH = page.getHeight();
        int span = isRow ? pageH : pageW;
        int cross = isRow ? pageW : pageH;
        int edgePx = sign > 0 ? (int) Math.round(edgeRel * span) - 1 : (int) Math.round(edgeRel * span);
        if (edgePx < 0 || edgePx >= span) {
            return edgeRel;
        }
        int fromPx = (int) Math.round(rangeFrom * cross);
        int toPx = Math.min(cross, (int) Math.round(rangeTo * cross));

        // 切断信号：边缘行/列本身是产品内容；边缘是背景说明框外没有产品延续，不外延
        if (!lineHasContent(page, isRow, edgePx, fromPx, toPx, bgLum)) {
            return edgeRel;
        }

        // 外延上限：页边 → 兄弟框边界 → 核心框尺寸比例上限，逐层收紧
        int limit = sign > 0 ? span - 1 : 0;
        for (ProductBoundingBox sibling : siblings) {
            double otherFrom = isRow ? sibling.getX() : sibling.getY();
            double otherTo = otherFrom + (isRow ? sibling.getWidth() : sibling.getHeight());
            if (!rangesOverlap(rangeFrom, rangeTo, otherFrom, otherTo)) {
                continue;
            }
            double siblingEdgeRel = sign > 0 ? (isRow ? sibling.getY() : sibling.getX())
                : (isRow ? sibling.getY() + sibling.getHeight() : sibling.getX() + sibling.getWidth());
            int siblingEdgePx = (int) Math.round(siblingEdgeRel * span) + (sign > 0 ? -2 : 2);
            if (sign > 0 && siblingEdgePx > edgePx) {
                limit = Math.min(limit, siblingEdgePx);
            }
            if (sign < 0 && siblingEdgePx < edgePx) {
                limit = Math.max(limit, siblingEdgePx);
            }
        }
        int cap = (int) Math.round(edgeRel * span + sign * coreSizeRel * span * RECOVER_MAX_RATIO);
        limit = sign > 0 ? Math.min(limit, cap) : Math.max(limit, cap);

        int blankRun = 0;
        int contentEnd = edgePx;
        for (int p = edgePx + sign; sign > 0 ? p <= limit : p >= limit; p += sign) {
            if (lineHasContent(page, isRow, p, fromPx, toPx, bgLum)) {
                contentEnd = p;
                blankRun = 0;
            } else if (++blankRun >= RECOVER_BLANK_RUN) {
                break;
            }
        }
        if (contentEnd == edgePx) {
            return edgeRel;
        }
        return (double) (contentEnd + (sign > 0 ? 1 : 0)) / span;
    }

    /**
     * 行/列是否含产品内容：与背景亮度差达标的像素占比 ≥30%（普通产品/阴影），
     * 或亮度标准差 ≥5（浅色织物的纹理/明暗起伏，白底上几乎纯白的平滑区域不达标）。
     */
    private static boolean lineHasContent(BufferedImage page, boolean isRow, int index,
                                          int fromPx, int toPx, int bgLum) {
        int n = toPx - fromPx;
        if (n <= 0 || index < 0 || index >= (isRow ? page.getHeight() : page.getWidth())) {
            return false;
        }
        int step = Math.max(1, n / 400);
        int count = 0;
        int diffCount = 0;
        double sum = 0;
        double sumSq = 0;
        for (int i = fromPx; i < toPx; i += step) {
            int lum = luminance(isRow ? page.getRGB(i, index) : page.getRGB(index, i));
            count++;
            sum += lum;
            sumSq += (double) lum * lum;
            if (Math.abs(lum - bgLum) > 12) {
                diffCount++;
            }
        }
        double mean = sum / count;
        double stddev = Math.sqrt(Math.max(0.0, sumSq / count - mean * mean));
        return (double) diffCount / count >= 0.3 || stddev >= 5.0;
    }

    private static boolean rangesOverlap(double a0, double a1, double b0, double b1) {
        return a0 < b1 && b0 < a1;
    }

    /**
     * 页面背景亮度：四角 5×5 采样亮度的中位数。
     */
    private static int pageBackgroundLuminance(BufferedImage page) {
        int width = page.getWidth();
        int height = page.getHeight();
        int sample = Math.min(5, Math.min(width, height));
        int[][] corners = {{0, 0}, {width - sample, 0}, {0, height - sample}, {width - sample, height - sample}};
        int[] means = new int[4];
        for (int i = 0; i < corners.length; i++) {
            long sum = 0;
            for (int dy = 0; dy < sample; dy++) {
                for (int dx = 0; dx < sample; dx++) {
                    sum += luminance(page.getRGB(corners[i][0] + dx, corners[i][1] + dy));
                }
            }
            means[i] = (int) (sum / (sample * sample));
        }
        java.util.Arrays.sort(means);
        return (means[1] + means[2]) / 2;
    }

    /**
     * 像素亮度（Rec.601）。
     */
    private static int luminance(int rgb) {
        return (299 * ((rgb >> 16) & 0xFF) + 587 * ((rgb >> 8) & 0xFF) + 114 * (rgb & 0xFF)) / 1000;
    }
}
