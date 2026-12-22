package com.rsdp.service.floorplan;

import com.rsdp.service.system.AuditLogService;

import static com.rsdp.service.floorplan.FloorPlanService.STATUS_ANALYZING;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_AWAITING_CONFIRM;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_CONFIRMED;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_FAILED;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_PENDING;
import static com.rsdp.service.floorplan.FloorPlanService.TASK_TYPE;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.FloorPlanDetectResult;
import com.rsdp.dto.request.FloorPlanActivateRequest;
import com.rsdp.dto.request.FloorPlanTargetSceneRequest;
import com.rsdp.dto.response.FloorPlanActivationReadiness;
import com.rsdp.dto.response.FloorPlanAnalysisResponse;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.entity.FloorPlanSceneRevision;
import com.rsdp.entity.ImageAssets;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.floorplan.parser.dto.CadParseResult;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanSceneRevisionMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 管理户型版本切换与解析结果落库，保留失败时可用的历史版本。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanRevisions {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final AsyncTaskMapper asyncTaskMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final FloorPlanSceneRevisionService sceneRevisionService;
    private final FloorPlanSceneRevisionMapper sceneRevisionMapper;
    private final FloorPlanGeometry floorPlanGeometry;
    private final FloorPlanJson floorPlanJson;
    private final FloorPlanResponses floorPlanResponses;
    private final FloorPlanRoomEdit floorPlanRoomEdit;
    private final FloorPlanStorage floorPlanStorage;
    private final FloorPlanTaskDispatch floorPlanTaskDispatch;

    FloorPlanAnalysisResponse activateRevision(String analysisId, Integer revisionNo,
                                                      FloorPlanActivateRequest request) {
        // ① 锁 analysis
        FloorPlanAnalysis analysis = analysisMapper.selectByIdForUpdate(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);
        // ② 锁目标 revision
        FloorPlanSceneRevision revision = sceneRevisionService.lockRevision(analysisId, revisionNo);
        if (revision == null) {
            throw new ResourceNotFoundException("Scene Revision 不存在或不属于该分析: " + revisionNo);
        }
        // ③ baseActive 校验（null 安全：此前无激活版本时请求须显式传 null）
        if (!FloorPlanSceneRevisionService.revisionEquals(analysis.getActiveAnalysisRevision(),
            request.getBaseActiveAnalysisRevision())) {
            throw FloorPlanSceneRevisionService.versionConflict(
                "baseActiveAnalysisRevision=" + request.getBaseActiveAnalysisRevision()
                    + " 与当前 activeAnalysisRevision=" + analysis.getActiveAnalysisRevision() + " 不一致");
        }
        // ④ 工作指针 + 状态 + 运行中任务校验
        if (!FloorPlanSceneRevisionService.revisionEquals(analysis.getWorkingAnalysisRevision(), revisionNo)) {
            throw FloorPlanSceneRevisionService.revisionNotEditable(
                "目标 Revision 不是当前工作 Revision（working=" + analysis.getWorkingAnalysisRevision() + "）");
        }
        if (!FloorPlanSceneRevision.STATUS_READY_TO_ACTIVATE.equals(revision.getRevisionStatus())) {
            throw new BusinessException(409, "REVISION_NOT_ACTIVATABLE: Revision 状态 "
                + revision.getRevisionStatus() + " 不允许激活（须 READY_TO_ACTIVATE）");
        }
        if (sceneRevisionService.hasRunningTask(analysis.getTaskId())) {
            throw new BusinessException(409, "ANALYSIS_TASK_RUNNING: 存在仍在执行的解析任务，不允许激活");
        }
        // ⑤ expected 版本校验
        if (!FloorPlanSceneRevisionService.revisionEquals(revision.getRoomRevision(),
            request.getExpectedRoomRevision())) {
            throw FloorPlanSceneRevisionService.versionConflict(
                "expectedRoomRevision=" + request.getExpectedRoomRevision()
                    + " 与当前 roomRevision=" + revision.getRoomRevision() + " 不一致");
        }
        if (!FloorPlanSceneRevisionService.revisionEquals(revision.getFurnitureRevision(),
            request.getExpectedFurnitureRevision())) {
            throw FloorPlanSceneRevisionService.versionConflict(
                "expectedFurnitureRevision=" + request.getExpectedFurnitureRevision()
                    + " 与当前 furnitureRevision=" + revision.getFurnitureRevision() + " 不一致");
        }
        // ⑥ Scene Activation Validator（事务内再次运行，不信任此前状态。
        //    O-N1：编辑后 readiness 即时复评而非先回落 EDITING——安全性等价，
        //    因为最终放行只以本次事务内的 Validator 结果为准）
        FloorPlanActivationReadiness readiness = sceneRevisionService.evaluateReadiness(revision);
        if (!readiness.isReady()) {
            throw new BusinessException(409,
                "ACTIVATION_VALIDATION_FAILED: " + String.join("；", readiness.getIssues()));
        }

        String operator = SecurityOperatorContext.currentUsername();
        LocalDateTime now = LocalDateTime.now();
        // ⑦ 旧 ACTIVE → SUPERSEDED（历史保留可审计，Invariant 8/11）
        Integer oldActive = analysis.getActiveAnalysisRevision();
        if (oldActive != null && !oldActive.equals(revisionNo)) {
            FloorPlanSceneRevision oldRevision = sceneRevisionService.lockRevision(analysisId, oldActive);
            if (oldRevision != null
                && FloorPlanSceneRevision.STATUS_ACTIVE.equals(oldRevision.getRevisionStatus())) {
                oldRevision.setRevisionStatus(FloorPlanSceneRevision.STATUS_SUPERSEDED);
                sceneRevisionMapper.updateByRevision(oldRevision);
            }
        }
        // ⑧ 目标 → ACTIVE
        revision.setRevisionStatus(FloorPlanSceneRevision.STATUS_ACTIVE);
        revision.setConfirmedAt(now);
        revision.setActivatedAt(now);
        revision.setActivatedBy(operator);
        sceneRevisionMapper.updateByRevision(revision);

        // ⑨⑩⑪ 指针切换 + 整版 confirmed + confirmed_rooms 快照（保持旧字段可用）+ 投影同步
        List<FloorPlanRoom> rooms = sceneRevisionService.listRooms(analysisId, revisionNo);
        analysis.setActiveAnalysisRevision(revisionNo);
        analysis.setWorkingAnalysisRevision(null);
        analysis.setStatus(STATUS_CONFIRMED);
        analysis.setConfirmedRooms(floorPlanJson.toJson(rooms.stream().map(floorPlanRoomEdit::toConfirmedRoomSnapshot).toList()));
        if (StringUtils.hasText(revision.getPreviewImageId())) {
            analysis.setPreviewImageId(revision.getPreviewImageId());
        }
        if (StringUtils.hasText(revision.getQualityIssues())) {
            analysis.setQualityIssues(revision.getQualityIssues());
        }
        analysis.setUpdatedAt(now);
        floorPlanRoomEdit.updateAnalysis(analysis);
        // ⑫ 审计
        auditLogService.logAction("floor_plan_analysis", analysisId, "ACTIVATE_SCENE_REVISION",
            oldActive != null ? Map.of("activeAnalysisRevision", oldActive) : null,
            Map.of("activeAnalysisRevision", revisionNo), operator);
        log.info("Scene Revision 已激活，analysisId={}，revision={}（旧 active={}）",
            analysisId, revisionNo, oldActive);
        return floorPlanResponses.assembleRevisionResponse(analysis, revision);
    }

    Map<String, Object> createWorkingRevision(String analysisId) {
        FloorPlanAnalysis analysis = analysisMapper.selectByIdForUpdate(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);
        if (analysis.getWorkingAnalysisRevision() != null) {
            throw new BusinessException(409, "WORKING_REVISION_EXISTS: 已存在工作 Revision "
                + analysis.getWorkingAnalysisRevision() + "，请先激活或继续编辑");
        }
        Integer sourceNo = analysis.getActiveAnalysisRevision() != null
            ? analysis.getActiveAnalysisRevision() : analysis.getLatestAnalysisRevision();
        if (sourceNo == null) {
            throw new BusinessException("当前分析没有可派生的 Scene Revision");
        }
        FloorPlanSceneRevision source = sceneRevisionService.lockRevision(analysisId, sourceNo);
        if (source == null) {
            throw new ResourceNotFoundException("Scene Revision 不存在或不属于该分析: " + sourceNo);
        }
        String operator = SecurityOperatorContext.currentUsername();
        FloorPlanSceneRevision derived = sceneRevisionService.deriveWorkingRevision(
            analysis, source, operator);
        analysis.setUpdatedAt(LocalDateTime.now());
        analysisMapper.updateById(analysis);
        auditLogService.logAction("floor_plan_analysis", analysisId, "DERIVE_WORKING_REVISION",
            Map.of("sourceAnalysisRevision", sourceNo),
            Map.of("workingAnalysisRevision", derived.getAnalysisRevision()), operator);
        Map<String, Object> result = new HashMap<>();
        result.put("analysisId", analysisId);
        result.put("analysisRevision", derived.getAnalysisRevision());
        result.put("revisionStatus", derived.getRevisionStatus());
        return result;
    }

    Map<String, Object> switchTargetScene(String analysisId, FloorPlanTargetSceneRequest request) {
        FloorPlanAnalysis analysis = analysisMapper.selectByIdForUpdate(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);
        if (!FloorPlanSceneRevisionService.revisionEquals(analysis.getLatestAnalysisRevision(),
            request.getBaseAnalysisRevision())) {
            throw FloorPlanSceneRevisionService.versionConflict(
                "baseAnalysisRevision=" + request.getBaseAnalysisRevision()
                    + " 与当前 latestAnalysisRevision=" + analysis.getLatestAnalysisRevision() + " 不一致");
        }
        if (!StringUtils.hasText(analysis.getCadObjectKey())) {
            throw new BusinessException(400, "TARGET_SCENE_UNSUPPORTED: 视觉识别通道不支持 Target Scene 切换");
        }
        FloorPlanSceneRevision baseRevision = sceneRevisionService.getRevision(
            analysisId, request.getBaseAnalysisRevision());
        if (baseRevision == null) {
            throw new ResourceNotFoundException(
                "Scene Revision 不存在或不属于该分析: " + request.getBaseAnalysisRevision());
        }
        if (!candidateContains(baseRevision.getTargetSceneCandidates(), request.getTargetId())) {
            throw new BusinessException(400,
                "TARGET_SCENE_INVALID: targetId 不属于当前 Revision 的候选列表: " + request.getTargetId());
        }

        String operator = SecurityOperatorContext.currentUsername();
        LocalDateTime now = LocalDateTime.now();
        // 先提取上一轮任务的用户补充说明（换挂新任务后旧 input_data 不可达）
        String hint = floorPlanTaskDispatch.extractHintFromTask(analysis.getTaskId());
        FloorPlanSceneRevision newRevision = sceneRevisionService.createProcessingRevision(
            analysis, FloorPlanSceneRevision.TRIGGER_TARGET_SCENE_SWITCH,
            request.getBaseAnalysisRevision(), request.getTargetId(), operator);

        String newTaskId = IdGenerator.taskId();
        analysis.setWorkingAnalysisRevision(newRevision.getAnalysisRevision());
        analysis.setStatus(STATUS_ANALYZING);
        analysis.setTaskId(newTaskId);
        analysis.setErrorMessage(null);
        analysis.setUpdatedAt(now);
        analysisMapper.updateById(analysis);

        ImageAssets imageAsset = imageAssetsMapper.selectById(analysis.getImageId());
        String objectKey = imageAsset != null ? imageAsset.getStoragePath() : null;

        AsyncTask task = new AsyncTask();
        task.setTaskId(newTaskId);
        task.setTaskType(TASK_TYPE);
        task.setStatus(STATUS_PENDING);
        task.setProgress(0);
        Map<String, Object> inputData = new HashMap<>();
        inputData.put("analysisId", analysisId);
        inputData.put("imageId", analysis.getImageId());
        if (StringUtils.hasText(objectKey)) {
            inputData.put("objectKey", objectKey);
        }
        inputData.put("cadObjectKey", analysis.getCadObjectKey());
        inputData.put("analysisRevision", newRevision.getAnalysisRevision());
        inputData.put("targetId", request.getTargetId());
        if (StringUtils.hasText(hint)) {
            inputData.put("hint", hint);
        }
        task.setInputData(floorPlanJson.toJson(inputData));
        task.setCreatedBy(operator);
        task.setCreatedAt(now);
        asyncTaskMapper.insert(task);
        auditLogService.logAction("floor_plan_analysis", analysisId, "TARGET_SCENE_SWITCH",
            Map.of("baseAnalysisRevision", request.getBaseAnalysisRevision()),
            Map.of("analysisRevision", newRevision.getAnalysisRevision(),
                "targetId", request.getTargetId()), operator);

        floorPlanTaskDispatch.triggerAsyncAnalysis(newTaskId, analysisId, objectKey, hint, analysis.getCadObjectKey(), false);
        log.info("Target Scene 切换重解析已发起，analysisId={}，revision={}，targetId={}，taskId={}",
            analysisId, newRevision.getAnalysisRevision(), request.getTargetId(), newTaskId);

        Map<String, Object> result = new HashMap<>();
        result.put("analysisId", analysisId);
        result.put("analysisRevision", newRevision.getAnalysisRevision());
        result.put("taskId", newTaskId);
        result.put("status", FloorPlanSceneRevision.STATUS_PROCESSING);
        return result;
    }

    /** targetId 是否属于 Revision 候选列表（candidates JSON 解析失败/无候选恒 false）。 */
    private boolean candidateContains(String candidatesJson, String targetId) {
        if (!StringUtils.hasText(candidatesJson) || !StringUtils.hasText(targetId)) {
            return false;
        }
        try {
            JsonNode node = objectMapper.readTree(candidatesJson);
            if (!node.isArray()) {
                return false;
            }
            for (JsonNode candidate : node) {
                JsonNode id = candidate.get("targetId");
                if (id != null && targetId.equals(id.asText())) {
                    return true;
                }
            }
        } catch (Exception e) {
            log.warn("解析 targetSceneCandidates 失败", e);
        }
        return false;
    }

    void finalizeCadParseSuccess(String analysisId, Integer revisionNo, CadParseResult cadResult,
                                        byte[] previewBytes, boolean codeNameMode) {
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            log.warn("户型图分析记录不存在，analysisId={}", analysisId);
            return;
        }
        Map<String, String> parserRoomIdMap = floorPlanGeometry.buildCadRooms(analysisId, revisionNo, cadResult, codeNameMode);
        floorPlanGeometry.buildCadFurniture(analysisId, revisionNo, cadResult, parserRoomIdMap);
        String previewImageId = floorPlanStorage.storeCadPreviewImage(analysis, previewBytes,
            cadResult != null ? cadResult.getPreview() : null);
        sceneRevisionService.completeCadRevision(analysis, revisionNo, cadResult, previewImageId);
        analysisMapper.updateById(analysis);
    }

    void finalizeVisionParseSuccess(String analysisId, Integer revisionNo,
                                           FloorPlanDetectResult detected) {
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            log.warn("户型图分析记录不存在，analysisId={}", analysisId);
            return;
        }
        floorPlanGeometry.buildRooms(analysisId, revisionNo, detected);
        sceneRevisionService.completeVisionRevision(analysis, revisionNo, detected);
        analysisMapper.updateById(analysis);
    }

    void finalizeParseFailure(String analysisId, Integer revisionNo, String errorMessage) {
        sceneRevisionService.markRevisionFailed(analysisId, revisionNo);
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            return;
        }
        if (FloorPlanSceneRevisionService.revisionEquals(analysis.getWorkingAnalysisRevision(), revisionNo)) {
            analysis.setWorkingAnalysisRevision(resolveWorkingFallback(analysisId, revisionNo));
            analysis.setStatus(analysis.getActiveAnalysisRevision() != null
                ? STATUS_CONFIRMED : STATUS_AWAITING_CONFIRM);
            analysis.setErrorMessage(sanitizeErrorMessage(errorMessage));
        } else {
            analysis.setStatus(STATUS_FAILED);
            analysis.setErrorMessage(sanitizeErrorMessage(errorMessage));
        }
        analysis.setUpdatedAt(LocalDateTime.now());
        floorPlanRoomEdit.updateAnalysis(analysis);
    }

    /**
     * 失败原因收敛为可读中文摘要（BUG-5）：SQL/驱动异常细节（表名/约束名/SQL 文本/参数）
     * 不透传给前端，完整堆栈只保留在服务端日志；业务异常（中文可读）原样透传（截 200 字）。
     *
     * @param errorMessage 原始异常消息
     * @return 可透传摘要
     */
    private static String sanitizeErrorMessage(String errorMessage) {
        if (!StringUtils.hasText(errorMessage)) {
            return "户型图解析失败";
        }
        if (errorMessage.contains("PSQLException") || errorMessage.contains("SQLException")
            || errorMessage.contains("SQL [") || errorMessage.contains("constraint")
            || errorMessage.contains("duplicate key") || errorMessage.contains("SQLState")) {
            return "户型图解析结果落库失败，请稍后重试（详细原因已记录服务端日志）";
        }
        String message = errorMessage.replaceAll("\\s+", " ").trim();
        return message.length() > 200 ? message.substring(0, 200) : message;
    }

    /**
     * 工作指针回退目标（裁决 #11）：失败 Revision 的父 Revision 仍可编辑
     * （READY/EDITING/READY_TO_ACTIVATE）则回退到父 Revision，否则 null
     * （FAILED/无父版/父版 ACTIVE/SUPERSEDED 均不占工作指针）。
     *
     * @param analysisId 分析批次 ID
     * @param revisionNo 失败 Revision 序号
     * @return 回退 Revision 序号或 null
     */
    private Integer resolveWorkingFallback(String analysisId, Integer revisionNo) {
        FloorPlanSceneRevision failed = sceneRevisionService.getRevision(analysisId, revisionNo);
        Integer parentNo = failed != null ? failed.getParentAnalysisRevision() : null;
        if (parentNo == null) {
            return null;
        }
        FloorPlanSceneRevision parent = sceneRevisionService.getRevision(analysisId, parentNo);
        return parent != null
            && FloorPlanSceneRevisionService.EDITABLE_STATUSES.contains(parent.getRevisionStatus())
            ? parentNo : null;
    }
}
