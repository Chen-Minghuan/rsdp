import { temporarilyUnavailable } from './useSavedImport'
import { ref, type Ref } from 'vue'
import { getExcelAiImportStatus } from '@/api/product'
import type { TaskItem } from '@/types/task'
import type { ExcelAiMappingResponse, ExcelAiImportResult, ExcelAiImportStatus } from '@/types/product'

interface Options {
  importResult: Ref<ExcelAiImportResult | null>
  taskList: Ref<TaskItem[]>
  buildTaskList: (result: ExcelAiImportResult) => void
  currentStep: Ref<number>
  pendingTaskCount: Ref<number>
  clearPersistedBatch: () => void
  ensurePolling: () => void
  persistBatch: (batchId: string) => void
  errorMessage: Ref<string>
  mappingResponse: Ref<ExcelAiMappingResponse | null>
}

export function useExcelBatchRecovery({
  importResult,
  taskList,
  buildTaskList,
  currentStep,
  pendingTaskCount,
  clearPersistedBatch,
  ensurePolling,
  persistBatch,
  errorMessage,
  mappingResponse
}: Options) {
  /** 批次仍在 importing 时展示的中间态标记（结果尚未就绪，正在轮询批次状态） */
  const batchRecovering = ref(false)
  /** 批次导入实时进度（importing 期间由批次状态轮询逐轮刷新，供「导入进行中」页渲染进度条） */
  const batchProgress = ref<{ processedRows: number; totalRows: number }>({ processedRows: 0, totalRows: 0 })
  let batchPollTimeoutId: ReturnType<typeof setTimeout> | null = null
  /** 批次状态恢复轮询代际令牌：stopBatchPolling/重新发起时递增，防止在途响应复活已清空的结果页 */
  let batchPollGeneration = 0
  /**
   * 批次状态轮询的最长等待时间（3.2 起批次轮询是 confirm 后的主路径，不再只是超时兜底）：
   * 对齐后端 importing 批次收割阈值（rsdp.task.import-batch-timeout-ms 默认 2h），
   * 超过后提示用户稍后自行查看
   */
  const BATCH_RECOVER_TIMEOUT_MS = 2 * 60 * 60 * 1000
  const BATCH_RECOVER_POLL_INTERVAL_MS = 3000

  function stopBatchPolling() {
    // 递增代际令牌，作废在途的批次状态查询（响应返回后校验令牌，不再重建结果页）
    batchPollGeneration++
    if (batchPollTimeoutId) {
      clearTimeout(batchPollTimeoutId)
      batchPollTimeoutId = null
    }
    batchRecovering.value = false
  }

  /**
   * 用批次状态恢复结果页：构建 importResult（含 tasks 配对），恢复识别任务列表与轮询。
   */
  function recoverFromBatchStatus(status: ExcelAiImportStatus) {
    importResult.value = {
      batchId: status.batchId,
      totalRows: status.totalRows,
      successCount: status.successCount,
      failedCount: status.failedCount,
      skippedCount: status.skippedCount,
      taskIds: (status.tasks ?? [])
        .filter(t => t.taskId != null)
        .map(t => t.taskId as string),
      rspuIds: (status.tasks ?? []).map(t => t.rspuId),
      tasks: status.tasks,
      failures: status.failures
    }
    taskList.value = []
    batchProgress.value = {
      processedRows: status.processedRows ?? 0,
      totalRows: status.totalRows || 0
    }
    buildTaskList(importResult.value)
    currentStep.value = 4
    // 批次已终态且无待识别任务（如无图片行）：导入整体完成，清除持久化
    if (pendingTaskCount.value === 0) {
      clearPersistedBatch()
    }
    ensurePolling()
  }

  /**
   * 批次仍在 importing：进入「导入进行中」中间态，定时轮询批次状态，
   * 直到 done/failed 再恢复结果页；超过阈值则提示用户稍后到任务中心查看。
   */
  function startBatchStatusPolling(batchId: string, previousStart?: number) {
    const startedAt = previousStart ?? Date.now()
    const gen = ++batchPollGeneration
    batchRecovering.value = true
    currentStep.value = 4
    if (batchPollTimeoutId) clearTimeout(batchPollTimeoutId)
    if (previousStart === undefined) persistBatch(batchId)
    batchPollTimeoutId = setTimeout(async () => {
      batchPollTimeoutId = null
      try {
        const status = await getExcelAiImportStatus(batchId)
        // 令牌已作废说明期间发生了 stopBatchPolling（如用户点了「重新导入」），不再重建结果页
        if (gen !== batchPollGeneration) {
          return
        }
        if (status.status === 'importing') {
          batchProgress.value = {
            processedRows: status.processedRows ?? 0,
            totalRows: status.totalRows || 0
          }
          if (Date.now() - startedAt >= BATCH_RECOVER_TIMEOUT_MS) {
            batchRecovering.value = false
            errorMessage.value = '导入仍在进行中，请稍后到任务中心或刷新本页查看结果，请勿重复提交'
            return
          }
          startBatchStatusPolling(batchId, startedAt)
          return
        }
        if (status.status === 'pending') {
          // pending 不是终态：导入被异常中断（如服务重启/投递失败）后端会复位 pending。
          // 此处不能进结果页（会展示一个 0 计数、无失败明细的空结果），回到配置页提示重新提交
          batchRecovering.value = false
          clearPersistedBatch()
          errorMessage.value = '导入未执行完成（可能因服务重启或系统繁忙被中断），批次已复位，请确认配置后重新点击「开始导入」'
          return
        }
        batchRecovering.value = false
        recoverFromBatchStatus(status)
      } catch {
        // 令牌已作废说明期间发生了 stopBatchPolling，不再重试
        if (gen !== batchPollGeneration) {
          return
        }
        // 单次查询失败不算终态，继续按节奏重试直至超时
        if (Date.now() - startedAt >= BATCH_RECOVER_TIMEOUT_MS) {
          batchRecovering.value = false
          errorMessage.value = '批次状态查询失败，请稍后到任务中心或刷新本页查看结果，请勿重复提交'
          return
        }
        startBatchStatusPolling(batchId, startedAt)
      }
    }, BATCH_RECOVER_POLL_INTERVAL_MS)
  }

  /**
   * 导入请求失败（超时等）后，通过批次状态尝试恢复结果页。
   * pending 说明导入未实际执行；importing 进入中间态轮询；done/failed 直接恢复结果。
   */
  async function tryRecoverImportResult(uncertain: boolean): Promise<boolean> {
    const batchId = mappingResponse.value?.batchId
    if (!batchId) {
      return false
    }
    const generation = batchPollGeneration
    try {
      const status = await getExcelAiImportStatus(batchId)
      if (generation !== batchPollGeneration || mappingResponse.value?.batchId !== batchId) return true
      if (status.status === 'pending') {
        return false
      }
      if (status.status === 'importing') {
        startBatchStatusPolling(batchId)
        return true
      }
      recoverFromBatchStatus(status)
      return true
    } catch (error) {
      if (generation !== batchPollGeneration || mappingResponse.value?.batchId !== batchId) return true
      // 两次请求都遇到网络故障时，提交可能已经成功。只轮询原批次，禁止重复提交。
      if (uncertain && temporarilyUnavailable(error)) {
        startBatchStatusPolling(batchId)
        return true
      }
      return false
    }
  }

  return {
    batchRecovering,
    batchProgress,
    stopBatchPolling,
    recoverFromBatchStatus,
    startBatchStatusPolling,
    tryRecoverImportResult
  }
}
