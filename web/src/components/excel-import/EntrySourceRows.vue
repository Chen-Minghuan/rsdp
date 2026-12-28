<script setup lang="ts">
import { computed } from 'vue'
import { NButton } from 'naive-ui'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'

const entry = useEntryTask()
const excel = useExcelImportStore()
const notes = computed(() => excel.previewData.filter(r => r.rowHint === 'note' && !entry.locked.has(r.rowIndex)))
function restore(row: number) {
  const spec = entry.specs[row] ??= { imageRole: 'variant', primary: false, shareWith: [] }
  spec.rowAction = spec.rowAction === 'restore' ? undefined : 'restore'
  if (spec.rowAction && excel.skippedRows.has(row)) excel.toggleSkipRow(row)
}
</script>

<template>
  <details v-if="notes.length" class="notes">
    <summary>识别到 {{ notes.length }} 行说明、系列标题或单位行 · 默认排除，可查看原文和恢复</summary>
    <div class="items">
      <div v-for="r in notes" :key="r.rowIndex">
        <n-button size="small" @click="restore(r.rowIndex)">{{ entry.specs[r.rowIndex]?.rowAction === 'restore' ? '撤销恢复' : '恢复为商品' }}</n-button>
        <span>第 {{ r.rowIndex }} 行 · {{ Object.values(r.rawValues).filter(Boolean).join(' / ') }}</span>
      </div>
    </div>
  </details>
</template>

<style scoped>
.notes { margin-bottom: 12px; }
summary { cursor: pointer; }
.items { max-height: 220px; overflow: auto; }
.items > div { display: flex; gap: 12px; margin-top: 8px; overflow-wrap: anywhere; }
</style>
