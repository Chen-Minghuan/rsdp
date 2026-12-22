<script setup lang="ts">
import {
  NAlert,
  NButton,
  NCard,
  NCollapse,
  NCollapseItem,
  NDataTable,
  NDescriptions,
  NDescriptionsItem,
  NModal,
  NSpace,
  NSpin
} from 'naive-ui'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import type { DataTableColumns } from 'naive-ui'
import { useExcelImportStore } from '@/stores/excelImport'
import StatusPill from '@/components/StatusPill.vue'
import { getExcelAiImportRows } from '@/api/product'
import type { ExcelAiImportFailure, ExcelImportRow } from '@/types/product'

const emit = defineEmits<{ fixFailedRows: [] }>()
const router = useRouter()
const store = useExcelImportStore()
const { currentStep, importResult, importFailures, importReviewNotes, currentSheetName, uploading, pendingTaskCount } =
  storeToRefs(store)
const { handleReimportWithUpdate, clearAll } = store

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

function goToProductList() {
  router.push('/products')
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
          @click="emit('fixFailedRows')"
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
</template>
