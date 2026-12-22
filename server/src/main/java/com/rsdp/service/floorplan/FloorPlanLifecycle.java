package com.rsdp.service.floorplan;

import com.rsdp.service.system.AuditLogService;

import static com.rsdp.service.floorplan.FloorPlanService.STATUS_FAILED;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_PENDING;
import static com.rsdp.service.floorplan.FloorPlanService.TASK_TYPE;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.response.FloorPlanBatchDeleteResponse;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanFurniture;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.entity.FloorPlanSceneRevision;
import com.rsdp.entity.ImageAssets;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanFurnitureMapper;
import com.rsdp.mapper.FloorPlanRoomMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanLifecycle {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final FloorPlanRoomMapper roomMapper;
    private final AsyncTaskMapper asyncTaskMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final AuditLogService auditLogService;
    private final PlatformTransactionManager transactionManager;
    private final FloorPlanSceneRevisionService sceneRevisionService;
    private final FloorPlanFurnitureMapper furnitureMapper;
    private final FloorPlanJson floorPlanJson;
    private final FloorPlanRoomEdit floorPlanRoomEdit;
    private final FloorPlanTaskDispatch floorPlanTaskDispatch;

    void deleteAnalysis(String analysisId) {
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);

        roomMapper.delete(new QueryWrapper<FloorPlanRoom>().eq("analysis_id", analysisId));
        furnitureMapper.delete(new QueryWrapper<FloorPlanFurniture>().eq("analysis_id", analysisId));
        analysisMapper.deleteById(analysisId);
        auditLogService.logDelete("floor_plan_analysis", analysisId, analysis,
            SecurityOperatorContext.currentUsername());
        log.info("户型图分析已软删，analysisId={}", analysisId);
    }

    FloorPlanBatchDeleteResponse batchDeleteAnalyses(List<String> analysisIds) {
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        List<FloorPlanBatchDeleteResponse.Failure> failures = new ArrayList<>();
        int deletedCount = 0;
        LinkedHashSet<String> normalizedIds = analysisIds.stream()
            .map(analysisId -> analysisId != null ? analysisId.trim() : null)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        for (String analysisId : normalizedIds) {
            if (!StringUtils.hasText(analysisId)) {
                failures.add(new FloorPlanBatchDeleteResponse.Failure(analysisId, "分析批次 ID 不能为空"));
                continue;
            }
            try {
                transactionTemplate.executeWithoutResult(status -> deleteAnalysis(analysisId));
                deletedCount++;
            } catch (Exception e) {
                String reason = StringUtils.hasText(e.getMessage()) ? e.getMessage() : "删除失败";
                log.warn("批量删除户型图分析记录失败，analysisId={}，reason={}", analysisId, reason);
                failures.add(new FloorPlanBatchDeleteResponse.Failure(analysisId, reason));
            }
        }
        return new FloorPlanBatchDeleteResponse(deletedCount, failures.size(), failures);
    }

    Map<String, String> retry(String analysisId) {
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);
        floorPlanTaskDispatch.syncStatusFromTask(analysis);
        if (!STATUS_FAILED.equals(analysis.getStatus())) {
            throw new BusinessException("仅识别失败的分析可重试，当前状态: " + analysis.getStatus());
        }

        ImageAssets imageAsset = imageAssetsMapper.selectById(analysis.getImageId());
        if (imageAsset == null || !StringUtils.hasText(imageAsset.getStoragePath())) {
            throw new BusinessException("户型原图不存在，无法重试: " + analysisId);
        }
        String objectKey = imageAsset.getStoragePath();
        String hint = floorPlanTaskDispatch.extractHintFromTask(analysis.getTaskId());
        // 双文件通道（CAD 户型导入增强）：从上一轮任务 input_data 提取 CAD 对象键与代号模式标记，重试沿用
        String cadObjectKey = floorPlanTaskDispatch.extractTaskInputField(analysis.getTaskId(), "cadObjectKey");
        boolean codeNameMode = Boolean.parseBoolean(floorPlanTaskDispatch.extractTaskInputField(analysis.getTaskId(), "codeNameMode"));

        LocalDateTime now = LocalDateTime.now();
        String operator = SecurityOperatorContext.currentUsername();
        // V20：重试产生新 Revision（latest+1，REPARSE）；旧 Revision（含残留明细）不删不改（Invariant 11）
        FloorPlanSceneRevision reparseRevision = sceneRevisionService.createProcessingRevision(
            analysis, FloorPlanSceneRevision.TRIGGER_REPARSE,
            analysis.getLatestAnalysisRevision(), null, operator);

        String newTaskId = IdGenerator.taskId();
        analysis.setStatus(STATUS_PENDING);
        analysis.setErrorMessage(null);
        analysis.setTaskId(newTaskId);
        analysis.setWorkingAnalysisRevision(null);
        analysis.setUpdatedAt(now);
        floorPlanRoomEdit.updateAnalysis(analysis);
        auditLogService.logUpdate("floor_plan_analysis", analysisId, null, analysis,
            SecurityOperatorContext.currentUsername());

        AsyncTask task = new AsyncTask();
        task.setTaskId(newTaskId);
        task.setTaskType(TASK_TYPE);
        task.setStatus(STATUS_PENDING);
        task.setProgress(0);
        Map<String, Object> inputData = new HashMap<>();
        inputData.put("analysisId", analysisId);
        inputData.put("imageId", analysis.getImageId());
        inputData.put("objectKey", objectKey);
        inputData.put("analysisRevision", reparseRevision.getAnalysisRevision());
        if (StringUtils.hasText(cadObjectKey)) {
            inputData.put("cadObjectKey", cadObjectKey);
            inputData.put("codeNameMode", codeNameMode);
        }
        if (StringUtils.hasText(hint)) {
            inputData.put("hint", hint);
        }
        task.setInputData(floorPlanJson.toJson(inputData));
        task.setCreatedBy(SecurityOperatorContext.currentUsername());
        task.setCreatedAt(now);
        asyncTaskMapper.insert(task);

        floorPlanTaskDispatch.triggerAsyncAnalysis(newTaskId, analysisId, objectKey, hint, cadObjectKey, codeNameMode);
        log.info("户型图分析已重置并重新发起，analysisId={}，newTaskId={}", analysisId, newTaskId);
        return Map.of("taskId", newTaskId);
    }
}
