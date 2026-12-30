<script setup lang="ts">
import { computed } from 'vue'
import { NButton, NSpace } from 'naive-ui'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { displayDelta, canAcceptPrice } from '@/utils/entryPrices'

const excel = useExcelImportStore()
const entry = useEntryTask()
interface Difference { row: number; raw: string; shown: string; edited?: string | null }
const differences = computed(() => {
  const columns = new Map<string, Difference[]>()
  for (const r of excel.previewData) {
    const n = r.rowIndex
    if (!r.priceDisplays || entry.locked.has(n) || (r.systemExcluded && entry.specs[n]?.rowAction !== 'restore') || excel.skippedRows.has(n) || entry.specs[n]?.omitQuote) continue
    for (const [h, shown] of Object.entries(r.priceDisplays)) {
      if (excel.priceColumnRoles[h] !== 'factory' || ['待核算', '合计'].includes(r.formulaStatus?.[h] ?? '')) continue
      const cells = columns.get(h) ?? []
      cells.push({ row: n, shown, raw: r.rawValues[h], edited: excel.previewEdits[n + ':' + h]?.value })
      columns.set(h, cells)
    }
  }
  return [...columns].map(([header, cells]) => ({
    header, cells, pending: cells.filter(c => !c.edited?.trim()),
    acceptable: cells.filter(c => c.edited == null && canAcceptPrice(c.raw))
  }))
})
function accept(header: string, cells: Difference[]) {
  for (const cell of cells) excel.updatePreviewEdit(cell.row, header, cell.raw)
}
</script>

<template>
  <details v-for="d in differences" :key="d.header" class="review" :open="!!d.pending.length">
    <summary>核对金额 · {{ d.header }} · {{ d.cells.length }} 格显示与原值不同，待核 {{ d.pending.length }} 格</summary>
    <n-space align="center" justify="space-between">
      <span>差额为显示值减原值。超过两位小数、非正数请逐格修订。按列采用不会替换手工编辑。</span>
      <n-button size="small" :disabled="!d.acceptable.length" @click="accept(d.header, d.acceptable)">
        本列按原值确认 {{ d.acceptable.length }} 格
      </n-button>
    </n-space>
    <div class="scroll">
      <table>
        <thead><tr><th>原表行</th><th>原始金额</th><th>表内显示</th><th>差额</th><th>核实结果</th></tr></thead>
        <tbody>
          <tr v-for="c in d.cells" :key="c.row">
            <td>{{ c.row }}</td><td>{{ c.raw }}</td><td>{{ c.shown || '空白' }}</td><td>{{ displayDelta(c.raw, c.shown) }}</td>
            <td>
              <span v-if="c.edited?.trim()">{{ c.edited === c.raw ? '已确认原值' : '已修订为 ' + c.edited }}</span>
              <n-button v-else-if="canAcceptPrice(c.raw)" text type="primary" @click="accept(d.header, [c])">采用原值</n-button>
              <span v-else>请在规格与报价中修订</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </details>
</template>

<style scoped>
.review { border: 1px solid var(--rsdp-border); padding: 12px 16px; margin-bottom: 12px; }
summary { cursor: pointer; font-weight: 600; margin-bottom: 6px; }
.scroll { overflow: auto; max-height: 250px; }
table { width: 100%; text-align: right; font-variant-numeric: tabular-nums; }
th { position: sticky; top: 0; background: var(--rsdp-surface, white); z-index: 1; }
td, th { padding: 5px 12px; }
</style>
