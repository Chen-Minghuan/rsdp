<script setup lang="ts">
import { computed } from 'vue'
import { NButton, NCheckbox, NInput, NSelect } from 'naive-ui'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import type { PreviewDataRow } from '@/types/product'
import { sourceUnit } from '@/utils/entryDisplay'
import { diameterReview, sizeReviewHint, sizeReviewPreview } from '@/utils/entrySizeReview'
import { useEntryRowEdit } from './useEntryRowEdit'

const props = defineProps<{ row: PreviewDataRow; note?: string }>()
const excel = useExcelImportStore()
const entry = useEntryTask()
const edit = useEntryRowEdit()
const n = computed(() => props.row.rowIndex)
const header = computed(() => edit.headerFor(props.row, 'dimensions'))
const raw = computed(() => props.row.rawValues[header.value] || '')
const current = computed(() => excel.getPreviewCellValue(props.row, header.value) ?? '')
const chosen = computed(() => entry.specs[n.value]?.unit)
const changed = computed(() => !!excel.previewEdits[n.value + ':' + header.value])
const review = computed(() => diameterReview(raw.value, current.value, Object.keys(excel.priceColumnRoles)
  .filter(h => excel.priceColumnRoles[h] === 'factory' && props.row.rawValues[h]?.trim())
  .map(h => props.row.rawValues[h]), chosen.value || sourceUnit(header.value)))
const hint = computed(() => review.value.tip || sizeReviewHint(raw.value || current.value, props.note ?? ''))
const result = computed(() => sizeReviewPreview(current.value, chosen.value, header.value))
const choices = computed(() => review.value.choices)
const units = computed(() => {
  const original = sourceUnit(header.value)
  return [
    { label: original ? '按原表 · ' + original : '按原表', value: '' },
    { label: '毫米 mm', value: 'mm' }, { label: '厘米 cm', value: 'cm' }, { label: '米 m', value: 'm' }
  ]
})
const shared = computed(() => entry.specs[n.value]?.sharedPrice)
const multiple = computed(() => shared.value || choices.value.length > 1 || props.note?.includes('共价')
  || /[\n；;，、/]/.test(current.value.trim()))
function update(value: string) {
  edit.write(props.row, header.value, value)
}
</script>

<template>
  <section v-if="header" class="size-editor" :aria-label="'第 ' + n + ' 行尺寸核对'">
    <div class="source">
      <span>原表 · {{ header }}</span>
      <strong>{{ raw.trim() || '未填写' }}</strong>
      <n-button v-if="changed" size="small" quaternary @click="edit.write(row, header)">恢复原文</n-button>
    </div>
    <p v-if="note">{{ hint }}</p>
    <div v-if="choices.length" class="choices">
      <span>已确认 D 是直径？</span>
      <n-button
        v-for="(part, index) in choices" :key="index" size="small" :disabled="entry.busy"
        @click="update(part.formatted)"
      >
        填入{{ part.label ? '「' + part.label + '」' : '第 ' + (index + 1) + ' 组' }} · {{ part.formatted }}
      </n-button>
    </div>
    <div class="fields">
      <label>本行尺寸
        <n-input
          type="textarea" :value="current" :autosize="{ minRows: 1, maxRows: 5 }"
          :input-props="{ 'aria-label': '第 ' + n + ' 行尺寸' }"
          placeholder="宽×深×高 或 Φ直径×高" @update:value="update"
        />
      </label>
      <div>
        本行单位
        <n-select :options="units" :value="chosen || ''" :aria-label="'第 ' + n + ' 行单位'" @update:value="(v: string) => edit.unit(n, v)" />
      </div>
    </div>
    <div class="preview" aria-live="polite">
      <template v-if="result.preview">换算预览 <b>{{ result.preview }}</b></template>
      <span v-else>{{ result.warning }}</span>
    </div>
    <n-checkbox v-if="multiple && !choices.length" :checked="!!shared" @update:checked="(v: boolean) => edit.share(n, v)">
      确认每个可选规格都使用本行报价（整套价请勿勾选）
    </n-checkbox>
  </section>
  <p v-else-if="note">本表没有映射成品尺寸列，请检查字段映射。</p>
</template>

<style scoped>
.size-editor { display: grid; gap: 9px; min-width: 0; grid-template-columns: minmax(0,1fr); }
.source, .choices, .preview { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; }
.source span, .choices span, .preview { font-size: 13px; color: var(--rsdp-text-secondary); }
.source strong { white-space: pre-line; font-variant-numeric: tabular-nums; }
.source :deep(.n-button) { margin-left: auto; }
p { line-height: 1.65; margin: 0; }
.fields { display: grid; grid-template-columns: minmax(0,1fr) 148px; gap: 12px; }
.fields > * { display: grid; align-content: start; gap: 4px; font-size: 13px; min-width: 0; }
.preview b { color: var(--rsdp-success); font-size: 14px; font-variant-numeric: tabular-nums; }
.preview span { color: var(--rsdp-text-secondary); }
@media (max-width: 660px) {
  .fields { grid-template-columns: minmax(0,1fr); gap: 8px; }
  .choices span { width: 100%; }
}
</style>
