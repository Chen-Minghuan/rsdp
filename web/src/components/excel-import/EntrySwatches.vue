<script setup lang="ts">
import type { PreviewRowImage } from '@/types/product'
import ExcelOriginal from './ExcelOriginal.vue'

defineProps<{ batch: string; images: PreviewRowImage[]; code?: string | null }>()
</script>

<template>
  <div v-if="images.length" class="swatches">
    <ExcelOriginal
      v-for="img in images" :key="img.imageKey"
      :batch="batch" :image-key="img.imageKey" :thumbnail="img.thumbnailBase64"
      :alt="[img.columnHeader, code, '细节图'].filter(Boolean).join(' ')"
    />
    <small>{{ code || images[0].columnHeader }}</small>
  </div>
</template>

<style scoped>
.swatches { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 6px; min-width: 56px; }
.swatches .excel-original { width: 56px; height: 38px; overflow: hidden; border-radius: 4px; }
small { font-size: 12px; color: var(--rsdp-text-secondary); overflow-wrap: anywhere; white-space: normal; }
</style>
