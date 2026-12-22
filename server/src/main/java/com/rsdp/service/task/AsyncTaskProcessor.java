package com.rsdp.service.task;

import com.rsdp.service.ai.AiCallScope;
import com.rsdp.service.ai.AiRecognitionPersistenceService;
import com.rsdp.service.ai.CategoryShadowService;
import com.rsdp.service.ai.EmbeddingService;
import com.rsdp.service.ai.StyleMatchingService;
import com.rsdp.service.ai.VectorRebuildService;
import com.rsdp.service.ai.VisionService;
import com.rsdp.service.entry.ExcelAiImportService;
import com.rsdp.service.entry.PdfImportService;
import com.rsdp.service.floorplan.FloorPlanFurnitureSemanticService;
import com.rsdp.service.floorplan.FloorPlanService;
import com.rsdp.service.product.RspuVariantService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.floorplan.parser.FloorPlanParserRegistry;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuDuplicateSuspectMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.vector.ProductVectorStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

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

    final AsyncTaskMapper asyncTaskMapper;

    final RspuMapper rspuMapper;

    final VisionService visionService;

    final EmbeddingService embeddingService;

    final ProductVectorStore productVectorStore;

    final ImageAssetsMapper imageAssetsMapper;

    final StorageService storageService;

    final AiRecognitionPersistenceService persistenceService;

    final CategoryShadowService categoryShadowService;

    final StyleMatchingService styleMatchingService;

    final RspuVariantService rspuVariantService;

    final FloorPlanAnalysisMapper floorPlanAnalysisMapper;

    final RspuDuplicateSuspectMapper duplicateSuspectMapper;

    /** 户型图解析器注册表（CAD 户型导入 P3）：按扩展名路由 dwg/dxf → CAD，图片/PDF → 视觉识别。 */
    final FloorPlanParserRegistry floorPlanParserRegistry;

    final FloorPlanFurnitureSemanticService furnitureSemanticService;

    /**
     * 户型图分析服务（延迟解析，打破 FloorPlanService ↔ AsyncTaskProcessor 循环依赖）。
     */
    final ObjectProvider<FloorPlanService> floorPlanServiceProvider;

    /**
     * 文档导入服务（延迟解析，打破 PdfImportService ↔ AsyncTaskProcessor 循环依赖）。
     */
    private final ObjectProvider<PdfImportService> pdfImportServiceProvider;

    /**
     * Excel 导入服务（延迟解析，打破 ExcelAiImportService ↔ AsyncTaskProcessor 循环依赖）。
     */
    private final ObjectProvider<ExcelAiImportService> excelImportServiceProvider;

    final ObjectMapper objectMapper;

    /** 向量重建服务（Worker D 提供）：重编码图片向量并写入 pgvector。 */
    private final VectorRebuildService vectorRebuildService;

    @Value("${rsdp.ai.model}")
    String aiModel;

    @Value("${rsdp.ai.max-image-size:20971520}")
    long maxImageSize = 20 * 1024 * 1024;

    /** 同款检测：向量相似度阈值（0~1），超过则落疑似同款配对（合并工具候选队列） */
    @Value("${rsdp.dedup.similar-threshold:0.95}")
    double duplicateSimilarThreshold;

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
        try (var scope=AiCallScope.source(taskId,rspuId,null,"product_entry",null)) {
            productRecognitionTask().processProduct(taskId,rspuId,imageId,objectKey);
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
        floorPlanAnalysisTask().processFloorPlanAnalysis(taskId, analysisId, objectKey, hint);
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
        floorPlanAnalysisTask().processFloorPlanAnalysis(taskId, analysisId, objectKey, hint, cadObjectKey,
            codeNameMode);
    }

    @org.springframework.beans.factory.annotation.Value("${rsdp.floor-plan.furniture-vision-auto-public:false}")
    boolean furnitureVisionAutoPublic;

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
            if (!TaskProgress.isTerminalStatus(finalStatus)) {
                finalStatus = "failed";
            }
            taskProgress().updateTaskStatus(taskId, finalStatus, 100, null, batch.getErrorMessage());
            log.info("文档导入批次任务完成，taskId={}，batchId={}，status={}", taskId, batchId, finalStatus);
        } catch (Exception e) {
            log.error("文档导入批次处理失败，taskId={}，batchId={}", taskId, batchId, e);
            taskProgress().safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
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
            taskProgress().updateTaskStatus(taskId, "done", 100, null, null);
            log.info("Excel 导入批次任务完成，taskId={}，batchId={}", taskId, batchId);
        } catch (Exception e) {
            log.error("Excel 导入批次处理失败，taskId={}，batchId={}", taskId, batchId, e);
            taskProgress().safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
        }
    }

    private ProductRecognitionTask productRecognitionTask() {
        return new ProductRecognitionTask(asyncTaskMapper, rspuMapper, visionService, embeddingService,
            productVectorStore, imageAssetsMapper, storageService, persistenceService, categoryShadowService,
            styleMatchingService, rspuVariantService, duplicateSuspectMapper, objectMapper, aiModel, maxImageSize,
            duplicateSimilarThreshold, taskProgress());
    }

    private FloorPlanAnalysisTask floorPlanAnalysisTask() {
        return new FloorPlanAnalysisTask(asyncTaskMapper, visionService, storageService, floorPlanAnalysisMapper,
            floorPlanParserRegistry, furnitureSemanticService, floorPlanServiceProvider,
            furnitureVisionAutoPublic, taskProgress());
    }

    private TaskProgress taskProgress() {
        return new TaskProgress(asyncTaskMapper, objectMapper);
    }
}
