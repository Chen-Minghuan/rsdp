<script setup lang="ts">
import { ref, watch } from 'vue'
import { getRailImage, type BookThumbnail } from './bookThumbnails'

const props = defineProps<{ image?: BookThumbnail; mini?: boolean }>()
const src = ref('')
const loading = ref(false)
watch(() => props.image, async (image, _, cleanup) => {
  let stale = false
  cleanup(() => { stale = true })
  src.value = ''
  loading.value = !!image
  if (!image) return
  try {
    const url = await getRailImage(image)
    if (!stale) src.value = url
  } catch {
    // 单行缩略图加载失败仍可继续核对其他商品。
  } finally {
    if (!stale) loading.value = false
  }
}, { immediate: true })
</script>

<template>
  <span class="thumb" :class="{ mini }" aria-hidden="true">
    <img v-if="src" :key="src" :src="src" alt="" @error="src = ''">
    <template v-else-if="!loading">无图</template>
  </span>
</template>

<style scoped>
.thumb {
  display: inline-flex;
  width: 100%;
  height: 100%;
  justify-content: center;
  align-items: center;
  background: white;
  border-radius: 6px;
  overflow: hidden;
  color: #777;
  font-size: 11px;
  box-shadow: inset 0 0 0 1px #0000000d;
}
.mini {
  width: 34px;
  height: 26px;
  vertical-align: middle;
  margin-right: 8px;
}
img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}
</style>
