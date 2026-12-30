<script setup lang="ts">
import {
  NAlert, NButton, NCard, NCheckbox, NCollapse, NCollapseItem, NDataTable, NInput, NInputNumber,
  NModal, NProgress, NRadioButton, NRadioGroup, NSelect, NSpace, NSpin, NTag, NText,
  NUpload, NUploadDragger, useDialog, useMessage
} from 'naive-ui'
import {
  ref, computed, h, watch, onMounted, onUnmounted
} from 'vue'
import { storeToRefs } from 'pinia'
import { useExcelImportStore } from '@/stores/excelImport'
import type { TaskItem } from '@/types/task'
import type { PriceColumnImportMode } from '@/types/product'
import type { EntryRecord } from '@/types/entryTask'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelMappingColumns } from '@/composables/useExcelMappingColumns'
import { useImportOptions } from '@/composables/useImportOptions'
import { useImportTaskColumns } from '@/composables/useImportTaskColumns'
import ExcelImportResultPanel from '@/components/excel-import/ExcelImportResultPanel.vue'
import ExcelCleanReviewView from '@/components/excel-import/ExcelCleanReviewView.vue'
import ExcelSourcePreview from '@/components/excel-import/ExcelSourcePreview.vue'
import EntrySourceRows from '@/components/excel-import/EntrySourceRows.vue'
import EntryPriceReview from '@/components/excel-import/EntryPriceReview.vue'
import EntryBookReview from '@/components/excel-import/EntryBookReview.vue'
import { useEntryNavigation } from '@/components/excel-import/useEntryNavigation'
import { useEntryNames } from '@/components/excel-import/useEntryNames'
import { useExcelNameCategories } from '@/components/excel-import/useExcelNameCategories'
import EntryConfirmation from '@/components/excel-import/EntryConfirmation.vue'
import EntryRecords from '@/components/excel-import/EntryRecords.vue'

const entry = useEntryTask()
const message = useMessage()

// 导入向导状态在 Pinia 中，切换页面后返回进度不丢失；
// 上传/导入请求与识别轮询由 store 驱动，组件卸载不影响流程进行
const store = useExcelImportStore()
const {
  fileList,
  uploading,
  errorMessage,
  currentStep,
  mappingResponse,
  confirmedMapping,
  confirmedCategoryMapping,
  categoryHint,
  categoryMode,
  candidateCategoryCodes,
  rowCategorySelections,
  rowCategorySourceTags,
  undeterminedCategoryRowIndexes,
  missingProductLevelRowCount,
  updateIfExists,
  importResult,
  importFailures,
  taskList,
  priceColumnRoles,
  unconfirmedPriceColumns,
  previewData,
  previewGroups,
  productHeaders,
  variantHeaders,
  previewEdits,
  skippedRows,
  rowImageOverrides,
  sheets,
  currentSheetIndex,
  currentSheetName,
  defaultFactoryCode,
  defaultShippingFrom,
  defaultMoq,
  defaultProductLevel,
  defaultMaterialCode,
  saveAsTemplate,
  templateName,
  hasSelectedFile,
  pendingTaskCount,
  batchRecovering,
  batchProgress
} = storeToRefs(store)
const { handlePreview, handleSwitchSheet, handleImport, handleGoToConfirmStep, updatePreviewEdit, toggleSkipRow, setRowsSkipped, uploadRowImage, removeRowImage, cloneRowImages, setGroupCategory, setGroupsCategory, resetRowCategoryState } = store

/** 下载标准导入模板（静态文件，web/public/templates 下） */
function downloadStandardTemplate() {
  const link = document.createElement('a')
  link.href = '/templates/产品导入标准模板.xlsx'
  link.download = '产品导入标准模板.xlsx'
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
}

const {
  categoryOptions, productLevelOptions, materialOptions, factoryOnly, factorySelectOptions, factoryNames,
  factorySelectFilter, categorySelectOptions, loadCategoryDicts, loadProductLevelDicts,
  loadMaterialDicts, loadFactories
} = useImportOptions({
  defaultFactoryCode, defaultShippingFrom
})

const dialog = useDialog()

function confirmRecordDeletion(record: EntryRecord) {
  const unsaved = Math.max(0, record.total - record.done)
  const detail = record.unmapped ? '将移除这份尚未配置的文件记录。'
    : unsaved ? '将同时删除 ' + unsaved + ' 款未入库草稿，删除后无法续办。' : '删除后无法从本记录查看入库结果。'
  const modal = dialog.warning({
    title: '删除录入记录？',
    content: () => h('div', [
      h('strong', record.name),
      h('p', '工厂 ' + record.factory + ' · 第 ' + (record.sheet + 1) + ' 张表 · 从第 ' + record.first_row + ' 行开始'),
      h('p', detail),
      h('div', '已入库的商品、图片和报价会保留。' + (record.collection ? '同批其他文件不受影响。' : ''))
    ]),
    positiveText: '删除记录',
    negativeText: '取消',
    positiveButtonProps: { type: 'error' },
    maskClosable: false,
    onPositiveClick: async () => {
      if (modal.loading || entry.busy || uploading.value) return false
      modal.loading = true
      try {
        const ok = await entry.removeRecord(record)
        if (ok) message.success('已删除录入记录')
        else {
          message.error(errorMessage.value || '记录已变化，请重新核对')
          await entry.refresh()
        }
      } finally {
        modal.loading = false
      }
    }
  })
}

// 变更导入方式后，上一方式下的行级品类预填/建议全部失效，回到未分类状态。
// P1-4 + Revision 语义：已有人工品类修改时先弹确认「变更将丢弃 N 行修改」，取消则还原选择；
// 确认变更（或首次选择）后标记品类配置脏，进入清洗页时物化为新 Revision（P0-B2）
let revertingModeChange = false
watch(categoryMode, (newMode, oldMode) => {
  if (revertingModeChange) {
    revertingModeChange = false
    return
  }
  const editedCount = Object.keys(rowCategorySelections.value).length
  if (!oldMode || editedCount === 0) {
    resetRowCategoryState()
    if (newMode) store.categoryRevisionDirty = true
    return
  }
  dialog.warning({
    title: '变更导入方式',
    content: `变更导入方式将丢弃 ${editedCount} 行已设置的商品品类（该修改会生成新的快照版本），确定继续吗？`,
    positiveText: '确定变更',
    negativeText: '取消',
    onPositiveClick: () => {
      resetRowCategoryState()
      store.categoryRevisionDirty = true
    },
    onNegativeClick: () => {
      revertingModeChange = true
      categoryMode.value = oldMode
    }
  })
})

// 默认品类 / 候选品类 / 字段映射 / 品类归一确认值的变更同样是一次 Revision 变更（09 §16）
watch([categoryHint, candidateCategoryCodes], () => {
  if (categoryMode.value) store.categoryRevisionDirty = true
}, { deep: true })
watch(confirmedMapping, () => {
  if (categoryMode.value) store.categoryRevisionDirty = true
}, { deep: true })
watch(confirmedCategoryMapping, () => {
  if (categoryMode.value) store.categoryRevisionDirty = true
}, { deep: true })

/** 存在「出厂价」角色的价格列时，默认工厂编码必填（与后端 confirmAndImport 校验一致） */
const displayedPrices = computed(() => (mappingResponse.value?.priceColumns ?? []).filter(c =>
  !c.manualOnly || priceColumnRoles.value[c.header] === 'factory'))
const factoryRequired = computed(() =>
  (mappingResponse.value?.priceColumns ?? []).some(
    col => (priceColumnRoles.value[col.header] ?? 'factory') === 'factory'
  )
)

/** 导入进行中的处理进度百分比（总行数未知时退化为 0，进度条保持 processing 动画） */
const batchProgressPercent = computed(() => {
  const { processedRows, totalRows } = batchProgress.value
  if (!totalRows || totalRows <= 0) return 0
  return Math.min(100, Math.round((processedRows / totalRows) * 100))
})

/** 价格列只接收已整理好的含税出厂价。 */
const priceRoleOptions: { label: string; value: PriceColumnImportMode }[] = [
  { label: '含税出厂价', value: 'factory' },
  { label: '不导入', value: 'none' }
]

/** 批次正在 importing（恢复查询也失败时）提示用户可刷新查看结果；后端报文为「批次正在导入中，请稍后重试」 */
const isDuplicateImportError = computed(() => errorMessage.value.includes('正在导入中'))

function handleBeforeUnload(e: BeforeUnloadEvent) {
  if (entry.dirty || entry.busy || uploading.value || pendingTaskCount.value > 0) {
    e.preventDefault()
    e.returnValue = ''
  }
}

onMounted(() => {
  loadCategoryDicts()
  loadProductLevelDicts()
  loadMaterialDicts()
  loadFactories()
  void entry.refresh()
  // 刷新后按持久化的 batchId 恢复导入进度（无持久化时为空操作）
  void store.restoreFromStorage()
  // 从其他页面返回时，如仍有进行中的识别任务，恢复轮询展示进度
  if (pendingTaskCount.value > 0) {
    store.ensurePolling()
  }
  window.addEventListener('beforeunload', handleBeforeUnload)
})

onUnmounted(() => {
  // 刻意不停止轮询、不取消请求：导入流程由 store 驱动，跨页面持续进行
  window.removeEventListener('beforeunload', handleBeforeUnload)
})

const {
  taskColumns
} = useImportTaskColumns()

/** 复制图片的源行 rowIndex（商品校验视图与完整表格视图共用） */
const copiedImageRowIndex = ref<number | null>(null)

// 批次切换（换文件/切换 sheet 重新 preview）后，复制源行即失效，必须清空
watch(() => mappingResponse.value?.batchId, () => {
  copiedImageRowIndex.value = null
})

async function handleUploadRowImage(rowIndex: number, file: File) {
  const batchId = mappingResponse.value?.batchId
  if (!batchId) return
  try {
    await uploadRowImage(batchId, rowIndex, file)
    message.success('图片已上传')
  } catch (e) {
    const msg = e instanceof Error ? e.message : '上传行图片失败'
    message.error(msg)
    console.error('上传行图片失败', e)
  }
}

async function handleDeleteRowImage(rowIndex: number, tempImageKey: string) {
  const batchId = mappingResponse.value?.batchId
  if (!batchId) return
  try {
    await removeRowImage(batchId, rowIndex, tempImageKey)
  } catch (e) {
    const msg = e instanceof Error ? e.message : '删除行图片失败'
    message.error(msg)
    console.error('删除行图片失败', e)
  }
}

function handleCopyRowImages(rowIndex: number) {
  copiedImageRowIndex.value = rowIndex
}

async function handlePasteRowImages(targetRowIndex: number) {
  const sourceRowIndex = copiedImageRowIndex.value
  const batchId = mappingResponse.value?.batchId
  if (sourceRowIndex == null || !batchId || sourceRowIndex === targetRowIndex) return
  try {
    await cloneRowImages(batchId, sourceRowIndex, targetRowIndex)
    message.success('图片已粘贴')
  } catch (e) {
    const msg = e instanceof Error ? e.message : '粘贴行图片失败'
    message.error(msg)
    console.error('粘贴行图片失败', e)
  }
}

const { standardFieldOptions, mappingColumns, categoryMappingColumns, mappingRows, mappingHint } = useExcelMappingColumns({ categoryOptions })
const steps = ['上传报价表', '字段映射', '数据清洗', '确认入库']

// ===== 数据清洗（步骤 3） =====
const { showOnlyUndetermined, showOnlyFailed, cleaner, settingsPanel, priceSummary, editSource, openSettings } = useEntryNavigation()
const failedRowIndexes = computed(() =>
  importFailures.value.map(f => f.rowIndex).filter(n => n > 0)
)

/** 处理失败行：回数据清洗页并只看失败行；修正后重新导入时以更新模式提交
 * （Attempt 治理对「同 Revision + 同 Policy」的重放不会重跑，更新模式换新 Policy 才真正重试失败行） */
function handleFixFailedRows() {
  showOnlyFailed.value = true
  updateIfExists.value = true
  currentStep.value = 3
}

/** 图片预览弹窗状态 */
const imagePreviewVisible = ref(false)
const imagePreviewSrc = ref('')

function previewImage(src: string) {
  imagePreviewSrc.value = src
  imagePreviewVisible.value = true
}

function handleUpdatePreviewEdit(payload: { rowIndex: number; header: string; value: string | null }) {
  updatePreviewEdit(payload.rowIndex, payload.header, payload.value)
}

const confirmingCleanReview = ref(false)
const descriptions = computed(() => Object.entries(confirmedMapping.value)
  .filter(([, f]) => f?.split(',').includes('description')).map(([h]) => h))
const cleanGroups = computed(() => {
  const groups = previewGroups.value.filter(g => !entry.locked.has(g.representativeRowIndex))
  for (const r of previewData.value) {
    if (r.rowHint !== 'note' || entry.specs[r.rowIndex]?.rowAction !== 'restore' || entry.locked.has(r.rowIndex)) continue
    groups.push({ representativeRowIndex: r.rowIndex, externalCode: '', productName: r.suggestedName,
      productRawValues: r.rawValues, productMappedFieldByHeader: r.mappedFieldByHeader,
      images: r.images.filter(i => i.primaryCandidate), imageRowIndex: r.rowIndex,
      variants: [{ ...r, images: r.images.filter(i => !i.primaryCandidate) }] })
  }
  return groups.sort((a,b) => a.representativeRowIndex - b.representativeRowIndex)
})
const cleanIndexes = computed(() => new Set(cleanGroups.value.flatMap(g => g.variants.map(r => r.rowIndex))))
const cleanRows = computed(() => previewData.value.filter(r => cleanIndexes.value.has(r.rowIndex)))
const { enterCleanStep, pendingCategoryCount, categoryPreview, fillCategoriesByName } = useExcelNameCategories(cleanGroups, categoryOptions)
const entryNames = useEntryNames(cleanGroups, categorySelectOptions)
watch(currentStep, step => { if (step === 1) void entry.refresh() })
watch(() => fileList.value[0]?.file, (file, previous) => {
  if (previous && file !== previous && !factoryOnly.value) defaultFactoryCode.value = ''
})

/** 数据清洗 → 确认导入：先物化品类编辑命令为新 Revision；被拦截（仍有未确定品类行）时自动切到「只看未确定商品」 */
async function goToConfirmStep() {
  if (confirmingCleanReview.value) return
  confirmingCleanReview.value = true
  try {
    if (mappingResponse.value?.entryTask) {
      if (!await handleGoToConfirmStep(cleanRows.value.filter(r => r.rowHint === 'note').map(r => r.rowIndex))) return
      await entry.save()
      if (errorMessage.value) currentStep.value = 3
    } else if (!(await handleGoToConfirmStep()) && undeterminedCategoryRowIndexes.value.length > 0) {
      showOnlyUndetermined.value = true
    }
  } finally {
    confirmingCleanReview.value = false
  }
}

</script>

<template>
  <main class="entry" :class="{ intake: currentStep === 1 }">
    <header class="mast">
      <div class="identity">
        <h1>批量录入</h1>
        <span :title="entry.task?.fileName || fileList[0]?.name">{{ currentStep === 1 ? 'Excel 商品目录' : entry.task?.fileName || fileList[0]?.name || currentSheetName }}</span>
      </div>
      <ol aria-label="录入步骤">
        <li
          v-for="(step,index) in steps" :key="step" :class="{ complete: currentStep > index + 1 }"
          :aria-current="currentStep === index + 1 ? 'step' : undefined"
        >
          <b>{{ currentStep > index + 1 ? '✓' : index + 1 }}</b>{{ step }}
        </li>
      </ol>
    </header>
    <n-alert v-if="errorMessage" type="error" closable @close="errorMessage = ''">
      {{ errorMessage }}
      <template v-if="isDuplicateImportError">
        <br>该批次可能已在导入中或已完成，可刷新页面后查看导入结果。
      </template>
    </n-alert>

    <section v-if="currentStep === 1" class="start panel">
      <n-upload
        v-model:file-list="fileList" :default-upload="false" accept=".xlsx,.xls,.csv"
        multiple :max="32" :disabled="uploading" @change="fileList = $event.fileList"
      >
        <n-upload-dragger>
          <div class="drop">
            <svg viewBox="0 0 48 48" width="46" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true">
              <path d="M29 41H9V6h20l9 9v9M28 6v10h10M15 22h12m-12 6h7m-7 6h7M36 43V29m-6 6 6-6 6 6" />
            </svg>
            <h2>拖放报价表到这里，或点击选择</h2>
            <span>XLSX、XLS、CSV · 总计不超过 200 MB · 每张表最多 3000 行</span>
          </div>
        </n-upload-dragger>
      </n-upload>
      <div class="source">
        <h2>文件所属工厂</h2>
        <n-select
          :value="defaultFactoryCode || null" :options="factorySelectOptions" :disabled="uploading"
          @update:value="value => defaultFactoryCode = value || ''"
          placeholder="自动匹配，也可手动选择" clearable filterable :filter="factorySelectFilter"
        />
        <p>如需联合录入，先上传 Excel，再在数据清洗页选择同厂 PDF。每批只选同一家工厂。多文件将逐份核对首张工作表的首个区段，其余工作表和区段需另行处理。</p>
        <n-space align="center">
          <n-button type="primary" :disabled="!hasSelectedFile || uploading" :loading="uploading" @click="handlePreview">
            {{ fileList.length ? '读取 ' + fileList.length + ' 份文件' : '读取报价表' }}
          </n-button>
          <n-button text :disabled="uploading" @click="downloadStandardTemplate">下载标准模板</n-button>
        </n-space>
      </div>
    </section>

    <EntryRecords
      v-if="currentStep === 1 && entry.records.length"
      :records="entry.records"
      :factory-names="factoryNames"
      :busy="entry.busy || uploading"
      @open="record => record.unmapped ? store.openLinkedSource(record.id) : entry.resume(record.id)"
      @remove="confirmRecordDeletion"
    />

    <n-alert v-if="currentStep > 1 && fileList.length > 1" type="info">
      已关联 {{ fileList.length }} 份资料。逐份核对列映射和品类，保存后从录入记录继续同批其他文件。
    </n-alert>
    <!-- 步骤 2：确认映射 -->
    <n-card v-if="currentStep === 2" title="确认字段映射">
      <n-spin :show="uploading">
        <n-space vertical :size="16" :inert="uploading">
          <n-space v-if="sheets.length > 1" align="center">
            <span>工作表（Sheet）：</span>
            <n-select
              :value="currentSheetIndex"
              :options="sheets.map(s => ({ label: `${s.name}（约 ${s.rowCount} 行）`, value: s.index }))"
              :disabled="uploading"
              style="width: 300px;"
              @update:value="handleSwitchSheet"
            />
          </n-space>
          <n-alert v-if="sheets.length > 1" type="warning" :show-icon="false">
            切换工作表将重新识别字段映射，当前确认内容会被重置；每个工作表导入为独立批次。
          </n-alert>

          <n-alert v-if="mappingResponse?.sections && mappingResponse.sections.length > 1" type="warning">
            <n-space vertical>
              <strong>表头发生变化，检测到 {{ mappingResponse.sections.length }} 个区段</strong>
              相同表头的区段已合并。每次仅处理所选区段，切换后请重新核对字段和价格列。已保存的任务可从录入记录继续。
              <n-select
                :value="mappingResponse.sectionIndex" :disabled="uploading" filterable
                :options="mappingResponse.sections.map((part, index) => ({ label: '从第 ' + part.headerRow + ' 行起 · 同表头共 ' + part.sourceRows + ' 行', value: index }))"
                @update:value="(value: number) => store.switchSection(value)"
              />
            </n-space>
          </n-alert>
          <div class="config">
            <div>
              文件工厂 {{ mappingResponse?.suggestedFactoryCode ? '· 已匹配' : '' }}
              <n-select
                :value="defaultFactoryCode || null" :options="factorySelectOptions" @update:value="value => defaultFactoryCode = value || ''"
                :disabled="!!mappingResponse?.suggestedFactoryCode || !!entry.task" filterable
                :filter="factorySelectFilter" placeholder="搜索厂名或编码"
              />
            </div>
            <div>
              导入方式
              <n-radio-group v-model:value="categoryMode">
                <n-radio-button value="SINGLE">单一品类</n-radio-button>
                <n-radio-button value="MIXED">混合品类</n-radio-button>
              </n-radio-group>
            </div>
            <div v-if="categoryMode === 'MIXED'">
              {{ mappingResponse?.entryTask ? '优先品类（可选）' : '候选品类' }}
              <n-select
                v-model:value="candidateCategoryCodes" :options="categorySelectOptions"
                :placeholder="mappingResponse?.entryTask ? '自动匹配全部品类' : '至少选择两个品类'" multiple filterable clearable
              />
              <n-text v-if="mappingResponse?.entryTask" depth="3">按品名匹配全部启用品类，匹配到多个时优先参考所选项。</n-text>
            </div>
            <div v-else>
              默认商品品类 · 仅补空值
              <n-select
                v-model:value="categoryHint" :disabled="!categoryMode" :options="categorySelectOptions"
                placeholder="选择商品品类" filterable
              />
            </div>
            <div>
              默认产品等级 · 仅补空值
              <n-select
                v-model:value="defaultProductLevel"
                :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
                placeholder="可在确认时补选" clearable
              />
            </div>
          </div>
          <n-space align="center">
            <strong>工作表 · {{ currentSheetName }}</strong>
            <n-tag v-if="mappingResponse?.templateHit" size="small" type="success">{{ mappingResponse.templateName }}</n-tag>
            <span>已识别 {{ displayedPrices.length }} 个价格列，确认入库时核对。忽略的文字列不会入库。</span>
          </n-space>
          <n-collapse v-if="mappingResponse?.previewRows?.length">
            <n-collapse-item title="查看原表与内嵌图片" name="source-preview">
              <ExcelSourcePreview :batch-id="mappingResponse.batchId" :headers="mappingResponse.headers" :rows="mappingResponse.previewRows" />
            </n-collapse-item>
          </n-collapse>
          <n-checkbox v-if="!mappingResponse?.entryTask" v-model:checked="updateIfExists">
            当外部编码已存在时更新已有产品
          </n-checkbox>
          <p v-if="!mappingResponse?.entryTask" style="color: #999; font-size: 12px; margin: 0;">
            关闭 = 跳过已存在的产品；开启 = 更新已存在的产品信息与工厂报价。
          </p>

          <template v-if="mappingResponse?.entryTask">
            <n-alert v-if="descriptions.length > 1" type="info">
              {{ descriptions.join('、') }} 均映射为描述。保留多列将按原列名合并，可在下方选择“忽略此列”。
            </n-alert>
            <n-alert v-if="!factoryRequired && !unconfirmedPriceColumns.length" type="warning">
              当前仅建档，不生成供应报价。如需带价，请选择含税出厂价，或从下方可选的数字列中指定。
            </n-alert>
            <n-space v-for="col in displayedPrices.filter(c => c.role !== 'none')" :key="col.header" align="center">
              <n-select
                :value="priceColumnRoles[col.header] === 'review' ? null : priceColumnRoles[col.header]"
                :options="priceRoleOptions" placeholder="请选择价格用途"
                @update:value="(v: PriceColumnImportMode) => priceColumnRoles[col.header] = v"
                style="width: 190px"
              />
              <strong>{{ col.header }}</strong>
              <span>{{ col.role === 'review' ? '待核报价列 · ' : '' }}{{ mappingResponse.previewRows.map(r => r[col.header]).filter(Boolean).slice(0, 3).join(' / ') }}</span>
            </n-space>
            <n-text depth="3">材质档位沿用原表列名。下方可将未识别的数字列指定为含税出厂价。厂内型号只能选一列。</n-text>
          </template>
          <n-data-table
            :columns="mappingColumns"
            :data="mappingRows" :scroll-x="870" :bordered="false"
          />

          <n-card v-if="mappingResponse?.categoryMappings && mappingResponse.categoryMappings.length > 0" title="品类名归一" size="small">
            <n-alert type="info" :show-icon="false" style="margin-bottom: 12px;">
              请确认 Excel 中的品类名称对应的系统品类码，初始值为系统建议；无法归一的词可手动选择，或留空在数据清洗页逐行确定。
            </n-alert>
            <n-data-table
              :columns="categoryMappingColumns"
              :data="mappingResponse.categoryMappings"
              :bordered="true"
              :single-line="false"
            />
          </n-card>

          <div class="actions">
            <n-button @click="currentStep = 1">返回上传</n-button>
            <span class="warning">{{ mappingHint }}</span>
            <n-button type="primary" :loading="uploading" :disabled="!!mappingHint" @click="enterCleanStep">进入数据清洗 →</n-button>
          </div>
        </n-space>
      </n-spin>
    </n-card>

    <!-- 步骤 3：数据清洗 -->
    <section v-if="currentStep === 3" class="panel">
      <n-spin :show="uploading || confirmingCleanReview">
        <div class="clean-stage" :inert="uploading || confirmingCleanReview || entry.busy">
          <EntryPriceReview v-if="mappingResponse?.entryTask" />
          <EntrySourceRows v-if="mappingResponse?.entryTask" />
          <EntryBookReview v-if="mappingResponse?.entryTask" :key="mappingResponse.batchId" />
          <ExcelCleanReviewView
            ref="cleaner"
            :key="mappingResponse?.batchId"
            v-model:show-only-undetermined="showOnlyUndetermined"
            v-model:show-only-failed="showOnlyFailed"
            :failed-row-indexes="failedRowIndexes"
            :preview-data="cleanRows"
            :preview-groups="cleanGroups"
            :entry-names="entryNames"
            :product-headers="productHeaders"
            :variant-headers="variantHeaders"
            :preview-edits="previewEdits"
            :row-image-overrides="rowImageOverrides"
            :row-category-selections="rowCategorySelections"
            :row-category-source-tags="rowCategorySourceTags"
            :category-mode="categoryMode"
            :category-select-options="categorySelectOptions"
            :skipped-rows="skippedRows"
            :undetermined-category-row-indexes="undeterminedCategoryRowIndexes.filter(n => cleanIndexes.has(n))"
            :mapping-response="mappingResponse"
            :standard-field-options="standardFieldOptions"
            :copied-image-row-index="copiedImageRowIndex"
            @update:preview-edit="handleUpdatePreviewEdit"
            @toggle-skip-row="toggleSkipRow"
            @set-rows-skipped="setRowsSkipped"
            @set-group-category="setGroupCategory"
            @set-groups-category="setGroupsCategory"
            @preview-image="previewImage"
            @upload-row-image="handleUploadRowImage"
            @delete-row-image="handleDeleteRowImage"
            @copy-row-images="handleCopyRowImages"
            @paste-row-images="handlePasteRowImages"
          />

          <div class="actions clean">
            <n-button quaternary class="back" :disabled="confirmingCleanReview || entry.busy || !!entry.done.length" @click="currentStep = 2">
              <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M16 10H4m5-5-5 5 5 5" /></svg>
              返回映射
            </n-button>
            <div class="scope-hint">
              <template v-if="entry.done.length">已锁定 {{ entry.done.length }} 款已入库商品。 </template>
              <template v-if="pendingCategoryCount">{{ categoryPreview }}</template>
              <template v-else>此处勾选仅用于批量调整<template v-if="mappingResponse?.entryTask">，下一步再选择入库商品</template></template>
            </div>
            <n-button v-if="pendingCategoryCount" @click="fillCategoriesByName">
              按品名补全 {{ pendingCategoryCount }} 行品类
            </n-button>
            <div v-if="mappingResponse?.entryTask && entry.savedAt && !entry.dirty" class="saved" role="status">
              <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m3 10 4 4 10-9" /></svg>
              已保存 {{ entry.savedAt }}
            </div>
            <n-button v-if="mappingResponse?.entryTask" :loading="entry.busy && !confirmingCleanReview" @click="entry.save">
              保存草稿
            </n-button>
            <n-button type="primary" :loading="confirmingCleanReview" :disabled="entry.busy" @click="goToConfirmStep">
              核对入库清单
              <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M4 10h12m-5-5 5 5-5 5" /></svg>
            </n-button>
          </div>
        </div>
      </n-spin>
    </section>

    <!-- 步骤 4：价格/工厂配置与导入 -->
    <section v-if="currentStep === 4 && !importResult && !batchRecovering" :inert="entry.busy">
      <n-space vertical :size="16">
        <details ref="settingsPanel" class="panel settings" :open="!!unconfirmedPriceColumns.length || !!(missingProductLevelRowCount && !defaultProductLevel) || !defaultFactoryCode || !mappingResponse?.entryTask">
          <summary>工厂 {{ defaultFactoryCode || '待选择' }} · {{ priceSummary }} · {{ defaultProductLevel || '按原表等级' }} <span>核对价格、默认值和模板</span></summary>
          <div class="settings-body">
            <n-card v-if="displayedPrices.length" title="含税出厂价" size="small">
              <n-space vertical :size="12">
                <n-alert type="info" :show-icon="false">
                  仅录入含税出厂价。单价列默认按含税出厂价处理，销售价由品类或全局倍率计算。
                </n-alert>
                <n-alert v-if="unconfirmedPriceColumns.length" type="warning">
                  请确认 {{ unconfirmedPriceColumns.join('、') }} 是否为含税出厂价，其余价格列请选择不导入。
                </n-alert>
                <n-space
                  v-for="col in displayedPrices"
                  :key="col.header"
                  align="center"
                  justify="space-between"
                >
                  <span>{{ col.header }}（材质：{{ col.materialName || '未知' }}）</span>
                  <n-select
                    :value="priceColumnRoles[col.header] === 'review' ? null : priceColumnRoles[col.header] ?? 'factory'"
                    :options="priceRoleOptions"
                    :disabled="col.role === 'none' && !col.manualOnly"
                    placeholder="请选择价格用途"
                    style="width: 260px;"
                    @update:value="(value: PriceColumnImportMode) => priceColumnRoles[col.header] = value"
                  />
                </n-space>
              </n-space>
            </n-card>

            <n-card title="默认工厂信息" size="small">
              <n-space vertical :size="12">
                <n-alert v-if="missingProductLevelRowCount > 0 && !defaultProductLevel" type="warning">
                  有 {{ missingProductLevelRowCount }} 行缺少产品等级，请选择默认产品等级后再导入。
                </n-alert>
                <n-space align="center" wrap>
                  <span class="factory-field-label">
                    <span v-if="factoryRequired" class="required-star">*</span>工厂编码
                  </span>
                  <n-select
                    v-model:value="defaultFactoryCode"
                    :disabled="!!entry.task"
                    :options="factorySelectOptions"
                    placeholder="搜索工厂名称 / 编码 / 地区"
                    clearable
                    filterable
                    :filter="factorySelectFilter"
                    style="width: 320px;"
                  />
                  <n-text v-if="factoryRequired" depth="3" style="font-size: 12px;">
                    文件工厂已确定，全部商品和报价均归属此厂
                  </n-text>
                </n-space>
                <n-space align="center" wrap>
                  <span class="factory-field-label">发货地</span>
                  <n-input v-model:value="defaultShippingFrom" placeholder="默认发货地（可选）" style="width: 180px;" />
                  <span class="factory-field-label">MOQ</span>
                  <n-input-number v-model:value="defaultMoq" placeholder="默认 MOQ（可选）" :min="1" style="width: 140px;" />
                </n-space>
                <n-space align="center" wrap>
                  <span class="factory-field-label">
                    <span v-if="missingProductLevelRowCount > 0" class="required-star">*</span>产品等级
                  </span>
                  <n-select
                    v-model:value="defaultProductLevel"
                    :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
                    :placeholder="missingProductLevelRowCount ? '请先选择产品等级' : '按原表等级'"
                    clearable
                    style="width: 200px;"
                  />
                  <span class="factory-field-label">默认材质</span>
                  <n-select
                    v-model:value="defaultMaterialCode"
                    :options="materialOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
                    placeholder="默认材质（可选）"
                    clearable
                    filterable
                    style="width: 200px;"
                  />
                </n-space>
                <n-text depth="3" style="font-size: 12px;">
                  默认产品等级只填补空值。原表各行已填的等级优先。默认材质用于价格列和数据行均无法识别材质时。
                </n-text>
              </n-space>
            </n-card>

            <n-card title="映射模板" size="small">
              <n-space align="center">
                <n-checkbox v-model:checked="saveAsTemplate">
                  保存为映射模板（下次同结构表头自动套用）
                </n-checkbox>
                <n-input
                  v-if="saveAsTemplate"
                  v-model:value="templateName"
                  placeholder="模板名称，如：XX 工厂标准报价模板"
                  style="width: 320px;"
                  :maxlength="128"
                />
              </n-space>
            </n-card>
            <n-button v-if="mappingResponse?.entryTask && entry.dirty" :loading="entry.busy" :disabled="!!entry.task?.active" @click="entry.save">保存并重新核对清单</n-button>
          </div>
        </details>
        <n-space v-if="!mappingResponse?.entryTask">
          <n-button :disabled="uploading || entry.busy || !!entry.task?.active" @click="currentStep = 3">
            上一步
          </n-button>
          <n-button
            type="primary"
            :loading="uploading"
            v-if="!mappingResponse?.entryTask"
            :disabled="unconfirmedPriceColumns.length > 0 || (missingProductLevelRowCount > 0 && !defaultProductLevel)"
            @click="handleImport"
          >
            开始导入
          </n-button>
        </n-space>
        <EntryPriceReview v-if="mappingResponse?.entryTask" />
        <n-space v-if="pendingCategoryCount && entry.task" align="center">
          <n-text>按原表品名可补全{{ categoryPreview }}。已选品类保持不变。</n-text>
          <n-button :disabled="entry.busy" @click="fillCategoriesByName">补全品类并保存草稿</n-button>
        </n-space>
        <EntryConfirmation v-if="mappingResponse?.entryTask" :categories="categoryOptions" @clean="editSource" @settings="openSettings" />
      </n-space>
    </section>

    <n-card v-if="currentStep === 4 && batchRecovering" title="导入进行中">
      <n-space vertical :size="16">
        <n-alert type="info" :show-icon="true">
          导入已在后台执行中（大行量含图片下载/存储，可能需要数分钟）。完成后将自动展示结果，请勿重复提交。
        </n-alert>
        <n-progress
          type="line"
          :percentage="batchProgressPercent"
          indicator-placement="inside"
          processing
        />
        <n-text depth="3" style="font-size: 13px;">
          已处理 {{ batchProgress.processedRows }} / {{ batchProgress.totalRows || '—' }} 行
        </n-text>
      </n-space>
    </n-card>

    <ExcelImportResultPanel @fix-failed-rows="handleFixFailedRows" />

    <!-- 识别任务：紧凑表格 + 固定高度滚动，任务增多时不再撑长页面 -->
    <n-card v-if="taskList.length > 0" title="识别任务">
      <n-spin :show="pendingTaskCount > 0">
        <n-data-table
          :columns="taskColumns"
          :data="taskList"
          size="small"
          :max-height="360"
          :row-key="(row: TaskItem) => row.taskId"
        />
      </n-spin>
    </n-card>

    <!-- 图片预览弹窗 -->
    <n-modal
      v-model:show="imagePreviewVisible"
      preset="card"
      title="图片预览"
      style="width: 680px;"
    >
      <img :src="imagePreviewSrc" style="width: 100%; border-radius: 8px;">
    </n-modal>
  </main>
</template>

<style scoped src="../styles/views/ProductExcelAiImportView.css"></style>
