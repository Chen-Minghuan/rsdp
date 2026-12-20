<script setup lang="ts">
import { computed } from 'vue'
import { NUpload, NButton, NSpace, type UploadFileInfo } from 'naive-ui'
import { getExcelAiPreviewImageUrl } from '@/api/product'
import type { PreviewRowImage } from '@/types/product'

const props = defineProps<{
  batch: string
  images: PreviewRowImage[]
  overrides: string[]
  copyable: boolean
  pasteable: boolean
  compact?: boolean
}>()
const emit = defineEmits<{
  preview: [src: string]
  remove: [key: string]
  upload: [file: File]
  copy: []
  paste: []
}>()
const photos = computed(() => [
  ...props.overrides.map(key => ({ key, src: getExcelAiPreviewImageUrl(props.batch, key), custom: true })),
  ...props.images.map(img => ({ key: img.imageKey, src: img.thumbnailBase64, custom: false }))
])
function upload({ file }: { file: UploadFileInfo }) {
  if (file.file) emit('upload', file.file)
  return false
}
</script>

<template>
  <div class="photos" :class="{ compact }">
    <div v-if="!photos.length" class="empty">{{ compact ? '未单独指定规格图' : '暂无款式图' }}</div>
    <div v-for="pic in photos" :key="pic.key" class="photo">
      <button v-if="pic.src" type="button" @click="emit('preview',pic.src)">
        <img :src="pic.src" alt="放大查看商品图">
      </button>
      <span v-else>加载中</span>
      <button v-if="pic.custom" class="remove" aria-label="删除上传图" type="button" @click="emit('remove', pic.key)">×</button>
    </div>
  </div>
  <n-space align="center" justify="center" :size="10">
    <n-upload :show-file-list="false" accept="image/*" :on-before-upload="upload">
      <n-button size="small" secondary>上传</n-button>
    </n-upload>
    <n-button text size="small" :disabled="!copyable" @click="emit('copy')">复制</n-button>
    <n-button text size="small" :disabled="!pasteable" @click="emit('paste')">粘贴</n-button>
  </n-space>
</template>

<style scoped>
.photos { display: grid; grid-template-columns: repeat(4, minmax(0,1fr)); gap: 6px; margin-bottom: 10px; }
.photo, .empty { position: relative; display: grid; place-items: center; border: 1px solid var(--rsdp-border); border-radius: 8px; overflow: hidden; background: var(--rsdp-bg); color: var(--rsdp-text-secondary); font-size: 12px; min-height: 44px; }
.photo:first-child, .empty { grid-column: 1 / -1; height: 174px; }
.compact .empty { height: auto; }
button { width: 100%; height: 100%; border: 0; padding: 0; cursor: zoom-in; background: white; }
img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: contain; }
.remove { position: absolute; right: 3px; top: 3px; border-radius: 50%; width: 20px; height: 20px; background: var(--rsdp-text); color: var(--rsdp-card-bg); cursor: pointer; }
</style>
