<script setup lang="ts">
import { computed } from 'vue'
import { NButton, NSpace } from 'naive-ui'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import type { PreviewDataGroup, PreviewDataRow } from '@/types/product'
const props = defineProps<{ group: PreviewDataGroup; rows: PreviewDataRow[] }>()
defineEmits<{ locate: [row: number] }>()
const entry = useEntryTask()
const excel = useExcelImportStore()
const current = computed(() => new Set(props.group.variants.map(v => v.rowIndex)))
const candidates = computed(() => props.rows.filter(r => r.previousRow &&
  (current.value.has(r.rowIndex) || current.value.has(r.previousRow))))
function choose(n: number, action: 'join' | 'independent' | 'skip') {
  const spec = entry.specs[n] ??= { imageRole: 'variant', primary: false, shareWith: [] }
  spec.rowAction = action === 'skip' ? undefined : action
  spec.missingModel = action === 'independent'
  spec.pendingModel = false
  excel.setRowsSkipped([n], action === 'skip')
}
</script>

<template>
  <div v-for="r in candidates" :key="r.rowIndex" class="decision">
    <n-space align="center">
      <strong>第 {{ r.rowIndex }} 行 · {{ r.rowHint === 'accessory' ? '附件候选' : '可能属于上一款' }}</strong>
      <n-button text @click="$emit('locate', current.has(r.rowIndex) ? r.previousRow! : r.rowIndex)">
        查看第 {{ current.has(r.rowIndex) ? r.previousRow : r.rowIndex }} 行
      </n-button>
      <n-button
        size="small" :disabled="entry.locked.has(r.previousRow!) || excel.skippedRows.has(r.previousRow!)"
        :type="!excel.skippedRows.has(r.rowIndex) && entry.specs[r.rowIndex]?.rowAction === 'join' ? 'primary' : 'default'"
        @click="choose(r.rowIndex, 'join')"
      >
        并入上一款
      </n-button>
      <n-button
        size="small" :type="!excel.skippedRows.has(r.rowIndex) && entry.specs[r.rowIndex]?.rowAction === 'independent' ? 'primary' : 'default'"
        @click="choose(r.rowIndex, 'independent')"
      >
        无厂号独立建档
      </n-button>
      <n-button size="small" :type="excel.skippedRows.has(r.rowIndex) ? 'primary' : 'default'" @click="choose(r.rowIndex, 'skip')">跳过</n-button>
    </n-space>
    仅并入后归属第 {{ r.previousRow }} 行商品，报价按本行核算。已补型号的行将重新判定。
  </div>
</template>

<style scoped>
.decision { padding: 10px; font-size: 13px; background: var(--rsdp-bg); margin-bottom: 10px; }
</style>
