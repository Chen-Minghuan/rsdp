package com.rsdp.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.ProductBoundingBox;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;

@Slf4j
@RequiredArgsConstructor
final class VisionBoxes {

    private final ObjectMapper objectMapper;

    /**
     * 解析产品主体检测结果，兼容两种格式：
     * 千分比 xyxy 数组 {@code [x1,y1,x2,y2]}（0~1000，新提示词格式）与
     * 浮点 xywh 对象 {@code {"x","y","w","h"}}（0.0~1.0，旧格式）。
     * AI 输出不规范时返回 null，由调用方回退原图。
     */
    @SuppressWarnings("unchecked")
    ProductBoundingBox parseSubjectBbox(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, Map.class);
            Object bbox = map.get("bbox");
            if (bbox instanceof List<?> xyxy) {
                return parseXyxyBbox(xyxy);
            }
            return parseBoundingBox(bbox);
        } catch (Exception e) {
            log.warn("解析产品主体检测结果失败，json={}", json, e);
            return null;
        }
    }

    /** 解析千分比 xyxy 数组坐标并转为比例 xywh。 */
    private static ProductBoundingBox parseXyxyBbox(List<?> xyxy) {
        if (xyxy.size() != 4) {
            return null;
        }
        try {
            double x1 = parseDoubleValue(xyxy.get(0));
            double y1 = parseDoubleValue(xyxy.get(1));
            double x2 = parseDoubleValue(xyxy.get(2));
            double y2 = parseDoubleValue(xyxy.get(3));
            // 千分比整数坐标（0~1000）归一化；若模型直接给了 0~1 浮点则直接使用
            double scale = Math.max(Math.max(x1, y1), Math.max(x2, y2)) > 1.5 ? 1000.0 : 1.0;
            ProductBoundingBox bbox = new ProductBoundingBox(
                x1 / scale, y1 / scale, (x2 - x1) / scale, (y2 - y1) / scale);
            return bbox.isValid() ? bbox : null;
        } catch (Exception e) {
            log.warn("解析 xyxy bbox 失败：{}", xyxy, e);
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static ProductBoundingBox parseBoundingBox(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }
        try {
            double x = parseDoubleValue(map.get("x"));
            double y = parseDoubleValue(map.get("y"));
            double w = parseDoubleValue(map.get("w"));
            double h = parseDoubleValue(map.get("h"));
            ProductBoundingBox bbox = new ProductBoundingBox(x, y, w, h);
            return bbox.isValid() ? bbox : null;
        } catch (Exception e) {
            log.warn("解析 bbox 失败", e);
            return null;
        }
    }

    /**
     * 解析页面检测返回的 bbox，越界坐标收敛到 [0,1] 页内而不是整框丢弃。
     *
     * <p>模型偶发给出超出页面的框（如 x=0.48、w=0.87，实测整批集体出现），
     * 严格校验会把整批产品全部丢弃；页面检测路径宁可收敛后裁剪。
     * 与 {@link #parseBoundingBox}（主体检测等严格场景）区分开。</p>
     */
    static ProductBoundingBox parseBoundingBoxClamped(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }
        try {
            double x = clamp01(parseDoubleValue(map.get("x")));
            double y = clamp01(parseDoubleValue(map.get("y")));
            double w = clamp01(parseDoubleValue(map.get("w")));
            double h = clamp01(parseDoubleValue(map.get("h")));
            w = Math.min(w, 1.0 - x);
            h = Math.min(h, 1.0 - y);
            ProductBoundingBox bbox = new ProductBoundingBox(x, y, w, h);
            return bbox.isValid() ? bbox : null;
        } catch (Exception e) {
            log.warn("解析 bbox 失败", e);
            return null;
        }
    }

    static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double parseDoubleValue(Object value) {
        if (value == null) {
            return 0.0;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return Double.parseDouble(value.toString());
    }

    /** 从精修返回 JSON 提取对象字段（如 bbox）；解析失败返回 null。 */
    Object extractJsonField(String json, String field) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<?, ?> map = objectMapper.readValue(json, Map.class);
            return map.get(field);
        } catch (Exception e) {
            log.warn("解析户型图精修结果失败，json={}", json, e);
            return null;
        }
    }

    /** 从精修返回 JSON 提取文本字段（如 roomType/label）；解析失败或缺失返回 null。 */
    String extractJsonTextField(String json, String field) {
        Object value = extractJsonField(json, field);
        return value != null ? value.toString() : null;
    }
}
