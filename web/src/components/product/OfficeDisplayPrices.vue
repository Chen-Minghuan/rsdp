<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NAlert, NButton, NInputNumber, NSelect, NSpace } from 'naive-ui'
import { changeOfficeDisplayPrice, listOfficeDisplayPrices, listOfficePriceWorkspaces } from '@/api/officeProductReview'
import type { RspuVariant } from '@/types/variant'

const props = defineProps<{ rspuId: string, variants: RspuVariant[] }>()
const active = ref(false)
const workspaces = ref<string[]>([])
const workspace = ref<string | null>(null)
const variant = ref<string | null>(null)
const grants = ref(new Map<string, number>())
const amount = ref<number | null>(null)
const loading = ref(false)
const loadedWorkspace = ref<string | null>(null)
const saving = ref(false)
const message = ref('')
const error = ref('')
const current = computed(() => variant.value ? grants.value.get(variant.value) : undefined)
let requestId = 0

async function open() {
  if (loading.value || active.value) return
  loading.value = true
  error.value = ''
  try {
    workspaces.value = await listOfficePriceWorkspaces()
    active.value = true
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '无法读取工作区'
  } finally {
    loading.value = false
  }
}

async function readPrices(target: string) {
  const request = ++requestId
  loading.value = true
  loadedWorkspace.value = null
  grants.value = new Map()
  try {
    const rows = await listOfficeDisplayPrices(target, props.rspuId)
    if (request === requestId) {
      grants.value = new Map(rows.map(row => [row.variantId, Number(row.amount)]))
      loadedWorkspace.value = target
    }
  } catch (cause) {
    if (request === requestId) error.value = cause instanceof Error ? cause.message : '无法读取展示价'
  } finally {
    if (request === requestId) loading.value = false
  }
}

watch(workspace, target => {
  error.value = ''
  message.value = ''
  variant.value = null
  if (target) void readPrices(target)
})
watch([variant, current], () => { amount.value = current.value ?? null })

async function save(value: number | null) {
  if (!workspace.value || loadedWorkspace.value !== workspace.value || !variant.value || saving.value || loading.value) return
  saving.value = true
  error.value = ''
  message.value = ''
  try {
    await changeOfficeDisplayPrice(workspace.value, variant.value, value)
    message.value = value === null ? '已撤销展示价' : '已保存 Office 展示价'
    await readPrices(workspace.value)
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '展示价操作失败'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <n-space vertical>
    <n-button v-if="!active" :loading="loading" @click="open">管理 Office 展示价</n-button>
    <template v-else-if="workspaces.length">
      <p>按工作区和规格授权人民币展示价。在售且可见的规格使用该价格展示、估算预算和生成新报价。</p>
      <n-select v-model:value="workspace" aria-label="Office 工作区" placeholder="选择 Office 工作区"
        :options="workspaces.map(value => ({ label: value, value }))" :disabled="saving" />
      <n-button v-if="workspace && error && !loadedWorkspace" :disabled="saving || loading" @click="error = ''; readPrices(workspace)">重新读取展示价</n-button>
      <n-select v-model:value="variant" aria-label="商品规格" placeholder="选择规格" :disabled="!workspace || loadedWorkspace !== workspace || saving || loading"
        :options="variants.map(row => ({ value: row.variantId, label: `${row.displayName || row.variantId}${grants.has(row.variantId) ? ' · 已授权' : ''}` }))" />
      <n-space v-if="variant" align="center">
        <n-input-number v-model:value="amount" aria-label="Office 展示价（元）" placeholder="Office 展示价（元）" :precision="2"
          :min="0.01" :max="9999999999.99" :disabled="saving || loading" />
        <n-button type="primary" :disabled="amount === null || loading || !loadedWorkspace" :loading="saving" @click="save(amount)">保存展示价</n-button>
        <n-button v-if="current !== undefined" :disabled="saving || loading || !loadedWorkspace" @click="save(null)">撤销授权</n-button>
      </n-space>
    </template>
    <n-alert v-else type="info">暂无已接入的 Office 工作区。</n-alert>
    <n-alert v-if="error" type="error">{{ error }}</n-alert>
    <n-alert v-if="message" type="success">{{ message }}</n-alert>
  </n-space>
</template>
