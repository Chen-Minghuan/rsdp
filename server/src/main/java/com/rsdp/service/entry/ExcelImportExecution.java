package com.rsdp.service.entry;

import com.rsdp.service.identity.PermissionService;
import com.rsdp.service.identity.UserRoleService;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.service.task.AsyncTaskProcessor;

import static com.rsdp.service.entry.ExcelAiImportService.TASK_TYPE_EXCEL_IMPORT;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportFailure;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ExcelImportAttempt;
import com.rsdp.entity.ExcelImportAttemptItem;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportProductGroup;
import com.rsdp.entity.SysUser;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.security.Permissions;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.SecurityUser;
import com.rsdp.supplychain.policy.ImportPolicy;
import com.rsdp.supplychain.policy.ImportPolicyMaterializer;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 创建并投递批次任务，管理导入尝试与操作人上下文。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelImportExecution {

    private final ExcelImportBatchMapper batchMapper;
    private final AsyncTaskMapper asyncTaskMapper;
    private final AsyncTaskProcessor asyncTaskProcessor;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final com.rsdp.mapper.SysUserMapper sysUserMapper;
    private final UserRoleService userRoleService;
    private final PermissionService permissionService;
    private final com.rsdp.security.datascope.DataScopeContext dataScopeContext;
    private final ExcelBatchCodec excelBatchCodec;

    /**
     * 物化请求对应的 Import Policy（§47.1.5：服务端补齐默认值后计算 Hash）。
     */
    static ImportPolicyMaterializer.MaterializedPolicy materializePolicy(ExcelAiMappingRequest request) {
        try {
            return ImportPolicyMaterializer.materialize(ImportPolicy.materialize(
                request.isUpdateIfExists(), request.getAllowWarnings(),
                request.getConflictPolicy(), request.getQuotePolicy(),
                request.getNullValuePolicy(), request.getManualCorrectionPolicy(),
                request.getOverrideReason()));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(400, "Import Policy 非法: " + e.getMessage());
        }
    }

    /**
     * done Attempt 的执行期重放（§50.0/§50.1）：从物化的 result_summary 还原批次结果，
     * 禁止重新执行。
     */
    ExcelAiImportResult replayDoneAttemptResult(ExcelImportAttempt attempt) {
        ExcelAiImportResult result = new ExcelAiImportResult();
        result.setBatchId(attempt.getBatchId());
        try {
            JsonNode summary = objectMapper.readTree(attempt.getResultSummary());
            result.setSuccessCount(summary.path("rowsSucceeded").asInt(0));
            result.setFailedCount(summary.path("rowsFailed").asInt(0));
            result.setSkippedCount(summary.path("rowsSkipped").asInt(0));
        } catch (Exception e) {
            log.warn("解析 done Attempt result_summary 失败: attemptId={}", attempt.getAttemptId(), e);
        }
        return result;
    }

    /**
     * 构建 Attempt 治理上下文（snapshot 路径）：行 → Group 映射、Issue Target 过滤集
     * 与物化 Policy。
     */
    AttemptContext buildAttemptContext(ExcelImportAttempt attempt, String taskId,
                                               ExcelImportPreviewSnapshotService.SnapshotView snapshot) {
        Map<Integer, String> groupIdByRowIndex = new HashMap<>();
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            try {
                JsonNode rows = objectMapper.readTree(group.getNormalizedPayload()).path("rows");
                if (rows.isArray()) {
                    for (JsonNode rowNode : rows) {
                        JsonNode rowIndex = rowNode.get("sourceRowIndex");
                        if (rowIndex != null && rowIndex.isInt()) {
                            groupIdByRowIndex.put(rowIndex.asInt(), group.getGroupId());
                        }
                    }
                }
            } catch (Exception e) {
                throw new BusinessException("Preview Snapshot 负载解析失败: groupId=" + group.getGroupId());
            }
        }
        return new AttemptContext(attempt, taskId,
            ImportPolicyMaterializer.parse(attempt.getPolicyPayload()),
            groupIdByRowIndex);
    }

    /** 异步任务 input_data 还原结果：确认请求 + Attempt ID（P0-F，旧任务为 null）。 */
    record ImportTaskInput(ExcelAiMappingRequest request, String attemptId,
                                   com.fasterxml.jackson.databind.node.ObjectNode actor) {
    }

    /**
     * 从异步任务 input_data 还原 confirm 阶段确认后的映射请求与 Attempt ID。
     *
     * @param taskId 异步任务 ID
     * @return 任务输入
     */
    ImportTaskInput readImportRequest(String taskId) {
        AsyncTask task = asyncTaskMapper.selectById(taskId);
        if (task == null || !StringUtils.hasText(task.getInputData())) {
            throw new BusinessException("导入任务不存在或缺少输入参数: " + taskId);
        }
        try {
            com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(task.getInputData());
            com.fasterxml.jackson.databind.JsonNode requestNode = root.get("request");
            if (requestNode == null || requestNode.isNull()) {
                throw new BusinessException("导入任务缺少映射请求参数: " + taskId);
            }
            com.fasterxml.jackson.databind.JsonNode attemptNode = root.get("attemptId");
            return new ImportTaskInput(
                objectMapper.treeToValue(requestNode, ExcelAiMappingRequest.class),
                attemptNode != null && attemptNode.isTextual() ? attemptNode.asText() : null,
                root.get("actor") instanceof com.fasterxml.jackson.databind.node.ObjectNode actor ? actor : null);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("解析导入任务参数失败，taskId={}", taskId, e);
            throw new BusinessException("解析导入任务参数失败: " + taskId);
        }
    }

    /**
     * 创建批次导入异步任务（task_type=excel_import）：input_data 携带批次号与确认后的请求。
     *
     * @param batch   导入批次（已抢占为 importing）
     * @param request 已清洗映射的确认请求
     * @return 任务 ID
     */
    String createExcelImportTask(ExcelImportBatch batch, ExcelAiMappingRequest request,
                                         String attemptId, String actorId) {
        String taskId = IdGenerator.taskId();
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setTaskType(TASK_TYPE_EXCEL_IMPORT);
        task.setStatus("pending");
        task.setProgress(0);
        // P0-F（§50.3 副作用幂等键）：Attempt 治理任务携带 excel-import-attempt:<attemptId>
        // 幂等键；同一 Attempt 重试/恢复命中既有任务行时复位复用或返回既有任务，不重复建行
        if (attemptId != null) {
            task.setIdempotencyKey("excel-import-attempt:" + attemptId);
        }
        String inputData;
        try {
            Map<String, Object> input = new HashMap<>();
            input.put("batchId", batch.getBatchId());
            input.put("request", request);
            input.put("actor", ProductEntrySource.actor(objectMapper, sysUserMapper, actorId));
            if (attemptId != null) {
                input.put("attemptId", attemptId);
            }
            inputData = objectMapper.writeValueAsString(input);
            task.setInputData(inputData);
        } catch (Exception e) {
            throw new BusinessException("序列化导入任务参数失败: " + e.getMessage());
        }
        task.setCreatedBy(SecurityOperatorContext.currentUsername());
        task.setCreatedAt(LocalDateTime.now());
        try {
            asyncTaskMapper.insert(task);
        } catch (DuplicateKeyException e) {
            if (attemptId == null) {
                throw e;
            }
            // §50.3：同一 Attempt 重复 enqueue → 返回/复位既有任务
            AsyncTask existing = asyncTaskMapper.selectByIdempotencyKey(
                TASK_TYPE_EXCEL_IMPORT, task.getIdempotencyKey());
            if (existing == null) {
                throw e;
            }
            if ("failed".equals(existing.getStatus())) {
                asyncTaskMapper.resetFailedForRetry(existing.getTaskId(),
                    StringUtils.hasText(existing.getInputData()) ? existing.getInputData() : inputData);
            }
            log.info("复用既有导入任务（幂等键命中）: attemptId={}, taskId={}, status={}",
                attemptId, existing.getTaskId(), existing.getStatus());
            return existing.getTaskId();
        }
        return taskId;
    }

    /**
     * 事务提交后投递批次导入任务；无活动事务时直接投递（对齐 {@link ExcelImageTasks#triggerAsyncProcess} 模式）。
     */
    void triggerExcelImport(String taskId, ExcelImportBatch batch, BatchResultSnapshot previousResult) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchExcelImportSafely(taskId, batch, previousResult);
                }
            });
        } else {
            dispatchExcelImportSafely(taskId, batch, previousResult);
        }
    }

    /**
     * 投递批次导入任务。线程池队列满（AbortPolicy）时把任务立即标记为 failed 并复位批次
     * （沿用快照恢复，done 批次不丢历史结果），避免批次永久卡死 importing。
     */
    private void dispatchExcelImportSafely(String taskId, ExcelImportBatch batch, BatchResultSnapshot previousResult) {
        try {
            asyncTaskProcessor.processExcelImport(taskId, batch.getBatchId());
        } catch (org.springframework.core.task.TaskRejectedException e) {
            log.error("批次导入任务投递被拒绝（线程池已满），taskId={}，batchId={}", taskId, batch.getBatchId(), e);
            try {
                AsyncTask rejected = new AsyncTask();
                rejected.setTaskId(taskId);
                rejected.setStatus("failed");
                rejected.setProgress(100);
                rejected.setErrorMessage("系统繁忙，任务投递被拒绝，请稍后重试");
                rejected.setCompletedAt(LocalDateTime.now());
                asyncTaskMapper.updateById(rejected);
            } catch (Exception ex) {
                log.error("标记被拒绝任务失败，taskId={}", taskId, ex);
            }
            restoreBatchQuietly(batch, previousResult);
            throw new BusinessException("系统繁忙，导入任务投递被拒绝，请稍后重试");
        }
    }

    /**
     * 异步执行致命失败时把批次置 failed：失败原因写入批次失败明细（行号 0 = 批次级），
     * 前端批次轮询可见；批次可重新 confirm 重试。本方法自身容错，不掩盖原始异常。
     *
     * @param batch 导入批次
     * @param error 致命异常
     */
    void markImportFailed(ExcelImportBatch batch, Throwable error) {
        try {
            String message = "导入执行失败: " + error.getMessage();
            batch.setStatus("failed");
            batch.setFailures(excelBatchCodec.toJson(List.of(new ExcelAiImportFailure(0, message))));
            batch.setProcessedAt(LocalDateTime.now());
            batch.setUpdatedAt(LocalDateTime.now());
            batchMapper.updateById(batch);
            // 批次状态机审计（P3-8）：importing → failed 记一条状态变更
            auditLogService.logUpdate("excel_import_batch", batch.getBatchId(),
                Map.of("status", "importing"), Map.of("status", "failed"),
                SecurityOperatorContext.currentUsername());
        } catch (Exception markError) {
            log.error("标记导入批次失败状态异常，batchId={}", batch.getBatchId(), markError);
        }
    }

    /**
     * 在异步线程按批次创建人重建 SecurityContext（操作人身份），
     * 使行内数据权限分流与审计操作人和 confirm 请求线程口径一致。
     *
     * @param batch 导入批次（createdBy 为 sys_user.user_id）
     * @return 重建前的 Authentication（通常为 null），用于执行后还原
     */
    void installBatchOperatorContext(ExcelImportBatch batch, String userId, boolean strict) {
        try {
            if (!StringUtils.hasText(userId)) {
                return;
            }
            SysUser user = sysUserMapper.selectById(userId);
            if (user == null || !StringUtils.hasText(user.getUsername())) {
                if (strict) {
                    throw new com.rsdp.exception.ForbiddenException("录入账号已不存在");
                }
                return;
            }
            List<SimpleGrantedAuthority> authorities = new ArrayList<>();
            for (String roleCode : userRoleService.getRoleCodesByUsername(user.getUsername())) {
                authorities.add(new SimpleGrantedAuthority("ROLE_" + roleCode));
            }
            for (String permission : permissionService.getPermissionsByUserId(userId)) {
                authorities.add(new SimpleGrantedAuthority(permission));
            }
            if (strict && (!"active".equals(user.getStatus())
                || authorities.stream().noneMatch(authority -> Permissions.PRODUCT_IMPORT.equals(authority.getAuthority())))) {
                throw new com.rsdp.exception.ForbiddenException("录入账号已停用或没有商品导入权限");
            }
            SecurityUser securityUser = new SecurityUser(user.getUserId(), user.getUsername(),
                user.getPasswordHash() != null ? user.getPasswordHash() : "", authorities);
            SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(securityUser, null, authorities));
        } catch (Exception e) {
            if (strict) {
                throw e;
            }
            // 上下文重建失败不阻断导入：降级为匿名执行（审计操作人降级、数据权限按最严口径）
            log.warn("重建导入批次操作人上下文失败，按匿名身份执行，batchId={}", batch.getBatchId(), e);
        }
    }

    /**
     * 还原异步线程的 SecurityContext 并清理数据范围缓存，防止执行器线程复用泄漏身份。
     */
    void clearBatchOperatorContext(Authentication previous) {
        try {
            if (previous != null) {
                SecurityContextHolder.getContext().setAuthentication(previous);
            } else {
                SecurityContextHolder.clearContext();
            }
        } finally {
            dataScopeContext.clearCache();
        }
    }

    /** 上一轮导入结果快照（抢占前捕获，失败复位时恢复）。 */
    record BatchResultSnapshot(String status, Integer successCount, Integer failedCount,
                                       String failures, java.time.LocalDateTime processedAt) {
    }

    /**
     * 导入主流程异常时恢复批次状态：done 批次恢复历史结果（状态/计数/失败明细/完成时间），
     * 其余复位为 pending。恢复失败只记日志，不再抛出。
     *
     * @param batch    导入批次
     * @param previous 抢占前的结果快照
     */
    void restoreBatchQuietly(ExcelImportBatch batch, BatchResultSnapshot previous) {
        try {
            if ("done".equals(previous.status())) {
                batchMapper.restoreBatchResult(batch.getBatchId(), previous.successCount(),
                    previous.failedCount(), previous.failures(), previous.processedAt());
                batch.setStatus("done");
            } else {
                batchMapper.resetToPending(batch.getBatchId());
                batch.setStatus("pending");
            }
            // 批次状态机审计（P3-8）：导入异常复位记一条状态变更（importing → 恢复后状态）
            auditLogService.logUpdate("excel_import_batch", batch.getBatchId(),
                Map.of("status", "importing"), Map.of("status", batch.getStatus()),
                SecurityOperatorContext.currentUsername());
        } catch (Exception restoreError) {
            log.error("恢复导入批次状态失败，batchId={}", batch.getBatchId(), restoreError);
        }
    }

    static void applyBatchFactoryInfo(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        batch.setFactoryCode(request.getDefaultFactoryCode());
        batch.setShippingWarehouseId(request.getShippingWarehouseId());
        batch.setShippingFrom(request.getDefaultShippingFrom());
        batch.setDefaultLeadTimeDays(request.getDefaultLeadTimeDays());
        batch.setDefaultMoq(request.getDefaultMoq());
        batch.setCategoryHint(request.getCategoryHint());
        batch.setImportNote(request.getImportNote());
    }

    /**
     * 异常文案兜底（A12）：message 为 null 时回退异常类名，避免 "系统异常: null" 这类不可读文案。
     *
     * @param e 异常
     * @return 用户可读的错误文案
     */
    static String safeErrorMessage(Throwable e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    /**
     * P0-F Attempt 治理上下文（§48-§50，snapshot 路径）：Attempt + 物化 Policy +
     * 行 → Group 映射。
     */
    record AttemptContext(ExcelImportAttempt attempt, String taskId,
                                  com.rsdp.supplychain.policy.ImportPolicy policy,
                                  Map<Integer, String> groupIdByRowIndex) {
    }

    /**
     * P0-F 行级 Attempt 上下文：当前行所属 AttemptItem 与组末行标记
     * （领域写入与 AttemptItem 终态同事务，§31/§50.2）。
     */
    record AttemptRowContext(String attemptId, String groupId, ExcelImportAttemptItem item,
                                     boolean lastRowOfGroup,
                                     com.rsdp.supplychain.policy.ImportPolicy policy,
                                     String leaseOwner) {
    }
}
