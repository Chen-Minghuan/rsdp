package com.rsdp.service.entry;

import com.rsdp.service.system.AuditLogService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiImportSubmitResult;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.entity.ExcelImportAttempt;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.exception.AttemptLeaseLostException;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.exception.PreviewRevisionConflictException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.mapper.FactoryMasterMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.entry.ExcelImportExecution.AttemptContext;
import com.rsdp.service.entry.ExcelImportExecution.BatchResultSnapshot;
import com.rsdp.service.entry.ExcelImportExecution.ImportTaskInput;
import com.rsdp.supplychain.policy.ImportPolicy;
import com.rsdp.supplychain.policy.ImportPolicyMaterializer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 受理、恢复和执行批次导入。事务由 ExcelAiImportService 的公开入口控制。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelImportCoordinator {

    private final ExcelImportBatchMapper batchMapper;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final DataScopeHelper dataScopeHelper;
    private final FactoryMasterMapper factoryMasterMapper;
    private final com.rsdp.mapper.SysUserMapper sysUserMapper;
    private final com.rsdp.security.datascope.DataScopeContext dataScopeContext;
    private final ExcelImportPreviewSnapshotService previewSnapshotService;
    private final ExcelImportAttemptService attemptService;
    private final ExcelBatchCodec excelBatchCodec;
    private final ExcelCategoryReview excelCategoryReview;
    private final ExcelImportExecution excelImportExecution;
    private final ExcelImportRun excelImportRun;
    private final ExcelMappingTemplates excelMappingTemplates;

    ExcelAiImportSubmitResult confirmAndImport(ExcelAiMappingRequest request) {
        ExcelImportBatch batch = batchMapper.selectById(request.getBatchId());
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + request.getBatchId());
        }
        if ("entry_deleted".equals(batch.getStatus())) throw new BusinessException(404,"录入记录已删除");
        if ("entry_draft".equals(batch.getStatus())) throw new BusinessException("请通过录入任务确认清单");
        if (StringUtils.hasText(batch.getOfficeActorId())) {
            throw new com.rsdp.exception.ForbiddenException("旧 Office 批次仅可查询，请在 RSDP 重新预览原表");
        }
        if (request.getExpectedRevision() != null && request.getCategoryMode() == null) {
            throw new BusinessException("确认预览版本时必须指定导入方式");
        }
        if (SecurityOperatorContext.isCurrentUserFactoryAdmin() && !SecurityOperatorContext.isPlatformStaff()) {
            List<String> factories = dataScopeContext.currentFactoryCodes();
            if (!StringUtils.hasText(request.getDefaultFactoryCode()) && factories.size() == 1) {
                request.setDefaultFactoryCode(factories.getFirst());
            }
            if (!StringUtils.hasText(request.getDefaultFactoryCode()) || request.getCategoryMode() == null
                || request.getExpectedRevision() == null) {
                throw new BusinessException("请确认本次导入的工厂和预览版本");
            }
        }
        // 能在抢占前完成的前置校验全部前置：校验失败不应把批次推进 importing（P1-1）
        Map<String, String> mapping = ExcelHeaderMapping.sanitizeMapping(request.getMapping());
        if (mapping == null || mapping.isEmpty()) {
            throw new BusinessException("字段映射不能为空");
        }
        // 出厂价价格列生成 RSKU 必须依赖默认工厂编码；静默跳过会导致「空心成功」（RSPU+变体建成却无报价）
        List<PriceColumnInfo> priceColumns = excelBatchCodec.loadPriceColumns(batch);
        List<PriceColumnInfo> selectedPriceColumns = ExcelPriceRules.resolveSelectedPriceColumns(priceColumns, request);
        boolean hasFactoryPriceColumn = !selectedPriceColumns.isEmpty();
        if (hasFactoryPriceColumn && !StringUtils.hasText(request.getDefaultFactoryCode())) {
            throw new BusinessException("存在出厂价价格列，必须填写默认工厂编码");
        }
        // 默认工厂编码必须真实存在：填错（如 TESE/TEST 笔误）会在行内映射创建时逐行失败且报错被事务掩盖，
        // 批次级前置校验直接给出可读提示
        String defaultFactoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode().trim() : null;
        if (defaultFactoryCode != null && factoryMasterMapper.selectById(defaultFactoryCode) == null) {
            throw new BusinessException("默认工厂编码不存在: " + defaultFactoryCode
                + "，请检查是否填写错误（可在工厂管理中查看已有工厂编码）");
        }
        if (defaultFactoryCode != null && !dataScopeHelper.canAccessFactory(defaultFactoryCode)) {
            throw new BusinessException("无权使用该工厂: " + defaultFactoryCode);
        }
        request.setDefaultFactoryCode(defaultFactoryCode);
        // 保存模板请求的前置校验（P1-1 口径：能在抢占前完成的校验不进入 claim 后流程）
        if (request.isSaveAsTemplate() && !StringUtils.hasText(request.getTemplateName())) {
            throw new BusinessException("保存为模板时必须填写模板名称");
        }
        // 新模式（SINGLE/MIXED）品类前置校验（§20）：品类完整性 + 同一逻辑产品品类唯一性；
        // 在抢占导入权之前完成，校验失败不扰动批次状态；旧路径（未选导入方式）不校验，维持现状。
        // P0-B2：携带 expectedRevision 时切换到 Snapshot 链路——乐观锁校验 +
        // 完整性/唯一性直接读 Snapshot 固化的 finalCategoryCode 并以快照值覆盖请求的行级选择
        boolean snapshotPath = request.getCategoryMode() != null && request.getExpectedRevision() != null;
        if (snapshotPath && request.getPreviewEdits() != null && !request.getPreviewEdits().isEmpty()) {
            throw new BusinessException(409, "请先将单元格修改保存为新的预览版本，再确认导入");
        }

        // P0-F（§47.1.5/§50.0 Replay-first）：snapshot 路径先物化 Policy（补齐默认值 +
        // 未知枚举拒绝），再按 batch + expectedRevision + policy_hash 查找既有 Attempt——
        // done → 原样重放存储结果（不检查 Batch 当前 Revision / Confirm / 新 Issue）；
        // pending/running/failed → 同一 Attempt 恢复/续跑；无既有 Attempt 才校验当前
        // Revision 并 INSERT immutable Attempt + AttemptItems
        ImportPolicyMaterializer.MaterializedPolicy materializedPolicy = null;
        if (snapshotPath) {
            try {
                materializedPolicy = ImportPolicyMaterializer.materialize(ImportPolicy.materialize(
                    request.isUpdateIfExists(), request.getAllowWarnings(),
                    request.getConflictPolicy(), request.getQuotePolicy(),
                    request.getNullValuePolicy(), request.getManualCorrectionPolicy(),
                    request.getOverrideReason()));
            } catch (IllegalArgumentException e) {
                throw new BusinessException(400, "Import Policy 非法: " + e.getMessage());
            }
            ExcelImportAttempt existing = attemptService.findByPolicyKey(batch.getBatchId(),
                request.getExpectedRevision(), materializedPolicy.policyHashVersion(),
                materializedPolicy.policyHash()).orElse(null);
            if (existing != null) {
                return resumeExistingAttempt(batch, request, existing);
            }
        }

        if (snapshotPath) {
            excelCategoryReview.applyConfirmedCategorySnapshot(batch, request);
            // Import 前校验（§72 品类门禁）：confirmed Snapshot 不得有未确定品类行 /
            // 同组多品类（原 import_data_issue 阻断检查，2026-09-24 评审后改为直接校验快照负载）
            excelCategoryReview.assertConfirmedSnapshotCategoryGate(batch.getBatchId(), request.getExpectedRevision());
        } else {
            excelCategoryReview.validateCategoryConfigBeforeImport(batch, request, mapping);
        }
        // 快照上一轮导入结果：抢占会清零计数字段，建任务/投递失败复位时恢复，
        // done 批次重导失败不丢历史结果（行级记录已删无法恢复，批次级结果与失败明细可恢复）
        BatchResultSnapshot previousResult = new BatchResultSnapshot(batch.getStatus(),
            batch.getSuccessCount(), batch.getFailedCount(), batch.getFailures(), batch.getProcessedAt());
        // 原子抢占导入权，防止并发重复导入（替代先查状态再判断的 check-then-act 竞态）；
        // pending / done / failed 均可抢占（done 支持「以更新模式重新导入」，
        // failed 为异步执行致命失败终态，允许重试），importing 拒绝
        if (batchMapper.claimForImport(batch.getBatchId()) == 0) {
            throw new BusinessException("批次正在导入中，请稍后重试: " + batch.getStatus());
        }
        batch.setStatus("importing");
        // 批次状态机审计（P3-8）：抢占 importing 记一条状态变更
        auditLogService.logUpdate("excel_import_batch", batch.getBatchId(),
            Map.of("status", previousResult.status()), Map.of("status", "importing"),
            SecurityOperatorContext.currentUsername());
        // P0-B3 收口（§45/§72）：confirm 成功写 confirmed_revision 指针（CAS 防并发编辑，
        // 失败说明 Revision 在 claim 间隙被改写，抛 409 整事务回滚、批次状态随复位）
        if (snapshotPath
            && batchMapper.confirmRevision(batch.getBatchId(), request.getExpectedRevision(),
                SecurityOperatorContext.currentUserId()) != 1) {
            throw new PreviewRevisionConflictException(batch.getBatchId(), request.getExpectedRevision(),
                batch.getPreviewRevision());
        }
        try {
            // 异步任务携带确认后的请求（映射已清洗），执行线程从 input_data 还原参数
            request.setMapping(mapping);
            // P0-F（§50.0 末分支）：无既有 Attempt —— INSERT immutable Attempt + AttemptItems
            // （与 confirm 指针 CAS / 任务创建同一事务，任一失败整事务回滚不留半截 Attempt）
            ExcelImportAttempt newAttempt = null;
            if (snapshotPath) {
                ExcelImportPreviewSnapshotService.SnapshotView snapshot = previewSnapshotService
                    .getSnapshot(batch.getBatchId(), request.getExpectedRevision())
                    .orElseThrow(() -> new BusinessException(410,
                        "snapshot_expired: 已确认的 Preview Snapshot 不存在"));
                newAttempt = attemptService.createAttemptWithItems(batch.getBatchId(),
                    request.getExpectedRevision(), materializedPolicy, snapshot.getGroups(),
                    null, SecurityOperatorContext.currentUserId());
                if (!ExcelImportAttempt.STATUS_PENDING.equals(newAttempt.getStatus())) {
                    // 并发 confirm 撞 uk_import_attempt 收敛到既有非新建 Attempt：
                    // 本事务已抢占批次，直接整事务回滚，由调用方重试走 Replay-first 查找分支
                    throw new BusinessException(409, "检测到并发导入请求，请稍后重试（Attempt 已存在）");
                }
            }
            String taskId = excelImportExecution.createExcelImportTask(batch, request,
                newAttempt != null ? newAttempt.getAttemptId() : null, SecurityOperatorContext.currentUserId());
            if (newAttempt != null) {
                attemptService.rebindTask(newAttempt.getAttemptId(), taskId);
            }
            // 标准模板直导（V26）：用户勾选「保存为模板」时把本次确认的映射/价格列角色
            // 按批次表头指纹 upsert 为映射模板（同事务，失败整事务回滚避免半成品模板）
            excelMappingTemplates.saveMappingTemplateIfRequested(batch, mapping, request);
            excelImportExecution.triggerExcelImport(taskId, batch, previousResult);
            log.info("Excel 导入批次已受理，batchId={}，taskId={}，attemptId={}", batch.getBatchId(), taskId,
                newAttempt != null ? newAttempt.getAttemptId() : "-");
            ExcelAiImportSubmitResult submitResult = new ExcelAiImportSubmitResult(
                batch.getBatchId(), taskId, "importing");
            if (newAttempt != null) {
                submitResult.setAttemptId(newAttempt.getAttemptId());
            }
            return submitResult;
        } catch (RuntimeException | Error e) {
            // 抢占成功后任何异常都必须恢复批次状态，否则批次永久卡死 importing、
            // 用户无法重试（claimForImport 只认 pending/done/failed）；恢复本身容错，不掩盖原始异常。
            // 投递被拒绝时 dispatchExcelImportSafely 已完成复位（batch 状态不再是 importing），此处跳过
            if ("importing".equals(batch.getStatus())) {
                excelImportExecution.restoreBatchQuietly(batch, previousResult);
            }
            throw e;
        }
    }

    /**
     * Replay-first 既有 Attempt 分支（§50.0）：done → 校验存储 Policy Hash 完整性后原样
     * 返回 outcome + result_summary（不检查 Batch 当前 Revision / Confirm / 新 Issue）；
     * running 且 lease 未过期 → 返回当前状态；pending / failed / running+lease 过期 →
     * 同一 Attempt 恢复执行（不创建第二个逻辑 Attempt，failed 重试 retry_count+1 由
     * 执行期 lease CAS 完成）。
     *
     * @param batch    导入批次
     * @param request  确认请求（用于重建执行参数）
     * @param existing 既有 Attempt
     * @return 受理/重放结果
     */
    private ExcelAiImportSubmitResult resumeExistingAttempt(ExcelImportBatch batch,
                                                            ExcelAiMappingRequest request,
                                                            ExcelImportAttempt existing) {
        attemptService.verifyAttemptPolicy(existing);
        ExcelAiImportSubmitResult replay = new ExcelAiImportSubmitResult();
        replay.setBatchId(batch.getBatchId());
        replay.setAttemptId(existing.getAttemptId());
        replay.setTaskId(existing.getTaskId());
        if (ExcelImportAttempt.STATUS_DONE.equals(existing.getStatus())) {
            // done Replay：原样返回存储的 outcome + result_summary（§50.0）
            replay.setStatus("done");
            replay.setReplayed(true);
            replay.setOutcome(existing.getOutcome());
            replay.setResultSummary(existing.getResultSummary());
            log.info("Import Attempt done 重放: attemptId={}, outcome={}", existing.getAttemptId(),
                existing.getOutcome());
            return replay;
        }
        boolean leaseAlive = ExcelImportAttempt.STATUS_RUNNING.equals(existing.getStatus())
            && existing.getLeaseExpiresAt() != null
            && existing.getLeaseExpiresAt().isAfter(LocalDateTime.now());
        if (leaseAlive) {
            // running + lease 未过期：返回当前 Attempt 状态，不创建新执行（§50.1）
            replay.setStatus("importing");
            return replay;
        }

        // pending / failed / running+lease 过期：恢复同一 Attempt——重建异步任务并重新投递。
        // 批次仍卡 importing（崩溃未收割）且 lease 已过期时先复位再抢占，claimForExecution
        // 的 lease CAS 保证僵尸 Worker 不会与新执行并发写
        if (batchMapper.claimForImport(batch.getBatchId()) == 0) {
            if (ExcelImportAttempt.STATUS_RUNNING.equals(existing.getStatus())
                && batchMapper.resetToPending(batch.getBatchId()) == 1
                && batchMapper.claimForImport(batch.getBatchId()) == 1) {
                log.warn("批次卡 importing 且 Attempt lease 已过期，复位后恢复: batchId={}, attemptId={}",
                    batch.getBatchId(), existing.getAttemptId());
            } else {
                throw new BusinessException("批次正在导入中，请稍后重试: " + batch.getStatus());
            }
        }
        String taskId = excelImportExecution.createExcelImportTask(batch, request, existing.getAttemptId(), existing.getCreatedBy());
        attemptService.rebindTask(existing.getAttemptId(), taskId);
        auditLogService.logUpdate("excel_import_batch", batch.getBatchId(),
            Map.of("status", String.valueOf(batch.getStatus())), Map.of("status", "importing"),
            SecurityOperatorContext.currentUsername());
        BatchResultSnapshot previousResult = new BatchResultSnapshot(batch.getStatus(),
            batch.getSuccessCount(), batch.getFailedCount(), batch.getFailures(), batch.getProcessedAt());
        excelImportExecution.triggerExcelImport(taskId, batch, previousResult);
        log.info("Import Attempt 恢复执行: attemptId={}, taskId={}, previousStatus={}",
            existing.getAttemptId(), taskId, existing.getStatus());
        replay.setTaskId(taskId);
        replay.setStatus("importing");
        return replay;
    }

    ExcelAiImportResult executeImport(String taskId, String batchId) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        ImportTaskInput taskInput = excelImportExecution.readImportRequest(taskId);
        ExcelAiMappingRequest request = taskInput.request();
        Map<String, String> mapping = ExcelHeaderMapping.sanitizeMapping(request.getMapping());
        Authentication previousAuthentication = SecurityContextHolder.getContext().getAuthentication();
        // P0-F（§49.1/§50.1）：Attempt 治理链路的执行入口——不可变 Policy 校验 +
        // lease CAS 抢占（重复投递/僵尸任务直接短路，不重复执行）
        ExcelImportAttempt attempt = null;
        try {
            if (taskInput.attemptId() != null) {
                attempt = attemptService.getAttempt(taskInput.attemptId());
                if (attempt == null || !batchId.equals(attempt.getBatchId())) {
                    throw new BusinessException("Import Attempt 不存在或与批次不匹配: " + taskInput.attemptId());
                }
                // 不可变校验：存储 Policy Hash 完整性 + 请求重放一致性（防任务参数篡改，§49/§50.0）
                attemptService.verifyAttemptPolicy(attempt);
                ImportPolicyMaterializer.MaterializedPolicy replayed = ExcelImportExecution.materializePolicy(request);
                if (!attempt.getPolicyHash().equals(replayed.policyHash())
                    || attempt.getPolicyHashVersion() != replayed.policyHashVersion()) {
                    throw new BusinessException(409,
                        "导入请求 Policy 与 Attempt 物化 Policy 不一致（policy_hash 失配），禁止执行");
                }
                if (!request.getExpectedRevision().equals(attempt.getPreviewRevision())) {
                    throw new BusinessException(409, "导入请求 Revision 与 Attempt 不一致，禁止执行");
                }
                java.util.Optional<ExcelImportAttempt> claimed =
                    attemptService.claimForExecution(attempt.getAttemptId(), taskId);
                if (claimed.isEmpty()) {
                    // done → 原样重放；running 且 lease 未过期 → 另有活跃 Worker，本次投递短路
                    attempt = attemptService.getAttempt(taskInput.attemptId());
                    if (ExcelImportAttempt.STATUS_DONE.equals(attempt.getStatus())) {
                        return excelImportExecution.replayDoneAttemptResult(attempt);
                    }
                    log.info("Attempt 已有活跃执行（lease 未过期），本次投递短路: attemptId={}",
                        attempt.getAttemptId());
                    ExcelAiImportResult inProgress = new ExcelAiImportResult();
                    inProgress.setBatchId(batchId);
                    return inProgress;
                }
                attempt = claimed.get();
            }
            // P0-B3 Revalidate（§22/§23/§72）：Import 只读 confirmed snapshot——指针一致性
            // （409）+ 快照存在性（归档 410）+ 哈希 / 策略一致性 / 品类门禁 / 阻断 Issue 复检；
            // 不重新解释 Normalize 结果，不读最新 mapping 推导品类
            List<Map<String, String>> confirmedRows = null;
            AttemptContext attemptCtx = null;
            if (request.getCategoryMode() != null && request.getExpectedRevision() != null) {
                excelCategoryReview.revalidateConfirmedSnapshot(batch, request);
                ExcelImportPreviewSnapshotService.SnapshotView confirmedSnapshot = previewSnapshotService
                    .getSnapshot(batchId, request.getExpectedRevision())
                    .orElseThrow(() -> new BusinessException(410, "snapshot_expired: 已确认的 Preview Snapshot 不存在"));
                confirmedRows = previewSnapshotService.loadSourceRows(confirmedSnapshot);
                if (attempt != null) {
                    attemptCtx = excelImportExecution.buildAttemptContext(attempt, taskId, confirmedSnapshot);
                }
            }
            String actorId = taskInput.actor() == null ? null : taskInput.actor().path("actorId").asText(null);
            if (!StringUtils.hasText(actorId) && attempt != null) {
                actorId = attempt.getCreatedBy();
            }
            if (!StringUtils.hasText(actorId)) {
                actorId = batch.getConfirmedBy() != null ? batch.getConfirmedBy() : batch.getCreatedBy();
            }
            excelImportExecution.installBatchOperatorContext(batch, actorId, taskInput.actor() != null && taskInput.actor().hasNonNull("actorId"));
            if (StringUtils.hasText(batch.getOfficeActorId())) {
                throw new com.rsdp.exception.ForbiddenException("旧 Office 批次仅可查询，请在 RSDP 重新预览原表");
            }
            if (taskInput.actor() != null && taskInput.actor().hasNonNull("actorId")
                && StringUtils.hasText(request.getDefaultFactoryCode())
                && !dataScopeHelper.canAccessFactory(request.getDefaultFactoryCode())) {
                throw new com.rsdp.exception.ForbiddenException("录入账号已失去此工厂的导入权限");
            }
            var actor = taskInput.actor() != null ? taskInput.actor()
                : ProductEntrySource.actor(objectMapper, sysUserMapper, actorId);
            return excelImportRun.doConfirmImport(batch, request, mapping, confirmedRows, attemptCtx, actor);
        } catch (AttemptLeaseLostException e) {
            // §49.1/§50.1：租约已易主——当前行事务已回滚，不改批次/Attempt 状态，
            // 由新持有者继续执行与收尾；本次投递安静结束
            log.info("{}", e.getMessage());
            ExcelAiImportResult aborted = new ExcelAiImportResult();
            aborted.setBatchId(batchId);
            return aborted;
        } catch (RuntimeException | Error e) {
            // 异步执行致命失败终态（对齐 processDocumentImport 口径）：批次置 failed + 失败原因
            // 写入批次失败明细；批次可重新 confirm 重试（claimForImport 放行 failed）；
            // Attempt 记技术失败终态 failed（可重试同一 Attempt，§49.2.3）
            excelImportExecution.markImportFailed(batch, e);
            if (attempt != null) {
                attemptService.markAttemptFailedQuietly(attempt.getAttemptId(), taskId,
                    "import_execution_error", e.getMessage());
            }
            throw e;
        } finally {
            excelImportExecution.clearBatchOperatorContext(previousAuthentication);
        }
    }
}
