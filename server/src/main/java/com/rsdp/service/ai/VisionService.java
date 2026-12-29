package com.rsdp.service.ai;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;
import com.rsdp.service.dictionary.SixDimSchemaService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.dto.CategoryShadowPrediction;
import com.rsdp.dto.DocumentProductRegion;
import com.rsdp.dto.FloorPlanDetectResult;
import com.rsdp.dto.OpenAiChatMessage;
import com.rsdp.dto.OpenAiChatRequest;
import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.entity.KnowledgeProductType;
import com.rsdp.exception.ExternalServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class VisionService {

    final RestClient aiRestClient;

    final ObjectMapper objectMapper;

    final DictService dictService;

    final SixDimSchemaService sixDimSchemaService;

    final KnowledgeProductTypeService productTypes;

    @Value("${rsdp.ai.model}")
    String model;

    @Value("${rsdp.ai.mock.enabled:false}")
    boolean mockEnabled;

    /**
     * 户型图识别像素预算下限（DashScope qwen-vl content-part 参数 min_pixels）。
     * 默认 256×28×28=200704：保证小尺寸裁剪图不被服务端过度降采样，细墙线/尺寸小字可辨。
     */
    @Value("${rsdp.ai.floor-plan-min-pixels:200704}")
    Integer floorPlanMinPixels;

    /**
     * 户型图识别像素预算上限（DashScope qwen-vl content-part 参数 max_pixels）。
     * 默认 4194304（4M px）：高于 qwen3-vl-plus 默认上限 2621440，避免 2000px 放大后的
     * 裁剪图（约 2.7M px）被服务端二次压缩丢失墙线细节；端点允许上限 16777216。
     */
    @Value("${rsdp.ai.floor-plan-max-pixels:4194304}")
    Integer floorPlanMaxPixels;

    /**
     * 逐房间二次精修房间数上限（rsdp.floor-plan.refine-max-rooms，默认 12）。
     * 初检房间数超限时按 bbox 面积从大到小取前 N 个精修，避免精修调用过多触发限流。
     */
    @Value("${rsdp.floor-plan.refine-max-rooms:12}")
    Integer refineMaxRooms;

    private static final String SYSTEM_PROMPT = """
        你是家具产品分析专家。请对用户提供的产品图片进行分析，输出 JSON 格式。
        只输出 JSON，不要任何其他文字说明。
        """;

    /**
     * 识别图片，使用默认（通用）六维标签定义。
     */
    public AiLabels recognizeImage(InputStream imageStream) {
        return recognizeImage(imageStream, null);
    }

    /**
     * 识别图片，按产品类别使用对应的六维标签定义。
     *
     * @param imageStream  图片流
     * @param categoryCode 产品品类码，如 FS/TB/FC；为空时使用通用定义
     * @return AI 识别标签
     */
    public AiLabels recognizeImage(InputStream imageStream, String categoryCode) {
        return recognizeTypedImage(imageStream, null, categoryCode, null);
    }

    /**
     * 识别图片（双图模式）：裁剪图负责形态识别，原图负责 OCR 文字提取。
     *
     * <p>主图智能裁剪会把原图中的文字版面（品名/型号/尺寸/价格等）裁掉，
     * 单用裁剪图识别会导致 OCR 字段全空、产品名回退为品类名。
     * 双图模式将两张图一并发送，由 prompt 分工：形态看裁剪图、文字看原图。</p>
     *
     * @param croppedImageStream 裁剪后的主体图输入流（方法内关闭）
     * @param originalImageBytes 原始上传图字节（OCR 文字提取依据）；为空时退化为单图识别
     * @param categoryCode       产品品类码，如 FS/TB/FC；为空时使用通用定义
     * @return AI 识别标签
     */
    public AiLabels recognizeImage(InputStream croppedImageStream, byte[] originalImageBytes, String categoryCode) {
        return recognizeTypedImage(croppedImageStream, originalImageBytes, categoryCode, null);
    }

    /** 使用已确认的二级品类限定识别候选，未配置专属词表时沿用品类词条。 */
    public AiLabels recognizeTypedImage(InputStream croppedImageStream, byte[] originalImageBytes,
                                        String categoryCode, String typeCode) {
        return recognizeTypedImage(croppedImageStream, originalImageBytes, categoryCode, typeCode, ProductVisionContext.EMPTY);
    }

    /** 结合品类、类型和规格上下文识别商品图片。 */
    public AiLabels recognizeTypedImage(InputStream croppedImageStream, byte[] originalImageBytes,
                                 String categoryCode, String typeCode, ProductVisionContext context) {
        return recognize(croppedImageStream, originalImageBytes, categoryCode, typeCode, context, false);
    }

    /** Excel 自动采纳时在原视觉请求内为每维选取最接近的合法候选。 */
    public AiLabels recognizeForAdoption(InputStream image, String categoryCode, String typeCode) {
        return recognize(image, null, categoryCode, typeCode, ProductVisionContext.EMPTY, true);
    }

    private AiLabels recognize(InputStream croppedImageStream, byte[] originalImageBytes,
                               String categoryCode, String typeCode, ProductVisionContext context, boolean complete) {
        try (croppedImageStream) {
            byte[] croppedBytes = croppedImageStream.readAllBytes();
            if (croppedBytes.length == 0) {
                throw new ExternalServiceException("图片流为空");
            }
            if (mockEnabled) {
                log.info("AI 识别 Mock 已启用，返回模拟识别结果");
                return VisionProductLabels.buildMockLabels();
            }

            boolean dual = originalImageBytes != null && originalImageBytes.length > 0;
            String userPrompt = (dual ? DUAL_IMAGE_NOTE : "") + visionProductLabels().buildUserPrompt(categoryCode, typeCode, complete) + context.prompt();
            String subject = Base64.getEncoder().encodeToString(croppedBytes);
            OpenAiChatMessage user = dual
                ? OpenAiChatMessage.multiVision("user", userPrompt, List.of(subject, Base64.getEncoder().encodeToString(originalImageBytes)))
                : OpenAiChatMessage.vision("user", userPrompt, subject);
            OpenAiChatRequest request = OpenAiChatRequest.builder()
                .model(model)
                .messages(List.of(
                    OpenAiChatMessage.text("system", SYSTEM_PROMPT),
                    user
                ))
                .temperature(0.3)
                .maxTokens(4096)
                .responseFormat(OpenAiChatRequest.ResponseFormat.builder().type("json_object").build())
                .build();

            String json = visionChat().executeChat(request, dual ? "AI 识别（双图）" : "AI 识别");
            return visionProductLabels().parseLabels(json);
        } catch (IOException e) {
            log.error("读取图片流失败", e);
            throw new ExternalServiceException("读取图片流失败", e);
        }
    }

    /**
     * 双图识别说明（前缀注入用户提示词）：声明两张图的分工，防止 AI 用裁剪图硬猜文字。
     */
    private static final String DUAL_IMAGE_NOTE = """
        本次提供两张图片：第一张是产品主体裁剪图，第二张是原始上传图。
        - 风格、六维形态、颜色、场景等视觉特征以第一张裁剪图为准；
        - OCR 文字信息（品名、型号、尺寸、价格、工厂等）优先从第二张原图中提取
          （裁剪图可能已裁掉文字区域，严禁因裁剪图无文字就判定图上无文字）。

        """;

    /**
     * 对多张 PDF 页面图片进行产品区域检测。
     *
     * @param pageImages   页面图片流列表，顺序即为页码顺序
     * @param categoryHint 品类提示，为空时使用所有品类枚举
     * @return 每页的产品区域列表，顺序与输入一致
     */
    public List<DocumentProductRegion> detectPageRegions(List<InputStream> pageImages, String categoryHint) {
        return visionPageRegions().detectPageRegions(pageImages, categoryHint);
    }

    // 旧缓存没有标明模拟来源，不能在切回真实模型后复用。
    /** 返回单品建议的模型和规则版本。 */
    public String suggestionVersion() { return model+"/single-suggest-v6"; }

    /** 判断是否使用模拟模型。 */
    public boolean simulated() { return mockEnabled; }

    /** 识别前检查商品模型是否可用。 */
    public void requireProductModel() {
        if (simulated()) throw new com.rsdp.exception.BusinessException("模拟模式不生成可写入商品的识别建议");
    }

    /** 返回画册主体检测版本。 */
    public String pdfDetector() { return model+"/pdf-subject-v2"; }

    /** 检测画册页中的商品主体和位置。 */
    public List<com.rsdp.dto.request.PdfEntry.Subject> pdfSubjects(byte[] png) throws IOException {
        return visionPageRegions().pdfSubjects(png);
    }

    /**
     * 轻量品类判定（best-effort）：从品类字典枚举中为图片选择一个品类码。
     *
     * <p>仅返回字典中真实存在的码；Mock 模式、字典为空、AI 异常、输出无法解析或
     * 输出码不在字典中时一律返回 null，由调用方回退默认品类，绝不影响录入主流程。</p>
     *
     * @param imageStream 图片流（建议传未裁剪的原图，文字版面对判定帮助最大）
     * @return 品类码（如 FC）；无法判定时返回 null
     */
    public String classifyCategory(InputStream imageStream) {
        return visionCategories().classifyCategory(imageStream);
    }

    String classifyCategory(InputStream imageStream, ProductVisionContext context) {
        return visionCategories().classifyCategory(imageStream, context);
    }

    /**
     * 使用全量字典执行扩展品类旁路判定。该方法只返回预测，不修改任何业务数据。
     *
     * @param imageStream         原始产品图片
     * @param allowedCategoryCodes 本次 Shadow 允许的旧类与扩展类代码集合
     * @param productTypes        启用的二级产品类型知识
     * @return 校验后的旁路预测；无法判定或模型输出越界时返回 null
     */
    public CategoryShadowPrediction classifyCategoryShadow(
        InputStream imageStream,
        Set<String> allowedCategoryCodes,
        List<KnowledgeProductType> productTypes
    ) {
        return visionCategories().classifyCategoryShadow(imageStream, allowedCategoryCodes, productTypes);
    }

    CategoryShadowPrediction classifyCategoryShadow(InputStream imageStream, Set<String> allowedCategoryCodes,
            List<KnowledgeProductType> productTypes, ProductVisionContext context) {
        return visionCategories().classifyCategoryShadow(imageStream, allowedCategoryCodes, productTypes, context);
    }

    /**
     * 检测单张图片中的产品主体位置。
     *
     * <p>用于录入时自动裁剪主图：AI 框出最主要的家具产品，排除搭配品/装饰/文字。
     * Mock 模式下直接返回 null（不裁剪）。</p>
     *
     * @param imageStream 图片流
     * @return 产品主体 bbox（比例坐标）；无明确主体时返回 null
     */
    public ProductBoundingBox detectProductSubject(InputStream imageStream) {
        return visionSubjects().detectProductSubject(imageStream);
    }

    /**
     * 校验图片中的家具产品是否完整（无明显被切断的部件）。
     *
     * <p>用于主图裁剪后的质量校验。AI 调用失败、输出不规范或 Mock 模式时返回 true
     * （宁可信任裁剪结果，不误杀）。</p>
     *
     * @param imageStream 裁剪后的图片流
     * @return 产品是否完整
     */
    @SuppressWarnings("unchecked")
    public boolean isProductComplete(InputStream imageStream) {
        return visionSubjects().isProductComplete(imageStream);
    }

    /**
     * 将户型本体区域四边外扩指定比例（归一化坐标），钳制到 [0,1]。
     *
     * @param region      AI 检测的户型本体区域
     * @param marginRatio 四边各外扩的归一化比例
     * @return 外扩后的区域
     */
    static ProductBoundingBox expandRegion(ProductBoundingBox region, double marginRatio) {
        return VisionFloorPlans.expandRegion(region, marginRatio);
    }

    /** 按目标宽度等比放大图片（双线性平滑）。 */
    static BufferedImage upscale(BufferedImage source, int targetWidth) {
        return VisionFloorPlans.upscale(source, targetWidth);
    }

    /**
     * 检测户型图本体区域（两阶段识别第一阶段）。
     *
     * <p>一次轻量 AI 调用返回户型本体（墙体围合的居住空间区域）的归一化 bbox，
     * 排除标题栏/图框边框/图例/装订线/外部尺寸链/空白边距。
     * Mock 模式、AI 异常或输出不合法时返回 null，由调用方回退原图。</p>
     *
     * @param imageBytes 户型图原图字节
     * @return 户型本体区域 bbox（归一化）；不可用时返回 null
     */
    public ProductBoundingBox detectFloorPlanRegion(byte[] imageBytes) {
        return visionFloorPlans().detectFloorPlanRegion(imageBytes);
    }

    /**
     * 户型本体区域合法性判定：bbox 合法且面积占原图 25%~95% 才采信，
     * 防止 AI 把标题栏/整张图误判为本体。
     */
    static boolean isPlausibleFloorPlanRegion(ProductBoundingBox region) {
        return VisionFloorPlans.isPlausibleFloorPlanRegion(region);
    }

    /**
     * 把裁剪图内的归一化 bbox 映射回原图坐标。
     */
    static ProductBoundingBox mapToOriginalCoords(ProductBoundingBox roomBox, ProductBoundingBox region) {
        return VisionFloorPlans.mapToOriginalCoords(roomBox, region);
    }

    /**
     * 按区域裁剪原图并编码为 PNG；图片无法解码时返回 null（调用方回退原图）。
     */
    static byte[] cropRegionToPng(byte[] imageBytes, ProductBoundingBox region) {
        return VisionFloorPlans.cropRegionToPng(imageBytes, region);
    }

    /**
     * 在图上叠加浅色 10% 间隔坐标网格与边缘刻度小字（0.1~0.9），辅助 AI 定位 bbox。
     * 线宽 1px、低透明度，不遮盖图纸线条。
     */
    static BufferedImage overlayCoordinateGrid(BufferedImage source) {
        return VisionFloorPlans.overlayCoordinateGrid(source);
    }

    /**
     * 识别户型平面图中的功能空间。
     *
     * <p>两阶段识别（精度提升）：先 {@link #detectFloorPlanRegion} 定位户型本体区域
     * （排除标题栏/图例/尺寸链干扰），区域合法（面积占原图 25%~95%）则裁剪出该区域
     * 并叠加坐标网格后送空间识别，返回的归一化 bbox 再映射回原图坐标；
     * 区域检测失败/不合法/图片无法解码时回退为整图识别，行为与改造前一致。</p>
     *
     * <p>解析容错沿用 PDF 链路成熟模式：去 markdown 围栏（executeChat 已处理）、
     * bbox 越界收敛（{@link VisionBoxes#parseBoundingBoxClamped}）、rooms 缺省返回空列表不抛错；
     * 并补齐工程保险：response_format=json_object、maxTokens=8192、截断截尾修复
     * （{@link VisionFloorPlans#recoverTruncatedFloorPlanRooms}，思路同 {@code parsePageRegionsStreaming}）。</p>
     *
     * @param imageBytes 户型图片字节（jpg/png）
     * @param hint       用户补充说明（如 "这是三室两厅"），可空
     * @return 空间识别结果（bbox 为相对原图的归一化坐标）
     */
    public FloorPlanDetectResult detectFloorPlanRooms(byte[] imageBytes, String hint) {
        return visionFloorPlans().detectFloorPlanRooms(imageBytes, hint);
    }

    /**
     * 逐房间二次精修（户型图优化二期）：对初检的每个房间按其 bbox 外扩 25% 从原图
     * 裁小图（短边放大到约 768px），单独问 AI 输出该空间墙体内侧边界框 + 确认
     * roomType/label，映射回原图坐标后替换初检 bbox。
     *
     * <p>容错：精修调用失败、返回非法（bbox 解析失败、映射越界、面积与初检偏差超
     * 3 倍、或面积缩到初检 0.8 倍以下——一期实测残留为框偏小/锚家具，显著缩小即劣化）
     * 一律保留初检结果；roomType/label 仅在 bbox 采信时才随精修采用（AI 改了
     * 就采用，变化记日志）。逐房间串行调用（避免限流），房间数超
     * {@code rsdp.floor-plan.refine-max-rooms} 时按 bbox 面积从大到小截取。
     * 本方法只做精修，开关由调用方控制（管理端 refine-enabled / 官网 refine-public-enabled）。</p>
     *
     * @param imageBytes 户型原图字节
     * @param result     初检识别结果（就地精修 bbox/roomType/label）
     */
    public void refineFloorPlanRooms(byte[] imageBytes, FloorPlanDetectResult result) {
        visionFloorPlans().refineFloorPlanRooms(imageBytes, result);
    }

    /**
     * 按房间 bbox 自身宽高的指定比例四边外扩（钳制到 [0,1]）。
     * 与 {@link #expandRegion}（按全图归一化比例外扩）不同：精修外扩量跟随房间自身尺寸。
     */
    static ProductBoundingBox expandRoomBox(ProductBoundingBox box, double marginRatio) {
        return VisionFloorPlans.expandRoomBox(box, marginRatio);
    }

    /**
     * 按区域从原图裁剪小图并编码为 PNG（精修专用）：裁剪图短边不足
     * {@link VisionFloorPlans#REFINE_UPSCALE_SHORT_EDGE} 时等比放大；图片无法解码返回 null（调用方保留初检）。
     */
    static byte[] cropRoomToPng(byte[] imageBytes, ProductBoundingBox region) {
        return VisionFloorPlans.cropRoomToPng(imageBytes, region);
    }

    /** 等比放大图片使短边达到目标像素（双线性平滑）。 */
    static BufferedImage upscaleToShortEdge(BufferedImage source, int targetShortEdge) {
        return VisionFloorPlans.upscaleToShortEdge(source, targetShortEdge);
    }

    /**
     * 纯文本对话，用于非图片类 AI 任务（如搭配推荐）。
     *
     * @param systemPrompt 系统提示词
     * @param userPrompt   用户提示词
     * @return AI 返回的文本内容
     */
    /**
     * 家具视觉语义判定结果（P1-C，Scene-aware Block Fallback 后续）。
     *
     * @param category      强约束枚举：SOFA/BED/TABLE/CHAIR/CABINET/DESK/TV_CABINET/NIGHTSTAND/BENCH/OTHER/UNKNOWN
     * @param semanticLabel 自由文本补充（如"三人沙发"）
     * @param confidence    置信度 0~1
     */
    public record FurnitureVisionVerdict(String category, String semanticLabel, Double confidence) {
    }

    /**
     * 家具视觉语义判定（P1-C）：isolation 线稿 + context 局部环境 → 类别/语义名/置信度。
     *
     * <p>边界约定：视觉模型只回答"这是什么"（语义），不估算尺寸（事实来自 CAD 几何）。
     * Mock 模式、输入为空、调用或解析失败一律返回 null，由调用方保留 UNKNOWN，绝不影响主流程。</p>
     *
     * @param isolationPng 家具单体线稿 PNG（块局部坐标渲染，必填）
     * @param contextPng   局部环境裁剪 PNG（可空）
     * @return 判定结果；无法判定时返回 null
     */
    public FurnitureVisionVerdict classifyFurnitureObject(byte[] isolationPng, byte[] contextPng) {
        return visionSubjects().classifyFurnitureObject(isolationPng, contextPng);
    }

    public String chatText(String systemPrompt, String userPrompt) {
        OpenAiChatRequest request = OpenAiChatRequest.builder()
            .model(model)
            .messages(List.of(
                OpenAiChatMessage.text("system", systemPrompt),
                OpenAiChatMessage.text("user", userPrompt)
            ))
            .temperature(0.5)
            .maxTokens(4096)
            .build();

        return visionChat().executeChat(request, "AI 文本对话");
    }

    private VisionProductLabels visionProductLabels() {
        return new VisionProductLabels(objectMapper, dictService, sixDimSchemaService, productTypes);
    }

    private VisionCategories visionCategories() {
        return new VisionCategories(objectMapper, dictService, productTypes, model, mockEnabled, visionChat());
    }

    private VisionPageRegions visionPageRegions() {
        return new VisionPageRegions(objectMapper, model, mockEnabled, visionCategories(), visionChat());
    }

    private VisionFloorPlans visionFloorPlans() {
        return new VisionFloorPlans(objectMapper, model, mockEnabled, floorPlanMinPixels, floorPlanMaxPixels,
            refineMaxRooms, visionBoxes(), visionChat());
    }

    private VisionSubjects visionSubjects() {
        return new VisionSubjects(objectMapper, model, mockEnabled, visionBoxes(), visionChat());
    }

    private VisionChat visionChat() {
        return new VisionChat(aiRestClient);
    }

    private VisionBoxes visionBoxes() {
        return new VisionBoxes(objectMapper);
    }
}
