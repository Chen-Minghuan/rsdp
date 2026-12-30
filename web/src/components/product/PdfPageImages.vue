<script setup lang="ts">
import { computed } from 'vue'
import { pdf } from '@/api/pdfEntry'
import { orderedImages } from '@/utils/pdfEntry'
import type { Page, Task } from '@/types/pdfEntry'
const props = defineProps<{ task: Task; page: Page; current: string; disabled?: boolean }>()
defineEmits<{ choose: [id: string] }>()
const images = computed(() => orderedImages(props.page).map(({ asset, index }) => {
  const names = props.page.hints.filter(h => h.image === index).map(h => h.name || h.model).filter(Boolean)
  return { asset, index, title: names.length === 1 ? names[0] : '' }
}))
</script>

<template>
  <div v-if="images.length" class="sources">
    <small>按页面位置排列，编号对应原文件。点击只切换查看来源，请核实后再选主图。</small>
    <div class="strip">
      <button type="button" :disabled="disabled" :aria-pressed="current === page.preview.id" @click="$emit('choose', page.preview.id)">
        <img :src="pdf.image(task, page.thumbnail?.id || page.preview.id)" alt="">整页框选
      </button>
      <button
        v-for="{ asset, index, title } in images" :key="index" type="button"
        :aria-pressed="current === asset.id" :disabled="disabled" @click="$emit('choose',asset.id)"
      >
        <img :src="pdf.image(task, asset.id)" loading="lazy" alt="">
        原图 {{ index + 1 }}<span v-if="title"> · {{ title }}</span>
      </button>
    </div>
  </div>
</template>

<style scoped>
.sources { min-width: 0; max-width: 100%; }
.strip { display: flex; gap: 6px; overflow-x: auto; padding: 6px 0; }
button { flex: 0 0 100px; color: inherit; background: transparent; font-size: 12px; border: 1px solid var(--rsdp-border); border-radius: 6px; cursor: pointer; }
button[aria-pressed=true] { border-color: currentColor; background: var(--rsdp-bg); }
img { display: block; width: 92px; height: 58px; object-fit: contain; }
</style>
