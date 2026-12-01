<script setup lang="ts">
import { computed, h, ref, watch } from 'vue'
import {
  NButton, NCheckbox, NDataTable, NFormItem, NInputNumber, NModal, NSpace, NText,
  useMessage, type DataTableColumns
} from 'naive-ui'
import { applyBatchSalePrice, previewBatchSalePrice } from '@/api/product'
import type { ProductBatchSalePriceRow } from '@/types/product'

const props = defineProps<{ rspuIds: string[] }>()
const show = defineModel<boolean>('show', { required: true })
const emit = defineEmits<{ saved: [] }>()
const message = useMessage()

const multiplier = ref<number | null>(null)
const overwriteExisting = ref(false)
const rows = ref<ProductBatchSalePriceRow[] | null>(null)
const previewing = ref(false)
const saving = ref(false)
const busy = computed(() => previewing.value || saving.value)
const previewRows = computed(() => rows.value?.flatMap(product => [
  { ...product, label: product.productName || product.rspuCode || product.rspuId, key: product.rspuId },
  ...product.variants.map(variant => ({
    ...variant, label: '　规格 · ' + (variant.displayName || variant.variantId), key: variant.variantId
  }))
]) ?? [])
const readyCount = computed(() => previewRows.value.filter(row => row.status === 'READY').length)
const minMultiplier = 0.0001
const maxMultiplier = 999999.9999
const validMultiplier = computed(() => multiplier.value != null
  && multiplier.value >= minMultiplier && multiplier.value <= maxMultiplier
  && /^\d{1,6}(?:\.\d{1,4})?$/.test(String(multiplier.value)))

watch([multiplier, overwriteExisting], () => { rows.value = null })

const statusText: Record<ProductBatchSalePriceRow['status'], string> = {
  READY: '待保存',
  UPDATED: '已保存',
  EXISTING: '保留已有售价',
  UNCHANGED: '售价相同',
  NO_COST: '无有效出厂价',
  INVALID_PRICE: '计算金额超出范围',
  UNAVAILABLE: '商品已不可用'
}

function formatPrice(price: number | null): string {
  return price == null ? '—' : '¥' + Number(price).toFixed(2)
}

const columns: DataTableColumns<(typeof previewRows.value)[number]> = [
  {
    title: '商品 / 规格', key: 'label', width: 200, ellipsis: { tooltip: true }
  },
  { title: '最低出厂价', key: 'minFactoryPrice', width: 110, render: row => formatPrice(row.minFactoryPrice) },
  { title: '当前售价', key: 'currentSalePrice', width: 110, render: row => formatPrice(row.currentSalePrice) },
  {
    title: '新售价', key: 'newSalePrice', width: 110,
    render: row => row.status === 'READY' ? formatPrice(row.newSalePrice) : '—'
  },
  {
    title: '处理结果', key: 'status', width: 140,
    render: row => h(NText, { depth: row.status === 'READY' ? 1 : 3 }, () => statusText[row.status])
  }
]

async function preview() {
  if (busy.value || !validMultiplier.value || multiplier.value == null) return
  previewing.value = true
  rows.value = null
  try {
    rows.value = await previewBatchSalePrice({
      rspuIds: props.rspuIds, multiplier: multiplier.value, overwriteExisting: overwriteExisting.value
    })
  } catch (error) {
    message.error(error instanceof Error ? error.message : '试算失败')
  } finally {
    previewing.value = false
  }
}

async function save() {
  if (busy.value || readyCount.value === 0 || multiplier.value == null) return
  saving.value = true
  try {
    const result = await applyBatchSalePrice({
      rspuIds: props.rspuIds, multiplier: multiplier.value, overwriteExisting: overwriteExisting.value
    })
    const updated = result.filter(row => row.status === 'UPDATED').length
    const updatedVariants = result.flatMap(row => row.variants).filter(row => row.status === 'UPDATED').length
    message.success('已更新 ' + updated + ' 个商品、' + updatedVariants + ' 个规格的售价')
    emit('saved')
    show.value = false
  } catch (error) {
    message.error(error instanceof Error ? error.message : '保存售价失败')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <n-modal
    v-model:show="show"
    preset="card"
    title="按系数设置售价"
    style="width: min(760px, calc(100vw - 32px));"
    :closable="!busy"
    :mask-closable="!busy"
    :close-on-esc="!busy"
  >
    <n-space vertical :size="12">
      <n-text>已选 {{ rspuIds.length }} 个商品。商品和规格分别按各自最低有效含税出厂价 × 系数计算。</n-text>
      <n-space align="center" :size="16">
        <n-form-item label="售价系数" label-placement="left" :show-feedback="false">
          <n-input-number
            v-model:value="multiplier"
            :min="minMultiplier"
            :max="maxMultiplier"
            :show-button="false"
            :disabled="busy"
            placeholder="例如 2.5"
            clearable
            @keyup.enter="preview"
          />
        </n-form-item>
        <n-checkbox v-model:checked="overwriteExisting" :disabled="busy">覆盖已有售价</n-checkbox>
      </n-space>
      <n-text v-if="multiplier != null && !validMultiplier" type="error">
        系数必须大于 0，最多 6 位整数和 4 位小数。
      </n-text>
      <template v-if="rows">
        <n-text depth="3">商品与规格共可设置 {{ readyCount }} 项，跳过 {{ previewRows.length - readyCount }} 项。</n-text>
        <n-data-table
          size="small"
          :columns="columns"
          :data="previewRows"
          :row-key="row => row.key"
          :scroll-x="670"
          :max-height="340"
        />
      </template>
    </n-space>
    <template #footer>
      <n-space justify="end">
        <n-button :disabled="busy" @click="show = false">取消</n-button>
        <n-button :disabled="!validMultiplier || saving" :loading="previewing" @click="preview">预览售价</n-button>
        <n-button type="primary" :loading="saving" :disabled="readyCount === 0 || previewing" @click="save">
          确认保存
        </n-button>
      </n-space>
    </template>
  </n-modal>
</template>
