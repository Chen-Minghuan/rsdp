package com.rsdp.service.floorplan;

import com.rsdp.service.system.AuditLogService;

import static com.rsdp.service.floorplan.FloorPlanService.CONFIDENCE_HIGH;
import static com.rsdp.service.floorplan.FloorPlanService.CONFIDENCE_LOW;
import static com.rsdp.service.floorplan.FloorPlanService.DIM_SOURCE_OCR;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_VISION;
import static com.rsdp.service.floorplan.FloorPlanService.INPUT_MODE_CAD;
import static com.rsdp.service.floorplan.FloorPlanService.INPUT_MODE_IMAGE;
import static com.rsdp.service.floorplan.FloorPlanService.INPUT_MODE_PDF;
import static com.rsdp.service.floorplan.FloorPlanService.PUBLIC_OPERATOR;
import static com.rsdp.service.floorplan.FloorPlanService.SOURCE_ADMIN;
import static com.rsdp.service.floorplan.FloorPlanService.SOURCE_PUBLIC;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_AWAITING_CONFIRM;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_PENDING;
import static com.rsdp.service.floorplan.FloorPlanService.TASK_TYPE;

import com.rsdp.dto.FloorPlanBBox;
import com.rsdp.dto.FloorPlanDetectResult;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.entity.FloorPlanSceneRevision;
import com.rsdp.entity.ImageAssets;
import com.rsdp.exception.BusinessException;
import com.rsdp.floorplan.parser.FloorPlanFileType;
import com.rsdp.floorplan.parser.FloorPlanParserRegistry;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanRoomMapper;
import com.rsdp.mapper.FloorPlanSceneRevisionMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.Dimensions;
import com.rsdp.util.IdGenerator;
import com.rsdp.util.ImageUploadValidator;
import com.rsdp.util.PdfRenderer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanUpload {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final FloorPlanRoomMapper roomMapper;
    private final AsyncTaskMapper asyncTaskMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final ImageUploadValidator imageUploadValidator;
    private final StorageService storageService;
    private final AuditLogService auditLogService;
    private final FloorPlanParserRegistry parserRegistry;
    private final FloorPlanSceneRevisionService sceneRevisionService;
    private final FloorPlanSceneRevisionMapper sceneRevisionMapper;
    private final FloorPlanAccess floorPlanAccess;
    private final FloorPlanJson floorPlanJson;
    private final FloorPlanTaskDispatch floorPlanTaskDispatch;

    @Value("${rsdp.floor-plan.max-file-size-mb:10}")
    private long maxFileSizeMb;

    /** CAD 图纸（dwg/dxf）上传大小上限（CAD 户型导入 P3，独立于图片/PDF 上限）。 */
    @Value("${rsdp.floor-plan.max-cad-file-size-mb:20}")
    private long maxCadFileSizeMb;

    /** PDF 首页渲染 DPI（v3.0 §8 P2，默认 300，提升小字/尺寸标注清晰度）。 */
    @Value("${rsdp.floor-plan.pdf-render-dpi:300}")
    private float pdfRenderDpi;

    Map<String, String> analyze(MultipartFile file, String hint) {
        return analyze(file, hint, null, null);
    }

    Map<String, String> analyze(MultipartFile file, String hint, String projectId, String sourceName) {
        String accessibleProjectId = floorPlanAccess.resolveAccessibleProjectId(projectId);
        String normalizedSourceName = FloorPlanAccess.normalizeSourceName(sourceName);
        ImageUploadValidator.UploadKind uploadKind = imageUploadValidator.validateImageOrPdfOrCad(
            file, maxFileSizeMb * 1024L * 1024L, maxCadFileSizeMb * 1024L * 1024L);
        // 按文件类型路由解析器（CAD → rsdp-cad-parser，图片/PDF → 视觉识别）；无解析器 400
        FloorPlanFileType fileType = switch (uploadKind) {
            case IMAGE -> FloorPlanFileType.IMAGE;
            case PDF -> FloorPlanFileType.PDF;
            case CAD -> FloorPlanFileType.CAD;
        };
        parserRegistry.resolve(fileType);

        String analysisId = IdGenerator.floorPlanAnalysisId();
        String taskId = IdGenerator.taskId();
        String imageId = IdGenerator.imageId();
        String operator = SecurityOperatorContext.currentUsername();
        LocalDateTime now = LocalDateTime.now();

        // 1. 存户型图（imageType=floor_plan，不关联 RSPU）；PDF 先渲染首页为 PNG，原件不留存；
        //    CAD 原文件留存（解析服务需要原始 dwg/dxf 字节，且失败重试沿用）
        byte[] imageBytes = FloorPlanStorage.readBytes(file);
        String extension;
        if (uploadKind == ImageUploadValidator.UploadKind.PDF) {
            imageBytes = PdfRenderer.renderFirstPageAsPng(imageBytes, pdfRenderDpi);
            extension = "png";
        } else {
            extension = FloorPlanStorage.getExtension(file.getOriginalFilename());
        }
        String objectKey = "images/" + imageId + "." + extension;
        String storagePath;
        try {
            storagePath = uploadKind == ImageUploadValidator.UploadKind.PDF
                ? storageService.store(new ByteArrayInputStream(imageBytes), objectKey, imageBytes.length, null)
                : storageService.store(file, objectKey);
        } catch (IOException e) {
            log.error("户型图存储失败，imageId={}", imageId, e);
            throw new BusinessException("户型图存储失败");
        }
        floorPlanTaskDispatch.registerStorageRollbackCleanup(storagePath);

        ImageAssets imageAsset = new ImageAssets();
        imageAsset.setImageId(imageId);
        imageAsset.setImageType("floor_plan");
        imageAsset.setStoragePath(storagePath);
        imageAsset.setPrimary(false);
        imageAsset.setAiProcessed(false);
        imageAsset.setFileSize((long) imageBytes.length);
        imageAsset.setFormat(extension);
        // 像素宽/高：scale_calc 尺寸提取（第②级）的换算参照，读取失败留空不阻断上传
        int[] pixelSize = FloorPlanStorage.readImagePixelSize(imageBytes);
        if (pixelSize != null) {
            imageAsset.setWidth(pixelSize[0]);
            imageAsset.setHeight(pixelSize[1]);
        }
        imageAsset.setUploadedBy(operator);
        imageAsset.setCreatedAt(now);
        imageAssetsMapper.insert(imageAsset);
        auditLogService.logCreate("image_assets", imageId, imageAsset, operator);

        // 2. 建分析批次记录（V20：CAD 通道记录原文件对象键，供 target-scene 切换重解析读取）
        FloorPlanAnalysis analysis = new FloorPlanAnalysis();
        analysis.setAnalysisId(analysisId);
        analysis.setImageId(imageId);
        analysis.setStatus(STATUS_PENDING);
        analysis.setTaskId(taskId);
        analysis.setSource(SOURCE_ADMIN);
        analysis.setInputMode(switch (uploadKind) {
            case IMAGE -> INPUT_MODE_IMAGE;
            case PDF -> INPUT_MODE_PDF;
            case CAD -> INPUT_MODE_CAD;
        });
        analysis.setProjectId(accessibleProjectId);
        analysis.setSourceName(normalizedSourceName);
        if (uploadKind == ImageUploadValidator.UploadKind.CAD) {
            analysis.setCadObjectKey(storagePath);
        }
        analysis.setCreatedBy(operator);
        analysis.setCreatedAt(now);
        analysis.setUpdatedAt(now);
        analysisMapper.insert(analysis);
        auditLogService.logCreate("floor_plan_analysis", analysisId, analysis, operator);
        // V20：同步创建 Revision 1（PROCESSING/INITIAL_PARSE），解析完成转 READY，失败转 FAILED
        FloorPlanSceneRevision initialRevision = sceneRevisionService.createProcessingRevision(
            analysis, FloorPlanSceneRevision.TRIGGER_INITIAL_PARSE, null, null, operator);
        analysisMapper.updateById(analysis);

        // 3. 建异步任务（input_data 携带分析上下文，供 processFloorPlanAnalysis 使用）
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setTaskType(TASK_TYPE);
        task.setStatus(STATUS_PENDING);
        task.setProgress(0);
        Map<String, Object> inputData = new HashMap<>();
        inputData.put("analysisId", analysisId);
        inputData.put("imageId", imageId);
        inputData.put("objectKey", storagePath);
        inputData.put("analysisRevision", initialRevision.getAnalysisRevision());
        if (StringUtils.hasText(hint)) {
            inputData.put("hint", hint.trim());
        }
        task.setInputData(floorPlanJson.toJson(inputData));
        task.setCreatedBy(operator);
        task.setCreatedAt(now);
        asyncTaskMapper.insert(task);

        // 4. 事务提交后触发异步分析（与产品录入 triggerAsyncProcess 同模式）
        floorPlanTaskDispatch.triggerAsyncAnalysis(taskId, analysisId, storagePath, hint);

        log.info("户型图分析任务已创建，analysisId={}，taskId={}", analysisId, taskId);
        return Map.of("analysisId", analysisId, "taskId", taskId);
    }

    Map<String, String> analyze(MultipartFile image, MultipartFile cad, String hint) {
        return analyze(image, cad, hint, null, null);
    }

    Map<String, String> analyze(MultipartFile image, MultipartFile cad, String hint,
                                       String projectId, String sourceName) {
        String accessibleProjectId = floorPlanAccess.resolveAccessibleProjectId(projectId);
        String normalizedSourceName = FloorPlanAccess.normalizeSourceName(sourceName);
        boolean hasImage = image != null && !image.isEmpty();
        boolean hasCad = cad != null && !cad.isEmpty();
        if (!hasImage && !hasCad) {
            throw new BusinessException("请上传户型图片或 CAD 图纸文件");
        }
        // 单文件组合：完全沿用现有通道（行为零变化）
        if (!hasCad) {
            return analyze(image, hint, accessibleProjectId, normalizedSourceName);
        }
        if (!hasImage) {
            return analyze(cad, hint, accessibleProjectId, normalizedSourceName);
        }

        // 双文件新模式：双文件各自校验（image 走图片规则，cad 走 CAD 规则）
        ImageUploadValidator.UploadKind cadKind = imageUploadValidator.validateImageOrPdfOrCad(
            cad, maxFileSizeMb * 1024L * 1024L, maxCadFileSizeMb * 1024L * 1024L);
        if (cadKind != ImageUploadValidator.UploadKind.CAD) {
            throw new BusinessException("cad 字段仅支持 CAD 图纸文件（dwg/dxf）");
        }
        imageUploadValidator.validate(image, maxFileSizeMb * 1024L * 1024L);
        // 双文件模式固定走 CAD 解析通道（rsdp-cad-parser）；无解析器 400
        parserRegistry.resolve(FloorPlanFileType.CAD);

        String analysisId = IdGenerator.floorPlanAnalysisId();
        String taskId = IdGenerator.taskId();
        String imageId = IdGenerator.imageId();
        String operator = SecurityOperatorContext.currentUsername();
        LocalDateTime now = LocalDateTime.now();

        // 1. 存底图（imageType=floor_plan，正常记录像素宽/高，供前端底图渲染）
        byte[] imageBytes = FloorPlanStorage.readBytes(image);
        String imageExtension = FloorPlanStorage.getExtension(image.getOriginalFilename());
        String imageObjectKey = "images/" + imageId + "." + imageExtension;
        String imagePath;
        try {
            imagePath = storageService.store(image, imageObjectKey);
        } catch (IOException e) {
            log.error("户型底图存储失败，imageId={}", imageId, e);
            throw new BusinessException("户型图存储失败");
        }
        floorPlanTaskDispatch.registerStorageRollbackCleanup(imagePath);

        ImageAssets imageAsset = new ImageAssets();
        imageAsset.setImageId(imageId);
        imageAsset.setImageType("floor_plan");
        imageAsset.setStoragePath(imagePath);
        imageAsset.setPrimary(false);
        imageAsset.setAiProcessed(false);
        imageAsset.setFileSize((long) imageBytes.length);
        imageAsset.setFormat(imageExtension);
        int[] pixelSize = FloorPlanStorage.readImagePixelSize(imageBytes);
        if (pixelSize != null) {
            imageAsset.setWidth(pixelSize[0]);
            imageAsset.setHeight(pixelSize[1]);
        }
        imageAsset.setUploadedBy(operator);
        imageAsset.setCreatedAt(now);
        imageAssetsMapper.insert(imageAsset);
        auditLogService.logCreate("image_assets", imageId, imageAsset, operator);

        // 2. 存 CAD 原文件（解析服务需要原始 dwg/dxf 字节，失败重试经任务 input_data 沿用；
        //    不入 image_assets——analysis 的展示图是底图）
        String cadExtension = FloorPlanStorage.getExtension(cad.getOriginalFilename());
        String cadObjectKey = "cad/" + IdGenerator.imageId() + "." + cadExtension;
        String cadPath;
        try {
            cadPath = storageService.store(cad, cadObjectKey);
        } catch (IOException e) {
            log.error("CAD 图纸存储失败，analysisId={}", analysisId, e);
            throw new BusinessException("CAD 图纸存储失败");
        }
        floorPlanTaskDispatch.registerStorageRollbackCleanup(cadPath);

        // 3. 建分析批次记录（imageId 指向底图，imageUrl 即预览图地址；
        //    V20：cadObjectKey 记录 CAD 原文件对象键，供 target-scene 切换重解析读取）
        FloorPlanAnalysis analysis = new FloorPlanAnalysis();
        analysis.setAnalysisId(analysisId);
        analysis.setImageId(imageId);
        analysis.setStatus(STATUS_PENDING);
        analysis.setTaskId(taskId);
        analysis.setSource(SOURCE_ADMIN);
        analysis.setInputMode(INPUT_MODE_CAD);
        analysis.setProjectId(accessibleProjectId);
        analysis.setSourceName(normalizedSourceName);
        analysis.setCadObjectKey(cadPath);
        analysis.setCreatedBy(operator);
        analysis.setCreatedAt(now);
        analysis.setUpdatedAt(now);
        analysisMapper.insert(analysis);
        auditLogService.logCreate("floor_plan_analysis", analysisId, analysis, operator);
        // V20：同步创建 Revision 1（PROCESSING/INITIAL_PARSE），解析完成转 READY，失败转 FAILED
        FloorPlanSceneRevision initialRevision = sceneRevisionService.createProcessingRevision(
            analysis, FloorPlanSceneRevision.TRIGGER_INITIAL_PARSE, null, null, operator);
        analysisMapper.updateById(analysis);

        // 4. 建异步任务：input_data 额外携带 cadObjectKey + codeNameMode（失败重试沿用）
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setTaskType(TASK_TYPE);
        task.setStatus(STATUS_PENDING);
        task.setProgress(0);
        Map<String, Object> inputData = new HashMap<>();
        inputData.put("analysisId", analysisId);
        inputData.put("imageId", imageId);
        inputData.put("objectKey", imagePath);
        inputData.put("cadObjectKey", cadPath);
        inputData.put("codeNameMode", true);
        inputData.put("analysisRevision", initialRevision.getAnalysisRevision());
        if (StringUtils.hasText(hint)) {
            inputData.put("hint", hint.trim());
        }
        task.setInputData(floorPlanJson.toJson(inputData));
        task.setCreatedBy(operator);
        task.setCreatedAt(now);
        asyncTaskMapper.insert(task);

        // 5. 事务提交后触发异步分析（CAD 通道 + 代号模式）
        floorPlanTaskDispatch.triggerAsyncAnalysis(taskId, analysisId, imagePath, hint, cadPath, true);

        log.info("户型图双文件分析任务已创建，analysisId={}，taskId={}", analysisId, taskId);
        return Map.of("analysisId", analysisId, "taskId", taskId);
    }

    String savePublicAnalysis(byte[] imageBytes, String originalFilename,
                                     FloorPlanDetectResult detected) {
        String analysisId = IdGenerator.floorPlanAnalysisId();
        String imageId = IdGenerator.imageId();
        LocalDateTime now = LocalDateTime.now();

        String extension = FloorPlanStorage.getExtension(originalFilename);
        String objectKey = "images/" + imageId + "." + extension;
        String storagePath;
        try {
            storagePath = storageService.store(
                new ByteArrayInputStream(imageBytes), objectKey, imageBytes.length, null);
        } catch (IOException e) {
            throw new BusinessException("户型图存储失败");
        }
        floorPlanTaskDispatch.registerStorageRollbackCleanup(storagePath);

        ImageAssets imageAsset = new ImageAssets();
        imageAsset.setImageId(imageId);
        imageAsset.setImageType("floor_plan");
        imageAsset.setStoragePath(storagePath);
        imageAsset.setPrimary(false);
        imageAsset.setAiProcessed(false);
        imageAsset.setFileSize((long) imageBytes.length);
        imageAsset.setFormat(extension);
        imageAsset.setUploadedBy(null);
        imageAsset.setCreatedAt(now);
        imageAssetsMapper.insert(imageAsset);
        auditLogService.logCreate("image_assets", imageId, imageAsset, PUBLIC_OPERATOR);

        FloorPlanAnalysis analysis = new FloorPlanAnalysis();
        analysis.setAnalysisId(analysisId);
        analysis.setImageId(imageId);
        analysis.setStatus(STATUS_AWAITING_CONFIRM);
        analysis.setSource(SOURCE_PUBLIC);
        analysis.setInputMode(INPUT_MODE_IMAGE);
        analysis.setCreatedBy(null);
        analysis.setCreatedAt(now);
        analysis.setUpdatedAt(now);
        analysisMapper.insert(analysis);
        auditLogService.logCreate("floor_plan_analysis", analysisId, analysis, PUBLIC_OPERATOR);
        // V20：视觉同步链路同样建 Revision 1（parser_version='vision'，parse_status=NULL，
        // 快照直接 READY；分析级 raw_result 列不再写入，Invariant 12）
        FloorPlanSceneRevision revision = new FloorPlanSceneRevision();
        revision.setAnalysisId(analysisId);
        revision.setAnalysisRevision(1);
        revision.setRevisionTrigger(FloorPlanSceneRevision.TRIGGER_INITIAL_PARSE);
        revision.setRevisionStatus(FloorPlanSceneRevision.STATUS_READY);
        revision.setRoomRevision(1);
        revision.setFurnitureRevision(1);
        revision.setParserVersion("vision");
        revision.setRawResult(floorPlanJson.toJson(detected));
        revision.setCreatedAt(now);
        revision.setReadyAt(now);
        sceneRevisionMapper.insert(revision);
        analysis.setWorkingAnalysisRevision(1);
        analysis.setLatestAnalysisRevision(1);
        analysisMapper.updateById(analysis);

        int sortOrder = 0;
        for (FloorPlanDetectResult.Room detectedRoom : detected.getRooms()) {
            FloorPlanRoom room = new FloorPlanRoom();
            room.setRoomId(IdGenerator.floorPlanRoomId());
            room.setAnalysisId(analysisId);
            room.setAnalysisRevision(1);
            room.setRoomType(FloorPlanGeometry.normalizeRoomType(detectedRoom.getRoomType()));
            room.setLabel(detectedRoom.getLabel());
            room.setDimensionText(detectedRoom.getDimensionText());
            if (detectedRoom.getX() != null && detectedRoom.getY() != null
                && detectedRoom.getW() != null && detectedRoom.getH() != null) {
                room.setBbox(floorPlanJson.toJson(new FloorPlanBBox(detectedRoom.getX(), detectedRoom.getY(),
                    detectedRoom.getW(), detectedRoom.getH())));
            }
            int[] dims = Dimensions.parseDimensionMm(detectedRoom.getDimensionText());
            if (dims != null) {
                room.setDimensionSource(DIM_SOURCE_OCR);
                room.setDimensionConfidence(CONFIDENCE_HIGH);
                room.setWidthMm(dims[0]);
                room.setDepthMm(dims[1]);
                room.setAreaM2(FloorPlanGeometry.computeAreaM2(dims[0], dims[1]));
            } else {
                room.setDimensionConfidence(CONFIDENCE_LOW);
            }
            room.setGeometrySource(GEOMETRY_SOURCE_VISION);
            room.setSortOrder(sortOrder++);
            room.setCreatedAt(now);
            room.setUpdatedAt(now);
            roomMapper.insert(room);
        }

        log.info("官网匿名户型分析已落库，analysisId={}，空间数={}", analysisId, detected.getRooms().size());
        return analysisId;
    }
}
