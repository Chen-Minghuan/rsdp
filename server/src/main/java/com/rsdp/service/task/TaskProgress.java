package com.rsdp.service.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.AsyncTask;
import com.rsdp.mapper.AsyncTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/** 异步任务的状态更新与输入读取。 */
@Slf4j
@RequiredArgsConstructor
final class TaskProgress {

    private final AsyncTaskMapper asyncTaskMapper;
    private final ObjectMapper objectMapper;

    /**
     * 解析审计操作人：异步线程（rsdp-async-*）无 SecurityContext，
     * 取任务创建人（async_task.created_by）作为审计操作人；取不到按 "system"。
     *
     * @param task 任务记录（入口一次性读取，可为 null）
     * @return 审计操作人
     */
    static String resolveTaskOperator(AsyncTask task) {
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
    AsyncTask loadTaskQuietly(String taskId) {
        try {
            return asyncTaskMapper.selectById(taskId);
        } catch (Exception e) {
            log.warn("读取任务记录失败，taskId={}", taskId, e);
            return null;
        }
    }

    /**
     * 入口一次性解析任务 input_data（B5）：product_entry 的 source/pageOcr
     * 各标记位共用该解析结果，避免每个判断各自 selectById + JSON 解析。
     *
     * @param task 任务记录（可为 null）
     * @return input_data 根节点；无内容或解析失败为 null（调用方按标记缺失处理）
     */
    com.fasterxml.jackson.databind.JsonNode parseInputDataRoot(AsyncTask task) {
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

    void safeUpdateTaskStatus(String taskId, String status, int progress, String resultData, String errorMessage) {
        try {
            updateTaskStatus(taskId, status, progress, resultData, errorMessage);
        } catch (Exception ex) {
            log.error("更新任务状态异常，taskId={}", taskId, ex);
        }
    }

    void updateTaskStatus(String taskId, String status, int progress, String resultData, String errorMessage) {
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

    static boolean isTerminalStatus(String status) {
        return "done".equals(status) || "failed".equals(status) || "partial_success".equals(status);
    }
}
