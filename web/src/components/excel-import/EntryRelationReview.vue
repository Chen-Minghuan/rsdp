<script setup lang="ts">
import {
  NButton, NCard, NCheckbox, NCheckboxGroup, NEmpty, NPagination, NRadio, NRadioButton, NRadioGroup,
  NSpace, NText, useMessage
} from 'naive-ui'
import { computed, ref, watch } from 'vue'
import { entrySuggestions } from '@/api/entryTask'
import type { EntryAdvice } from '@/types/entryTask'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'

const entry = useEntryTask()
const excel = useExcelImportStore()
const toast = useMessage()
defineExpose({ refresh })
const list = ref<EntryAdvice[]>([])
const checked = ref<number[]>([])
const loading = ref(false)
const opened = ref(false)
const page = ref(1)
const mode = ref<'reference' | 'bundle'>('reference')
const pricing = ref<'components' | 'whole'>('components')
const remaining = computed(() => new Set(entry.missing.filter(d => d.rows.length === 1).map(d => d.rows[0])))
const candidates = computed(() => list.value.filter(item => remaining.value.has(item.row) &&
  !excel.skippedRows.has(item.row) && !entry.references[item.row] && !entry.specs[item.row]?.components?.length))
const rows = computed(() => candidates.value.filter(item => item.kind === mode.value))
const ready = computed(() => rows.value.filter(item => !item.issue))
const selected = computed(() => ready.value.filter(item => checked.value.includes(item.row)))
const visible = computed(() => rows.value.slice((page.value - 1) * 12, page.value * 12))
const enabled = computed(() => entry.records.some(r => r.id === entry.task?.id && r.collection) ||
  excel.fileList.length > 1 || entry.missing.some(d => /跨表引用|为套装/.test(d.note ?? '')))
watch([mode, () => entry.task?.revision], () => {
  page.value = 1
  checked.value = []
})
async function refresh() {
  const current = entry.task
  if (!current || loading.value) return
  loading.value = true
  checked.value = []
  list.value = []
  page.value = 1
  try {
    const result = await entrySuggestions(current.id)
    if (entry.task !== current) return
    list.value = result
    if (!rows.value.length) mode.value = mode.value === 'reference' ? 'bundle' : 'reference'
    opened.value = true
  } catch (error) {
    toast.error(error instanceof Error ? error.message : '核对失败，请重试')
  } finally {
    loading.value = false
  }
}
function apply() {
  const count = entry.adopt(selected.value, pricing.value === 'whole')
  if (count) toast.success('已应用到 ' + count + ' 行草稿，请保存并刷新清单')
  else toast.warning('没有可应用项，请核对已有编辑和来源')
  checked.value = []
  page.value = 1
}
</script>

<template>
  <n-space v-if="enabled" vertical>
    <n-space align="center">
      <n-button :loading="loading" :disabled="entry.busy" @click="refresh">核对跨表引用与套装</n-button>
      <n-text depth="3">先提交独立单品，再刷新引用。采用建议只改草稿。</n-text>
      <n-button v-if="opened" text @click="opened = false">收起</n-button>
    </n-space>
    <n-card v-if="opened" size="small" embedded>
      <n-space vertical>
        <n-radio-group v-model:value="mode">
          <n-radio-button value="reference">引用单品</n-radio-button>
          <n-radio-button value="bundle">组合明细</n-radio-button>
        </n-radio-group>
        <n-text v-if="mode === 'reference'">沿用独立商品已有的供应、价格和图片，仅记录本表出处。不同配置请保留待核。</n-text>
        <n-radio-group v-else v-model:value="pricing">
          <n-radio value="components">按明细合计，忽略整套价</n-radio>
          <n-radio value="whole">确认工厂整套报价，不叠加明细</n-radio>
        </n-radio-group>
        <n-space align="center">
          <n-button size="small" :disabled="!ready.length" @click="checked = ready.map(v => v.row)">选择可用的 {{ ready.length }} 行</n-button>
          <n-button size="small" :disabled="!checked.length" @click="checked = []">清空</n-button>
          <n-button type="primary" size="small" :disabled="entry.busy || !selected.length" @click="apply">采用 {{ selected.length }} 行</n-button>
          <n-text depth="3">{{ rows.length - ready.length }} 行需要核实</n-text>
        </n-space>
        <n-checkbox-group v-model:value="checked">
          <div v-for="item in visible" :key="item.row" class="source">
            <n-checkbox :value="item.row" :disabled="!!item.issue">第 {{ item.row }} 行 {{ item.name }}</n-checkbox>
            <div>
              <div v-for="(part, index) in item.parts" :key="index">
                {{ part.file }} 第 {{ part.row }} 行 · {{ part.label || part.model }} × {{ part.quantity }}
                <n-text v-if="part.issue" type="warning">{{ part.issue }}</n-text>
              </div>
              <n-text v-if="item.issue" type="warning">{{ item.issue }}</n-text>
            </div>
          </div>
        </n-checkbox-group>
        <n-empty v-if="!rows.length" description="当前没有未处理的明确引用" />
        <n-pagination v-if="rows.length > 12" v-model:page="page" :item-count="rows.length" :page-size="12" />
      </n-space>
    </n-card>
  </n-space>
</template>

<style scoped>
.source { display: grid; grid-template-columns: minmax(140px, 22%) 1fr; gap: 12px; padding: 10px 0; border-bottom: 1px solid var(--rsdp-border); }
@media (max-width: 680px) { .source { grid-template-columns: 1fr; } }
</style>
