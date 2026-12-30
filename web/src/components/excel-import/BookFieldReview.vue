<script setup lang="ts">
import { computed } from 'vue'
import { NButton } from 'naive-ui'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import { bookSize, fields, type Facts, type Field } from '@/utils/entryBook'
import type { PreviewDataRow } from '@/types/product'
import EntryDepthReview from './EntryDepthReview.vue'
const props = defineProps<{
  current: number
  row: PreviewDataRow
  pageNo: number
  sheet: Facts
  facts?: Facts
  conflicts: Field[]
  same: Field[]
  combined?: string
  header: (key: Field) => string | undefined
  unavailable: boolean
  candidate?: string
}>()
const emit = defineEmits<{ link: [] }>()
const excel = useExcelImportStore(),
  entry = useEntryTask()
const keys = Object.keys(fields) as Field[]
const attached = computed(() => {
  const m = entry.book?.rows[props.current]
  return m && m.candidate === props.candidate ? m : undefined
})
const combinedValue = computed(() => (props.combined ? excel.getPreviewCellValue(props.row, props.combined) : null))
const header = (k: Field) => props.header(k)
const sharedCell = (key: Field) => !!props.combined && header(key) === props.combined
function edited(key: Field) {
  const h = header(key)
  return !!h && !!excel.previewEdits[props.current + ':' + h]
}
function changeField(key: Field, value?: string) {
  if (!sharedCell(key)) changeCell(header(key), value)
}
function recordDepth(value: number | null) {
  const target = attached.value
  if (!target || props.unavailable || value === target.depthMm) return
  target.depthMm = value ?? undefined
  target.depthPage = value == null ? undefined : props.pageNo
  target.checked = false
}
function changeCell(h: string | undefined, value?: string) {
  if (!h || !props.current || props.unavailable) return
  if (value == null) {
    excel.restorePreviewCell(props.current, h)
  } else excel.updatePreviewEdit(props.current, h, value)
  if (attached.value) attached.value.checked = false
}
function adopt(key: Field) {
  const h = header(key),
    v = props.facts?.[key]
  if (h && v && props.current && !props.unavailable) {
    changeField(key, v)
  }
}
</script>
<template>
  <div class="fields">
    <table>
      <thead>
        <tr>
          <th>字段</th>
          <th>表格当前值</th>
          <th>画册候选</th>
          <th>操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-if="combined">
          <td>合并列</td>
          <td colspan="3">
            <textarea
              v-if="!unavailable"
              class="cell"
              rows="2"
              aria-label="型号与品名原格"
              :value="combinedValue ?? ''"
              @change="changeCell(combined, ($event.target as HTMLTextAreaElement).value)"
            />
            <div v-else class="excerpt">{{ combinedValue || '—' }}</div>
            <small>型号和品名共用一格，修改时请保留两项。</small>
            <small v-if="edited('externalCode')">已修改 · 原值 {{ row?.rawValues[combined] || '空' }}
              <n-button v-if="!unavailable" size="tiny" text @click="changeCell(combined)">恢复</n-button>
            </small>
          </td>
        </tr>
        <tr v-for="k in keys" :key="k" :class="{ warn: conflicts.includes(k) }">
          <td>{{ fields[k] }}</td>
          <td>
            <input
              v-if="header(k) && !sharedCell(k) && !unavailable"
              class="cell"
              :aria-label="fields[k]"
              :value="sheet[k] || ''"
              @change="changeField(k, ($event.target as HTMLInputElement).value)"
            >
            <template v-else>{{ sheet[k] || '—' }}</template>
            <small v-if="k === 'dimensions'">{{ bookSize(sheet).note }}</small>
            <small v-if="edited(k) && !sharedCell(k) && !unavailable">已修改 · 原值 {{ row?.rawValues[header(k)!] || '空' }}
              <n-button size="tiny" text @click="changeField(k)">恢复</n-button></small>
          </td>
          <td>
            {{ facts?.[k] || '—' }}
            <small v-if="k === 'dimensions' && facts">{{ bookSize(facts).note }}</small>
          </td>
          <td>
            <n-button
              v-if="!unavailable && header(k) && !sharedCell(k) && facts?.[k] && !same.includes(k)"
              size="tiny"
              @click="adopt(k)"
            >
              采用
            </n-button>
          </td>
        </tr>
      </tbody>
    </table>
    <details v-if="facts && !unavailable">
      <summary>单独核对画册深度</summary>
      <n-button v-if="!attached" size="small" @click="emit('link')">关联这款并记录深度</n-button>
      <EntryDepthReview
        :key="current + '-' + pageNo"
        :sheet="bookSize(sheet).conflict ? null : sheet.dimensions"
        :header="header('dimensions')"
        :unit="entry.specs[current]?.unit"
        :book="facts?.dimensions"
        :page="pageNo"
        :match="attached"
        :skipped="excel.skippedRows.has(current)"
        :disabled="unavailable"
        @record="recordDepth"
      />
    </details>
    <small v-if="!unavailable">直接修改表格当前值，或点「采用」使用画册值。修改保留在 Excel 草稿中，可点「恢复」还原。</small>
  </div>
</template>
<style scoped>
.fields {
  overflow-x: auto;
}
table {
  width: 100%;
  min-width: 300px;
  table-layout: fixed;
  margin: 12px 0;
  text-align: left;
  overflow-wrap: anywhere;
}
td,
th {
  border-bottom: 1px solid var(--rsdp-border);
  padding: 8px 4px;
}
th:first-child,
th:last-child {
  width: 54px;
}
.warn {
  background: var(--rsdp-warning-bg);
}
.cell {
  box-sizing: border-box;
  width: 100%;
  padding: 6px;
  border: 1px solid var(--rsdp-border);
  border-radius: 4px;
}
.excerpt {
  max-height: 86px;
  overflow: auto;
  white-space: pre-line;
}
small {
  display: block;
  color: #646464;
}
</style>
