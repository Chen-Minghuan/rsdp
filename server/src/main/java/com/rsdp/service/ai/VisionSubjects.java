package com.rsdp.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.OpenAiChatMessage;
import com.rsdp.dto.OpenAiChatRequest;
import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.exception.ExternalServiceException;
import com.rsdp.service.ai.VisionService.FurnitureVisionVerdict;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@RequiredArgsConstructor
final class VisionSubjects {

    private final ObjectMapper objectMapper;
    private final String model;
    private final boolean mockEnabled;
    private final VisionBoxes visionBoxes;
    private final VisionChat visionChat;

    /**
     * 单图产品主体检测提示词。
     * 要求 AI 完整包围图中最完整的家具产品（所有部件不可切断），排除搭配品、装饰、文字等干扰。
     * 选择标准是"完整度最高"而非"面积最大"：多个产品并存时，优先选部件完整可见、未被画面边缘
     * 切断、遮挡最少的那个，即使它不是图中最大的产品。
     */
    private static final String SUBJECT_DETECTION_SYSTEM_PROMPT = """
        你是家具产品图片分析专家。请找出图片中最完整的家具产品（完整度最高、而非面积最大），
        输出其完整包围框（bbox）。bbox 必须完整包含产品的所有部件，
        宁可多带少量背景边距，也绝不可切断产品的任何部分；
        但不得包含搭配产品、装饰品、绿植、文字、水印。
        只输出 JSON，不要任何其他文字说明。
        """;

    private static final String SUBJECT_DETECTION_USER_PROMPT = """
        请分析这张图片，找出图中最完整的家具产品，输出它的完整包围框。

        bbox 使用相对于图片宽高的千分比整数坐标（0 ~ 1000）：
        [x1, y1, x2, y2] = [左上角 x, 左上角 y, 右下角 x, 右下角 y]

        bbox 规则（必须严格遵守）：
        - 只框一个家具产品；图片中有多个产品/搭配品时，选择"完整度最高"的那个：
          所有部件（腿、脚、扶手、靠背、装饰性突出物）完整可见、未被画面边缘切断、被遮挡最少
        - 严禁仅凭面积大小选择：最大的产品若被切断/遮挡严重，应改选更完整的那个
        - 必须完整包含所选产品的所有部件，一个都不能少
        - 常见错误（严禁出现）：切断椅腿/沙发脚、截掉靠背顶部、漏掉扶手、把产品的任何部件框在框外
        - 框内允许带少量背景边距，宁可略大也绝不可切断产品的任何部分
        - 不得包含搭配产品、装饰品、绿植、地毯、文字、水印
        - 坐标必须满足 0<=x1<x2<=1000、0<=y1<y2<=1000
        - 如果图中没有明确的家具产品主体，bbox 输出 null

        输出格式：
        {"bbox": [120, 50, 880, 950]}
        只输出 JSON，不要任何其他文字说明。
        """;

    ProductBoundingBox detectProductSubject(InputStream imageStream) {
        try (imageStream) {
            byte[] imageBytes = imageStream.readAllBytes();
            if (imageBytes.length == 0) {
                throw new ExternalServiceException("图片流为空");
            }

            if (mockEnabled) {
                log.info("AI Mock 已启用，跳过产品主体检测");
                return null;
            }

            String base64 = Base64.getEncoder().encodeToString(imageBytes);
            OpenAiChatRequest request = OpenAiChatRequest.builder()
                .model(model)
                .messages(List.of(
                    OpenAiChatMessage.text("system", SUBJECT_DETECTION_SYSTEM_PROMPT),
                    OpenAiChatMessage.vision("user", SUBJECT_DETECTION_USER_PROMPT, base64)
                ))
                .temperature(0.2)
                .maxTokens(1024)
                .responseFormat(OpenAiChatRequest.ResponseFormat.builder().type("json_object").build())
                .build();

            String json = visionChat.executeChat(request, "产品主体检测");
            return visionBoxes.parseSubjectBbox(json);
        } catch (IOException e) {
            log.error("读取图片流失败", e);
            throw new ExternalServiceException("读取图片流失败", e);
        }
    }

    /**
     * 产品完整性校验提示词：判断裁剪图中产品是否有部件被切断。
     */
    private static final String COMPLETE_CHECK_SYSTEM_PROMPT = """
        你是家具产品图片质检专家。请判断图片中的家具产品是否完整。
        只输出 JSON，不要任何其他文字说明。
        """;

    private static final String COMPLETE_CHECK_USER_PROMPT = """
        请判断这张图片中的家具产品是否完整。

        判定规则：
        - 只有当产品的部件（腿、脚、扶手、靠背、顶部、边缘）明显被图片边界切断时，才判为不完整
        - 产品完整、或无法确定时，一律判为完整
        - 图片中是否包含背景、搭配品不影响完整性判断

        输出格式：
        {"complete": true}
        只输出 JSON，不要任何其他文字说明。
        """;

    @SuppressWarnings("unchecked")
    boolean isProductComplete(InputStream imageStream) {
        try (imageStream) {
            byte[] imageBytes = imageStream.readAllBytes();
            if (imageBytes.length == 0 || mockEnabled) {
                return true;
            }

            String base64 = Base64.getEncoder().encodeToString(imageBytes);
            OpenAiChatRequest request = OpenAiChatRequest.builder()
                .model(model)
                .messages(List.of(
                    OpenAiChatMessage.text("system", COMPLETE_CHECK_SYSTEM_PROMPT),
                    OpenAiChatMessage.vision("user", COMPLETE_CHECK_USER_PROMPT, base64)
                ))
                .temperature(0.1)
                .maxTokens(256)
                .responseFormat(OpenAiChatRequest.ResponseFormat.builder().type("json_object").build())
                .build();

            String json = visionChat.executeChat(request, "产品完整性校验");
            Map<String, Object> map = objectMapper.readValue(json, Map.class);
            Object complete = map.get("complete");
            if (complete instanceof Boolean b) {
                return b;
            }
            return complete == null || Boolean.parseBoolean(complete.toString());
        } catch (Exception e) {
            log.warn("产品完整性校验失败，默认视为完整：{}", e.getMessage());
            return true;
        }
    }

    /** 家具视觉语义识别的合法类别枚举（DB category 列与 Parser 词表的并集扩展）。 */
    private static final java.util.Set<String> FURNITURE_VISION_CATEGORIES = java.util.Set.of(
        "SOFA", "BED", "TABLE", "CHAIR", "CABINET", "DESK", "TV_CABINET", "NIGHTSTAND",
        "BENCH", "OTHER", "UNKNOWN");

    private static final String FURNITURE_SEMANTIC_SYSTEM_PROMPT = """
        你是 CAD 家具图元识别专家。输入是家具 CAD 线稿图：第一张为家具单体线稿（isolation view，
        旋转已归一化），第二张（如有）为该家具在户型图中的局部环境（context view）。
        任务：判断这件家具是什么。只输出 JSON，不要任何其他文字说明。
        """;

    private static final String FURNITURE_SEMANTIC_USER_PROMPT = """
        共 %d 张图：图 1 为家具单体线稿，图 2（如有）为周边约 600mm 环境参考。
        请判断该家具类别：
        category 必须从以下枚举中精确选择一个（拿不准用 OTHER，完全看不出用 UNKNOWN）：
        SOFA（沙发）/BED（床）/TABLE（桌/茶几/餐台）/CHAIR（椅/凳）/CABINET（柜/书架/衣柜）/
        DESK（书桌/办公桌）/TV_CABINET（电视柜）/NIGHTSTAND（床头柜）/BENCH（长凳/床尾凳）/
        OTHER（确定是家具但不在以上类别）/UNKNOWN（无法判断）
        semanticLabel 用中文简述具体名称（如"三人沙发"、"圆形餐桌"、"休闲单椅"、"床头柜"），
        无法判断时输出 null。
        confidence 为 0~1 的判断置信度（看不出具体内容给 0.3 以下）。

        输出格式：{"category":"SOFA","semanticLabel":"三人沙发","confidence":0.92}
        只输出 JSON，不要任何其他文字说明。
        """;

    FurnitureVisionVerdict classifyFurnitureObject(byte[] isolationPng, byte[] contextPng) {
        if (mockEnabled || isolationPng == null || isolationPng.length == 0) {
            return null;
        }
        try {
            List<String> base64Images = new java.util.ArrayList<>();
            base64Images.add(Base64.getEncoder().encodeToString(isolationPng));
            if (contextPng != null && contextPng.length > 0) {
                base64Images.add(Base64.getEncoder().encodeToString(contextPng));
            }
            OpenAiChatRequest request = OpenAiChatRequest.builder()
                .model(model)
                .messages(List.of(
                    OpenAiChatMessage.text("system", FURNITURE_SEMANTIC_SYSTEM_PROMPT),
                    OpenAiChatMessage.multiVision("user",
                        FURNITURE_SEMANTIC_USER_PROMPT.formatted(base64Images.size()), base64Images)
                ))
                .temperature(0.2)
                .maxTokens(1024)
                .build();
            String json = visionChat.executeChat(request, "家具视觉语义识别");
            String category = visionBoxes.extractJsonTextField(json, "category");
            String label = visionBoxes.extractJsonTextField(json, "semanticLabel");
            Object confObj = visionBoxes.extractJsonField(json, "confidence");
            Double confidence = null;
            if (confObj != null) {
                try {
                    confidence = Math.max(0, Math.min(1, Double.parseDouble(confObj.toString())));
                } catch (NumberFormatException e) {
                    log.warn("家具视觉语义置信度无法解析: {}", confObj);
                }
            }
            if (category == null || !FURNITURE_VISION_CATEGORIES.contains(category)) {
                category = "UNKNOWN";
            }
            if ("null".equalsIgnoreCase(String.valueOf(label))) {
                label = null;
            }
            return new FurnitureVisionVerdict(category, label, confidence);
        } catch (Exception e) {
            log.warn("家具视觉语义识别失败（保留 UNKNOWN）", e);
            return null;
        }
    }
}
