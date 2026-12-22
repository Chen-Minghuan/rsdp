package com.rsdp.service.task;

import com.rsdp.service.ai.VisionService;
import com.rsdp.service.floorplan.FloorPlanFurnitureSemanticService;
import com.rsdp.service.floorplan.FloorPlanService;

import com.rsdp.dto.FloorPlanDetectResult;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.floorplan.parser.CadVisionSemanticMatcher;
import com.rsdp.floorplan.parser.FloorPlanFileType;
import com.rsdp.floorplan.parser.FloorPlanParseRequest;
import com.rsdp.floorplan.parser.FloorPlanParseResult;
import com.rsdp.floorplan.parser.FloorPlanParserRegistry;
import com.rsdp.floorplan.parser.dto.CadParseResult;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.service.storage.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@RequiredArgsConstructor
final class FloorPlanAnalysisTask {

    private final AsyncTaskMapper asyncTaskMapper;
    private final VisionService visionService;
    private final StorageService storageService;
    private final FloorPlanAnalysisMapper floorPlanAnalysisMapper;
    private final FloorPlanParserRegistry floorPlanParserRegistry;
    private final FloorPlanFurnitureSemanticService furnitureSemanticService;
    private final ObjectProvider<FloorPlanService> floorPlanServiceProvider;
    private final boolean furnitureVisionAutoPublic;
    private final TaskProgress taskProgress;

    void processFloorPlanAnalysis(String taskId, String analysisId, String objectKey, String hint) {
        processFloorPlanAnalysis(taskId, analysisId, objectKey, hint, null, false);
    }

    void processFloorPlanAnalysis(String taskId, String analysisId, String objectKey, String hint,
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
        AsyncTask taskRecord = taskProgress.loadTaskQuietly(taskId);
        com.fasterxml.jackson.databind.JsonNode inputRoot = taskProgress.parseInputDataRoot(taskRecord);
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
            taskProgress.safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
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
            taskProgress.updateTaskStatus(taskId, "processing", 60, null, null);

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
                taskProgress.updateTaskStatus(taskId, "processing", 80, null, null);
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

            taskProgress.updateTaskStatus(taskId, "done", 100, null, null);
            log.info("户型图分析异步任务完成，taskId={}，analysisId={}，revision={}，识别空间数={}",
                taskId, analysisId, analysisRevision, roomCount);
        } catch (Exception e) {
            log.error("户型图空间识别失败，taskId={}，analysisId={}", taskId, analysisId, e);
            safeFinalizeFailure(analysisId, analysisRevision, e.getMessage());
            taskProgress.safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
        }
    }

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
    private static String extractInputText(com.fasterxml.jackson.databind.JsonNode inputRoot, String field) {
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
    private static String extensionOf(String objectKey) {
        int dotIndex = objectKey != null ? objectKey.lastIndexOf('.') : -1;
        return dotIndex >= 0 ? objectKey.substring(dotIndex + 1) : "";
    }

    /** 为 CAD 结果追加一条不阻断主流程的质量提示。 */
    private static void addCadQualityIssue(CadParseResult cadResult, String code, String message) {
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
}
