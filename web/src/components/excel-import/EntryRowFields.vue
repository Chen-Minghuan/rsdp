<script setup lang="ts">
import { computed } from 'vue'
import { NButton, NInput, NSelect } from 'naive-ui'
import type { DictItem } from '@/types/dict'
import type { PreviewDataRow } from '@/types/product'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryRowEdit } from './useEntryRowEdit'
import { canAcceptPrice } from '@/utils/entryPrices'

const props = defineProps<{ row: PreviewDataRow; categories: DictItem[]; mode?: 'price' | 'category' }>()
const excel = useExcelImportStore()
const edit = useEntryRowEdit()
const n = computed(() => props.row.rowIndex)
const options = computed(() => props.categories.map(d => ({ value: d.dictCode, label: d.dictName })))
const fields = computed(() => {
  if (props.mode === 'category') return []
  const priceHeaders = Object.keys(excel.priceColumnRoles).filter(h => excel.priceColumnRoles[h] === 'factory')
  const rawFields = ['externalCode', 'variantDisplayName', 'materialCode', 'materialTags']
  const headers = props.mode ? [] : rawFields.map(f => edit.headerFor(props.row, f)).filter(Boolean)
  return [...new Set([...headers, ...priceHeaders])].map(h => ({
    h, price: priceHeaders.includes(h), raw: props.row.rawValues[h] || '',
    value: excel.getPreviewCellValue(props.row, h) ?? '', edited: !!excel.previewEdits[n.value + ':' + h],
    formula: props.row.formulaStatus?.[h], confirmed: excel.previewEdits[n.value + ':' + h]?.confirmedPrice
  }))
})
</script>

<template>
  <div class="row-fields">
    <div v-if="!mode || mode === 'category'">
      <span>第 {{ n }} 行品类</span>
      <n-select
        filterable :value="excel.rowCategorySelections[n] || null" :options="options"
        placeholder="选择商品品类" @update:value="(v: string) => edit.editable(n) && excel.setRowCategory(n, v)"
      />
    </div>
    <div v-for="f in fields" :key="f.h">
      <span>{{ f.price ? '含税出厂价 · ' : '' }}{{ f.h }}</span>
      <n-input
        :value="f.value" :placeholder="f.price ? '填写本行含税出厂价' : '填写' + f.h"
        :input-props="{ 'aria-label': '第 ' + n + ' 行' + f.h }" @update:value="(v: string) => edit.write(row, f.h, v)"
      />
      <small v-if="f.price || f.edited">
        原表 {{ f.raw || '未填写' }}
        <template v-if="row.priceDisplays?.[f.h]"> · 显示 {{ row.priceDisplays[f.h] }}</template>
        <n-button v-if="f.edited" size="tiny" text @click="edit.write(row, f.h)">恢复原文</n-button>
        <template v-if="f.price && f.formula === '待核算' && f.value === f.raw">
          <span v-if="f.confirmed"> · 已逐格核价</span>
          <template v-else>
            <span> · 公式未核算，请对照报价表核价或修改金额。</span>
            <n-button v-if="canAcceptPrice(f.raw)" size="small" text type="primary" @click="edit.confirmFormula(row, f.h)">
              已核价，采用 {{ f.raw }} 元
            </n-button>
          </template>
        </template>
        <n-button
          v-else-if="f.price && !f.edited && f.formula !== '合计' && row.priceDisplays?.[f.h] != null && canAcceptPrice(f.raw)"
          size="tiny" text @click="edit.write(row, f.h, f.raw)"
        >
          确认原值
        </n-button>
      </small>
    </div>
    <span v-if="mode === 'price' && !fields.length">请在上方「核对价格、默认值和模板」中确认含税出厂价列。</span>
  </div>
</template>

<style scoped>
.row-fields { display: grid; gap: 12px; grid-template-columns: repeat(auto-fit, minmax(min(200px,100%),1fr)); }
.row-fields > div { display: grid; min-width: 0; align-content: start; gap: 5px; font-size: 13px; }
small { color: var(--rsdp-text-secondary); font-size: 12px; overflow-wrap: anywhere; }
small :deep(.n-button) { margin-left: 6px; }
</style>
