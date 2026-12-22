package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiImportSubmitResult;
import com.rsdp.dto.response.ExcelAiImportStatusResponse;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ExcelImportAttempt;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;

class ExcelAiImportServiceTest extends ExcelAiImportScenario {

    @Test
    void getStatus_shouldReturnBatchStatus() {
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-TEST");
        batch.setFileName("test.xlsx");
        batch.setStatus("done");
        batch.setTotalRows(10);
        batch.setSuccessCount(9);
        batch.setFailedCount(1);
        batch.setFailures("[]");

        when(batchMapper.selectById("BATCH-TEST")).thenReturn(batch);

        ExcelAiImportStatusResponse response = excelAiImportService.getStatus("BATCH-TEST");

        assertEquals("BATCH-TEST", response.getBatchId());
        assertEquals(10, response.getTotalRows());
        assertEquals(9, response.getSuccessCount());
        assertEquals(1, response.getFailedCount());
    }

    @Test
    void confirmAndImport_shouldRejectWhenBatchClaimFails() {
        // P1-6：原子抢占失败（并发导入或已完成）→ 业务异常，不进入行处理
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("importing");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);
        when(batchMapper.claimForImport("BATCH-X")).thenReturn(0);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("正在导入中"), "异常信息: " + e.getMessage());
        verify(excelImportRowService, never()).initRow(anyString(), anyInt(), anyString(), anyMap(), any());
    }

    @Test
    void getAccessibleBatch_shouldEnforceOwnership() {
        // P1-12：批次归属校验——本人或平台 ADMIN 放行，其他用户 ForbiddenException
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("B1");
        batch.setCreatedBy("user-1");
        when(batchMapper.selectById("B1")).thenReturn(batch);

        try (var mocked = mockStatic(SecurityOperatorContext.class)) {
            mocked.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(false);
            mocked.when(SecurityOperatorContext::currentUserId).thenReturn("user-2");
            assertThrows(ForbiddenException.class, () -> excelAiImportService.getAccessibleBatch("B1"));

            mocked.when(SecurityOperatorContext::currentUserId).thenReturn("user-1");
            assertSame(batch, excelAiImportService.getAccessibleBatch("B1"));

            mocked.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(true);
            mocked.when(SecurityOperatorContext::currentUserId).thenReturn("user-2");
            assertSame(batch, excelAiImportService.getAccessibleBatch("B1"));
        }

        assertThrows(BusinessException.class, () -> excelAiImportService.getAccessibleBatch("B-MISSING"));
    }

    @org.junit.jupiter.api.Test
    void applyAttemptOutcomeToResult_shouldKeepRowIssuesAndMergeItemFailures() throws Exception {
        // 空心成功修复（2026-11-05）：行级问题（报价失败等 rowIssues）不再被 Attempt 聚合丢弃；
        // AttemptItem 行级失败按 行号+原因 去重并入，失败计数不被问题明细撑大

        com.rsdp.dto.response.ExcelAiImportResult result = new com.rsdp.dto.response.ExcelAiImportResult();
        result.setSuccessCount(100);
        result.setFailedCount(2);
        result.setFailures(new java.util.ArrayList<>(java.util.List.of(
            new com.rsdp.dto.response.ExcelAiImportFailure(0, "图片提取失败：部分图片未提取"),
            new com.rsdp.dto.response.ExcelAiImportFailure(5, "产品等级未提供，报价按工厂主等级 A 兜底"))));
        ExcelImportAttempt attempt = new ExcelImportAttempt();
        attempt.setAttemptId("ATT-1");
        attempt.setResultSummary("{\"rowsSucceeded\":100,\"rowsFailed\":2,\"rowsSkipped\":0}");
        when(attemptService.aggregateItemFailures("ATT-1")).thenReturn(java.util.List.of(
            new com.rsdp.dto.response.ExcelAiImportFailure(5, "产品等级未提供，报价按工厂主等级 A 兜底"),
            new com.rsdp.dto.response.ExcelAiImportFailure(7, "校验失败: 品类码不存在")));

        excelImportRun.applyAttemptOutcomeToResult(attempt, result);

        assertEquals(2, result.getFailedCount(), "失败计数维持 Attempt 权威口径");
        assertEquals(3, result.getFailures().size(), "批次级问题+行级问题+去重后的行级失败");
        assertTrue(result.getFailures().stream().anyMatch(f -> f.getReason().contains("工厂主等级")),
            "行级报价问题必须保留在失败明细里");
    }

    @Test
    void confirmAndImport_shouldNotClaimBatchWhenMappingEmpty() {
        // P1-1：映射为空属于可在抢占前完成的前置校验，不应把批次推进 importing
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of());

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("字段映射不能为空"), "异常信息: " + e.getMessage());
        verify(batchMapper, never()).claimForImport(anyString());
        verify(batchMapper, never()).resetToPending(anyString());
    }

    @Test
    void confirmAndImport_shouldResetBatchToPendingWhenTaskCreationFails() {
        // P1-1 + 3.2：抢占成功后建异步任务异常 → 批次复位 pending，用户可重试
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);
        when(asyncTaskMapper.insert(any(AsyncTask.class))).thenThrow(new RuntimeException("DB 故障"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        RuntimeException e = assertThrows(RuntimeException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("DB 故障"), "异常信息: " + e.getMessage());
        verify(batchMapper, times(1)).resetToPending("BATCH-X");
    }

    @Test
    void confirmAndImport_shouldNotMaskOriginalErrorWhenResetFails() {
        // P1-1：复位本身失败时只记日志，不掩盖原始异常
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);
        when(asyncTaskMapper.insert(any(AsyncTask.class))).thenThrow(new RuntimeException("DB 故障"));
        when(batchMapper.resetToPending("BATCH-X")).thenThrow(new RuntimeException("db down"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        RuntimeException e = assertThrows(RuntimeException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("DB 故障"), "异常信息: " + e.getMessage());
    }

    @Test
    void confirmAndImport_shouldReturnImmediatelyAndDispatchAsyncTask() {
        // 3.2：confirm 立即返回受理状态（batchId/taskId/importing），建 excel_import 任务并投递，
        // 不触发行循环（previewRows 为坏 JSON，若同步执行会立即失败）
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        batch.setPreviewRows("not-a-json");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        ExcelAiImportSubmitResult submit = excelAiImportService.confirmAndImport(request);

        assertEquals("BATCH-X", submit.getBatchId());
        assertNotNull(submit.getTaskId());
        assertEquals("importing", submit.getStatus());
        // 建任务：task_type=excel_import，input_data 携带 batchId 与确认后的请求
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).insert(taskCaptor.capture());
        assertEquals("excel_import", taskCaptor.getValue().getTaskType());
        assertEquals("pending", taskCaptor.getValue().getStatus());
        assertTrue(taskCaptor.getValue().getInputData().contains("BATCH-X"), "inputData: "
            + taskCaptor.getValue().getInputData());
        assertTrue(taskCaptor.getValue().getInputData().contains("\"request\""), "inputData: "
            + taskCaptor.getValue().getInputData());
        // 无活动事务时直接投递
        verify(asyncTaskProcessor).processExcelImport(submit.getTaskId(), "BATCH-X");
        // 未触发行循环/数据预处理
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
    }

    @Test
    void confirmAndImport_shouldRestoreBatchWhenDispatchRejected() {
        // 3.2：投递被线程池拒绝（AbortPolicy）→ 任务置 failed + 批次复位 pending + 抛业务异常
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);
        doThrow(new org.springframework.core.task.TaskRejectedException("pool full", null))
            .when(asyncTaskProcessor).processExcelImport(anyString(), eq("BATCH-X"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("投递被拒绝"), "异常信息: " + e.getMessage());
        verify(batchMapper, times(1)).resetToPending("BATCH-X");
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).updateById(taskCaptor.capture());
        assertEquals("failed", taskCaptor.getValue().getStatus());
    }

    @Test
    void executeImport_shouldMarkBatchFailedOnFatalError() throws Exception {
        // 3.2：异步执行致命失败（对齐 processDocumentImport 终态口径）→ 批次 failed +
        // 失败原因写入批次失败明细；异常继续抛出由 AsyncTaskProcessor 对齐任务状态
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("importing");
        batch.setPreviewRows("not-a-json");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));
        AsyncTask task = new AsyncTask();
        task.setTaskId("TASK-X");
        task.setTaskType("excel_import");
        task.setInputData(objectMapper.writeValueAsString(Map.of("batchId", "BATCH-X", "request", request)));
        when(asyncTaskMapper.selectById("TASK-X")).thenReturn(task);

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.executeImport("TASK-X", "BATCH-X"));
        assertTrue(e.getMessage().contains("读取批次原始数据失败"), "异常信息: " + e.getMessage());

        ArgumentCaptor<ExcelImportBatch> batchCaptor = ArgumentCaptor.forClass(ExcelImportBatch.class);
        verify(batchMapper).updateById(batchCaptor.capture());
        assertEquals("failed", batchCaptor.getValue().getStatus());
        assertTrue(batchCaptor.getValue().getFailures().contains("读取批次原始数据失败"),
            "failures: " + batchCaptor.getValue().getFailures());
    }

    @Test
    void executeImport_shouldRejectWhenTaskInputMissing() {
        // 3.2：任务不存在或无 input_data → 业务异常（由处理器落任务 failed）
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("importing");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.executeImport("TASK-MISSING", "BATCH-X"));
        assertTrue(e.getMessage().contains("导入任务不存在"), "异常信息: " + e.getMessage());
    }

    @Test
    void executeImport_shouldRefreshBatchHeartbeatDuringRowLoop() throws IOException {
        // 3.2：行循环逐行刷新批次 updated_at 心跳，防止长导入被 reapStaleImporting 误收割
        ExcelAiMappingRequest request = prepareSingleRowImportViaPreview();
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenAnswer(inv -> {
            RspuMaster rspu = inv.getArgument(0);
            rspu.setRspuId("RSPU-TEST");
            return 1;
        });
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("RSPU-TEST-V001");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(batchMapper, atLeastOnce()).touchImporting(request.getBatchId());
    }

    @Test
    void confirmAndImport_shouldInitRowWithPhysicalRowNumber() throws IOException {
        // P2-4：行级记录 excel_row_number 使用物理行号，与失败明细口径一致
        byte[] excelBytes = createExcelWithPriceParentSpan();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");

        ExcelImportBatch savedBatch = new ExcelImportBatch();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            savedBatch.setBatchId(batch.getBatchId());
            savedBatch.setStoragePath(batch.getStoragePath());
            savedBatch.setStatus(batch.getStatus());
            savedBatch.setPreviewRows(batch.getPreviewRows());
            savedBatch.setColumnMapping(batch.getColumnMapping());
            savedBatch.setPriceColumns(batch.getPriceColumns());
            savedBatch.setTotalRows(batch.getTotalRows());
            return 1;
        });

        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithPriceParentSpan()));
        stubCommonDicts();

        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        // 双行表头场景数据行物理行号为 2（0-based），initRow 应收到展示口径 3
        verify(excelImportRowService).initRow(anyString(), eq(3), eq("product"), anyMap(), any(), anyMap(), any());
    }

    @Test
    void getAccessibleBatch_shouldRestrictLegacyBatchToAdmin() {
        // P2-7：createdBy 为 null 的历史批次仅 ADMIN 可访问
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("B-LEGACY");
        batch.setCreatedBy(null);
        when(batchMapper.selectById("B-LEGACY")).thenReturn(batch);

        try (var mocked = mockStatic(SecurityOperatorContext.class)) {
            mocked.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(false);
            mocked.when(SecurityOperatorContext::currentUserId).thenReturn("user-1");
            assertThrows(ForbiddenException.class, () -> excelAiImportService.getAccessibleBatch("B-LEGACY"));

            mocked.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(true);
            assertSame(batch, excelAiImportService.getAccessibleBatch("B-LEGACY"));
        }
    }

    @Test
    void getStatus_shouldAggregateTasksAndSkippedCountFromRows() {
        // P2-15：状态接口从行级记录聚合 tasks 配对列表与 skippedCount
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-TEST");
        batch.setFileName("test.xlsx");
        batch.setStatus("done");
        batch.setTotalRows(3);
        batch.setSuccessCount(2);
        batch.setFailedCount(0);
        batch.setFailures("[]");
        when(batchMapper.selectById("BATCH-TEST")).thenReturn(batch);

        com.rsdp.entity.ExcelImportRow row1 = new com.rsdp.entity.ExcelImportRow();
        row1.setStatus("success");
        row1.setAiTaskId("TASK-1");
        row1.setGeneratedRspuId("RSPU-1");
        com.rsdp.entity.ExcelImportRow row2 = new com.rsdp.entity.ExcelImportRow();
        row2.setStatus("skipped");
        com.rsdp.entity.ExcelImportRow row3 = new com.rsdp.entity.ExcelImportRow();
        row3.setStatus("success");
        row3.setGeneratedRspuId("RSPU-1");
        when(excelImportRowService.listByBatch("BATCH-TEST")).thenReturn(List.of(row1, row2, row3));

        ExcelAiImportStatusResponse response = excelAiImportService.getStatus("BATCH-TEST");

        assertEquals(1, response.getTasks().size());
        assertEquals("TASK-1", response.getTasks().get(0).getTaskId());
        assertEquals("RSPU-1", response.getTasks().get(0).getRspuId());
        assertEquals(1, response.getSkippedCount());
    }

    @Test
    void confirmAndImport_shouldReclaimDoneBatchForUpdateImport() throws IOException {
        // done 批次「以更新模式重新导入」：允许重新 claim，旧行级记录整体清理，结果字段由 SQL 重置
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-DONE");
        batch.setFileName("test.xlsx");
        batch.setStoragePath("excel-imports/BATCH-DONE.xlsx");
        batch.setStatus("done");
        batch.setSuccessCount(1);
        batch.setFailedCount(0);
        batch.setPreviewRows("[{\"品类\":\"FS\",\"名称\":\"休闲椅A\"}]");
        batch.setPriceColumns("[]");
        when(batchMapper.selectById("BATCH-DONE")).thenReturn(batch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCodeAndName()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-DONE");
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(batchMapper).claimForImport("BATCH-DONE");
        verify(excelImportRowService).deleteByBatch("BATCH-DONE");
        assertEquals("done", batch.getStatus(), "导入完成后批次应回到 done");
    }
}
