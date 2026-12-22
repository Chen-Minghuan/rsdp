package com.rsdp.service.ai;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.AsyncTask;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;

/** Tracks a bounded, cursor-based pass through the catalog in the existing task table. */
@Slf4j
@Service
@RequiredArgsConstructor
public class VectorRebuildService {

    private static final String TASK_TYPE = "vector_rebuild";
    private static final int DEFAULT_BATCH_SIZE = 500;
    private static final int MAX_BATCH_SIZE = 1000;
    // Keep progress updates well inside the reaper timeout even when individual requests time out.
    private static final int PROGRESS_BATCH_SIZE = 10;

    private final AsyncTaskMapper asyncTaskMapper;
    private final VectorBackfillService vectorBackfillService;
    private final ObjectMapper objectMapper;

    /** Persists a rebuild task before dispatch and returns its polling ID. */
    public String submitRebuildTask(int batchSize, String createdBy) {
        AsyncTask task = new AsyncTask();
        task.setTaskId(IdGenerator.taskId());
        task.setTaskType(TASK_TYPE);
        task.setStatus("pending");
        task.setProgress(0);
        task.setInputData(objectMapper.createObjectNode().put("batchSize", normalizeBatchSize(batchSize)).toString());
        task.setCreatedBy(createdBy);
        task.setCreatedAt(LocalDateTime.now());
        asyncTaskMapper.insert(task);
        return task.getTaskId();
    }

    /** Records an executor rejection so the caller can inspect the task and retry. */
    public void rejectRebuildTask(String taskId) {
        updateStatus(taskId, "pending", "failed", 100, null, "向量重建任务未能投递，请重试");
    }

    /** Claims the task once and processes each eligible image at most once in this pass. */
    public void executeRebuildTask(String taskId) {
        AsyncTask task = asyncTaskMapper.selectById(taskId);
        if (task == null || !TASK_TYPE.equals(task.getTaskType())
            || asyncTaskMapper.claimPendingTask(taskId) == 0) {
            return;
        }
        try {
            int limit = Math.min(resolveBatchSize(task), PROGRESS_BATCH_SIZE);
            int scannedPages = 0;
            int totalSuccess = 0;
            int totalFailed = 0;
            String cursor = null;
            if (!updateStatus(taskId, "processing", "processing", 10, resultData(0, 0, 0), null)) {
                return;
            }
            do {
                var page = vectorBackfillService.indexBatch(cursor, limit);
                cursor = page.nextImageId();
                scannedPages++;
                totalSuccess += page.counts().successCount();
                totalFailed += page.counts().failedCount();
                if (cursor != null && !updateStatus(taskId, "processing", "processing",
                        Math.min(95, 10 + scannedPages * 5), resultData(scannedPages, totalSuccess, totalFailed), null)) {
                    return;
                }
            } while (cursor != null);

            String status = totalFailed > 0 ? "partial_success" : "done";
            String error = totalFailed > 0 ? totalFailed + " 张图片编码失败，可重跑补齐" : null;
            updateStatus(taskId, "processing", status, 100, resultData(scannedPages, totalSuccess, totalFailed), error);
        } catch (Exception e) {
            log.error("向量重建任务执行失败，taskId={}", taskId, e);
            updateStatus(taskId, "processing", "failed", 100, null, "向量重建任务执行失败，请重试");
        }
    }

    private int normalizeBatchSize(int batchSize) {
        return batchSize <= 0 ? DEFAULT_BATCH_SIZE : Math.min(batchSize, MAX_BATCH_SIZE);
    }

    private int resolveBatchSize(AsyncTask task) {
        try {
            return normalizeBatchSize(objectMapper.readTree(task.getInputData()).path("batchSize").asInt(DEFAULT_BATCH_SIZE));
        } catch (Exception e) {
            log.warn("无法读取向量重建任务的批次大小，使用默认值，taskId={}", task.getTaskId());
            return DEFAULT_BATCH_SIZE;
        }
    }

    private String resultData(int scannedPages, int totalSuccess, int totalFailed) {
        return objectMapper.createObjectNode()
            .put("scannedPages", scannedPages)
            .put("totalSuccess", totalSuccess)
            .put("totalFailed", totalFailed)
            .put("heartbeatAt", Instant.now().toString())
            .toString();
    }

    private boolean updateStatus(String taskId, String expected, String status, int progress, String result, String error) {
        AsyncTask update = new AsyncTask();
        update.setStatus(status);
        update.setProgress(progress);
        update.setResultData(result);
        update.setErrorMessage(error);
        if (progress == 100) {
            update.setCompletedAt(LocalDateTime.now());
        }
        return asyncTaskMapper.update(update, Wrappers.<AsyncTask>lambdaUpdate()
            .eq(AsyncTask::getTaskId, taskId)
            .eq(AsyncTask::getStatus, expected)) > 0;
    }
}
