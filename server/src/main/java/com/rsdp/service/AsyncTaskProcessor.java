package com.rsdp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.dto.Dimensions;
import com.rsdp.dto.FloorPlanDetectResult;
import com.rsdp.dto.OcrResult;
import com.rsdp.dto.StyleMatchResult;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.RspuDuplicateSuspect;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.RspuDuplicateSuspectMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.entity.ImageAssets;
import com.rsdp.floorplan.parser.FloorPlanFileType;
import com.rsdp.floorplan.parser.CadVisionSemanticMatcher;
import com.rsdp.floorplan.parser.FloorPlanParseRequest;
import com.rsdp.floorplan.parser.FloorPlanParseResult;
import com.rsdp.floorplan.parser.FloorPlanParserRegistry;
import com.rsdp.floorplan.parser.dto.CadParseResult;
import com.rsdp.service.EmbeddingService.ImageEmbedding;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.vector.ProductVectorStore;
import com.rsdp.service.vector.VectorHit;
import com.rsdp.service.vector.VectorStaleImageException;
import com.rsdp.util.OcrPostProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import com.rsdp.util.CategoryPaths;
import com.rsdp.util.IdGenerator;

/**
 * 异步任务处理器，负责在后台执行 AI 识别等耗时操作。
 *
 * <p>本类不再声明方法级事务；所有外部 HTTP 调用（AI 视觉识别、图片 Embedding）
 * 均在事务外执行，数据库写入通过 {@link AiRecognitionPersistenceService} 的独立短事务完成。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AsyncTaskProcessor {

    private final AsyncTaskMapper asyncTaskMapper;
    private final RspuMapper rspuMapper;
    private final VisionService visionService;
    private final EmbeddingService embeddingService;
    private final ProductVectorStore productVectorStore;
    private final ImageAssetsMapper imageAssetsMapper;
    private final StorageService storageService;
    private final AiRecognitionPersistenceService persistenceService;
    private final CategoryShadowService categoryShadowService;
    private final AuditLogService auditLogService;
    private final StyleMatchingService styleMatchingService;
    private final RspuVariantService rspuVariantService;
    private final ProductSubjectCropService subjectCropService;
    private final FloorPlanAnalysisMapper floorPlanAnalysisMapper;
    private final RspuDuplicateSuspectMapper duplicateSuspectMapper;
    /** 户型图解析器注册表（CAD 户型导入 P3）：按扩展名路由 dwg/dxf → CAD，图片/PDF → 视觉识别。 */
    private final FloorPlanParserRegistry floorPlanParserRegistry;
    private final FloorPlanFurnitureSemanticService furnitureSemanticService;
    /**
     * 户型图分析服务（延迟解析，打破 FloorPlanService ↔ AsyncTaskProcessor 循环依赖）。
     */
    private final ObjectProvider<FloorPlanService> floorPlanServiceProvider;
    /**
     * 文档导入服务（延迟解析，打破 PdfImportService ↔ AsyncTaskProcessor 循环依赖）。
     */
    private final ObjectProvider<PdfImportService> pdfImportServiceProvider;
    /**
     * Excel 导入服务（延迟解析，打破 ExcelAiImportService ↔ AsyncTaskProcessor 循环依赖）。
     */
    private final ObjectProvider<ExcelAiImportService> excelImportServiceProvider;
    private final ObjectMapper objectMapper;
    /** 向量重建服务（Worker D 提供）：重编码图片向量并写入 pgvector。 */
    private final VectorRebuildService vectorRebuildService;

    @Value("${rsdp.ai.model}")
    private String aiModel;

    @Value("${rsdp.ai.max-image-size:20971520}")
    private long maxImageSize = 20 * 1024 * 1024;

    /** 同款检测：向量相似度阈值（0~1），超过则落疑似同款配对（合并工具候选队列） */
    @Value("${rsdp.dedup.similar-threshold:0.95}")
    private double duplicateSimilarThreshold;

    /**
     * 异步处理产品录入任务：AI 视觉识别并更新相关记录。
     *
     * @param taskId    任务 ID
     * @param rspuId    RSPU ID
     * @param imageId   图片 ID
     * @param objectKey 存储对象键
     */
    @Async("imageRecognitionExecutor")
    public void processProductEntry(String taskId, String rspuId, String imageId, String objectKey) {
        log.info("开始异步处理产品录入任务，taskId={}", taskId);
        // 原子认领任务：仅 pending 状态可置为 processing，防止多执行器并发重复处理同一任务
        if (asyncTaskMapper.claimPendingTask(taskId) == 0) {
            log.warn("任务已被认领或不处于 pending 状态，跳过处理，taskId={}", taskId);
            return;
        }

        // 任务记录入口一次读取（B5）：审计操作人与 input_data 各标记位共用同一次 selectById + JSON 解析，
        // 不再由 isDocumentImportTask/isExcelImportTask/isCategoryAutoDetectTask/extractPageOcr 各自重复查询解析
        AsyncTask task = loadTaskQuietly(taskId);
        // 审计操作人：异步线程无 SecurityContext（ThreadLocal 为空会落成 anonymous），
        // 显式取任务创建人（async_task.created_by）透传给所有写库审计；取不到按 system
        String operator = resolveTaskOperator(task);
        com.fasterxml.jackson.databind.JsonNode inputRoot = parseInputDataRoot(task);

        // 分段耗时埋点：排队（任务创建→认领）、视觉识别、向量生成、识别结果入库、向量写入。
        // 用于判断批量识别瓶颈在模型请求还是图片处理/入库；-1 表示该阶段未执行或不可得
        long taskStartMillis = System.currentTimeMillis();
        long queueWaitMs = (task != null && task.getCreatedAt() != null)
            ? Math.max(0L, Duration.between(task.getCreatedAt(), LocalDateTime.now()).toMillis())
            : -1L;

        String recognitionId = IdGenerator.recognitionId();
        String modelName = aiModel;
        int processingTime = 0;
        long embeddingMs = -1L;
        long persistMs = -1L;
        long vectorPersistMs = -1L;

        RspuMaster rspu = rspuMapper.selectById(rspuId);
        String categoryCode = rspu != null ? rspu.getCategoryCode() : null;

        // 读取图片当前内容版本（向量防旧写保护：编码期间内容被更新则丢弃向量，
        // 由重建任务重新编码）；行不存在或版本为空按 1 处理
        long currentRevision = 1L;
        LocalDateTime imageDeletedAt = null;
        String imageVariantId = null;
        try {
            ImageAssets imageAsset = imageAssetsMapper.selectById(imageId);
            if (imageAsset != null) {
                if (imageAsset.getContentRevision() != null) {
                    currentRevision = imageAsset.getContentRevision();
                }
                imageDeletedAt = imageAsset.getDeletedAt();
                if (rspuId.equals(imageAsset.getRspuId())) imageVariantId = imageAsset.getVariantId();
            }
        } catch (Exception e) {
            log.warn("读取图片内容版本失败，按 1 处理，imageId={}", imageId, e);
        }
        if (imageDeletedAt != null) {
            log.warn("图片已删除仍继续识别流程，向量写入将被丢弃，imageId={}", imageId);
        }

        byte[] imageBytes;
        try (InputStream imageStream = storageService.get(objectKey)) {
            imageBytes = "re_recognize".equals(inputSource(inputRoot))
                ? com.rsdp.util.ImageResizer.readForAnalysis(imageStream, Math.toIntExact(maxImageSize))
                : imageStream.readAllBytes();
            if (imageBytes.length > maxImageSize) {
                String msg = "图片大小超过限制：" + imageBytes.length + " 字节（最大允许 " + maxImageSize + " 字节）";
                log.error("{}，taskId={}", msg, taskId);
                safeSaveFailure(taskId, rspuId, imageId, recognitionId, modelName, msg, operator);
                safeUpdateTaskStatus(taskId, "failed", 100, null, msg);
                return;
            }
        } catch (Exception e) {
            log.error("读取图片失败，taskId={}", taskId, e);
            safeSaveFailure(taskId, rspuId, imageId, recognitionId, modelName, e.getMessage(), operator);
            safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
            return;
        }

        // 主图智能裁剪：AI 识别产品主体并替换主图，识别失败时回退原图不影响流程。
        // 命中时向量计算基于裁剪图（保证以图搜图语义一致）；
        // AI 识别走双图模式（裁剪图看形态 + 原图提取 OCR 文字），避免裁剪裁掉品名/尺寸文字。
        // 文档导入（PDF/PPT）的图片已经过页面级主体裁剪，跳过二次检测；
        // Excel 导入的图片为表格内嵌/链接直接提取的成品图，直接使用原图，不做 AI 裁剪。
        byte[] originalImageBytes = imageBytes;
        boolean subjectCropped = false;
        // 人工确认的主图已是目标商品。分类、OCR、六维、旁路分类和向量均只读这张图。
        boolean confirmedSubject = ProductSubjectCropService.confirmedSubjectKey(imageId).equals(objectKey);
        if (!confirmedSubject && !"re_recognize".equals(inputSource(inputRoot))
                && !isDocumentImportTask(inputRoot) && !isExcelImportTask(inputRoot)) {
            Optional<byte[]> croppedImage = subjectCropService.cropAndReplacePrimary(
                imageBytes, rspuId, null, imageId, objectKey);
            if (croppedImage.isPresent()) {
                imageBytes = croppedImage.get();
                // 裁剪服务成功替换一次时内容版本只增 1，不能取并发换图后的最新版本。
                currentRevision++;
                subjectCropped = true;
            }
        }

        ProductVisionContext context = productContext(rspu, imageVariantId);
        // 品类自动判定：录入时用户未选品类（系统兜底 FS）时，用原图（含品名/规格文字版面）
        // 轻量判定品类并纠正——后续六维 schema、风格匹配、业务编码都按正确品类执行。
        // 判定失败不影响主流程，沿用兜底品类。
        if (isCategoryAutoDetectTask(inputRoot)) {
            try {
                var original = new ByteArrayInputStream(originalImageBytes);
                String detected = context.available() ? visionService.classifyCategory(original, context)
                    : visionService.classifyCategory(original);
                if (StringUtils.hasText(detected) && !detected.equalsIgnoreCase(categoryCode) && rspu != null
                        && !StringUtils.hasText(rspu.getProductTypeCode())) {
                    String previous = categoryCode;
                    // 审计旧快照（P0-2）：品类纠正此前绕过审计日志
                    RspuMaster oldSnapshot = new RspuMaster();
                    oldSnapshot.setRspuId(rspu.getRspuId());
                    oldSnapshot.setCategoryCode(rspu.getCategoryCode());
                    oldSnapshot.setCategoryPath(rspu.getCategoryPath());
                    rspu.setCategoryCode(detected);
                    rspu.setCategoryPath(CategoryPaths.resolve(detected));
                    rspu.setUpdatedAt(LocalDateTime.now());
                    rspuMapper.updateById(rspu);
                    auditLogService.logUpdate("rspu_master", rspuId, oldSnapshot, rspu, operator);
                    categoryCode = detected;
                    log.info("AI 品类判定纠正品类：{} → {}，rspuId={}", previous, detected, rspuId);
                }
            } catch (Exception e) {
                log.warn("品类自动判定失败，沿用兜底品类，taskId={}", taskId, e);
            }
        }

        AiLabels labels;
        // 识别成功结果是否已提交：已提交后，后续非关键步骤（默认变体/向量/结果序列化）失败
        // 只能降级为 partial_success，绝不能再走 saveFailure（recognitionId 主键冲突 + 覆盖成功状态）
        boolean successSaved = false;
        try (InputStream imageStream = new ByteArrayInputStream(imageBytes)) {
            long aiStart = System.currentTimeMillis();
            if (context.available()) {
                labels = visionService.recognizeTypedImage(imageStream, subjectCropped ? originalImageBytes : null,
                    categoryCode, rspu.getProductTypeCode(), context);
            } else if (rspu != null && StringUtils.hasText(rspu.getProductTypeCode())) {
                labels = visionService.recognizeTypedImage(imageStream, subjectCropped ? originalImageBytes : null,
                    categoryCode, rspu.getProductTypeCode());
            } else {
                labels = subjectCropped
                    ? visionService.recognizeImage(imageStream, originalImageBytes, categoryCode)
                    : visionService.recognizeImage(imageStream, categoryCode);
            }
            processingTime = (int) (System.currentTimeMillis() - aiStart);

            // 文档导入时，页面级检测提取的产品旁说明文字合并进 OCR（裁剪图不含这些文字）
            mergePageOcr(labels, extractPageOcr(inputRoot));

            // AI 标签后处理：清洗 OCR 字段，规范化尺寸，OCR 材质兜底
            postProcessLabels(labels);

            // 风格数据库校验：基于 style_matching_formula 计算风格匹配得分
            StyleMatchResult styleMatch = styleMatchingService.match(labels, rspuId, categoryCode);
            if (styleMatch != null) {
                labels.setConfidence(styleMatch.getConfidence());
                log.info("风格匹配评分完成，rspuId={}，style={}，score={}，confidence={}",
                    rspuId, styleMatch.getStyleCode(), styleMatch.getOverallScore(), styleMatch.getConfidence());
            }

            updateTaskStatus(taskId, "processing", 60, null, null);

            long embedStart = System.currentTimeMillis();
            ImageEmbedding imageEmbedding = embedImageSafely(rspuId, imageBytes);
            embeddingMs = System.currentTimeMillis() - embedStart;
            float[] embedding = imageEmbedding != null ? imageEmbedding.vector() : null;

            long persistStart = System.currentTimeMillis();
            String productName = persistenceService.saveSuccess(taskId, rspuId, imageId, recognitionId, modelName,
                labels, processingTime, operator);
            persistMs = System.currentTimeMillis() - persistStart;
            successSaved = true;

            // 扩展品类旁路：异步独立执行，只写 Shadow 结果，不改变本次正式分类或任何业务字段。
            try {
                if (categoryShadowService.isEnabled()) {
                    categoryShadowService.evaluateAndStore(
                        recognitionId, rspuId, imageId, categoryCode, originalImageBytes, context);
                }
            } catch (Exception e) {
                log.warn("提交扩展品类 Shadow 任务失败，忽略旁路，recognitionId={}", recognitionId, e);
            }

            // 同款检测（写入向量前召回比对）：相似度超阈值时落疑似同款配对，
            // 由合并工具人工裁决保留或合并——不硬拦截（同款不同工厂是合法场景）
            if (embedding != null) {
                try {
                    flagDuplicateSuspect(rspuId, embedding, operator);
                } catch (Exception e) {
                    log.warn("同款检测失败，跳过，rspuId={}", rspuId, e);
                }
            }

            // 以下为非关键步骤，失败仅降级为 partial_success，不影响已提交的识别结果
            String degradeError = null;

            // AI 识别成功后，若该 RSPU 尚无变体，自动创建默认变体，便于后续批量绑定工厂报价
            try {
                rspuVariantService.initializeDefaultVariant(rspuId, labels);
            } catch (Exception e) {
                log.error("创建默认变体失败，rspuId={}", rspuId, e);
                degradeError = "AI 识别完成，但创建默认变体失败";
            }

            boolean vectorPersisted = false;
            if (imageEmbedding != null) {
                // 失败时返回降级文案（区分"存储故障"与"图片已更新被丢弃"），成功返回 null
                long vectorStart = System.currentTimeMillis();
                String vectorError = persistVector(imageId, currentRevision, imageEmbedding);
                vectorPersistMs = System.currentTimeMillis() - vectorStart;
                vectorPersisted = vectorError == null;
                if (vectorError != null) {
                    degradeError = vectorError;
                }
            } else {
                degradeError = "AI 识别完成，但生成图片向量失败，以图搜图功能可能不可用";
            }

            String finalStatus = (vectorPersisted && degradeError == null) ? "done" : "partial_success";
            String resultData = null;
            try {
                // resultData 供录入中心展示：AI 原始标签 + 最终生效的产品名称（OCR 品名或品类回退名）
                com.fasterxml.jackson.databind.node.ObjectNode resultNode = objectMapper.valueToTree(labels);
                // 任务只展示最终合法建议及其状态，备选和模型原始自评留在识别记录内。
                resultNode.remove("sixDimAlternatives");
                resultNode.remove("sixDimCertainty");
                resultNode.put("productName", productName);
                resultNode.put("categoryCode", categoryCode);
                resultNode.put("imageRevision", currentRevision);
                RspuMaster saved = rspuMapper.selectById(rspuId);
                if (saved != null) {
                    resultNode.put("productTypeCode", saved.getProductTypeCode());
                    resultNode.set("sixDimTags", objectMapper.valueToTree(
                        com.rsdp.util.SixDimTags.read(saved.getSixDimTags())));
                    try {
                        var prediction = persistenceService.reviewSuggestions(saved, labels);
                        resultNode.set("sixDimSuggestions", objectMapper.valueToTree(prediction.tags()));
                        resultNode.set("sixDimCertainty", objectMapper.valueToTree(prediction.certainty()));
                        if (prediction.warning() != null) resultNode.put("sixDimWarning", prediction.warning());
                    } catch (RuntimeException ex) {
                        // 建议仅供人工对照，字典异常不能使已成功的识别任务降级。
                        log.warn("读取六维对照建议失败，taskId={}", taskId, ex);
                    }
                }
                // 分段耗时随任务结果落库（免改表），供批量导入性能分析按 taskId 回查
                com.fasterxml.jackson.databind.node.ObjectNode timingNode = resultNode.putObject("stageTiming");
                timingNode.put("queueWaitMs", queueWaitMs);
                timingNode.put("visionMs", processingTime);
                timingNode.put("embeddingMs", embeddingMs);
                timingNode.put("persistMs", persistMs);
                timingNode.put("vectorPersistMs", vectorPersistMs);
                timingNode.put("totalMs", System.currentTimeMillis() - taskStartMillis);
                resultData = objectMapper.writeValueAsString(resultNode);
            } catch (Exception e) {
                log.error("序列化任务结果失败，taskId={}", taskId, e);
                finalStatus = "partial_success";
                degradeError = degradeError != null ? degradeError : "AI 识别完成，但结果序列化失败";
            }
            updateTaskStatus(taskId, finalStatus, 100, resultData, degradeError);
            log.info("产品录入异步任务完成，taskId={}，status={}", taskId, finalStatus);
            log.info("识别分段耗时，taskId={}，queueWait={}ms，vision={}ms，embedding={}ms，persist={}ms，vectorPersist={}ms，total={}ms",
                taskId, queueWaitMs, processingTime, embeddingMs, persistMs, vectorPersistMs,
                System.currentTimeMillis() - taskStartMillis);
        } catch (Exception e) {
            log.error("AI 识别失败，taskId={}", taskId, e);
            log.info("识别分段耗时（失败），taskId={}，queueWait={}ms，elapsed={}ms",
                taskId, queueWaitMs, System.currentTimeMillis() - taskStartMillis);
            if (successSaved) {
                // 识别结果已提交：仅降级任务状态，不重复写 failed 识别记录、不覆盖 RSPU 状态
                safeUpdateTaskStatus(taskId, "partial_success", 100, null,
                    "AI 识别完成，但后续步骤失败: " + e.getMessage());
            } else {
                safeSaveFailure(taskId, rspuId, imageId, recognitionId, modelName, e.getMessage(), operator);
                safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
            }
        }
    }

    /**
     * 异步处理户型图分析任务：按文件类型路由解析器（CAD 户型导入 P3：
     * dwg/dxf → CAD 解析服务；图片/PDF → 视觉识别两阶段链路），落 floor_plan_room 明细。
     *
     * <p>照 {@link #processProductEntry} 模式：claimPendingTask 原子认领；
     * 解析调用在事务外执行，DB 写入直接走 Mapper 短操作。视觉通道尺寸三级提取与
     * 空间明细落库收敛在 {@link FloorPlanService#buildRooms}（OCR 标注解析 high → 比例尺换算
     * scale_calc mid（P1，需可解析的 像素↔毫米 关系）→ AI 估算 low → 留空待人工校正）；
     * CAD 通道尺寸来自真实几何，走 {@link FloorPlanService#buildCadRooms} 直接落库
     * （dimension_source=cad_geometry），跳过精修与自动标定。</p>
     *
     * @param taskId     任务 ID
     * @param analysisId 户型图分析批次 ID
     * @param objectKey  户型原图存储对象键（扩展名决定解析路由）
     * @param hint       用户补充说明，可空
     */
    @Async("taskExecutor")
    public void processFloorPlanAnalysis(String taskId, String analysisId, String objectKey, String hint) {
        processFloorPlanAnalysis(taskId, analysisId, objectKey, hint, null, false);
    }

    /**
     * 异步处理户型图分析任务（重载，CAD 户型导入增强·图片+CAD 双文件通道）：
     * cadObjectKey 非空时，读取 CAD 原文件字节并固定路由 CAD 解析器（不再按扩展名路由），
     * codeNameMode 仅为兼容历史已入队任务继续透传，当前不再丢弃 CAD 语义；
     * 用户图片（objectKey）会额外做一次空间语义识别，再把名称/类型匹配到 CAD 精确几何上，
     * 但不会用视觉 bbox 覆盖 CAD polygon、面积或尺寸。
     *
     * @param taskId       任务 ID
     * @param analysisId   户型图分析批次 ID
     * @param objectKey    户型参考图存储对象键
     * @param hint         用户补充说明，可空
     * @param cadObjectKey CAD 原文件存储对象键（非空即双文件/显式 CAD 通道），可空
     * @param codeNameMode 历史代号模式标记（兼容保留，当前不改变落库语义）
     */
    @Async("taskExecutor")
    public void processFloorPlanAnalysis(String taskId, String analysisId, String objectKey, String hint,
                                         String cadObjectKey, boolean codeNameMode) {
        log.info("开始异步处理户型图分析任务，taskId={}，analysisId={}", taskId, analysisId);
        // 原子认领任务：仅 pending 状态可置为 processing，防止多执行器并发重复处理同一任务
        if (asyncTaskMapper.claimPendingTask(taskId) == 0) {
            log.warn("任务已被认领或不处于 pending 状态，跳过处理，taskId={}", taskId);
            return;
        }

        safeUpdateAnalysis(analysisId, FloorPlanService.STATUS_ANALYZING, null, null);

        // V20：目标 Scene Revision 与 targetId 取自任务 input_data（retry/target-scene 写入）；
        // 切换前入队的旧任务（无 analysisRevision）回退 working ?? latest ?? 1（旧兼容路径完成）
        AsyncTask taskRecord = loadTaskQuietly(taskId);
        com.fasterxml.jackson.databind.JsonNode inputRoot = parseInputDataRoot(taskRecord);
        Integer analysisRevision = resolveAnalysisRevision(analysisId, inputRoot);
        String targetId = extractInputText(inputRoot, "targetId");

        // 双文件通道读 CAD 原文件并固定路由 CAD 解析器；单文件通道按 objectKey 扩展名路由（既有行为）
        boolean explicitCad = StringUtils.hasText(cadObjectKey);
        String sourceKey = explicitCad ? cadObjectKey : objectKey;
        byte[] fileBytes;
        try (InputStream fileStream = storageService.get(sourceKey)) {
            fileBytes = fileStream.readAllBytes();
        } catch (Exception e) {
            log.error("读取户型文件失败，taskId={}，analysisId={}，sourceKey={}", taskId, analysisId, sourceKey, e);
            safeFinalizeFailure(analysisId, analysisRevision, "读取户型图失败: " + e.getMessage());
            safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
            return;
        }

        // 双文件通道同时读取阅览图：CAD 提供几何，阅览图仅提供房间名称/类型语义。
        byte[] referenceImageBytes = null;
        if (explicitCad && StringUtils.hasText(objectKey) && !objectKey.equals(sourceKey)) {
            try (InputStream imageStream = storageService.get(objectKey)) {
                referenceImageBytes = imageStream.readAllBytes();
            } catch (Exception e) {
                // 参考图不可用不应让精确 CAD 几何任务整体失败。
                log.warn("读取 CAD 阅览图失败，将仅保留 CAD 几何，analysisId={}，objectKey={}",
                    analysisId, objectKey, e);
            }
        }

        try {
            FloorPlanParseResult parsed = explicitCad
                ? floorPlanParserRegistry.resolve(FloorPlanFileType.CAD)
                    .parse(new FloorPlanParseRequest(fileBytes, sourceKey, hint, targetId))
                : floorPlanParserRegistry.resolveByExtension(extensionOf(objectKey))
                    .parse(new FloorPlanParseRequest(fileBytes, objectKey, hint));

            if (parsed.isCad() && referenceImageBytes != null && referenceImageBytes.length > 0) {
                try {
                    FloorPlanDetectResult semanticResult =
                        visionService.detectFloorPlanRooms(referenceImageBytes, hint);
                    CadVisionSemanticMatcher.FusionSummary summary =
                        CadVisionSemanticMatcher.fuse(
                            parsed.cadResult(), semanticResult, referenceImageBytes);
                    log.info("CAD/阅览图语义融合完成，analysisId={}，命中={}/{}，视觉候选={}",
                        analysisId, summary.matchedCount(), summary.cadCandidateCount(),
                        summary.visionCandidateCount());
                } catch (Exception e) {
                    // 视觉语义是增强项：失败时继续交付 CAD 精确几何，并明确提示人工命名。
                    addCadQualityIssue(parsed.cadResult(), "VISION_SEMANTICS_FAILED",
                        "阅览图空间名称识别失败，请人工确认名称与类型");
                    log.warn("CAD 阅览图语义识别失败，保留 CAD 几何结果，analysisId={}", analysisId, e);
                }
            }
            updateTaskStatus(taskId, "processing", 60, null, null);

            // V20 新写路径：房间/家具带 analysis_revision 落库 + Revision 快照一次性写入冻结
            // （READY）+ 工作指针指向本 Revision；分析级 raw_result 列不再写入（Invariant 12）
            int roomCount;
            if (parsed.isCad()) {
                floorPlanServiceProvider.getObject().finalizeCadParseSuccess(
                    analysisId, analysisRevision, parsed.cadResult(), parsed.previewBytes(), codeNameMode);
                roomCount = (parsed.cadResult().getRooms() != null ? parsed.cadResult().getRooms().size() : 0)
                    + (parsed.cadResult().getUnnamedRegions() != null
                        ? parsed.cadResult().getUnnamedRegions().size() : 0);

                // P1-C 家具视觉语义：isolation 视图始终落存储（官网按需触发依赖）；
                // 视觉语义回填（独立事务，失败不影响已落库的几何结果）：管理端自动跑，
                // 官网游客默认不自动跑（API 成本，由用户点"AI 识别家具名称"按需触发）
                updateTaskStatus(taskId, "processing", 80, null, null);
                try {
                    furnitureSemanticService.persistIsolationImages(analysisId, parsed.cadResult());
                    if (shouldAutoEnrichFurniture(analysisId)) {
                        furnitureSemanticService.enrichCadFurniture(
                            analysisId, analysisRevision, parsed.cadResult(), parsed.previewBytes());
                    } else {
                        log.info("官网 CAD 分析跳过自动家具视觉回填（用户按需触发），analysisId={}", analysisId);
                    }
                } catch (Exception semanticEx) {
                    log.warn("家具视觉语义回填失败（不影响户型几何结果），analysisId={}", analysisId, semanticEx);
                }
            } else {
                floorPlanServiceProvider.getObject().finalizeVisionParseSuccess(
                    analysisId, analysisRevision, parsed.visionResult());
                roomCount = parsed.visionResult().getRooms().size();
            }

            updateTaskStatus(taskId, "done", 100, null, null);
            log.info("户型图分析异步任务完成，taskId={}，analysisId={}，revision={}，识别空间数={}",
                taskId, analysisId, analysisRevision, roomCount);
        } catch (Exception e) {
            log.error("户型图空间识别失败，taskId={}，analysisId={}", taskId, analysisId, e);
            safeFinalizeFailure(analysisId, analysisRevision, e.getMessage());
            safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
        }
    }

    @org.springframework.beans.factory.annotation.Value("${rsdp.floor-plan.furniture-vision-auto-public:false}")
    private boolean furnitureVisionAutoPublic;

    /** 是否自动执行家具视觉回填：管理端恒 true；官网（source=public）由开关控制（默认 false 按需触发）。 */
    private boolean shouldAutoEnrichFurniture(String analysisId) {
        if (furnitureVisionAutoPublic) {
            return true;
        }
        try {
            FloorPlanAnalysis analysis = floorPlanAnalysisMapper.selectById(analysisId);
            return analysis == null || !"public".equals(analysis.getSource());
        } catch (Exception e) {
            log.warn("读取分析来源失败，按管理端处理自动回填，analysisId={}", analysisId, e);
            return true;
        }
    }

    /** 解析目标 Scene Revision：任务 input_data 优先，回退分析 working ?? latest ?? 1。 */
    private Integer resolveAnalysisRevision(String analysisId, com.fasterxml.jackson.databind.JsonNode inputRoot) {
        com.fasterxml.jackson.databind.JsonNode node = inputRoot != null
            ? inputRoot.get("analysisRevision") : null;
        if (node != null && node.isNumber()) {
            return node.asInt();
        }
        try {
            FloorPlanAnalysis analysis = floorPlanAnalysisMapper.selectById(analysisId);
            if (analysis != null) {
                if (analysis.getWorkingAnalysisRevision() != null) {
                    return analysis.getWorkingAnalysisRevision();
                }
                if (analysis.getLatestAnalysisRevision() != null) {
                    return analysis.getLatestAnalysisRevision();
                }
            }
        } catch (Exception e) {
            log.warn("读取分析 Revision 指针失败，按 1 处理，analysisId={}", analysisId, e);
        }
        return 1;
    }

    /** 提取任务 input_data 文本字段；缺失返回 null。 */
    private String extractInputText(com.fasterxml.jackson.databind.JsonNode inputRoot, String field) {
        com.fasterxml.jackson.databind.JsonNode node = inputRoot != null ? inputRoot.get(field) : null;
        return node != null && node.isTextual() && StringUtils.hasText(node.asText())
            ? node.asText() : null;
    }

    /** 失败收尾（V20）：Revision → FAILED + analysis → failed；自身失败不中断任务状态更新。 */
    private void safeFinalizeFailure(String analysisId, Integer analysisRevision, String errorMessage) {
        try {
            floorPlanServiceProvider.getObject().finalizeParseFailure(analysisId, analysisRevision, errorMessage);
        } catch (Exception ex) {
            log.error("户型图分析失败落库异常，analysisId={}", analysisId, ex);
        }
    }

    /** 取存储对象键扩展名（"images/xxx.dwg" → "dwg"）；无扩展名返回空串（路由兜底视觉通道）。 */
    private String extensionOf(String objectKey) {
        int dotIndex = objectKey != null ? objectKey.lastIndexOf('.') : -1;
        return dotIndex >= 0 ? objectKey.substring(dotIndex + 1) : "";
    }

    /** 为 CAD 结果追加一条不阻断主流程的质量提示。 */
    private void addCadQualityIssue(CadParseResult cadResult, String code, String message) {
        if (cadResult == null) {
            return;
        }
        List<CadParseResult.QualityIssue> issues = cadResult.getQualityIssues() != null
            ? cadResult.getQualityIssues() : new java.util.ArrayList<>();
        CadParseResult.QualityIssue issue = new CadParseResult.QualityIssue();
        issue.setLevel("warn");
        issue.setCode(code);
        issue.setMessage(message);
        issues.add(issue);
        cadResult.setQualityIssues(issues);
    }

    /**
     * 更新户型图分析状态；自身失败不中断任务状态更新。
     */
    private void safeUpdateAnalysis(String analysisId, String status, String rawResult, String errorMessage) {
        safeUpdateAnalysis(analysisId, status, rawResult, errorMessage, null);
    }

    /**
     * 更新户型图分析状态（重载，V14）：qualityIssuesJson 非 null 时同步写入
     * quality_issues 冗余列（CAD 通道识别完成时透传 CadParseResult.qualityIssues）；
     * 自身失败不中断任务状态更新。
     */
    private void safeUpdateAnalysis(String analysisId, String status, String rawResult,
                                    String errorMessage, String qualityIssuesJson) {
        try {
            FloorPlanAnalysis analysis = floorPlanAnalysisMapper.selectById(analysisId);
            if (analysis == null) {
                log.warn("户型图分析记录不存在，analysisId={}", analysisId);
                return;
            }
            analysis.setStatus(status);
            if (rawResult != null) {
                analysis.setRawResult(rawResult);
            }
            if (qualityIssuesJson != null) {
                analysis.setQualityIssues(qualityIssuesJson);
            }
            analysis.setErrorMessage(errorMessage);
            analysis.setUpdatedAt(LocalDateTime.now());
            floorPlanAnalysisMapper.updateById(analysis);
        } catch (Exception ex) {
            log.error("更新户型图分析状态异常，analysisId={}", analysisId, ex);
        }
    }

    /**
     * saveFailure 自身的持久化失败（如主键冲突、DB 故障）不能中断后续任务状态更新。
     */
    private void safeSaveFailure(String taskId, String rspuId, String imageId,
                                 String recognitionId, String modelName, String errorMessage, String operator) {
        try {
            persistenceService.saveFailure(taskId, rspuId, imageId, recognitionId, modelName, errorMessage, operator);
        } catch (Exception ex) {
            log.error("保存识别失败记录异常，taskId={}", taskId, ex);
        }
    }

    /**
     * 解析审计操作人：异步线程（rsdp-async-*）无 SecurityContext，
     * 取任务创建人（async_task.created_by）作为审计操作人；取不到按 "system"。
     *
     * @param task 任务记录（入口一次性读取，可为 null）
     * @return 审计操作人
     */
    private String resolveTaskOperator(AsyncTask task) {
        if (task != null && StringUtils.hasText(task.getCreatedBy())) {
            return task.getCreatedBy();
        }
        return "system";
    }

    /**
     * 入口一次性读取任务记录；读取失败按 null 处理（后续标记位全部回退默认值）。
     *
     * @param taskId 任务 ID
     * @return 任务记录，不存在或读取异常为 null
     */
    private AsyncTask loadTaskQuietly(String taskId) {
        try {
            return asyncTaskMapper.selectById(taskId);
        } catch (Exception e) {
            log.warn("读取任务记录失败，taskId={}", taskId, e);
            return null;
        }
    }

    /**
     * 入口一次性解析任务 input_data（B5）：product_entry 的 source/categoryAutoDetect/pageOcr
     * 各标记位共用该解析结果，避免每个判断各自 selectById + JSON 解析。
     *
     * @param task 任务记录（可为 null）
     * @return input_data 根节点；无内容或解析失败为 null（调用方按标记缺失处理）
     */
    private com.fasterxml.jackson.databind.JsonNode parseInputDataRoot(AsyncTask task) {
        if (task == null || !StringUtils.hasText(task.getInputData())) {
            return null;
        }
        try {
            return objectMapper.readTree(task.getInputData());
        } catch (Exception e) {
            log.warn("解析任务 input_data 失败，标记位按缺失处理，taskId={}", task.getTaskId(), e);
            return null;
        }
    }

    /**
     * 判断任务是否来自文档导入（PDF/PPT）。
     * 文档导入的图片已经过页面级主体裁剪，无需再做单图主体检测。
     */
    private boolean isDocumentImportTask(com.fasterxml.jackson.databind.JsonNode inputRoot) {
        return "document_import".equals(inputSource(inputRoot));
    }

    /**
     * 判断任务是否来自 Excel 导入。
     * Excel 导入的图片为表格内嵌/链接直接提取的成品图，直接使用原图，无需 AI 主体裁剪。
     */
    private boolean isExcelImportTask(com.fasterxml.jackson.databind.JsonNode inputRoot) {
        return "excel_import".equals(inputSource(inputRoot));
    }

    private String inputSource(com.fasterxml.jackson.databind.JsonNode inputRoot) {
        com.fasterxml.jackson.databind.JsonNode source = inputRoot != null ? inputRoot.get("source") : null;
        return source != null ? source.asText() : null;
    }

    /**
     * 判断任务是否需要 AI 自动判定品类（录入时用户未选品类，系统在 input_data 打了标记）。
     */
    private boolean isCategoryAutoDetectTask(com.fasterxml.jackson.databind.JsonNode inputRoot) {
        com.fasterxml.jackson.databind.JsonNode flag = inputRoot != null ? inputRoot.get("categoryAutoDetect") : null;
        return flag != null && flag.asBoolean(false);
    }

    private ProductVisionContext productContext(RspuMaster product, String imageVariantId) {
        if (product == null) return ProductVisionContext.EMPTY;
        try {
            var main = ProductVisionContext.from(objectMapper, product.getDescription(), product.getKeySpecs());
            if (!StringUtils.hasText(imageVariantId) && !main.dimensions().isEmpty()) return main;
            String size = rspuVariantService.visionSize(product.getRspuId(), imageVariantId);
            if (StringUtils.hasText(size) || StringUtils.hasText(imageVariantId)) {
                return new ProductVisionContext(main.features(), size == null ? "" : size);
            }
            return main;
        } catch (RuntimeException e) {
            log.warn("成品规格读取失败，回退纯图片识别，rspuId={}", product.getRspuId(), e);
            return ProductVisionContext.EMPTY;
        }
    }

    private OcrResult extractPageOcr(com.fasterxml.jackson.databind.JsonNode inputRoot) {
        if (inputRoot == null) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode pageOcrNode = inputRoot.get("pageOcr");
            if (pageOcrNode == null || pageOcrNode.isNull()) {
                return null;
            }
            return objectMapper.treeToValue(pageOcrNode, OcrResult.class);
        } catch (Exception e) {
            log.warn("解析任务 pageOcr 失败，忽略页面文字", e);
            return null;
        }
    }

    /**
     * 将页面级检测提取的产品旁说明文字合并进裁剪图 OCR 结果。
     *
     * <p>文档（PDF）导入时，品名/型号/尺寸/价格等文字排在产品图旁边，裁剪图 OCR 看不到；
     * 页面级文字逐字段补缺（裁剪图 OCR 已识别出的字段不覆盖），rawText 拼接在前面。
     * 例外：品名以页面级文字为准（覆盖）——裁剪图不含文字，图像 OCR 的品名是模型猜测。</p>
     *
     * @param labels  AI 识别标签（原地修改）
     * @param pageOcr 页面级 OCR 文字，可为 null
     */
    private void mergePageOcr(AiLabels labels, OcrResult pageOcr) {
        if (labels == null || pageOcr == null) {
            return;
        }
        OcrResult ocr = labels.getOcr();
        if (ocr == null) {
            labels.setOcr(pageOcr);
            return;
        }
        // 品名以页面级文字为准（覆盖而非补缺）：裁剪图刻意不含说明文字，
        // 图像 OCR 的品名是模型看图猜测的描述性命名（如「三人位布艺沙发」甚至「未知」），
        // 页面级品名来自真实说明文字，必须优先（实测「云沙发」被猜成「三人位布艺沙发」）
        if (StringUtils.hasText(pageOcr.getProductName())) {
            ocr.setProductName(pageOcr.getProductName());
        }
        if (!StringUtils.hasText(ocr.getModelNumber())) {
            ocr.setModelNumber(pageOcr.getModelNumber());
        }
        if (!StringUtils.hasText(ocr.getBrand())) {
            ocr.setBrand(pageOcr.getBrand());
        }
        if (!StringUtils.hasText(ocr.getFactoryName())) {
            ocr.setFactoryName(pageOcr.getFactoryName());
        }
        if (!StringUtils.hasText(ocr.getDimensionText())) {
            ocr.setDimensionText(pageOcr.getDimensionText());
        }
        if (ocr.getDimensions() == null) {
            ocr.setDimensions(pageOcr.getDimensions());
        }
        if (!StringUtils.hasText(ocr.getMaterialDescription())) {
            ocr.setMaterialDescription(pageOcr.getMaterialDescription());
        }
        if (!StringUtils.hasText(ocr.getColorText())) {
            ocr.setColorText(pageOcr.getColorText());
        }
        if (!StringUtils.hasText(ocr.getPriceText())) {
            ocr.setPriceText(pageOcr.getPriceText());
        }
        if (ocr.getPrice() == null) {
            ocr.setPrice(pageOcr.getPrice());
        }
        if (!StringUtils.hasText(ocr.getCurrency())) {
            ocr.setCurrency(pageOcr.getCurrency());
        }
        if (ocr.getOtherInfo() == null || ocr.getOtherInfo().isEmpty()) {
            ocr.setOtherInfo(pageOcr.getOtherInfo());
        }
        if (StringUtils.hasText(pageOcr.getRawText())) {
            ocr.setRawText(StringUtils.hasText(ocr.getRawText())
                ? pageOcr.getRawText() + "\n" + ocr.getRawText()
                : pageOcr.getRawText());
        }
    }

    private void postProcessLabels(AiLabels labels) {
        if (labels == null) {
            return;
        }
        OcrResult ocr = labels.getOcr();
        if (ocr == null) {
            return;
        }

        OcrPostProcessor.clean(ocr);

        // 材质优先级：文字明确说明的优先于视觉识别。
        // OCR/页面文字提取到材质描述且能解析出标签时，覆盖视觉直判结果；
        // 没有明确文字说明时才保留视觉识别结果
        if (StringUtils.hasText(ocr.getMaterialDescription())) {
            List<String> parsedMaterials = OcrPostProcessor.parseMaterials(ocr.getMaterialDescription());
            if (!parsedMaterials.isEmpty()) {
                labels.setMaterialTags(parsedMaterials);
            }
        }

        // 规范化尺寸：取解析结果的第一组有效尺寸写回 ocr.dimensions
        if (StringUtils.hasText(ocr.getDimensionText())) {
            List<Dimensions> parsed = OcrPostProcessor.parseDimensions(ocr.getDimensionText());
            if (!parsed.isEmpty()) {
                ocr.setDimensions(parsed.get(0));
            }
        }
    }

    private ImageEmbedding embedImageSafely(String rspuId, byte[] imageBytes) {
        try {
            return embeddingService.embedImageWithHash(new ByteArrayInputStream(imageBytes));
        } catch (Exception e) {
            log.error("生成图片 embedding 失败，rspuId={}", rspuId, e);
            return null;
        }
    }

    private void safeUpdateTaskStatus(String taskId, String status, int progress, String resultData, String errorMessage) {
        try {
            updateTaskStatus(taskId, status, progress, resultData, errorMessage);
        } catch (Exception ex) {
            log.error("更新任务状态异常，taskId={}", taskId, ex);
        }
    }

    private void updateTaskStatus(String taskId, String status, int progress, String resultData, String errorMessage) {
        AsyncTask task = asyncTaskMapper.selectById(taskId);
        if (task == null) {
            log.warn("任务不存在，taskId={}", taskId);
            return;
        }
        // 终态保护：已进入终态的任务不允许被非终态（如迟到的进度更新）覆盖，防止状态回退
        if (isTerminalStatus(task.getStatus()) && !isTerminalStatus(status)) {
            log.warn("任务已处于终态 {}，忽略非终态更新 {}，taskId={}", task.getStatus(), status, taskId);
            return;
        }
        task.setStatus(status);
        task.setProgress(progress);
        task.setResultData(resultData);
        task.setErrorMessage(errorMessage);
        if (isTerminalStatus(status)) {
            task.setCompletedAt(LocalDateTime.now());
        }
        asyncTaskMapper.updateById(task);
    }

    private boolean isTerminalStatus(String status) {
        return "done".equals(status) || "failed".equals(status) || "partial_success".equals(status);
    }

    /**
     * 同款检测：用本次 embedding 在向量存储召回，找到其他 RSPU 且相似度超阈值时，
     * 落结构化同款配对（合并工具候选队列）——不硬拦截（同款不同工厂是合法场景）。
     *
     * <p>复核机制已于 2026-09-28 移除：不再翻转 review_status/写存疑备注，
     * 疑似同款统一经 {@code rspu_duplicate_suspect} 由合并工具人工处置。</p>
     *
     * @param rspuId    当前 RSPU ID
     * @param embedding 本次主图向量
     * @param operator  审计操作人（任务创建人；当前未使用，保留签名便于后续审计扩展）
     */
    private void flagDuplicateSuspect(String rspuId, float[] embedding, String operator) {
        List<VectorHit> hits = productVectorStore.search(embedding, 5, null, false);
        if (hits == null || hits.isEmpty()) {
            return;
        }
        for (VectorHit hit : hits) {
            String dupRspu = hit.rspuId();
            if (dupRspu == null || rspuId.equals(dupRspu)) {
                continue;
            }
            // cosine distance [0,2] 映射相似度 [0,1]；结果按距离升序，低于阈值即终止
            double similarity = Math.max(0.0, Math.min(1.0, 1.0 - hit.distance() / 2.0));
            if (similarity < duplicateSimilarThreshold) {
                return;
            }
            // 结构化落库（M2）：同款配对是合并工具的候选队列；
            // UNIQUE(rspu_id, matched_rspu_id) 兜底幂等，重复识别/重复导入不产生重复行
            insertSuspectQuietly(rspuId, dupRspu.toString(), similarity);
            log.info("疑似同款配对入库：rspuId={}，命中 {}，相似度 {}%", rspuId, dupRspu,
                Math.round(similarity * 100));
        }
    }

    /**
     * 落一条疑似同款结构化记录（M2）。唯一键冲突（同一配对已记录）静默忽略。
     *
     * @param rspuId        被标存疑的新品
     * @param matchedRspuId 召回命中的疑似同款
     * @param similarity    向量相似度（0~1）
     */
    private void insertSuspectQuietly(String rspuId, String matchedRspuId, double similarity) {
        try {
            RspuDuplicateSuspect suspect = new RspuDuplicateSuspect();
            suspect.setRspuId(rspuId);
            suspect.setMatchedRspuId(matchedRspuId);
            suspect.setSimilarity(BigDecimal.valueOf(similarity).setScale(4, RoundingMode.HALF_UP));
            suspect.setStatus("pending");
            suspect.setCreatedAt(LocalDateTime.now());
            duplicateSuspectMapper.insert(suspect);
        } catch (DuplicateKeyException e) {
            log.debug("疑似同款配对已存在，跳过落库：rspuId={}，matched={}", rspuId, matchedRspuId);
        } catch (Exception e) {
            // 结构化落库失败不影响主链路
            log.warn("疑似同款配对落库失败：rspuId={}，matched={}", rspuId, matchedRspuId, e);
        }
    }

    /**
     * 向量写入 pgvector（幂等，冲突覆盖）。写入时由存储层核验图片内容版本，
     * 编码期间图片被更新/删除则丢弃本次向量，由重建任务重新编码。
     *
     * @param imageId         图片 ID
     * @param currentRevision 编码前读取到的图片内容版本
     * @param embed           embedding 结果（向量 + 输入哈希）
     * @return 成功返回 null；失败返回降级文案（区分存储故障与图片已更新）
     */
    private String persistVector(String imageId, long currentRevision, ImageEmbedding embed) {
        try {
            productVectorStore.upsert(imageId, currentRevision, embed.inputHash(), embed.vector());
            log.info("向量已写入向量存储，imageId={}", imageId);
            return null;
        } catch (VectorStaleImageException e) {
            log.warn("图片内容已更新，向量已丢弃，将由重建任务重新编码，imageId={}", imageId, e);
            return "AI 识别完成，但图片内容已更新，向量已丢弃，将由重建任务重新编码";
        } catch (Exception e) {
            log.error("写入向量存储失败，imageId={}", imageId, e);
            return "AI 识别完成，但向量写入向量存储失败，以图搜图功能可能不可用";
        }
    }

    /**
     * 异步处理向量重建任务：重编码图片向量并写入 pgvector。
     *
     * @param taskId 任务 ID
     */
    @Async("taskExecutor")
    public void processVectorRebuild(String taskId) {
        log.info("开始异步处理向量重建任务，taskId={}", taskId);
        vectorRebuildService.executeRebuildTask(taskId);
    }

    /**
     * 异步处理文档（PDF）导入批次任务（阶段 3.1）：逐页流式渲染 + AI 检测 + 逐产品建档，
     * 批次进度落 document_import_batch 供前端轮询。
     *
     * <p>照 {@link #processProductEntry} 模式：claimPendingTask 原子认领；
     * 批次终态（done/partial_success/failed）由 {@link PdfImportService#executeImport} 落库，
     * 本方法把任务状态对齐批次终态。</p>
     *
     * @param taskId  任务 ID
     * @param batchId 导入批次 ID
     */
    @Async("taskExecutor")
    public void processDocumentImport(String taskId, String batchId) {
        log.info("开始异步处理文档导入批次任务，taskId={}，batchId={}", taskId, batchId);
        // 原子认领任务：仅 pending 状态可置为 processing，防止多执行器并发重复处理同一任务
        if (asyncTaskMapper.claimPendingTask(taskId) == 0) {
            log.warn("任务已被认领或不处于 pending 状态，跳过处理，taskId={}", taskId);
            return;
        }
        try {
            com.rsdp.entity.DocumentImportBatch batch =
                pdfImportServiceProvider.getObject().executeImport(batchId);
            String finalStatus = batch.getStatus();
            if (!isTerminalStatus(finalStatus)) {
                finalStatus = "failed";
            }
            updateTaskStatus(taskId, finalStatus, 100, null, batch.getErrorMessage());
            log.info("文档导入批次任务完成，taskId={}，batchId={}，status={}", taskId, batchId, finalStatus);
        } catch (Exception e) {
            log.error("文档导入批次处理失败，taskId={}，batchId={}", taskId, batchId, e);
            safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
        }
    }

    /**
     * 异步处理 Excel 导入批次任务（阶段 3.2：confirm 异步化）：执行数据预处理链 + 行循环，
     * 批次进度/结果落 excel_import_batch 供前端轮询。
     *
     * <p>照 {@link #processDocumentImport} 模式：claimPendingTask 原子认领；
     * 批次终态（done/failed）由 {@link ExcelAiImportService#executeImport} 落库，
     * 本方法把任务状态对齐执行结果。</p>
     *
     * @param taskId  任务 ID
     * @param batchId 导入批次 ID
     */
    @Async("taskExecutor")
    public void processExcelImport(String taskId, String batchId) {
        log.info("开始异步处理 Excel 导入批次任务，taskId={}，batchId={}", taskId, batchId);
        // 原子认领任务：仅 pending 状态可置为 processing，防止多执行器并发重复处理同一任务
        if (asyncTaskMapper.claimPendingTask(taskId) == 0) {
            log.warn("任务已被认领或不处于 pending 状态，跳过处理，taskId={}", taskId);
            return;
        }
        try {
            excelImportServiceProvider.getObject().executeImport(taskId, batchId);
            updateTaskStatus(taskId, "done", 100, null, null);
            log.info("Excel 导入批次任务完成，taskId={}，batchId={}", taskId, batchId);
        } catch (Exception e) {
            log.error("Excel 导入批次处理失败，taskId={}，batchId={}", taskId, batchId, e);
            safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
        }
    }
}
