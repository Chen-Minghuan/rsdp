<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NButton, NPopconfirm } from 'naive-ui'
import { useEntryTask } from '@/stores/entryTask'
import { compareBookText } from '@/api/entryTask'
import type { BookTextAdvice } from '@/types/entryTask'
import { fields, type Field } from '@/utils/entryBook'

const props = defineProps<{
  row: number
  pdfRevision: number
  baseline?: string
  options: { value: string; label: string; conflicts: Field[] }[]
  staged: boolean
  scanning: boolean
}>()
defineEmits<{ save: [] }>()
const entry = useEntryTask()
const advice = ref<BookTextAdvice>()
const busy = ref(false)
const error = ref('')
const ids = computed(() => props.options.map(o => o.value))
const option = (id: string) => props.options.find(o => o.value === id)
const stale = computed(() => props.staged || props.scanning || entry.dirty || !entry.task || entry.task.form.book?.revision !== props.pdfRevision ||
  entry.task.form.book?.task !== entry.book?.task)
const context = computed(() => JSON.stringify([entry.task?.id, entry.task?.revision, stale.value,
  props.row, props.pdfRevision, ids.value]))
let sequence = 0
watch(context, () => {
  sequence++
  advice.value = undefined
  error.value = ''
})
async function compare() {
  if (busy.value || stale.value || !entry.task) return
  const token = ++sequence
  busy.value = true
  advice.value = undefined
  error.value = ''
  try {
    const result = await compareBookText(entry.task.id, entry.task.revision, props.pdfRevision, props.row, ids.value)
    if (token === sequence) advice.value = result
  } catch {
    if (token === sequence) error.value = '暂时无法对照，请核对草稿版本或继续人工判断。'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <details class="text-comparison">
    <summary>文字匹配试点 · 仅供人工核对</summary>
    <p>规则建议 {{ baseline ? option(baseline)?.label : '无唯一候选' }}</p>
    <p>从可用候选中按规则选取前 {{ ids.length }} 项，排除含报价、组合、配件及其他工作表占用的商品。配色、外观、结构和方向请看图核对。</p>
    <n-button v-if="stale" size="small" :loading="entry.busy" :disabled="scanning" @click="$emit('save')">保存联合草稿后再对照</n-button>
    <n-popconfirm v-else @positive-click="compare">
      <template #trigger><n-button size="small" :loading="busy">DeepSeek 文字对照</n-button></template>
      将发送本行和候选的商品文字，可能产生费用。若系统配置了 66opc，文字将经该平台转发。请确认资料允许外发。
    </n-popconfirm>
    <p v-if="error">{{ error }}</p>
    <template v-if="advice">
      <p>
        {{ advice.model }} {{ advice.cached ? '· 已复用' : '' }} {{ advice.status === 'none' ? '· 无匹配' : '' }}
        {{ advice.reason }}
      </p>
      <p v-if="advice.matches.length > 1">
        <strong>模型返回了多个候选，顺序不代表置信度。请逐项核对型号和品名。</strong>
      </p>
      <p v-for="m in advice.matches" :key="m.candidate">
        {{ option(m.candidate)?.label }} · {{ Math.round(100 * m.confidence) }}% · {{ m.reason }}
        <strong v-if="option(m.candidate)?.conflicts.length">
          表格与画册的{{ option(m.candidate)?.conflicts.map(k => fields[k]).join('、') }}不一致，请人工核对。
        </strong>
        <strong v-if="m.confidence < .85 || m.conflicts.length">请重点核实 {{ m.conflicts.join('、') }}</strong>
      </p>
    </template>
  </details>
</template>

<style scoped>
.text-comparison { margin: 12px 0; overflow-wrap: anywhere; }
summary { cursor: pointer; font-weight: 500; }
strong { color: var(--rsdp-warning, #926009); }
</style>
