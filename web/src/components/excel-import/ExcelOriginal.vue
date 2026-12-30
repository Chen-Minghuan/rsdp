<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NImage } from 'naive-ui'
import { getExcelAiPreviewImageUrl } from '@/api/product'

const props = defineProps<{
  batch: string
  imageKey?: string | null
  thumbnail?: string | null
  alt: string
}>()
const original = computed(() => props.batch && props.imageKey
  ? getExcelAiPreviewImageUrl(props.batch, props.imageKey)
  : '')
const failed = ref(false)
const src = computed(() => (!failed.value && original.value) || props.thumbnail || '')
watch(original, () => { failed.value = false })
// 缓存过期时，按行读取缩略图会同时重建原图缓存。原图先返回 404 的情况下再试一次。
watch(() => props.thumbnail, (value, old) => {
  if (value && !old) failed.value = false
})
function onError(event: Event) {
  if ((event.currentTarget as HTMLImageElement).getAttribute('src') === original.value) failed.value = true
}
function onKey(event: KeyboardEvent) {
  if (event.key !== 'Enter' && event.key !== ' ') return
  event.preventDefault()
  ;(event.currentTarget as HTMLImageElement).click()
}
</script>

<template>
  <span class="excel-original">
    <n-image
      v-if="src" :key="src" :src="src" :alt="alt" object-fit="contain"
      :img-props="{ role: 'button', tabindex: 0, onKeydown: onKey }"
      @error="onError"
    >
      <template #error>图片加载失败</template>
    </n-image>
    <small v-if="failed" class="warning" role="status">{{ thumbnail ? '仅缩略图' : '原图不可用' }}</small>
    <small v-else-if="!src">暂无图片</small>
  </span>
</template>

<style scoped>
.excel-original {
  position: relative;
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  min-width: 0;
  min-height: 0;
}
.excel-original .n-image {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  grid-template: minmax(0, 1fr) / minmax(0, 1fr);
}
.excel-original :deep(img) { width: 100%; height: 100%; object-fit: contain; }
.excel-original :deep(img:focus-visible) { outline: 2px solid var(--rsdp-success); outline-offset: -2px; }
.warning {
  position: absolute;
  bottom: 3px;
  padding: 2px 4px;
  border-radius: 4px;
  font-size: 11px;
  color: #914715;
  background: var(--rsdp-warning-bg);
  pointer-events: none;
}
</style>
