package com.rsdp.service.floorplan;

import com.rsdp.service.task.AsyncTaskProcessor;

import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_CAD;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_MANUAL;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_VISION;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_ANALYZING;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_FAILED;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_PENDING;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanRoomMapper;
import com.rsdp.service.storage.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanTaskDispatch {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final FloorPlanRoomMapper roomMapper;
    private final AsyncTaskMapper asyncTaskMapper;
    private final StorageService storageService;
    private final AsyncTaskProcessor asyncTaskProcessor;
    private final ObjectMapper objectMapper;

    /**
     * 以 task 状态为准同步校正 analysis 状态（v3.0 §4.5）：
     * 仅对非终态（pending/analyzing）生效，task=failed → analysis=failed + error_message 透传。
     */
    void syncStatusFromTask(FloorPlanAnalysis analysis) {
        if (!STATUS_PENDING.equals(analysis.getStatus()) && !STATUS_ANALYZING.equals(analysis.getStatus())) {
            return;
        }
        if (!StringUtils.hasText(analysis.getTaskId())) {
            return;
        }
        AsyncTask task = asyncTaskMapper.selectById(analysis.getTaskId());
        if (task != null && STATUS_FAILED.equals(task.getStatus())) {
            analysis.setStatus(STATUS_FAILED);
            analysis.setErrorMessage(task.getErrorMessage());
            analysis.setUpdatedAt(LocalDateTime.now());
            analysisMapper.updateById(analysis);
            log.info("户型图分析状态按任务状态校正为 failed，analysisId={}", analysis.getAnalysisId());
        }
    }

    /**
     * 按 analysisId 批量聚合未软删空间数与几何来源（列表页避免 N+1，一次查询同时产出两项）。
     *
     * <p>V20 Revision 化：只统计各分析展示 Revision（working ?? active ?? latest ?? 1）的房间，
     * 与详情默认装配口径一致；房间 analysis_revision 为 null 按 1 处理（历史数据）。</p>
     *
     * <p>几何来源（V14 列表契约）：展示 Revision 下任一空间为 cad_geometry 则 cad_geometry，
     * 否则有空间即 ai_vision；无空间则不写入 geometrySourceMap（列表项为 null）。</p>
     *
     * @param records           页内分析批次记录
     * @param roomCountMap      输出：analysisId → 空间数
     * @param geometrySourceMap 输出：analysisId → 几何来源
     */
    void batchRoomStats(List<FloorPlanAnalysis> records, Map<String, Long> roomCountMap,
                                Map<String, String> geometrySourceMap) {
        if (records.isEmpty()) {
            return;
        }
        Map<String, Integer> displayRevisionMap = new HashMap<>();
        for (FloorPlanAnalysis analysis : records) {
            displayRevisionMap.put(analysis.getAnalysisId(),
                analysis.getWorkingAnalysisRevision() != null ? analysis.getWorkingAnalysisRevision()
                    : analysis.getActiveAnalysisRevision() != null ? analysis.getActiveAnalysisRevision()
                    : analysis.getLatestAnalysisRevision() != null ? analysis.getLatestAnalysisRevision() : 1);
        }
        List<FloorPlanRoom> rooms = roomMapper.selectList(new QueryWrapper<FloorPlanRoom>()
            .select("analysis_id", "analysis_revision", "geometry_source")
            .in("analysis_id", displayRevisionMap.keySet()));
        for (FloorPlanRoom room : rooms) {
            Integer roomRevision = room.getAnalysisRevision() != null ? room.getAnalysisRevision() : 1;
            if (!roomRevision.equals(displayRevisionMap.get(room.getAnalysisId()))) {
                continue;
            }
            roomCountMap.merge(room.getAnalysisId(), 1L, Long::sum);
            if (GEOMETRY_SOURCE_CAD.equals(room.getGeometrySource())) {
                geometrySourceMap.put(room.getAnalysisId(), GEOMETRY_SOURCE_CAD);
            } else if (GEOMETRY_SOURCE_MANUAL.equals(room.getGeometrySource())
                && !GEOMETRY_SOURCE_CAD.equals(geometrySourceMap.get(room.getAnalysisId()))) {
                geometrySourceMap.put(room.getAnalysisId(), GEOMETRY_SOURCE_MANUAL);
            } else {
                geometrySourceMap.putIfAbsent(room.getAnalysisId(), GEOMETRY_SOURCE_VISION);
            }
        }
    }

    /**
     * 从上一轮任务的 input_data 中提取用户补充说明（hint），供重试沿用；无则返回 null。
     */
    String extractHintFromTask(String taskId) {
        return extractTaskInputField(taskId, "hint");
    }

    /**
     * 从上一轮任务的 input_data 中提取指定字段（文本/布尔/数值均按字符串返回），
     * 供重试沿用（hint、cadObjectKey、codeNameMode）；无则返回 null。
     *
     * @param taskId 上一轮任务 ID
     * @param field  input_data 字段名
     * @return 字段值字符串，缺失/解析失败返回 null
     */
    String extractTaskInputField(String taskId, String field) {
        if (!StringUtils.hasText(taskId)) {
            return null;
        }
        try {
            AsyncTask oldTask = asyncTaskMapper.selectById(taskId);
            if (oldTask == null || !StringUtils.hasText(oldTask.getInputData())) {
                return null;
            }
            JsonNode node = objectMapper.readTree(oldTask.getInputData()).get(field);
            return node != null && (node.isTextual() || node.isBoolean() || node.isNumber())
                && StringUtils.hasText(node.asText())
                ? node.asText() : null;
        } catch (Exception e) {
            log.warn("解析上一轮任务 input_data 字段失败，按无该字段处理，taskId={}，field={}", taskId, field, e);
            return null;
        }
    }

    /**
     * 事务提交后触发异步分析（与 ProductService.triggerAsyncProcess 同模式）；
     * 无活动事务时（如单元测试）直接调用。
     */
    void triggerAsyncAnalysis(String taskId, String analysisId, String objectKey, String hint) {
        triggerAsyncAnalysis(taskId, analysisId, objectKey, hint, null, false);
    }

    /**
     * 事务提交后触发异步分析（重载，CAD 户型导入增强·双文件通道）：
     * cadObjectKey 非空时走 6 参 {@link AsyncTaskProcessor#processFloorPlanAnalysis}
     * （CAD 通道 + 可选代号模式），否则走既有 4 参形态（视觉/单文件 CAD 行为零变化）。
     */
    void triggerAsyncAnalysis(String taskId, String analysisId, String objectKey, String hint,
                                      String cadObjectKey, boolean codeNameMode) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invokeFloorPlanProcessor(taskId, analysisId, objectKey, hint, cadObjectKey, codeNameMode);
                }
            });
        } else {
            invokeFloorPlanProcessor(taskId, analysisId, objectKey, hint, cadObjectKey, codeNameMode);
        }
    }

    /** 按是否携带 CAD 对象键分派异步处理器重载（保持单文件通道调用形态不变）。 */
    private void invokeFloorPlanProcessor(String taskId, String analysisId, String objectKey, String hint,
                                          String cadObjectKey, boolean codeNameMode) {
        if (StringUtils.hasText(cadObjectKey)) {
            asyncTaskProcessor.processFloorPlanAnalysis(
                taskId, analysisId, objectKey, hint, cadObjectKey, codeNameMode);
        } else {
            asyncTaskProcessor.processFloorPlanAnalysis(taskId, analysisId, objectKey, hint);
        }
    }

    /**
     * 注册事务回滚清理：事务回滚时删除已写入存储的户型图，避免孤儿文件。
     */
    void registerStorageRollbackCleanup(String objectKey) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    storageService.delete(objectKey);
                } catch (IOException e) {
                    log.warn("事务回滚后清理户型图失败: {}", objectKey, e);
                }
            }
        });
    }
}
