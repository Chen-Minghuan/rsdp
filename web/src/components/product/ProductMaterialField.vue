<script setup lang="ts">
import { computed } from 'vue'
import { NSelect } from 'naive-ui'
import { productMaterials, selectMaterialCodes, type MaterialOption } from '@/utils/productMaterials'

const props = defineProps<{
  modelValue?: string[]
  initial?: string[]
  options: MaterialOption[]
  description?: string | null
  disabled?: boolean
}>()
const emit = defineEmits<{ 'update:modelValue': [values: string[]] }>()
// 新品没有已入库的 original，保留打开时的独立快照，撤销选择时不取修改后的值。
const opened = [...(props.modelValue ?? [])]
const original = computed(() => props.initial ?? opened)
const source = computed(() => productMaterials(original.value, props.options, props.description).source)
const selected = computed(() => productMaterials(props.modelValue, props.options).codes)
function update(values: string[]) {
  emit('update:modelValue', selectMaterialCodes(original.value, values, props.options))
}
</script>

<template>
  <div class="material-field">
    <div class="dict-select">
      <n-select
        :value="selected" :options="options" multiple filterable :disabled="disabled || !options.length"
        placeholder="选择标准材质（可稍后补充）" aria-label="标准材质标签" @update:value="update"
      />
      <slot />
    </div>
    <div v-if="source" class="source">
      <span>材质原文</span>{{ source }}
      <small v-if="!options.length">暂时没有可选材质。保留原值，可继续修改其他信息。</small>
      <small v-else-if="!selected.length">原文会保留，无需新增标签即可保存。</small>
      <small v-else>标准标签用于筛选，原文会保留。</small>
    </div>
  </div>
</template>

<style scoped>
.material-field { width: 100%; min-width: 0; }
.dict-select { display: flex; align-items: center; gap: 12px; }
.dict-select :deep(.n-select) { min-width: 0; }
.source { margin-top: 8px; padding: 9px 12px; background: var(--rsdp-serve-bg); color: var(--rsdp-text); border-radius: 8px; font-size: 13px; line-height: 1.6; overflow-wrap: anywhere; white-space: pre-wrap; }
.source span { color: #416656; font-weight: 600; margin-right: 10px; }
.source small { display: block; color: var(--rsdp-text-secondary); font-size: 12px; }
</style>
