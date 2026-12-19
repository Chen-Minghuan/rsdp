<script setup lang="ts">
import { ref, computed, h, watch, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import { NSelect, NTag, NInput, NUpload, NButton, NSpace, NProgress, useMessage, useDialog, type DataTableColumns } from 'naive-ui'
import type { SelectFilter } from 'naive-ui'
import { listDicts } from '@/api/dict'
import { listFactories } from '@/api/factory'
import { getExcelAiImportRows } from '@/api/product'
import { useExcelImportStore } from '@/stores/excelImport'
import ExcelCleanReviewView from '@/components/excel-import/ExcelCleanReviewView.vue'
import ExcelSourcePreview from '@/components/excel-import/ExcelSourcePreview.vue'
import StatusPill from '@/components/StatusPill.vue'
import { useUserStore } from '@/stores/user'
import type { TaskItem } from '@/types/task'
import type { DictItem } from '@/types/dict'
import type { Factory } from '@/types/factory'
import type { ExcelAiImportFailure, CategoryMappingItem, PriceColumnImportMode, ExcelImportRow, UnmappedColumnInfo } from '@/types/product'

import EntryConfirmation from '@/components/excel-import/EntryConfirmation.vue'
import { useEntryTask } from '@/stores/entryTask'

const entry = useEntryTask()
const router = useRouter()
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
  importReviewNotes,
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
const { handlePreview, handleSwitchSheet, handleImport, handleReimportWithUpdate, clearAll, handleGoToCleanStep, handleGoToConfirmStep, updatePreviewEdit, toggleSkipRow, setRowsSkipped, uploadRowImage, removeRowImage, cloneRowImages, setGroupCategory, setGroupsCategory, resetRowCategoryState } = store

/** 下载标准导入模板（静态文件，web/public/templates 下） */
function downloadStandardTemplate() {
  const link = document.createElement('a')
  link.href = '/templates/产品导入标准模板.xlsx'
  link.download = '产品导入标准模板.xlsx'
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
}

// 兜底可映射字段清单：优先使用 preview 响应下发的 standardFields（后端 ExcelAiStandardFields）。
// 同步义务：字段真实出处是后端 ExcelAiImportService 的 AI 映射提示词标准字段列表，
// 新增/删除字段需同步 后端提示词 + ExcelAiStandardFields + 本清单 三处。
const STANDARD_FIELDS = [
  { label: '（不映射）', value: '' },
  { label: '品类码 (categoryCode)', value: 'categoryCode' },
  { label: '外部编码 (externalCode)', value: 'externalCode' },
  { label: '产品名称 (productName)', value: 'productName' },
  { label: '描述/配置说明 (description)', value: 'description' },
  { label: '风格 (positioningLabel)', value: 'positioningLabel' },
  { label: '主色 (colorPrimaryName)', value: 'colorPrimaryName' },
  { label: '材质标签 (materialTags)', value: 'materialTags' },
  { label: '场景标签 (sceneTags)', value: 'sceneTags' },
  { label: '产品等级 (productLevel)', value: 'productLevel' },
  { label: '保修年限 (warrantyYears)', value: 'warrantyYears' },
  { label: '参考价格带 (referencePriceBand)', value: 'referencePriceBand' },
  { label: '二级品类 (productTypeCode)', value: 'productTypeCode' },
  { label: '六维标签 (sixDimTags)', value: 'sixDimTags' },
  { label: '关键规格 (keySpecs)', value: 'keySpecs' },
  { label: '主图URL (primaryImageUrl)', value: 'primaryImageUrl' },
  { label: '详情图URLs (detailImageUrls)', value: 'detailImageUrls' },
  { label: '变体显示名称 (variantDisplayName)', value: 'variantDisplayName' },
  { label: '尺寸码 (sizeCode)（仅字典码 S/M/L/SINGLE，尺寸数值请选尺寸文字）', value: 'sizeCode' },
  { label: '颜色码 (colorCode)（仅字典码，颜色名请选主色）', value: 'colorCode' },
  { label: '材质码 (materialCode)（仅字典码 WO/PE/FA，材质名请选材质标签）', value: 'materialCode' },
  { label: '尺寸文字 (dimensions)（W*D*H 数值尺寸选这个）', value: 'dimensions' },
  { label: '数量/件数 (quantity)', value: 'quantity' },
  { label: '交期天数 (leadTimeDays)', value: 'leadTimeDays' }
]

/** 可映射字段下拉选项：优先用 preview 响应下发值，硬编码 STANDARD_FIELDS 兜底 */
const standardFieldOptions = computed(() =>
  mappingResponse.value?.standardFields?.length ? mappingResponse.value.standardFields : STANDARD_FIELDS
)

const categoryOptions = ref<DictItem[]>([])
const productLevelOptions = ref<DictItem[]>([])
const materialOptions = ref<DictItem[]>([])
const factoryOptions = ref<Factory[]>([])
const userStore = useUserStore()
const factoryOnly = computed(() => userStore.hasRole('FACTORY_ADMIN') && !userStore.isPlatformStaff)
const boundFactories = computed(() => userStore.userInfo?.factoryCodes ?? [])

watch([factoryOnly, boundFactories, defaultFactoryCode], ([scoped, codes, selected]) => {
  if (!scoped) return
  if (codes.length === 1) defaultFactoryCode.value = codes[0]
  else if (selected && !codes.includes(selected)) defaultFactoryCode.value = ''
}, { immediate: true })

/** 工厂等级展示顺序与名称（S→A→B→C→其他） */
const FACTORY_LEVEL_ORDER: Record<string, number> = { S: 0, A: 1, B: 2, C: 3 }
const FACTORY_LEVEL_NAMES: Record<string, string> = { S: 'S级战略厂', A: 'A级核心厂', B: 'B级合作厂', C: 'C级备选厂' }

/**
 * 工厂选择器选项：按等级分组 + 组内按编码排序；
 * label 含名称/编码，地区作为辅助描述，搜索对三者全文匹配（NSelect filter 默认按 label）。
 */
const factorySelectOptions = computed(() => {
  const groups = new Map<string, Factory[]>()
  for (const f of factoryOptions.value) {
    if (factoryOnly.value && !boundFactories.value.includes(f.factoryCode)) continue
    const key = f.factoryLevel && FACTORY_LEVEL_ORDER[f.factoryLevel] != null ? f.factoryLevel : 'Z'
    if (!groups.has(key)) groups.set(key, [])
    groups.get(key)!.push(f)
  }
  return [...groups.entries()]
    .sort((a, b) => (FACTORY_LEVEL_ORDER[a[0]] ?? 9) - (FACTORY_LEVEL_ORDER[b[0]] ?? 9))
    .map(([level, factories]) => ({
      type: 'group' as const,
      label: `${FACTORY_LEVEL_NAMES[level] ?? '其他'}（${factories.length}）`,
      key: `group-${level}`,
      children: factories
        .sort((a, b) => a.factoryCode.localeCompare(b.factoryCode))
        .map(f => ({
          label: `${f.factoryName}（${f.factoryCode}）${f.region ? ` · ${f.region}` : ''}`,
          value: f.factoryCode
        }))
    }))
})

/** 工厂搜索：对名称/编码/地区全文忽略大小写匹配（分组选项的 label 已含三段信息） */
const factorySelectFilter: SelectFilter = (pattern, option) => {
  if (!pattern.trim()) return true
  const label = typeof option.label === 'string' ? option.label : ''
  return label.toLowerCase().includes(pattern.trim().toLowerCase())
}

// 选定报价归属工厂后，用工厂档案预填发货地等工厂字段（第 4 步仍可修改）
watch(defaultFactoryCode, (code) => {
  const factory = factoryOptions.value.find(f => f.factoryCode === code)
  if (factory) {
    defaultShippingFrom.value = factory.shippingFrom || factory.region || ''
  }
})

/** 商品品类下拉选项（全量有效字典：AI 可选范围受限，人工修改可选全部品类） */
const categorySelectOptions = computed(() =>
  categoryOptions.value.map(d => ({ label: d.dictName, value: d.dictCode }))
)

const dialog = useDialog()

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

/** 导入结果结论：success 全部成功 / partial 部分成功 / failed 全部失败 / empty 无数据行导入 */
const importOutcome = computed<'success' | 'partial' | 'failed' | 'empty' | null>(() => {
  const r = importResult.value
  if (!r) return null
  if (r.failedCount > 0 && r.successCount > 0) return 'partial'
  if (r.failedCount > 0) return 'failed'
  if (r.successCount > 0) return 'success'
  return 'empty'
})

const outcomeAlertType = computed(() => {
  switch (importOutcome.value) {
    case 'success': return 'success'
    case 'partial': return 'warning'
    case 'failed': return 'error'
    default: return 'info'
  }
})

const outcomeText = computed(() => {
  const r = importResult.value
  if (!r) return ''
  const skipped = r.skippedCount ?? 0
  const skippedText = skipped > 0 ? `，${skipped} 行跳过` : ''
  let base: string
  switch (importOutcome.value) {
    case 'success':
      base = `导入完成：${r.successCount} 行全部成功${skippedText}`
      break
    case 'partial':
      base = `部分导入成功：成功 ${r.successCount} 行，失败 ${r.failedCount} 行${skippedText}，失败明细见下方表格`
      break
    case 'failed':
      base = `导入失败：${r.failedCount} 行未导入成功${skippedText}，请根据下方失败明细修正后重新导入`
      break
    default:
      base = `没有数据行被导入${skipped > 0 ? `（${skipped} 行被跳过）` : ''}`
  }
  if (pendingTaskCount.value > 0) {
    base += `；另有 ${pendingTaskCount.value} 个 AI 识别任务仍在进行，进度见下方「识别任务」`
  }
  return base
})

/** 价格列只接收已整理好的含税出厂价。 */
const priceRoleOptions: { label: string; value: PriceColumnImportMode }[] = [
  { label: '含税出厂价', value: 'factory' },
  { label: '不导入', value: 'none' }
]

/** 批次正在 importing（恢复查询也失败时）提示用户可刷新查看结果；后端报文为「批次正在导入中，请稍后重试」 */
const isDuplicateImportError = computed(() => errorMessage.value.includes('正在导入中'))

async function loadCategoryDicts() {
  try {
    categoryOptions.value = await listDicts('category')
  } catch (e) {
    console.error('加载品类字典失败', e)
  }
}

async function loadProductLevelDicts() {
  try {
    productLevelOptions.value = await listDicts('factory_level')
  } catch (e) {
    console.error('加载产品等级字典失败', e)
  }
}

async function loadMaterialDicts() {
  try {
    materialOptions.value = await listDicts('material')
  } catch (e) {
    console.error('加载材质字典失败', e)
  }
}

async function loadFactories() {
  try {
    factoryOptions.value = await listFactories()
  } catch (e) {
    console.error('加载工厂列表失败', e)
  }
}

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

function statusText(status: TaskItem['status']) {
  switch (status) {
    case 'pending':
      return '等待中'
    case 'processing':
      return '识别中'
    case 'done':
      return '已完成'
    case 'partial_success':
      return '部分成功'
    case 'failed':
      return '失败'
    default:
      return '未知'
  }
}

function goToProduct(rspuId: string) {
  router.push(`/products/${rspuId}`)
}

/** 识别任务紧凑表格列：固定高度内滚动，任务多时不再撑长页面 */
const taskColumns: DataTableColumns<TaskItem> = [
  {
    title: '状态',
    key: 'status',
    width: 96,
    render: (row) => h(StatusPill, { value: row.status, label: statusText(row.status) })
  },
  {
    title: '文件',
    key: 'fileName',
    ellipsis: { tooltip: true }
  },
  {
    title: '进度',
    key: 'progress',
    width: 180,
    render: (row) => h(NProgress, {
      percentage: row.progress,
      processing: row.status === 'pending' || row.status === 'processing',
      status: row.status === 'failed' ? 'error' : 'default'
    })
  },
  {
    title: '异常',
    key: 'errorMessage',
    width: 200,
    ellipsis: { tooltip: true },
    render: (row) => {
      if (row.errorMessage) return h('span', { style: 'color: #d03050;' }, row.errorMessage)
      if (row.pollError) return h('span', { style: 'color: #f0a020;' }, `进度查询异常：${row.pollError}`)
      return '-'
    }
  },
  {
    title: '操作',
    key: 'actions',
    width: 90,
    render: (row) => row.rspuId
      ? h(NButton, { size: 'small', onClick: () => goToProduct(row.rspuId) }, { default: () => '查看产品' })
      : null
  }
]

function goToProductList() {
  router.push('/products')
}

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

/** 内嵌图片列提示映射：表头 → 图片数量（后端预览时锚点扫描下发） */
const imageColumnHintMap = computed(() =>
  new Map((mappingResponse.value?.imageColumnHints ?? []).map(h => [h.header, h.imageCount]))
)

/** 原始表头列渲染：含内嵌图片的列带"自动提取"提示标 */
function renderHeaderWithImageHint(header: string) {
  const count = imageColumnHintMap.value.get(header)
  if (!count) return header
  return h(NSpace, { align: 'center', size: 4, wrap: false }, {
    default: () => [
      h('span', null, header),
      h(NTag, { size: 'tiny', type: 'success', bordered: false, title: '该列内嵌图片在导入时自动按行提取为主图/详情图，无需映射为 URL 字段' },
        { default: () => `🖼 ${count} 张图自动提取` })
    ]
  })
}

const mappingColumns = computed<DataTableColumns<{ header: string; value: string }>>(() => [
  {
    title: 'Excel 原始表头',
    key: 'header',
    render: (row) => renderHeaderWithImageHint(row.header)
  },
  {
    title: '映射到系统字段',
    key: 'value',
    render: (row) => {
      return h(NSelect, {
        value: confirmedMapping.value[row.header] ?? '',
        options: standardFieldOptions.value,
        style: 'width: 260px;',
        onUpdateValue: (value: string) => {
          confirmedMapping.value[row.header] = value
        }
      })
    }
  },
  {
    title: '样例值',
    key: 'sample',
    render: (row) => {
      const samples = mappingResponse.value?.previewRows
        .map(r => r[row.header])
        .filter(v => !!v)
        .slice(0, 2)
        .join(' / ') ?? ''
      return samples || '-'
    }
  }
])

/** 品类归一来源标签文案与颜色 */
function sourceTagText(source: CategoryMappingItem['source']) {
  switch (source) {
    case 'dict':
      return '字典匹配'
    case 'alias':
      return '别名库'
    case 'ai':
      return 'AI 建议'
    default:
      return '未归一'
  }
}

function sourceTagType(source: CategoryMappingItem['source']) {
  switch (source) {
    case 'dict':
      return 'success'
    case 'alias':
      return 'info'
    case 'ai':
      return 'info'
    default:
      return 'warning'
  }
}

const categoryMappingColumns = computed<DataTableColumns<CategoryMappingItem>>(() => [
  {
    title: 'Excel 原始品类值',
    key: 'rawValue'
  },
  {
    title: '建议来源',
    key: 'source',
    render: (row) => {
      return h(NTag, { size: 'small', type: sourceTagType(row.source) }, () => sourceTagText(row.source))
    }
  },
  {
    title: '归一到品类码',
    key: 'code',
    render: (row) => {
      return h(NSelect, {
        value: confirmedCategoryMapping.value[row.rawValue] ?? '',
        options: [
          { label: '（不映射）', value: '' },
          ...categoryOptions.value.map(d => ({ label: d.dictName, value: d.dictCode }))
        ],
        style: 'width: 260px;',
        onUpdateValue: (value: string) => {
          confirmedCategoryMapping.value[row.rawValue] = value
        }
      })
    }
  }
])

const unmappedColumnsColumns = computed<DataTableColumns<UnmappedColumnInfo>>(() => [
  {
    title: 'Excel 原始表头',
    key: 'header',
    render: (row) => renderHeaderWithImageHint(row.header)
  },
  {
    title: '样例值',
    key: 'sampleValues',
    render: (row) => row.sampleValues.slice(0, 2).join(' / ') || '-'
  },
  {
    title: '映射到系统字段',
    key: 'action',
    render: (row) => {
      return h(NSelect, {
        value: confirmedMapping.value[row.header] ?? '',
        options: standardFieldOptions.value,
        style: 'width: 260px;',
        onUpdateValue: (value: string) => {
          confirmedMapping.value[row.header] = value
        }
      })
    }
  }
])

// ===== 数据清洗（步骤 3） =====
/** 只看「商品品类未确定」的行（Step 3→4 被拦截时自动开启） */
const showOnlyUndetermined = ref(false)
/** 失败重导：只看失败行过滤（行号来自上次导入失败明细） */
const showOnlyFailed = ref(false)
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

watch(() => currentStep.value, (step) => {
  if (step === 1) showOnlyFailed.value = false
})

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
const cleanGroups = computed(() => previewGroups.value.filter(g => !entry.locked.has(g.representativeRowIndex)))
const cleanRows = computed(() => previewData.value.filter(r => !entry.locked.has(r.rowIndex)))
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
      if (!await handleGoToConfirmStep()) return
      await entry.save()
      if (errorMessage.value) currentStep.value = 3
    } else if (!(await handleGoToConfirmStep()) && undeterminedCategoryRowIndexes.value.length > 0) {
      showOnlyUndetermined.value = true
    }
  } finally {
    confirmingCleanReview.value = false
  }
}

const failureColumns: DataTableColumns<ExcelAiImportFailure> = [
  {
    title: '行号',
    key: 'rowIndex',
    render: (row) => row.rowIndex === 0 ? '批次级' : row.rowIndex
  },
  {
    title: '失败原因',
    key: 'reason'
  }
]

/** 行级明细弹窗状态 */
const showRowDetailModal = ref(false)
const rowDetailLoading = ref(false)
const rowDetailError = ref('')
const rowDetails = ref<ExcelImportRow[]>([])

/** 行状态分组（失败/跳过/成功/处理中），只展示有数据的分组 */
const groupedRowDetails = computed(() => {
  const groups = [
    { status: 'failed', label: '失败' },
    { status: 'skipped', label: '跳过' },
    { status: 'success', label: '成功' },
    { status: 'pending', label: '处理中' }
  ]
  return groups
    .map(g => ({ ...g, rows: rowDetails.value.filter(r => r.status === g.status) }))
    .filter(g => g.rows.length > 0)
})

/**
 * 打开行级明细弹窗并加载当前批次的逐行记录（含跳过/失败原因）。
 */
async function openRowDetails() {
  const batchId = importResult.value?.batchId
  if (!batchId) return
  showRowDetailModal.value = true
  rowDetailLoading.value = true
  rowDetailError.value = ''
  rowDetails.value = []
  try {
    rowDetails.value = await getExcelAiImportRows(batchId)
  } catch (e) {
    rowDetailError.value = e instanceof Error ? e.message : '行级明细加载失败'
  } finally {
    rowDetailLoading.value = false
  }
}

/** 原始值预览：rawData 为 JSON 字符串，提取前几个非空字段 */
function rowRawSummary(row: ExcelImportRow): string {
  if (!row.rawData) return '-'
  try {
    const obj = JSON.parse(row.rawData) as Record<string, unknown>
    const summary = Object.entries(obj)
      .filter(([, v]) => v !== null && v !== undefined && v !== '')
      .slice(0, 4)
      .map(([k, v]) => `${k}: ${String(v)}`)
      .join('；')
    return summary || '-'
  } catch {
    return row.rawData.slice(0, 80)
  }
}

const rowDetailColumns: DataTableColumns<ExcelImportRow> = [
  {
    title: '行号',
    key: 'excelRowNumber',
    width: 70
  },
  {
    title: '原始值',
    key: 'rawData',
    render: (row) => rowRawSummary(row)
  },
  {
    title: '原因',
    key: 'failureReason',
    width: 260,
    render: (row) => row.failureReason || '-'
  }
]
</script>

<template>
  <n-space vertical :size="24" style="padding: 24px;">
    <n-steps :current="currentStep" status="process">
      <n-step title="上传 Excel" description="读取报价表并匹配工厂" />
      <n-step title="确认字段映射" description="模板与表头规则，可手动调整" />
      <n-step title="数据清洗" description="预览并编辑原始数据" />
      <n-step title="确认入库" description="仅执行勾选的未完成商品" />
    </n-steps>

    <n-alert v-if="errorMessage" type="error" closable @close="errorMessage = ''">
      {{ errorMessage }}
      <template v-if="isDuplicateImportError">
        <br>该批次可能已在导入中或已完成，可刷新页面后查看导入结果。
      </template>
    </n-alert>

    <n-card v-if="currentStep === 1 && entry.records.length" title="录入记录" size="small">
      <n-list>
        <n-list-item v-for="record in entry.records" :key="record.id">
          <n-space align="center" justify="space-between">
            <span>{{ record.name }} · 第 {{ record.sheet + 1 }} 张表，从第 {{ record.first_row }} 行开始 · {{ record.factory }} · 已入库 {{ record.done }} / {{ record.total }}</span>
            <n-button :loading="entry.busy" @click="entry.resume(record.id)">
              {{ record.remaining ? '继续处理 ' + record.remaining + ' 件' : '查看结果' }}
            </n-button>
          </n-space>
        </n-list-item>
      </n-list>
    </n-card>

    <!-- 步骤 1：上传 -->
    <n-card v-if="currentStep === 1" title="上传 Excel 产品目录">
      <template #header-extra>
        <n-button size="small" tertiary @click="downloadStandardTemplate">
          下载标准导入模板
        </n-button>
      </template>
      <n-space vertical :size="16">
        <p style="color: #666;">
          支持 .xlsx / .xls / .csv（默认请求上限 200 MB，每个工作表最多 3000 行数据）。自动读取表头和内嵌图片。
          可使用「标准导入模板」整理报价。首次确认时可保存字段映射，之后同结构表格自动套用，核对后再入库。
        </p>
        <n-space align="center" wrap>
          <span>文件工厂（可留空）</span>
          <n-select
            v-model:value="defaultFactoryCode"
            :options="factorySelectOptions"
            placeholder="搜索工厂名称 / 编码 / 地区"
            filterable
            :filter="factorySelectFilter"
            style="width: 360px;"
          />
          <n-text depth="3" style="font-size: 12px;">
            每份文件对应一家工厂。优先匹配文件内厂名或编码，无法确定时手动选择。
          </n-text>
        </n-space>
        <n-upload
          v-model:file-list="fileList"
          :default-upload="false"
          accept=".xlsx,.xls,.csv"
          :max="1"
          @change="fileList = $event.fileList"
        >
          <n-button>选择 Excel 文件</n-button>
        </n-upload>

        <n-space>
          <n-button
            type="primary"
            :disabled="!hasSelectedFile || uploading"
            :loading="uploading"
            @click="handlePreview"
          >
            读取文件并匹配工厂
          </n-button>
        </n-space>
      </n-space>
    </n-card>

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
          <n-space v-if="mappingResponse?.entryTask" align="center">
            <strong>{{ mappingResponse.suggestedFactoryCode ? '已匹配工厂' : '请选择文件工厂' }}</strong>
            <n-select
              v-model:value="defaultFactoryCode" :options="factorySelectOptions"
              :disabled="!!mappingResponse.suggestedFactoryCode || !!entry.task" filterable
              :filter="factorySelectFilter" placeholder="搜索厂名或编码" style="width: 320px"
            />
          </n-space>
          <n-space v-if="currentSheetName" align="center">
            <span>当前 Sheet：</span>
            <n-tag type="info" :bordered="false">{{ currentSheetName }}</n-tag>
          </n-space>

          <n-alert v-if="mappingResponse?.templateHit" type="success" :show-icon="false">
            已套用映射模板「{{ mappingResponse.templateName }}」（表头结构匹配，未调用 AI 识别）。请检查映射是否符合预期。
          </n-alert>
          <n-alert v-else type="info" :show-icon="false">
            请核对表头匹配结果。单一品类可批量填充，混合品类按字典匹配，存疑商品可暂存。
          </n-alert>

          <!-- 原表预览：原始表格前 5 行（含内嵌图），供录入人确认每列映射去向 -->
          <n-collapse v-if="mappingResponse && mappingResponse.previewRows?.length">
            <n-collapse-item name="source-preview">
              <template #header>
                <span style="font-size: 13px;">
                  原表预览（前 {{ mappingResponse.previewRows.length }} 行 · 对照确认每列映射到哪个字段）
                </span>
              </template>
              <ExcelSourcePreview
                :batch-id="mappingResponse.batchId"
                :headers="mappingResponse.headers"
                :rows="mappingResponse.previewRows"
              />
            </n-collapse-item>
          </n-collapse>

          <!-- 导入方式（§4：per-sheet，放在 Step 2 顶部；SINGLE 复用 categoryHint，不并存两套品类选择） -->
          <div>
            <span><span class="required-star">*</span>导入方式</span>
            <n-radio-group v-model:value="categoryMode" style="display: block; margin-top: 8px;">
              <n-space vertical :size="8">
                <n-radio value="SINGLE">
                  单一品类导入
                  <span style="color: #999; font-size: 12px;">&nbsp;&nbsp;当前 Sheet 中的商品均属于同一个品类</span>
                </n-radio>
                <n-radio value="MIXED">
                  混合品类导入
                  <span style="color: #999; font-size: 12px;">&nbsp;&nbsp;当前 Sheet 中包含多个商品品类</span>
                </n-radio>
              </n-space>
            </n-radio-group>
          </div>
          <n-space v-if="categoryMode === 'SINGLE'" align="center">
            <span><span class="required-star">*</span>默认商品品类</span>
            <n-select
              v-model:value="categoryHint"
              :options="categorySelectOptions"
              placeholder="整批商品默认使用该品类"
              filterable
              style="width: 260px;"
            />
            <n-text depth="3" style="font-size: 12px;">
              行内类别列可识别的行以行内值为准，默认品类只补空值行；请在清洗时核对异常行
            </n-text>
          </n-space>
          <n-space v-if="categoryMode === 'MIXED'" align="center">
            <span><span class="required-star">*</span>该 Sheet 包含的品类</span>
            <n-select
              v-model:value="candidateCategoryCodes"
              :options="categorySelectOptions"
              placeholder="至少选择两个候选品类"
              multiple
              filterable
              style="width: 420px; max-width: 100%;"
            />
            <n-text depth="3" style="font-size: 12px;">
              未匹配的品类留空，可在数据清洗页批量选择
            </n-text>
          </n-space>

          <n-checkbox v-if="!mappingResponse?.entryTask" v-model:checked="updateIfExists">
            当外部编码已存在时更新已有产品
          </n-checkbox>
          <p v-if="!mappingResponse?.entryTask" style="color: #999; font-size: 12px; margin: 0;">
            关闭 = 跳过已存在的产品；开启 = 更新已存在的产品信息与工厂报价。
          </p>

          <n-data-table
            :columns="mappingColumns"
            :data="mappingResponse?.headers
              .filter(h => !mappingResponse?.priceColumns.some(p => p.header === h))
              .map(h => ({ header: h, value: confirmedMapping[h] ?? '' })) ?? []"
            :bordered="true"
            :single-line="false"
          />

          <n-card v-if="mappingResponse?.unmappedColumns && mappingResponse.unmappedColumns.length > 0" title="未映射列（工厂自定义列）" size="small">
            <n-alert type="warning" :show-icon="false" style="margin-bottom: 12px;">
              下列字段尚未映射，请核对是否需要保留。忽略的列不会入库。
            </n-alert>
            <n-data-table
              :columns="unmappedColumnsColumns"
              :data="mappingResponse.unmappedColumns"
              :bordered="true"
              :single-line="false"
            />
          </n-card>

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

          <n-space>
            <n-button @click="currentStep = 1">
              上一步
            </n-button>
            <n-button type="primary" :loading="uploading" :disabled="!defaultFactoryCode" @click="handleGoToCleanStep">
              下一步：数据清洗
            </n-button>
          </n-space>
        </n-space>
      </n-spin>
    </n-card>

    <!-- 步骤 3：数据清洗 -->
    <n-card v-if="currentStep === 3" title="数据清洗">
      <n-spin :show="uploading || confirmingCleanReview">
        <n-space vertical :size="16" :inert="uploading || confirmingCleanReview || entry.busy">
          <n-alert type="info" :show-icon="false">
            左侧选择商品，右侧核对字段与图片。保存后可从录入记录续办，下一步选择本次入库范围。
          </n-alert>

          <ExcelCleanReviewView
            v-model:show-only-undetermined="showOnlyUndetermined"
            v-model:show-only-failed="showOnlyFailed"
            :failed-row-indexes="failedRowIndexes"
            :preview-data="cleanRows"
            :preview-groups="cleanGroups"
            :product-headers="productHeaders"
            :variant-headers="variantHeaders"
            :preview-edits="previewEdits"
            :row-image-overrides="rowImageOverrides"
            :row-category-selections="rowCategorySelections"
            :row-category-source-tags="rowCategorySourceTags"
            :category-mode="categoryMode"
            :category-select-options="categorySelectOptions"
            :skipped-rows="skippedRows"
            :undetermined-category-row-indexes="undeterminedCategoryRowIndexes"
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

          <n-space>
            <n-button v-if="mappingResponse?.entryTask" :loading="entry.busy" @click="entry.save">
              {{ entry.savedAt && !entry.dirty ? '已保存 ' + entry.savedAt : '保存草稿' }}
            </n-button>
            <n-button :disabled="confirmingCleanReview || entry.busy || !!entry.done.length" @click="currentStep = 2">
              上一步
            </n-button>
            <n-button type="primary" :loading="confirmingCleanReview" :disabled="entry.busy" @click="goToConfirmStep">
              下一步：核对入库清单
            </n-button>
          </n-space>
        </n-space>
      </n-spin>
    </n-card>

    <!-- 步骤 4：价格/工厂配置与导入 -->
    <n-card v-if="currentStep === 4 && !importResult && !batchRecovering" title="价格与工厂配置" :inert="entry.busy">
      <n-space vertical :size="16">
        <n-alert type="info" :show-icon="false">
          核对文件工厂、价格列与默认值，保存草稿后勾选本次入库的商品。
        </n-alert>

        <n-card v-if="mappingResponse?.priceColumns && mappingResponse.priceColumns.length > 0" title="含税出厂价" size="small">
          <n-space vertical :size="12">
            <n-alert type="info" :show-icon="false">
              导入整理好的含税出厂金额，按尺寸和材质生成规格报价。销售价在商品列表单独设置。
            </n-alert>
            <n-alert v-if="unconfirmedPriceColumns.length" type="warning">
              请确认 {{ unconfirmedPriceColumns.join('、') }} 是否为含税出厂价，其余价格列请选择不导入。
            </n-alert>
            <n-space
              v-for="col in mappingResponse.priceColumns"
              :key="col.header"
              align="center"
              justify="space-between"
            >
              <span>{{ col.header }}（材质：{{ col.materialName || '未知' }}）</span>
              <n-select
                :value="priceColumnRoles[col.header] === 'review' ? null : priceColumnRoles[col.header] ?? 'factory'"
                :options="priceRoleOptions"
                :disabled="col.role === 'none'"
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
                placeholder="默认产品等级（可选）"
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

        <n-space>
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
        <EntryConfirmation v-if="mappingResponse?.entryTask" />
      </n-space>
    </n-card>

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

    <n-card v-if="currentStep === 4 && importResult" title="导入结果">
      <n-alert
        v-if="importOutcome"
        :type="outcomeAlertType"
        :show-icon="true"
        style="margin-bottom: 16px;"
      >
        {{ outcomeText }}
      </n-alert>
      <n-descriptions bordered :columns="3">
        <n-descriptions-item label="批次号">{{ importResult.batchId }}</n-descriptions-item>
        <n-descriptions-item v-if="currentSheetName" label="工作表">{{ currentSheetName }}</n-descriptions-item>
        <n-descriptions-item label="总行数">{{ importResult.totalRows }}</n-descriptions-item>
        <n-descriptions-item label="成功数">{{ importResult.successCount }}</n-descriptions-item>
        <n-descriptions-item label="失败数">{{ importResult.failedCount }}</n-descriptions-item>
        <n-descriptions-item label="跳过数">{{ importResult.skippedCount ?? 0 }}</n-descriptions-item>
      </n-descriptions>
      <p style="color: #999; font-size: 12px; margin: 8px 0 0;">
        跳过数包含说明行、重复表头及已存在被跳过的行；成功 + 失败 + 跳过 应与总行数相当。
      </p>

      <n-alert
        v-if="(importResult.skippedCount ?? 0) > 0"
        type="warning"
        :show-icon="true"
        style="margin-top: 16px;"
      >
        {{ importResult.skippedCount }} 行因已存在被跳过。如需用本批次数据更新这些产品，可以更新模式重新导入。
        <div style="margin-top: 8px;">
          <n-button
            type="primary"
            size="small"
            :loading="uploading"
            @click="handleReimportWithUpdate"
          >
            以更新模式重新导入
          </n-button>
        </div>
      </n-alert>

      <n-alert
        v-if="importResult.failedCount > 0"
        type="error"
        :show-icon="true"
        style="margin-top: 16px;"
      >
        {{ importResult.failedCount }} 行导入失败。可回到数据清洗页只看失败行，修正数据后直接重新导入（成功行按身份自动更新/跳过，不会重复建档）。
        <div style="margin-top: 8px;">
          <n-button
            type="primary"
            size="small"
            @click="handleFixFailedRows"
          >
            处理失败行
          </n-button>
        </div>
      </n-alert>

      <n-alert v-if="importReviewNotes.length" type="warning" style="margin-top: 16px;">
        已导入商品中有 {{ importReviewNotes.length }} 条复核提示，请核对商品资料。这些提示不计入失败行。
        <n-data-table
          :columns="[{ title: '行号', key: 'rowIndex', width: 80 }, { title: '复核提示', key: 'reason' }]"
          :data="importReviewNotes" size="small" :max-height="240"
        />
      </n-alert>

      <n-collapse v-if="importFailures.length > 0" style="margin-top: 16px;">
        <n-collapse-item name="failures">
          <template #header>
            <span style="font-size: 13px;">
              失败明细（{{ importFailures.length }} 条<template v-if="currentSheetName">，工作表「{{ currentSheetName }}」</template>，点击展开）
            </span>
          </template>
          <n-data-table
            :columns="failureColumns"
            :data="importFailures"
            size="small"
            :max-height="320"
          />
        </n-collapse-item>
      </n-collapse>

      <n-space style="margin-top: 16px;">
        <n-button type="primary" @click="goToProductList">
          完成，查看产品列表
        </n-button>
        <n-button @click="clearAll">
          导入下一批
        </n-button>
        <n-button :loading="rowDetailLoading" @click="openRowDetails">
          查看行级明细
        </n-button>
      </n-space>
    </n-card>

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

    <!-- 行级明细弹窗：按状态分组展示逐行结果，失败/跳过行显示原因 -->
    <n-modal
      v-model:show="showRowDetailModal"
      preset="card"
      title="行级明细"
      style="width: 760px;"
    >
      <n-spin :show="rowDetailLoading">
        <n-alert v-if="rowDetailError" type="error" :bordered="false">
          {{ rowDetailError }}
        </n-alert>
        <n-space v-else vertical :size="16">
          <div v-for="group in groupedRowDetails" :key="group.status">
            <n-space align="center" style="margin-bottom: 8px;">
              <StatusPill :value="group.status" :label="group.label" />
              <span style="color: #999; font-size: 12px;">{{ group.rows.length }} 行</span>
            </n-space>
            <n-data-table
              :columns="rowDetailColumns"
              :data="group.rows"
              size="small"
              :bordered="true"
              :single-line="false"
              :max-height="320"
            />
          </div>
          <n-alert v-if="groupedRowDetails.length === 0 && !rowDetailLoading" type="info" :bordered="false">
            本批次无行级记录
          </n-alert>
        </n-space>
      </n-spin>
    </n-modal>
  </n-space>
</template>

<style scoped>
.factory-field-label {
  display: inline-block;
  min-width: 64px;
  font-size: 13px;
  color: var(--rsdp-text);
}

.required-star {
  color: var(--rsdp-error, #d03050);
  margin-right: 2px;
}
</style>
