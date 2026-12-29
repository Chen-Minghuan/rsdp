import { ref, computed } from 'vue'
import { defineStore } from 'pinia'
import axios from 'axios'
import { getDocumentImportBatch } from '@/api/product'
import { TASK_TERMINAL_STATUSES, useTaskPolling } from '@/composables/useTaskPolling'
import { useSavedImport } from './useSavedImport'
import type { TaskItem } from '@/types/task'
import type { DocumentImportResult } from '@/types/product'

/**
 * 仅恢复旧版 PDF 导入批次和后续识别进度。画册草稿使用独立的任务 ID。
 */
export const useDocumentImportStore = defineStore('documentImport', () => {
  const errorMessage = ref('')
  const batchId = ref<string>('')
  /** 批次状态/进度/结果（轮询刷新） */
  const importResult = ref<DocumentImportResult | null>(null)
  /** 批次轮询失败提示（不影响后台处理，独立字段展示） */
  const batchPollError = ref('')
  const taskList = ref<TaskItem[]>([])

  const batchRunning = computed(() => !!importResult.value && !TASK_TERMINAL_STATUSES.includes(importResult.value.status))
  /** 批次进度百分比（已处理页数/总页数） */
  const batchProgressPercent = computed(() => {
    const result = importResult.value
    if (!result || result.totalPages <= 0) return 0
    return Math.min(100, Math.round((result.processedPages / result.totalPages) * 100))
  })

  const pendingTaskCount = computed(
    () => taskList.value.filter(t => !TASK_TERMINAL_STATUSES.includes(t.status)).length
  )

  const { ensurePolling, stopPolling } = useTaskPolling({
    tasks: taskList,
    onAfterPoll: clearPersistedBatchIfFinished
  })

  let batchPollTimeoutId: ReturnType<typeof setTimeout> | null = null
  let batchPollAbortController: AbortController | null = null
  /** 批次轮询代际令牌（与任务轮询令牌相互独立） */
  let batchPollGeneration = 0

  const { clearPersistedBatch, restore } = useSavedImport('document', clearAll)

  function clearPersistedBatchIfFinished() {
    if (importResult.value && !batchRunning.value && pendingTaskCount.value === 0) {
      clearPersistedBatch()
    }
  }

  function restoreFromStorage() {
    return restore({
      idle: () => !batchId.value,
      query: getDocumentImportBatch,
      apply(result, id) {
        batchId.value = id
        importResult.value = result
        errorMessage.value = ''
        if (batchRunning.value) scheduleBatchPoll()
        else onBatchFinished(result)
      },
      warn: message => { errorMessage.value = message }
    })
  }

  // ==================== 批次轮询（3s 间隔） ====================

  function stopBatchPolling() {
    batchPollGeneration++
    if (batchPollTimeoutId) {
      clearTimeout(batchPollTimeoutId)
      batchPollTimeoutId = null
    }
    if (batchPollAbortController) {
      batchPollAbortController.abort()
      batchPollAbortController = null
    }
  }

  function scheduleBatchPoll() {
    const gen = batchPollGeneration
    batchPollTimeoutId = setTimeout(() => pollBatchOnce(gen), 3000)
  }

  async function pollBatchOnce(gen: number) {
    if (gen !== batchPollGeneration || batchPollAbortController || !batchId.value) return
    batchPollTimeoutId = null
    batchPollAbortController = new AbortController()
    const signal = batchPollAbortController.signal

    try {
      const result = await getDocumentImportBatch(batchId.value, signal)
      if (gen !== batchPollGeneration) return
      importResult.value = result
      batchPollError.value = ''
      if (!batchRunning.value) onBatchFinished(result)
    } catch (e) {
      if (gen !== batchPollGeneration || axios.isCancel(e)) {
        return
      }
      // 批次轮询失败只记录到独立字段展示，不清空已有进度（后台批处理不受影响）
      batchPollError.value = e instanceof Error ? e.message : '批次进度查询失败'
    } finally {
      if (gen === batchPollGeneration) {
        batchPollAbortController = null
        if (batchRunning.value) scheduleBatchPoll()
      }
    }
  }

  /**
   * 批次进入终态：填充批次结果，按 taskIds/rspuIds 配对生成识别任务项并启动任务轮询。
   */
  function onBatchFinished(result: DocumentImportResult) {
    taskList.value = []
    for (let i = 0; i < result.taskIds.length; i++) {
      taskList.value.push({
        taskId: result.taskIds[i],
        rspuId: result.rspuIds[i] ?? '',
        fileName: `商品 ${i + 1}`,
        imageIds: [],
        status: 'pending',
        progress: 0,
        result: {},
        errorMessage: ''
      })
    }
    if (pendingTaskCount.value > 0) {
      ensurePolling()
    } else {
      // 批次终态且无识别任务（如全部查重跳过）：导入整体完成，清除持久化
      clearPersistedBatch()
    }
  }

  function clearAll() {
    batchId.value = ''
    importResult.value = null
    batchPollError.value = ''
    taskList.value = []
    errorMessage.value = ''
    stopPolling()
    stopBatchPolling()
    clearPersistedBatch()
  }

  return {
    errorMessage,
    batchId,
    importResult,
    batchPollError,
    batchRunning,
    batchProgressPercent,
    taskList,
    pendingTaskCount,
    clearAll,
    restoreFromStorage
  }
})
