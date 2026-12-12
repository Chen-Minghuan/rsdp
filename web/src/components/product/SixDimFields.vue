<script setup lang="ts">
import { computed } from 'vue'
import { NSelect } from 'naive-ui'
import { formatSixDimValue, getSixDimSchema, sixDimValues } from '@/utils/sixDimLabels'
import { SIX_DIM_KEYS, useSixDimCatalog } from '@/composables/useSixDimCatalog'
import { matchSixDimOption } from '@/utils/sixDimDictionary'

const props = defineProps<{
  categoryCode?: string | null
  productTypeCode?: string | null
  modelValue: Record<string, string | string[]>
  disabled?: boolean
  withProductType?: boolean
}>()
const emit = defineEmits<{
  'update:modelValue': [value: Record<string, string[]>]
  'update:productTypeCode': [value: string]
  change: [key: string, values: string[]]
}>()

const category = computed(() => props.categoryCode)
const type = computed(() => props.productTypeCode)
const { options, scopedOptions, types, profiles, error, loading, typesLoading } = useSixDimCatalog(category, type)
const schema = computed(() => getSixDimSchema(props.categoryCode ?? undefined))

function description(key: string) {
  return [...new Set(profiles.value.map(profile => profile.dims[key]?.description).filter(Boolean))].join(' / ')
    || schema.value.dims[key]?.description
}

function maxSelections(key: string) {
  return profiles.value.find(profile => profile.dims[key]?.maxSelections)?.dims[key]?.maxSelections
}

function fieldOptions(key: string) {
  const choices = scopedOptions(key)
  for (const value of sixDimValues(props.modelValue[key])) {
    if (!choices.some(option => option.value === value)) {
      const item = options(key).find(option => option.value === value)
      const reason = loading.value || error.value ? '' : item ? '当前类型范围外' : key === 'E' ? '历史来源待核' : '历史值'
      choices.push({ label: `${item?.label ?? formatSixDimValue(value)}${reason ? `（${reason}）` : ''}`, value })
    }
  }
  return choices
}

function update(key: string, values: string[]) {
  if (loading.value || error.value) return
  const limit = maxSelections(key)
  if (limit && values.length > limit && values.length > sixDimValues(props.modelValue[key]).length) return
  emit('update:modelValue', {
    ...Object.fromEntries(Object.entries(props.modelValue).map(([dim, value]) => [dim, sixDimValues(value)])),
    [key]: values
  })
  emit('change', key, values)
}
</script>

<template>
  <div class="six-dim-fields">
    <div v-if="withProductType">
      <label>二级产品类型</label>
      <n-select
        aria-label="二级产品类型"
        :filter="matchSixDimOption"
        :value="productTypeCode || null"
        :options="types.map(type => ({ label: type.name, value: type.code, aliases: type.aliases }))"
        :loading="typesLoading"
        :disabled="disabled || !categoryCode || typesLoading"
        placeholder="请选择"
        filterable
        clearable
        @update:value="(value: string | null) => emit('update:productTypeCode', value ?? '')"
      />
    </div>
    <div v-for="key in SIX_DIM_KEYS" :key="key">
      <label :title="description(key)">{{ schema.dims[key]?.label ?? `维度 ${key}` }}<small v-if="maxSelections(key)">（最多 {{ maxSelections(key) }} 项）</small></label>
      <n-select
        :aria-label="schema.dims[key]?.label ?? `维度 ${key}`"
        :value="sixDimValues(modelValue[key])"
        :options="fieldOptions(key)"
        :filter="matchSixDimOption"
        :loading="loading"
        :disabled="disabled || !categoryCode || loading || !!error"
        multiple
        filterable
        clearable
        @update:value="(values: string[]) => update(key, values)"
      />
    </div>
    <span v-if="error" role="alert">{{ error }}</span>
  </div>
</template>

<style scoped>
.six-dim-fields {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 10px 12px;
  width: 100%;
}

.six-dim-fields label {
  display: block;
  margin-bottom: 4px;
}
</style>
