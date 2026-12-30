<script setup lang="ts">
import { computed } from 'vue'
import { NInputNumber } from 'naive-ui'
import { depthComparison, depthMm } from '@/utils/entryBook'
import { sourceUnit } from '@/utils/entryDisplay'
import type { BookMatch } from '@/types/entryTask'

const props = defineProps<{
  sheet?: string | null; unit?: string; header?: string; book?: string | null
  page: number; match?: BookMatch; skipped: boolean; disabled: boolean
}>()
const emit = defineEmits<{ record: [value: number | null] }>()
const excel = computed(() => depthMm(props.sheet, props.unit || sourceUnit(props.header || '')))
const evidence = computed(() => props.match?.depthMm)
const depth = computed(() => evidence.value ?? depthMm(props.book))
</script>

<template>
  <div class="depth">
    <strong :class="{ difference: !skipped && excel && depth && excel !== depth }">
      {{ depthComparison(excel, depth, skipped) }}
    </strong>
    <template v-if="match && !disabled && !skipped">
      <label>手填画册深度（毫米）
        <n-input-number
          :value="evidence ?? null" :min="1" :max="100000" :precision="0" clearable
          :show-button="false" placeholder="仅留核对记录" @update:value="emit('record', $event)"
        />
      </label>
      <small>来源第 {{ match.depthPage || page }} 页。手填值随草稿保存，保留 Excel 原值。更改后需重新核实。</small>
    </template>
    <small v-else-if="!disabled && !skipped">关联候选后可按图手填画册深度。</small>
  </div>
</template>

<style scoped>
.depth { display: grid; gap: 6px; margin: 10px 0; }
.depth label { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.difference { color: var(--rsdp-warning); }
</style>
