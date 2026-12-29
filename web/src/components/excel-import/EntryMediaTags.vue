<script setup lang="ts">
import { computed } from 'vue'
import type { EntryMediaJob } from '@/types/entryTask'
import { SIX_DIM_KEYS, useSixDimDictionaries } from '@/composables/useSixDimCatalog'
import { getSixDimSchema, formatSixDimValue } from '@/utils/sixDimLabels'

const props = defineProps<{ job: EntryMediaJob }>()
const { dicts } = useSixDimDictionaries()
const labels = computed(() => getSixDimSchema(props.job.category).dims)
function readable(dim: string, value: string) {
  const [kind, code] = value.split(':')
  const key = dim === 'E' && code ? kind : dim
  return dicts.value[key]?.find(item => item.dictCode === (key === dim ? value : code))?.dictName
    || formatSixDimValue(value)
}
</script>

<template>
  <div class="tags">
    <template v-for="key in SIX_DIM_KEYS" :key="key">
      <span v-if="job.tags?.[key]?.length" :class="{ inferred: job.inferredDimensions?.includes(key) || job.ambiguousDimensions?.includes(key) }">
        {{ labels[key]?.label || key }} · {{ job.tags[key].map(v => readable(key, v)).join('、') }}
        <template v-if="job.ambiguousDimensions?.includes(key)">（有备选）</template>
        <template v-else-if="job.inferredDimensions?.includes(key)">（推测）</template>
      </span>
    </template>
  </div>
</template>

<style scoped>
.tags { display: flex; flex-wrap: wrap; color: var(--rsdp-text-secondary); font-size: 12px; margin-top: 6px; gap: 4px 12px; overflow-wrap: anywhere; }
.inferred { color: var(--rsdp-warning); }
</style>
