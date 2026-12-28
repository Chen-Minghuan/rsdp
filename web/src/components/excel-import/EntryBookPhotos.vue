<script setup lang="ts">
import { computed } from 'vue'
import { NImage } from 'naive-ui'
import { single } from '@/api/singleEntry'
import { useEntryTask } from '@/stores/entryTask'
const props = defineProps<{ rows: number[] }>()
const entry = useEntryTask()
const matches = computed(() => Object.entries(entry.book?.rows ?? {}).filter(([, m]) => props.rows.includes(m.sourceRow)))
</script>

<template>
  <div v-for="[key, m] in matches" :key="key" class="photos">
    <strong>第 {{ m.sourceRow }} 行 · {{ +key < 0 ? '画册拆款' : '画册' }}</strong>
    <div v-if="!m.checked && entry.bookWarnings[+key]" class="warn">{{ entry.bookWarnings[+key] }}</div>
    <div v-if="!Object.keys(m.pictures).length">尚未选图 · 待补图</div>
    <div v-for="(p, id) in m.pictures" :key="id">
      <n-image :src="single.image(String(id))" width="58" height="52" object-fit="contain" />
      {{ !m.checked ? '候选图 · 待核实' : p.primary ? '已核实主图' : '已核实选图' }}
    </div>
  </div>
</template>
<style scoped>
.photos { margin-top: 8px; font-size: 13px; overflow-wrap: anywhere; }
.photos div { display: flex; align-items: center; gap: 8px; }
.warn { color: var(--rsdp-warning); }
</style>
