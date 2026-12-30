import { ref, computed } from 'vue'
import { defineStore } from 'pinia'
import type { UploadFileInfo } from 'naive-ui'
import { confirmExcelAiImport, getExcelAiImportStatus, getExcelAiPreviewData } from '@/api/product'
import { ApiError } from '@/api/client'
import { useTaskPolling } from '@/composables/useTaskPolling'
import { temporarilyUnavailable, useSavedImport } from './useSavedImport'
import type { TaskItem } from '@/types/task'
import type { ExcelAiImportResult, PriceColumnImportMode } from '@/types/product'
import { useExcelBatchRecovery } from '@/stores/useExcelBatchRecovery'
import axios from 'axios'
import { useExcelPreview } from './useExcelPreview'

/**
 * Excel AI 导入向导状态（跨路由保持）。
 *
 * 导入是多步骤长流程（上传预览 → 映射确认 → 导入 → AI 识别轮询），
 * 状态放在 Pinia 中，用户中途切换到其他页面再回来时进度不丢失；
 * 请求与轮询由 store 驱动，与组件生命周期解耦。
 */
export const useExcelImportStore = defineStore('excelImport', () => {
  const fileList = ref<UploadFileInfo[]>([])
  const uploading = ref(false)
  const errorMessage = ref('')
  const currentStep = ref(1)
  const { cancelPreview, ...preview } = useExcelPreview({ fileList, uploading, errorMessage, currentStep })
  const {
    mappingResponse, confirmedMapping, confirmedCategoryMapping, categoryHint, categoryMode,
    candidateCategoryCodes, rowCategorySelections, systemFilteredRows, currentRevision,
    categoryRevisionDirty, updateIfExists, selectedPriceColumns, priceColumnRoles,
    unconfirmedPriceColumns, sheets, currentSheetIndex, defaultFactoryCode, defaultShippingFrom,
    defaultMoq, defaultProductLevel, defaultMaterialCode, saveAsTemplate, templateName, previewData,
    previewEdits, skippedRows, rowImageOverrides, setPreviewLayout, materializeCategoryRevision,
    resetRowCategoryState, classifyRowCategories, getPreviewCellValue
  } = preview
  const importResult = ref<ExcelAiImportResult | null>(null)
  const importFailures = computed(() => (importResult.value?.failures ?? []).filter(item => !item.reviewOnly))
  const importReviewNotes = computed(() => (importResult.value?.failures ?? []).filter(item => item.reviewOnly))
  const taskList = ref<TaskItem[]>([])

  const terminalStatuses = ['done', 'partial_success', 'failed']
  const pendingTaskCount = computed(
    () => taskList.value.filter(t => !terminalStatuses.includes(t.status)).length
  )

  /** 仍未确定商品品类的非跳过、非系统过滤行（Step 3→4 前端拦截与「只看未确定商品」过滤用） */
  const undeterminedCategoryRowIndexes = computed(() => {
    if (!categoryMode.value) return []
    return previewData.value
      .filter(row => !skippedRows.value.has(row.rowIndex)
        && !systemFilteredRows.value.has(row.rowIndex)
        && !rowCategorySelections.value[row.rowIndex])
      .map(row => row.rowIndex)
  })

  /** 需要在确认导入时补默认等级的有效数据行。 */
  const missingProductLevelRowCount = computed(() => {
    const headers = Object.keys(confirmedMapping.value).filter(header =>
      confirmedMapping.value[header]?.split(',').some(field => field.trim() === 'productLevel')
    )
    return previewData.value.filter(row =>
      !row.systemExcluded && !systemFilteredRows.value.has(row.rowIndex) && !skippedRows.value.has(row.rowIndex)
      && !headers.some(header => getPreviewCellValue(row, header)?.trim())
    ).length
  })

  let uploadAbortController: AbortController | null = null

  // 任务轮询统一走 useTaskPolling（批量接口一轮一请求 + 代际令牌 + pollError 独立字段）
  const { ensurePolling, stopPolling } = useTaskPolling({
    tasks: taskList,
    onAfterPoll: clearPersistedBatchIfFinished
  })

  const { persistBatch, clearPersistedBatch, cancelRestore, restore } = useSavedImport('excel', clearAll)

  function clearPersistedBatchIfFinished() {
    if (importResult.value && pendingTaskCount.value === 0) {
      clearPersistedBatch()
    }
  }

  function restoreFromStorage() {
    return restore({
      idle: () => !mappingResponse.value && !importResult.value && !batchRecovering.value
        && !uploading.value && !fileList.value.length,
      query: getExcelAiImportStatus,
      apply(status, id) {
        if (status.status === 'importing') startBatchStatusPolling(id)
        else if (status.status === 'pending') clearPersistedBatch()
        else recoverFromBatchStatus(status)
      },
      warn: message => { errorMessage.value = message }
    })
  }

  let submitGeneration = 0

  async function handleImport() {
    if (uploading.value || batchRecovering.value || mappingResponse.value?.entryTask) return
    const version = ++submitGeneration
    uploading.value = true
    try {
      await submitImport(version)
    } finally {
      if (version === submitGeneration) uploading.value = false
    }
  }

  async function submitImport(version: number) {
    if (!mappingResponse.value) {
      errorMessage.value = '请先上传并预览 Excel'
      return
    }
    if (categoryMode.value && (currentRevision.value == null || categoryRevisionDirty.value)) {
      const saved = await materializeCategoryRevision()
      if (!saved) return
    }

    if (version !== submitGeneration) return
    const mapping: Record<string, string> = {}
    for (const header of mappingResponse.value.headers) {
      const value = confirmedMapping.value[header]
      if (value) {
        mapping[header] = value
      }
    }

    // 旧路径（未选导入方式）保持原有兜底校验；新模式（SINGLE/MIXED）由方式配置校验与行级品类覆盖
    if (!categoryMode.value && !Object.values(mapping).includes('categoryCode') && !categoryHint.value) {
      errorMessage.value = '未映射品类码字段且未选择品类提示，请至少选择一项'
      return
    }

    // 用户确认后的品类归一映射（过滤掉「不映射」的项）
    const categoryMapping: Record<string, string> = {}
    for (const [rawValue, dictCode] of Object.entries(confirmedCategoryMapping.value)) {
      if (dictCode) {
        categoryMapping[rawValue] = dictCode
      }
    }

    if (unconfirmedPriceColumns.value.length) {
      errorMessage.value = `请确认价格列用途：${unconfirmedPriceColumns.value.join('、')}`
      return
    }
    const priceColumnSelections = Object.entries(priceColumnRoles.value)
      .filter((entry): entry is [string, PriceColumnImportMode] => entry[1] !== 'review')
      .map(([header, role]) => ({ header, role }))
    selectedPriceColumns.value = priceColumnSelections.filter(p => p.role !== 'none').map(p => p.header)

    // 存在出厂价价格列时默认工厂编码必填（与后端 confirmAndImport 校验一致，前置拦截友好提示）
    if (priceColumnSelections.some(p => p.role === 'factory') && !defaultFactoryCode.value) {
      errorMessage.value = '存在出厂价价格列，必须选择默认工厂编码'
      return
    }
    if (saveAsTemplate.value && !templateName.value.trim()) {
      errorMessage.value = '保存为模板时必须填写模板名称'
      return
    }

    // 新模式：清洗页表格当前值即最终输入（§17 只提交 rowCategorySelections，suggested 不提交）；
    // 跳过行不上传（后端按 skipRows 过滤）
    const rowCategorySelectionsPayload: Record<number, string> = {}
    if (categoryMode.value) {
      for (const [rowIndexKey, code] of Object.entries(rowCategorySelections.value)) {
        const rowIndex = Number(rowIndexKey)
        if (code && !skippedRows.value.has(rowIndex)) {
          rowCategorySelectionsPayload[rowIndex] = code
        }
      }
    }

    errorMessage.value = ''
    cancelRestore()
    stopPolling()
    stopBatchPolling()
    const controller = new AbortController()
    uploadAbortController = controller

    try {
      const revision = categoryMode.value ? (currentRevision.value ?? undefined) : undefined
      const submit = await confirmExcelAiImport({
        batchId: mappingResponse.value.batchId,
        mapping,
        updateIfExists: updateIfExists.value,
        categoryHint: categoryHint.value ?? undefined,
        categoryMode: categoryMode.value ?? undefined,
        // P0-B2：确认导入基于当前 Snapshot Revision（乐观锁）；后端以快照固化的行级品类为准
        expectedRevision: revision,
        candidateCategoryCodes: categoryMode.value === 'MIXED' ? [...candidateCategoryCodes.value] : undefined,
        rowCategorySelections: Object.keys(rowCategorySelectionsPayload).length > 0
          ? rowCategorySelectionsPayload
          : undefined,
        categoryMapping: Object.keys(categoryMapping).length > 0 ? categoryMapping : undefined,
        defaultFactoryCode: defaultFactoryCode.value || undefined,
        defaultShippingFrom: defaultShippingFrom.value || undefined,
        defaultMoq: defaultMoq.value ?? undefined,
        defaultProductLevel: defaultProductLevel.value || undefined,
        defaultMaterialCode: defaultMaterialCode.value || undefined,
        selectedPriceColumns: selectedPriceColumns.value,
        priceColumnSelections,
        previewEdits: revision === undefined ? Object.values(previewEdits.value) : undefined,
        skipRows: revision === undefined ? Array.from(skippedRows.value) : undefined,
        saveAsTemplate: saveAsTemplate.value,
        templateName: saveAsTemplate.value ? templateName.value.trim() : undefined
      }, controller.signal)
      if (controller.signal.aborted) return

      // confirm 已异步化（阶段 3.2）：接口立即返回受理状态，导入在后台批次执行；
      // 批次状态轮询成为主路径，完成后由批次状态恢复结果页并接续识别任务轮询。
      // 同批次可能重复 confirm（如更新模式重新导入），先清空旧结果与任务列表
      importResult.value = null
      taskList.value = []
      batchProgress.value = { processedRows: 0, totalRows: 0 }
      startBatchStatusPolling(submit.batchId)
    } catch (e) {
      if (controller.signal.aborted) return
      if (axios.isCancel(e)) {
        errorMessage.value = '导入已取消'
      } else if (e instanceof ApiError && e.code === 409) {
        // Revision 乐观锁冲突（P0-B2）：清洗内容在确认后被并发修改，不做批次状态恢复，提示刷新
        errorMessage.value = '数据清洗内容已被并发修改（Revision 冲突），请刷新页面后重新开始本次导入'
      } else {
        // confirm 请求失败（网络异常等）：批次可能已受理在后台执行，尝试通过批次状态恢复（兜底路径）
        const recovered = await tryRecoverImportResult(temporarilyUnavailable(e))
        if (!recovered) {
          errorMessage.value = e instanceof Error ? e.message : '导入失败'
        }
      }
    } finally {
      if (uploadAbortController === controller) uploadAbortController = null
    }
  }

  /**
   * 以更新模式重新导入当前批次：复用已确认的映射参数，强制 updateIfExists=true 重新 confirm。
   * 后端允许 done 批次重新导入，用于把「已存在被跳过」的行改为更新。
   */
  async function handleReimportWithUpdate() {
    updateIfExists.value = true
    await handleImport()
  }

  /**
   * 从字段映射页进入数据清洗页（步骤 3）。
   * 校验导入方式后预分类，新录入任务再由清洗页按品名补齐空缺。
   */
  async function handleGoToCleanStep() {
    const batchId = mappingResponse.value?.batchId
    if (!batchId || uploading.value) return
    if (!categoryMode.value) {
      errorMessage.value = '请选择导入方式（单一品类 / 混合品类）'
      return
    }
    if (categoryMode.value === 'SINGLE' && !categoryHint.value) {
      errorMessage.value = '请选择默认商品品类'
      return
    }
    if (!mappingResponse.value?.entryTask && categoryMode.value === 'MIXED' && candidateCategoryCodes.value.length < 2) {
      errorMessage.value = '混合品类导入请至少选择两个商品品类'
      return
    }
    // P0-B2：导入方式/默认品类/候选品类是一次 Revision 变更（09 §16 + v3.3 §4.1 规则 1），
    // 进入清洗页前先物化（首次或变更后）；409 冲突时停留本页并提示刷新
    uploading.value = true
    try {
      if (currentRevision.value == null || categoryRevisionDirty.value) {
        const ok = await materializeCategoryRevision()
        if (!ok) return
      }
      const mapping: Record<string, string> = {}
      for (const [header, field] of Object.entries(confirmedMapping.value)) {
        if (field) mapping[header] = field
      }
      setPreviewLayout(await getExcelAiPreviewData(batchId, mapping))
      errorMessage.value = ''
      currentStep.value = 3
      await classifyRowCategories()
    } catch (e) {
      errorMessage.value = e instanceof Error ? e.message : '加载确认映射的清洗预览失败'
    } finally {
      uploading.value = false
    }
  }

  /**
   * 从数据清洗页进入确认导入页（步骤 4）。
   * 仍有未确定品类的非跳过行时拦截（§20 前端拦截；后端 confirmAndImport 兜底再校验一次）。
   *
   * <p>P0-B2：rowCategorySelections 是带 expectedRevision 的 Preview Edit 命令（v3.3 §4.1 规则 3），
   * 清洗页的人工修改（含组级/批量设置）先在此时物化为新 Revision，再进入确认页。</p>
   *
   * @return false 表示被拦截（未确定品类或物化失败），由视图展示未确定行（如开启「只看未确定商品」过滤）
   */
  async function handleGoToConfirmStep(restored: number[] = []): Promise<boolean> {
    if (skippedRows.value.size > 0 && !previewData.value.some(row =>
      !skippedRows.value.has(row.rowIndex) && (restored.includes(row.rowIndex) || (!row.systemExcluded && !systemFilteredRows.value.has(row.rowIndex)))
    )) {
      errorMessage.value = '没有可导入的商品，请至少恢复一件商品后继续'
      return false
    }
    if (categoryMode.value && categoryRevisionDirty.value) {
      const ok = await materializeCategoryRevision()
      if (!ok) return false
    }
    const undetermined = undeterminedCategoryRowIndexes.value
    if (undetermined.length > 0 && !mappingResponse.value?.entryTask) {
      errorMessage.value = `仍有 ${undetermined.length} 行商品品类未确定，请完成数据清洗后再执行导入`
      return false
    }
    errorMessage.value = ''
    currentStep.value = 4
    return true
  }

  /**
   * 根据导入结果构建识别任务列表。
   * 优先使用后端的 tasks 配对（taskId ↔ rspuId），缺失时回退旧的索引配对逻辑。
   * taskId 为 null 的 RSPU 没有识别任务（如无图片），不进入轮询列表。
   */
  function buildTaskList(result: ExcelAiImportResult) {
    const pairs = result.tasks && result.tasks.length > 0
      ? result.tasks
      : result.taskIds.map((taskId, i) => ({ taskId, rspuId: result.rspuIds[i] }))
    pairs
      .filter((pair): pair is { taskId: string; rspuId: string } => pair.taskId != null)
      .forEach((pair, i) => {
        taskList.value.push({
          taskId: pair.taskId,
          rspuId: pair.rspuId,
          fileName: `产品 ${i + 1}`,
          imageIds: [],
          status: 'pending',
          progress: 0,
          result: {},
          errorMessage: ''
        })
      })
  }

  const {
    batchRecovering,
    batchProgress,
    stopBatchPolling,
    recoverFromBatchStatus,
    startBatchStatusPolling,
    tryRecoverImportResult
  } = useExcelBatchRecovery({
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
  })

  function clearAll() {
    submitGeneration++
    uploading.value = false
    fileList.value = []
    mappingResponse.value = null
    confirmedMapping.value = {}
    confirmedCategoryMapping.value = {}
    selectedPriceColumns.value = []
    priceColumnRoles.value = {}
    sheets.value = []
    currentSheetIndex.value = 0
    defaultFactoryCode.value = ''
    defaultShippingFrom.value = ''
    defaultMoq.value = 1
    defaultProductLevel.value = null
    defaultMaterialCode.value = null
    saveAsTemplate.value = false
    templateName.value = ''
    previewData.value = []
    preview.previewGroups.value = []
    preview.productHeaders.value = []
    preview.variantHeaders.value = []
    previewEdits.value = {}
    skippedRows.value = new Set()
    rowImageOverrides.value = {}
    importResult.value = null
    taskList.value = []
    batchProgress.value = { processedRows: 0, totalRows: 0 }
    currentStep.value = 1
    errorMessage.value = ''
    categoryHint.value = null
    categoryMode.value = null
    candidateCategoryCodes.value = []
    resetRowCategoryState()
    currentRevision.value = null
    categoryRevisionDirty.value = false
    updateIfExists.value = false
    stopPolling()
    stopBatchPolling()
    cancelPreview()
    uploadAbortController?.abort()
    uploadAbortController = null
    clearPersistedBatch()
  }

  return {
    ...preview,
    fileList,
    uploading,
    errorMessage,
    currentStep,
    undeterminedCategoryRowIndexes,
    missingProductLevelRowCount,
    importResult,
    importFailures,
    importReviewNotes,
    taskList,
    batchProgress,
    pendingTaskCount,
    batchRecovering,
    handleImport,
    handleReimportWithUpdate,
    handleGoToCleanStep,
    handleGoToConfirmStep,
    clearAll,
    restoreFromStorage,
    ensurePolling,
    stopPolling
  }
})
