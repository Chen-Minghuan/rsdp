<script setup lang="ts">
import { computed } from 'vue'
import { NButton, NSelect } from 'naive-ui'
import { formatSixDimValue, getSixDimSchema, sameSixDimValues, sixDimValues } from '@/utils/sixDimLabels'
import { SIX_DIM_KEYS, useSixDimCatalog } from '@/composables/useSixDimCatalog'
import { matchSixDimOption } from '@/utils/sixDimDictionary'
import type { ReviewCertainty } from '@/utils/entryReview'

const props = defineProps<{
  categoryCode?: string | null
  productTypeCode?: string | null
  modelValue: Record<string, string | string[]>
  disabled?: boolean
  withProductType?: boolean
  comparison?: Record<string, string[]>
  comparisonLabel?: string
  allowSuggestions?: boolean
  certainty?: ReviewCertainty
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
const levelNames = { clear: '明确识别', inferred: '推测识别', unknown: '无法判断' }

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

function comparedValues(key: string) {
  const choices = options(key)
  return props.comparison?.[key]?.map(value => choices.find(option => option.value === value)?.label
    ?? formatSixDimValue(value)).join('、') || '无'
}

function outsideScope(key: string) {
  if (!props.comparison || loading.value || error.value || key === 'E' || !profiles.value.length) return false
  const choices = new Set(scopedOptions(key).map(option => option.value))
  return sixDimValues(props.modelValue[key]).some(value => !choices.has(value))
}

function canAdopt(key: string) {
  const values = props.comparison?.[key]
  if (!props.allowSuggestions || props.disabled || !values?.length || loading.value || error.value) return false
  if (sameSixDimValues(sixDimValues(props.modelValue[key]), values)) return false
  const limit = maxSelections(key)
  const allowed = new Set(scopedOptions(key).map(option => option.value))
  return (!limit || values.length <= limit) && values.every(value => allowed.has(value))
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
      <div v-if="comparison" class="comparison">
        <span v-if="certainty?.[key]" class="level" :class="certainty[key]">{{ levelNames[certainty[key]!] }}</span>
        <span v-if="certainty?.[key] !== 'unknown'" :class="{ different: !sameSixDimValues(sixDimValues(modelValue[key]), comparison[key] ?? []) }">
          {{ comparisonLabel }} · {{ comparedValues(key) }}
        </span>
        <span v-else>未找到有依据的合法选项</span>
        <n-button
          v-if="canAdopt(key)" text size="tiny" class="adopt" :aria-label="'采用建议 · ' + (schema.dims[key]?.label ?? key)"
          @click="update(key, [...comparison[key]])"
        >
          采用建议
        </n-button>
        <div v-if="outsideScope(key)" class="different">有选项超出当前类型词表，请核对</div>
      </div>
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

.comparison { color: var(--rsdp-text-secondary); font-size: 12px; margin-top: 4px; overflow-wrap: anywhere; }
.level { display: inline-block; padding: 1px 6px; border-radius: 4px; margin-right: 6px; }
.clear { color: var(--rsdp-success); background: var(--rsdp-success-bg); }
.inferred { color: #914315; background: var(--rsdp-warning-bg); }
.unknown { color: var(--rsdp-error); background: var(--rsdp-error-bg); }
.different { color: var(--rsdp-warning); }
.adopt { margin-left: 8px; text-decoration: underline; }
</style>
