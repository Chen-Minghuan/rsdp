<script setup lang="ts">
import { computed } from 'vue'
import { NUpload, NButton, NSpace, type UploadFileInfo } from 'naive-ui'
import ExcelOriginal from './ExcelOriginal.vue'
import type { PreviewRowImage } from '@/types/product'

const props = defineProps<{
  batch: string
  images: PreviewRowImage[]
  overrides: string[]
  copyable: boolean
  pasteable: boolean
  compact?: boolean
  embeddedOriginals: boolean
}>()
const emit = defineEmits<{
  remove: [key: string]
  upload: [file: File]
  copy: []
  paste: []
}>()
const photos = computed(() => [
  ...props.overrides.map(key => ({ key, thumbnail: undefined, custom: true })),
  ...(!props.overrides.length ? props.images : []).map(img => ({ key: img.imageKey, thumbnail: img.thumbnailBase64, custom: false }))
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
      <ExcelOriginal
        :batch="batch" :image-key="pic.custom || embeddedOriginals ? pic.key : undefined"
        :thumbnail="pic.thumbnail" alt="放大查看商品图"
      />
      <button v-if="pic.custom" class="remove" aria-label="删除上传图" type="button" @click="emit('remove', pic.key)">×</button>
    </div>
  </div>
  <n-space align="center" justify="center" :size="6">
    <n-upload :show-file-list="false" accept="image/*" :on-before-upload="upload">
      <n-button size="small">上传</n-button>
    </n-upload>
    <n-button quaternary size="small" :disabled="!copyable" @click="emit('copy')">复制</n-button>
    <n-button quaternary size="small" :disabled="!pasteable" @click="emit('paste')">粘贴</n-button>
  </n-space>
</template>

<style scoped>
.photos { display: grid; grid-template-columns: repeat(4, minmax(0,1fr)); gap: 6px; margin-bottom: 10px; }
.photo, .empty { position: relative; display: grid; place-items: center; border: 1px solid var(--rsdp-border); border-radius: 8px; overflow: hidden; background: var(--rsdp-bg); color: var(--rsdp-text-secondary); font-size: 12px; min-height: 44px; }
.photo:first-child, .empty { grid-column: 1 / -1; height: 174px; }
.compact .empty { height: auto; }
.photo { background: white; }
.photo .remove { position: absolute; right: 3px; top: 3px; border-radius: 50%; width: 20px; height: 20px; background: var(--rsdp-text); color: var(--rsdp-card-bg); cursor: pointer; }
</style>
