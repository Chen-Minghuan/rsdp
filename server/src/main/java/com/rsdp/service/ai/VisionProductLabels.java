package com.rsdp.service.ai;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;
import com.rsdp.service.dictionary.SixDimSchemaService;
import com.rsdp.service.dictionary.SixDimSelectionService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.dto.Dimensions;
import com.rsdp.dto.OcrResult;
import com.rsdp.entity.CategoryDict;
import com.rsdp.exception.ExternalServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@RequiredArgsConstructor
final class VisionProductLabels {

    private final ObjectMapper objectMapper;
    private final DictService dictService;
    private final SixDimSchemaService sixDimSchemaService;
    private final KnowledgeProductTypeService productTypes;
    private static final String DEFAULT_STYLE_ENUM = "中古风、奶油风、侘寂风、意式、法式、包豪斯、工业风、新中式、孟菲斯";

    private static final String DEFAULT_SCENE_ENUM = "客厅、卧室、书房、办公室、酒店、咖啡厅";
    private static final String DEFAULT_MATERIAL_ENUM = "实木、皮革、亚麻、金属、玻璃、石材";

    private static final String DEFAULT_FABRIC_ENUM = "亚麻/棉麻、科技布、天鹅绒/绒布、真皮、超纤皮、PU/PVC革";

    /**
     * 用户提示词模板。风格、场景、材质枚举会在运行时从 category_dict 动态注入，
     * 六维标签维度定义会根据产品类别动态选择。
     */
    private static final String USER_PROMPT_TEMPLATE = """
        请分析图中的主体商品，只返回一个 JSON 对象。多件陈列时不要混入旁边商品的特征。输出以下 JSON 字段：
        {
          "style": "风格名称，必须从以下枚举中精确选择：%s。严禁使用枚举外的风格名称。",
          "secondaryStyles": ["若产品明显也适用于其他风格，从同一枚举中再选最多2个作为备选风格（不含主风格）；没有明显备选则输出空数组"],
          "sixDimTags": {
            "A": ["维度A"],
            "B": ["维度B"],
            "C": ["维度C"],
            "D": ["维度D"],
            "E": ["维度E"],
            "F": ["维度F"]
          },
          "sixDimCertainty": {"A":"clear|inferred|unknown","B":"clear|inferred|unknown","C":"clear|inferred|unknown","D":"clear|inferred|unknown","E":"clear|inferred|unknown","F":"clear|inferred|unknown"},
          "sixDimAlternatives": {},
          "colorPrimaryName": "主色名称，如：焦糖棕、米白、原木色",
          "colorPrimaryHsv": [H值0-360, S值0-1, V值0-1],
          "materialTags": ["材质1", "材质2"],
          "fabricTags": ["面料1", "面料2"],
          "sceneTags": ["适用场景1", "适用场景2"],
          "confidence": "high|mid|low",
          "ocr": {
            "rawText": "图片中所有可见文字，按原文完整输出，不要遗漏",
            "productName": "产品名称",
            "modelNumber": "型号/款号。必须是字母/数字组合或包含型号意义的编码，如 A2038、FS-MC-001。如果只是 #、*、- 等符号或无法判断，填 null",
            "brand": "品牌名",
            "factoryName": "工厂/厂家名",
            "dimensionText": "原始尺寸文字，保留所有规格，如 2380*840*910/2600*840*910",
            "dimensions": { "w": 数值或null, "d": 数值或null, "h": 数值或null, "unit": "mm|cm|m|inch" },
            "materialDescription": "材质说明原文。只提取具体材质成分，如'橡木框架+亚麻布软包'；遇到品牌口号、标语（如'用真实木 造好家具'）应填 null",
            "colorText": "颜色文字",
            "priceText": "价格文字",
            "price": 数值或null,
            "currency": "CNY",
            "otherInfo": {
              "warranty": "质保信息",
              "moq": 数值或null,
              "leadTimeDays": 数值或null,
              "netWeightKg": 数值或null,
              "packageSize": "包装尺寸文字",
              "notes": "其他文字信息"
            }
          }
        }
        %s
        风格、场景、材质、面料的枚举约束如下，请优先从中选择：
        - 风格（style）：%s
        - 场景（scene）：%s
        - 材质（material）：%s
        - 面料（fabric）：%s
        六维按维度单独判断，不沿用整图 confidence。先确定同一主体及其可见部件，再逐维核对品类与二级类型候选。遮挡、画面裁断或相邻家具不能作为“无该部件”的证据。
        %s
        同一特征有多个相近候选时，sixDimTags 只选最佳项，标记 inferred。不同且共存的特征可多选，按证据强弱排序，含推测项则该维标记 inferred。
        sixDimAlternatives 只记录有证据的次选，按匹配度从高到低，以维度字母为键、候选字符串数组为值，每维最多两项。没有则返回 {}。不允许凑数。
        materialTags 和 fabricTags 只填中文名。sixDimTags.E 及其备选只复制等号右侧含来源的完整编码，不含中文名或等号。每一可辨部件选一个最可靠的大类，重复材质去重。
        仅凭外观时按以下粒度判断（只允许使用上方实际提供的候选）：
        金属框、金属腿、五金统一选金属大类 %s；颜色、亮度不能证明碳钢、不锈钢或铝合金。
        座椅透孔网面属于接触面面料，选 %s；普通布面软垫选 %s；塑料框壳选 %s。
        仅有皮面外观选皮革大类 %s。没有图片文字明确标注时，不细分皮种、纤维、合金或板材工艺。
        不能根据绒感猜测羊毛或聚酯、根据木纹猜测实木。无法确定细分时选有依据的大类，不同时填大类和子类。
        面料（fabricTags）指沙发、床垫、软包椅等软体商品的接触面面料（如亚麻、科技布、真皮），
        与框架等结构材质（materialTags）区分；非软体商品或无法判断时填 []。
        主色只看主体，忽略背景和灯光偏色。场景只选有环境或用途证据的项目。六维以外的字段无法判断或图片中没有对应文字时，填 null 或 "unknown"。
        只输出 JSON，不要任何其他文字说明。
        """;

    /**
     * 解析 AI 返回的 JSON 为识别标签。
     *
     * @param json AI 原始返回
     * @return 识别标签
     */
    AiLabels parseLabels(String json) {
        try {
            return objectMapper.readValue(json, AiLabels.class);
        } catch (IOException e) {
            log.error("解析 AI 识别结果失败，响应格式异常");
            throw new ExternalServiceException("解析 AI 识别结果失败", e);
        }
    }

    /**
     * 构造开发/测试环境使用的模拟 AI 识别结果。
     *
     * <p>当未配置真实 AI API 密钥或显式启用 Mock 时，返回稳定、合法的结构化数据，
     * 保证图片识别流程可继续执行，便于本地联调。</p>
     *
     * @return 模拟识别标签
     */
    static AiLabels buildMockLabels() {
        AiLabels labels = new AiLabels();
        labels.setStyle("MC");
        labels.setSixDimTags(Map.of(
            "A", "一字型",
            "B", "高靠背",
            "C", "无扶手",
            "D", "金属框架底座",
            "E", "皮革",
            "F", "光面软包"
        ));
        labels.setColorPrimaryName("米白");
        labels.setSixDimCertainty(Map.of("A", "clear", "B", "inferred", "C", "clear",
            "D", "inferred", "E", "inferred", "F", "clear"));
        labels.setColorPrimaryHsv(List.of(40.0, 0.15, 0.95));
        labels.setMaterialTags(List.of("PE"));
        labels.setSceneTags(List.of("LIVING"));
        labels.setConfidence("mid");

        OcrResult ocr = new OcrResult();
        ocr.setRawText("MOCK-PRODUCT 休闲椅 560*580*780mm");
        ocr.setProductName("Mock 休闲椅");
        ocr.setModelNumber("MOCK-001");
        ocr.setBrand("Mock Brand");
        ocr.setFactoryName("Mock Factory");
        ocr.setDimensionText("560*580*780mm");
        Dimensions dimensions = new Dimensions();
        dimensions.setW(560);
        dimensions.setD(580);
        dimensions.setH(780);
        dimensions.setUnit("mm");
        ocr.setDimensions(dimensions);
        ocr.setMaterialDescription("PE仿藤+金属框架");
        ocr.setColorText("米白色");
        ocr.setPriceText("¥1200");
        ocr.setPrice(new java.math.BigDecimal("1200"));
        ocr.setCurrency("CNY");
        Map<String, Object> otherInfo = new HashMap<>();
        otherInfo.put("warranty", "3年质保");
        otherInfo.put("moq", 10);
        otherInfo.put("leadTimeDays", 30);
        otherInfo.put("netWeightKg", 12.5);
        otherInfo.put("packageSize", "600*620*820mm");
        otherInfo.put("notes", "AI Mock 数据");
        ocr.setOtherInfo(otherInfo);
        labels.setOcr(ocr);
        return labels;
    }

    /**
     * 构建用户提示词，运行时从 category_dict 注入风格、场景、材质枚举，
     * 并按品类码注入对应的六维标签维度定义与六维枚举约束。
     *
     * @param categoryCode 产品品类码
     * @return 完整的用户提示词
     */
    String buildUserPrompt(String categoryCode, String typeCode) throws IOException {
        return buildUserPrompt(categoryCode, typeCode, false);
    }

    String buildUserPrompt(String categoryCode, String typeCode, boolean complete) throws IOException {
        String styleEnum = buildEnumText("style");
        String sceneEnum = buildEnumText("scene");
        String materialEnum = buildEnumText("material");
        String fabricEnum = buildEnumText("fabric");
        String sixDimDescription = sixDimSchemaService.buildPromptDescription(categoryCode);
        String sixDimEnum = buildSixDimEnumPrompt(categoryCode, typeCode, complete);
        String certainty = complete ? """
            sixDimTags 的 A–F 每维至少选择一个最贴近主体的合法选项。先按可见轮廓、部件位置和连接关系判断，再结合其他维度与本类型的候选范围排序。
            sixDimCertainty 每维只填一个值。能明确辨认用 clear，局部遮挡、多个可能或只能判断大类时选最接近的一项并标 inferred，次选放入 sixDimAlternatives。
            优先贴近实物的具体词或上位大类。只有词表没有适用选项时才选本维的其他。没有提供合法选项才允许 unknown 和空数组。输出前逐维检查，不能只给备选。
            """ : "sixDimCertainty 每维只填一个值：clear 表示能明确辨认；inferred 表示有依据但需推测；unknown 表示没有可核实依据或没有合法候选，此时主选与备选都返回 []。不要为了 A–F 齐全而从常见款式、风格或邻近商品猜标签。";
        return USER_PROMPT_TEMPLATE.formatted(styleEnum, sixDimDescription + sixDimEnum,
            styleEnum, sceneEnum, materialEnum, fabricEnum, certainty,
            activeExample(materialEnum, "material:MT"), activeExample(fabricEnum, "fabric:WB"),
            activeExample(materialEnum, "material:FABRIC"), activeExample(materialEnum, "material:PLASTIC"),
            activeExample(materialEnum, "material:LE"));
    }

    // 示例不能把已停用的编码重新引入候选，末尾分隔符区分前缀相同的编码。
    private static String activeExample(String options, String code) {
        return (options + "、").contains("=" + code + "、") ? code : "对应的启用大类，缺失时留空";
    }

    /**
     * 构建六维标签枚举约束文本（P1 枚举化）。
     *
     * <p>按品类从 category_dict 读取 six_dim_A~D/F 字典（parent_code = 品类码），
     * 每个枚举值只注入「中文名（一句话锚点）」控制 token 成本：锚点取自 remark（视觉判别要点），
     * 优先保留完整的首句判据。完整判别要点与 aliases 留在字典，不进 prompt。
     * E 维度（表面材质）不建独立枚举，提示 AI 从材质/面料枚举中选择。
     * 品类无六维字典（如 GENERIC）时返回空串，prompt 行为与枚举化前一致。</p>
     *
     * @param categoryCode 产品品类码
     * @return 枚举约束文本，无字典时返回空串
     */
    private String buildSixDimEnumPrompt(String categoryCode, String typeCode, boolean complete) throws IOException {
        if (categoryCode == null || categoryCode.isBlank()) {
            return "";
        }
        Map<String, Set<String>> scope = new HashMap<>();
        boolean singleOutline = false;
        if (StringUtils.hasText(typeCode)) {
            for (var profile : productTypes.listProfiles(categoryCode, typeCode)) {
                var axes = objectMapper.readTree(profile.dims());
                singleOutline |= axes.path("A").path("maxSelections").asInt() == 1;
                for (String dim : List.of("A", "B", "C", "D", "F")) {
                    var codes = scope.computeIfAbsent(dim, key -> new LinkedHashSet<>());
                    for (var value : axes.path(dim).path("optionCodes")) {
                        codes.add(value.asText());
                    }
                }
            }
        }
        var schema = sixDimSchemaService.getSchema(categoryCode);
        StringBuilder sb = new StringBuilder();
        for (String dim : List.of("A", "B", "C", "D", "F")) {
            List<CategoryDict> entries;
            try {
                List<CategoryDict> all = dictService.listByType("six_dim_" + dim);
                if (all == null) {
                    continue;
                }
                entries = all.stream()
                    .filter(d -> categoryCode.equalsIgnoreCase(d.getParentCode() == null ? "" : d.getParentCode()))
                    .filter(d -> !"A".equals(dim) || d.getDictCode() == null || !SixDimSelectionService.LEGACY_OFFICE_CATEGORIES.contains(d.getDictCode()))
                    .filter(d -> !scope.containsKey(dim) || scope.get(dim).contains(d.getDictCode()))
                    .sorted(java.util.Comparator.comparingInt(d -> d.getSortOrder() == null ? 0 : d.getSortOrder()))
                    .toList();
            } catch (Exception e) {
                log.warn("读取六维字典枚举失败，跳过该维度枚举注入，dim={}", dim, e);
                continue;
            }
            if (entries.isEmpty()) {
                continue;
            }
            String label = schema.dims().containsKey(dim) ? schema.dims().get(dim).label() : dim;
            String enums = entries.stream()
                .map(d -> d.getDictName() + anchorOf(d.getRemark()))
                .collect(Collectors.joining("、"));
            sb.append(dim).append(" ").append(label).append("：").append(enums).append("\n");
        }
        if (sb.length() == 0) {
            return "";
        }
        return """
            六维标签枚举约束（保证输出一致、可统计，务必遵守）：
            A–F 的值均为字符串数组。%sB、C、D、F 从对应枚举中选择有依据且可同时存在的值。
            A/B/C/D/F 只输出本维枚举中文名，不附括号解释。优先判断 A、B、C，结合轮廓、相邻部件和可用尺寸选择最接近的合法选项。
            先核对主体的整体轮廓和部件有无，再按可见证据选细节。同一特征只选最具体的一项，不叠加泛称或近义词。
            不混选相互否定的特征。座具先检查有无靠背和扶手，无靠背时不能用坐垫的软包代替靠背。坐面有垫就不能选无软包。
            座椅 C 看坐面上方能否实际承托前臂。腿顶、座下横档、皮面卷边、背柱、仅包腰的短弧背都不算扶手。
            两侧完整可见且敞开时选无扶手。%s不按类型名称补扶手，不用异形/其他代替未知。
            座背连续只说明连接方式。绷在框架上的皮面不能仅凭连续外观判为硬质板壳、张拉网布或带填充的软包。
            座面左右敞开、扶手独立的办公椅不因背高就判为包围座。支撑先看落地点数量、连杆及脚轮，再看材料。
            F 单独检查软垫、脚轮、头枕及腰托。坐面有独立软垫且其他部分为硬面时，按本维枚举选择软包坐垫或局部软包。
            移动必须看见脚轮等移动装置，固定脚架和弓形脚不代表移动。靠背固定、可调、旋转、锁定、折叠等需有可辨机构、不同状态对照或文字证据，不能按常见配置补齐。
            """.formatted(singleOutline ? "A 主轮廓最多一项。" : "A 可选择多个能同时存在的形态。",
                complete ? "局部遮挡时优先看可见的侧部结构，推测标 inferred。" : "遮挡或词表无匹配时留空并标 unknown，")
            + structureEvidence(categoryCode) + sb;
    }

    // 只补充同品类最容易混淆的证据边界，实际可选项仍以当前类型的有效枚举为准。
    private static String structureEvidence(String category) {
        return switch (category) {
            case "FS","BS" -> "张拉承托需能辨认跨框固定和背后留空。侧架封闭要看上下两边，脚踏和离地横撑不算着地边。总高不能代替坐高。";
            case "DT","TB","DK" -> "先看桌下落地边。两片承重宽板的四条边不等于四条腿。透视和阴影不能证明开孔、弧板或边口截面。桌凳同图须见共同底架才判连体。";
            case "BD","MT" -> "床架、承托板和床垫分开看。中梁、垫芯、分区与驱动机构需底面图、剖面或型号资料。双拼床垫不能证明左右独立调姿。";
            case "FC","OF" -> "核对固定件连接的两端。区分承重件、定位件和走线件。缺少开启图时不据闭合缝推断操作方式。区分车载设备架、柜内电视、挂杆、厨电托板与吊篮的升降。";
            case "SF" -> "先区分整组和单模块。核实开放端、连接点和跨模块底梁的位置，不凭拼缝推断可拆。可选左右款不等于同一套贵妃位可以换向。";
            case "PD","CW" -> "分清屏片或帘片数量、相邻连接及吊挂导向。轨道槽数看截面，不能用片数代替。";
            case "MR" -> "排除反射、重影和投光。调角支架和折翼不算翻镜门，须见镜片兼作门扇。带实际储物柜腔时核对储物镜柜类型。";
            case "LT" -> "排除反射、重影和投光，核对真实罩层与连接点。不能凭发光效果推断安装方式。调光、调色温、感应和电源独立核实。";
            case "RG" -> "区分正面花纹、实际拼缝和背衬。背衬须有翻面或剖面资料，不据纹理推测防滑性能。分开核实拼块自带背衬、整幅胶背与另铺垫层。";
            default -> "";
        } + "\n";
    }

    /** 优先保留第一个完整判据，避免把“外缘连续成弧”等区分依据截掉。 */
    private static String anchorOf(String remark) {
        if (!StringUtils.hasText(remark)) return "";
        String anchor = remark.trim().split("[。；\\n]", 2)[0];
        if (anchor.length() > 36) {
            int cut = anchor.lastIndexOf('，', 36);
            anchor = anchor.substring(0, cut > 0 ? cut : 36);
        }
        return "（" + anchor + "）";
    }

    /**
     * 从字典服务读取指定类型的有效名称，拼接为顿号分隔的枚举文本。
     *
     * @param dictType 字典类型
     * @return 枚举文本，如"中古风、奶油风、侘寂风"
     */
    private String buildEnumText(String dictType) {
        try {
            String enumText = dictService.listByType(dictType).stream()
                .filter(d -> StringUtils.hasText(d.getDictName()))
                .map(d -> ("material".equals(dictType) || "fabric".equals(dictType)) && StringUtils.hasText(d.getDictCode())
                    ? d.getDictName() + "=" + dictType + ":" + d.getDictCode() : d.getDictName())
                .sorted()
                .collect(Collectors.joining("、"));
            if (!enumText.isBlank()) {
                return enumText;
            }
            log.warn("字典枚举为空，使用默认兜底枚举，dictType={}", dictType);
        } catch (Exception e) {
            log.warn("读取字典枚举失败，使用默认兜底枚举，dictType={}", dictType, e);
        }
        return switch (dictType) {
            case "style" -> DEFAULT_STYLE_ENUM;
            case "scene" -> DEFAULT_SCENE_ENUM;
            case "material" -> DEFAULT_MATERIAL_ENUM;
            case "fabric" -> DEFAULT_FABRIC_ENUM;
            default -> "";
        };
    }
}
