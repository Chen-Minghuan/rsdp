package com.rsdp.service.entry;

import com.rsdp.service.task.AsyncTaskProcessor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.AsyncTask;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelImageTasks {

    private final AsyncTaskMapper asyncTaskMapper;
    private final AsyncTaskProcessor asyncTaskProcessor;
    private final ObjectMapper objectMapper;

    String createAsyncTask(String rspuId, String primaryObjectKey, String originalFilename, int rowIndex) {
        String taskId = IdGenerator.taskId();
        String imageId = primaryObjectKey.substring(primaryObjectKey.lastIndexOf('/') + 1, primaryObjectKey.lastIndexOf('.'));
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setTaskType("product_entry");
        task.setStatus("pending");
        task.setProgress(0);
        try {
            task.setInputData(objectMapper.writeValueAsString(Map.of(
                "rspuId", rspuId,
                "imageId", imageId,
                "objectKey", primaryObjectKey,
                // originalFilename 存真实文件名（A11）；文件名不可得时用行号占位，objectKey 已有独立字段
                "originalFilename", StringUtils.hasText(originalFilename)
                    ? originalFilename : "excel-import-第" + rowIndex + "行",
                // Excel 导入图片为表格内嵌/链接直接提取的成品图，不做 AI 主体裁剪
                "source", "excel_import"
            )));
        } catch (Exception e) {
            log.warn("序列化任务输入失败", e);
        }
        task.setCreatedAt(LocalDateTime.now());
        asyncTaskMapper.insert(task);

        triggerAsyncProcess(taskId, rspuId, imageId, primaryObjectKey);
        return taskId;
    }

    private void triggerAsyncProcess(String taskId, String rspuId, String imageId, String objectKey) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchSafely(taskId, rspuId, imageId, objectKey);
                }
            });
        } else {
            dispatchSafely(taskId, rspuId, imageId, objectKey);
        }
    }

    /**
     * 投递异步任务。线程池队列满（AbortPolicy）时把任务立即标记为 failed，
     * 避免任务永远停留在 pending（收割器 10 分钟兜底前的即时反馈）。
     */
    private void dispatchSafely(String taskId, String rspuId, String imageId, String objectKey) {
        try {
            asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);
        } catch (org.springframework.core.task.TaskRejectedException e) {
            log.error("异步任务投递被拒绝（线程池已满），taskId={}", taskId, e);
            try {
                com.rsdp.entity.AsyncTask rejected = new com.rsdp.entity.AsyncTask();
                rejected.setTaskId(taskId);
                rejected.setStatus("failed");
                rejected.setProgress(100);
                rejected.setErrorMessage("系统繁忙，任务投递被拒绝，请稍后重试");
                rejected.setCompletedAt(LocalDateTime.now());
                asyncTaskMapper.updateById(rejected);
            } catch (Exception ex) {
                log.error("标记被拒绝任务失败，taskId={}", taskId, ex);
            }
        }
    }
}
