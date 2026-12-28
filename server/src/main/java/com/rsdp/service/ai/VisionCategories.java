package com.rsdp.service.ai;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.CategoryShadowPrediction;
import com.rsdp.dto.OpenAiChatMessage;
import com.rsdp.dto.OpenAiChatRequest;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.KnowledgeProductType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@RequiredArgsConstructor
final class VisionCategories {

    private final ObjectMapper objectMapper;
    private final DictService dictService;
    private final KnowledgeProductTypeService productTypes;
    private final String model;
    private final boolean mockEnabled;
    private final VisionChat visionChat;

    String buildCategoryEnumText() {
        try {
            return dictService.listByType("category").stream()
                .filter(d -> d.getDictCode() != null && !d.getDictCode().isBlank())
                .map(d -> d.getDictCode() + "(" + (d.getDictName() != null ? d.getDictName() : "") + ")")
                .sorted()
                .collect(Collectors.joining("、"));
        } catch (Exception e) {
            log.warn("读取品类字典失败", e);
            return "";
        }
    }

    /**
     * 品类判定提示词：录入时用户未指定品类时，用原图（含品名/规格文字版面）判定品类。
     */
    private static final String CATEGORY_CLASSIFY_SYSTEM_PROMPT = """
        你是家具品类分类专家。根据图片判断产品所属品类；图片中可能带有产品名称、型号、
        规格等文字版面，文字信息（如品名明确写了品类名）优先于外观猜测。
        只判断主体商品。座椅先区分吧台高座、办公用途和家居用途，再判断具体造型。
        办公椅也可以无轮。结合张拉网背、办公扶手、腰托、弓形架、培训写字板等组合证据，不因有扶手就归入家居扶手椅。
        只输出一个 JSON 对象，不要数组或其他文字说明。
        """;

    private static final String CATEGORY_CLASSIFY_USER_PROMPT = """
        请判断图中家具产品的品类。
        品类码必须从以下枚举中精确选择一个：
        %s

        输出格式：{"categoryCode": "FC"}
        实在无法判断时输出 {"categoryCode": null}
        只输出 JSON，不要任何其他文字说明。
        """;

    private static final String CATEGORY_SHADOW_USER_PROMPT = """
        请对图中家具做旁路分类，不要受现有正式分类结果影响。
        一级品类码只能从以下枚举中选择：
        %s

        二级产品类型只能从以下枚举中选择；无法可靠细分时 productType 输出 null：
        %s

        二级类型必须属于所选一级品类。完全无靠背的吧台高凳优先选择明确的无靠背高凳，低靠背吧凳与之区分。
        家居单椅先看座面上方的左右两侧。只有两侧都有向前延伸、能承托前臂的构件时才可选 ARMCHAIR。
        椅腿顶端、座下横档、座面卷边、后背立柱和仅包围后腰的短弧背都不能当作扶手。
        餐桌配椅优先按用途选 DINING_CHAIR，扶手有无另记。用途和侧部都看不清时保留空类型。
        高脚凳先核对坐高、脚踏和使用场景。带靠背的椅子不能选无靠背的矮凳 STOOL。
        坐具用途不明确时不能仅凭有无轮脚推断为会议椅或培训椅。画面有多件家具时也只返回一个对象。
        输出格式：
        {"categoryCode":"DK","productType":"WRITING_DESK","confidence":"high|mid|low","reason":"一句话视觉依据"}
        只输出 JSON，不要任何其他文字说明。
        """;

    String classifyCategory(InputStream imageStream) {
        return classifyCategory(imageStream, ProductVisionContext.EMPTY);
    }

    String classifyCategory(InputStream imageStream, ProductVisionContext context) {
        try (imageStream) {
            byte[] imageBytes = imageStream.readAllBytes();
            if (imageBytes.length == 0) {
                return null;
            }
            if (mockEnabled) {
                log.info("AI Mock 已启用，跳过品类判定");
                return null;
            }
            String enumText = buildCategoryEnumText();
            if (!StringUtils.hasText(enumText)) {
                return null;
            }

            String base64 = Base64.getEncoder().encodeToString(imageBytes);
            OpenAiChatRequest request = OpenAiChatRequest.builder()
                .model(model)
                .messages(List.of(
                    OpenAiChatMessage.text("system", CATEGORY_CLASSIFY_SYSTEM_PROMPT),
                    OpenAiChatMessage.vision("user", CATEGORY_CLASSIFY_USER_PROMPT.formatted(enumText) + context.prompt(), base64)
                ))
                .temperature(0.1)
                .maxTokens(128)
                .responseFormat(OpenAiChatRequest.ResponseFormat.builder().type("json_object").build())
                .build();

            String json = visionChat.executeChat(request, "品类判定");
            return parseCategoryCode(json);
        } catch (Exception e) {
            log.warn("品类判定失败，返回 null：{}", e.getMessage());
            return null;
        }
    }

    CategoryShadowPrediction classifyCategoryShadow(
        InputStream imageStream,
        Set<String> allowedCategoryCodes,
        List<KnowledgeProductType> productTypes
    ) {
        return classifyCategoryShadow(imageStream, allowedCategoryCodes, productTypes, ProductVisionContext.EMPTY);
    }

    CategoryShadowPrediction classifyCategoryShadow(InputStream imageStream, Set<String> allowedCategoryCodes,
            List<KnowledgeProductType> productTypes, ProductVisionContext context) {
        try (imageStream) {
            byte[] imageBytes = imageStream.readAllBytes();
            if (imageBytes.length == 0 || mockEnabled || allowedCategoryCodes == null || allowedCategoryCodes.isEmpty()) {
                return null;
            }

            Set<String> allowed = allowedCategoryCodes.stream()
                .filter(StringUtils::hasText)
                .map(code -> code.trim().toUpperCase())
                .collect(Collectors.toCollection(LinkedHashSet::new));
            List<CategoryDict> categories = dictService.listAllByType("category").stream()
                .filter(dict -> "active".equalsIgnoreCase(dict.getStatus()) || dict.getStatus() == null)
                .filter(dict -> dict.getDictCode() != null && allowed.contains(dict.getDictCode().toUpperCase()))
                .toList();
            if (categories.isEmpty()) {
                return null;
            }

            String categoryEnum = categories.stream()
                .map(dict -> dict.getDictCode() + "(" + dict.getDictName() + ")")
                .collect(Collectors.joining("、"));
            List<KnowledgeProductType> allowedTypes = productTypes == null ? List.of() : productTypes.stream()
                .filter(type -> allowed.contains(type.getBusinessCategoryCode()))
                .toList();
            String typeEnum = allowedTypes.stream()
                .map(type -> type.getTypeCode() + "(" + type.getTypeName() + ",品类="
                    + type.getBusinessCategoryCode() + ",别名=" + type.getAliases() + ")")
                .collect(Collectors.joining("、"));
            if (!StringUtils.hasText(typeEnum)) {
                typeEnum = "无";
            }

            OpenAiChatRequest request = OpenAiChatRequest.builder()
                .model(model)
                .messages(List.of(
                    OpenAiChatMessage.text("system", CATEGORY_CLASSIFY_SYSTEM_PROMPT),
                    OpenAiChatMessage.vision("user", CATEGORY_SHADOW_USER_PROMPT.formatted(categoryEnum, typeEnum) + context.prompt(),
                        Base64.getEncoder().encodeToString(imageBytes))
                ))
                .temperature(0.1)
                .maxTokens(256)
                .responseFormat(OpenAiChatRequest.ResponseFormat.builder().type("json_object").build())
                .build();

            Map<?, ?> result = categoryObject(visionChat.executeChat(request, "扩展品类 Shadow 判定"));
            String categoryCode = normalizeText(result.get("categoryCode"));
            if (categoryCode == null || !allowed.contains(categoryCode)) {
                return null;
            }
            boolean knownCategory = categories.stream()
                .anyMatch(dict -> categoryCode.equalsIgnoreCase(dict.getDictCode()));
            if (!knownCategory) {
                return null;
            }

            String productTypeCandidate = normalizeText(result.get("productType"));
            String productType = productTypeCandidate;
            if (productTypeCandidate != null) {
                boolean validType = allowedTypes.stream().anyMatch(type ->
                    productTypeCandidate.equalsIgnoreCase(type.getTypeCode())
                        && categoryCode.equalsIgnoreCase(type.getBusinessCategoryCode()));
                if (!validType) {
                    log.warn("Shadow 模型输出非法或跨品类 product_type，已清空: category={}, type={}",
                        categoryCode, productType);
                    productType = null;
                }
            }
            return new CategoryShadowPrediction(
                categoryCode,
                productType,
                normalizeText(result.get("confidence")),
                result.get("reason") instanceof String reason ? reason.trim() : null
            );
        } catch (Exception e) {
            log.warn("扩展品类 Shadow 判定失败，忽略旁路结果: {}", e.getMessage());
            return null;
        }
    }

    private static String normalizeText(Object value) {
        if (!(value instanceof String text) || !StringUtils.hasText(text)) {
            return null;
        }
        return text.trim().toUpperCase();
    }

    // 多商品图偶尔返回数组。仅单对象包装可以无歧义地展开。
    private Map<?, ?> categoryObject(String json) throws IOException {
        Object value = objectMapper.readValue(json, Object.class);
        if (value instanceof List<?> items && items.size() == 1) value = items.getFirst();
        return value instanceof Map<?, ?> result ? result : Map.of();
    }

    /** 解析品类判定结果；码不在字典中时返回 null（防 AI 编造枚举外的码）。 */
    private String parseCategoryCode(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<?, ?> map = categoryObject(json);
            Object code = map.get("categoryCode");
            if (!(code instanceof String text) || text.isBlank()) {
                return null;
            }
            String normalized = text.trim().toUpperCase();
            boolean exists = dictService.listByType("category").stream()
                .anyMatch(d -> normalized.equalsIgnoreCase(d.getDictCode()));
            if (!exists) {
                log.warn("AI 判定的品类码不在字典中，忽略: {}", normalized);
                return null;
            }
            return normalized;
        } catch (Exception e) {
            log.warn("解析品类判定结果失败，json={}", json, e);
            return null;
        }
    }
}
