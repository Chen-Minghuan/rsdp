<script setup lang="ts">
import { NInput, NSelect } from 'naive-ui'
const props = defineProps<{
  structure?: string | null
  direction?: string | null
  unit?: string | null
  requiredUnit?: boolean
}>()
const emit = defineEmits<{ 'update:structure': [string]; 'update:direction': [string]; 'update:unit': [string] }>()
</script>
<template>
  <n-input
    :value="props.structure"
    :maxlength="96"
    placeholder="规格名 / 结构 / 模块"
    style="width: 172px"
    @update:value="emit('update:structure', $event)"
  />
  <n-input
    :value="props.direction"
    :maxlength="48"
    placeholder="方向，例如正视左"
    style="width: 160px"
    @update:value="emit('update:direction', $event)"
  />
  <n-select
    :value="unit"
    :clearable="!requiredUnit"
    placeholder="原单位"
    style="width: 105px"
    :options="['mm', 'cm', 'm'].map((value) => ({ label: value, value }))"
    @update:value="emit('update:unit', $event)"
  />
</template>
