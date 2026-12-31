<script setup lang="ts">
import { computed, ref } from 'vue'
import { NButton, NPopconfirm, useMessage } from 'naive-ui'
import { deleteProductImage, uploadProductImage } from '@/api/product'
import { useRequestAbort } from '@/composables/useRequestAbort'
import type { ProductDetail } from '@/types/product'
import { imageRemovalNote } from '@/utils/productDetail'
import { uploadPictures } from '@/utils/singleEntry'

const props = defineProps<{ detail: ProductDetail; index: number }>()
const emit = defineEmits<{ saved: [imageId: string | null] }>()
const image = computed(() => props.detail.images?.[props.index])
const formats = ['image/jpeg', 'image/png', 'image/gif', 'image/bmp']
const input = ref<HTMLInputElement>()
const busy = ref<'upload' | 'delete'>()
const failures = ref<string[]>([])
const signal = useRequestAbort()
const message = useMessage()

async function upload() {
  const picker = input.value
  if (busy.value || !picker?.files?.length) return
  const files = Array.from(picker.files)
  picker.value = ''
  busy.value = 'upload'
  failures.value = []
  const added: string[] = []
  try {
    const failed = await uploadPictures(files, async file => {
      if (!formats.includes(file.type)) throw new Error('请选择 JPG、PNG、GIF 或 BMP 图片')
      added.push(await uploadProductImage(props.detail.rspu.rspuId, file, { signal }))
    }, signal)
    failures.value = failed.map(({ file, reason }) => `${file.name} · ${reason}`)
  } catch (e) {
    if (!signal.aborted) message.error(e instanceof Error ? e.message : '上传中断')
  } finally {
    busy.value = undefined
    // 部分成功时只回读一次，并定位最后成功上传的图片。
    if (!signal.aborted && added.length) {
      message.success(`已添加 ${added.length} 张图片`)
      emit('saved', added[added.length - 1])
    }
  }
}

async function remove() {
  const target = image.value
  if (busy.value || !target || target.rskuId) return
  busy.value = 'delete'
  try {
    await deleteProductImage(props.detail.rspu.rspuId, target.imageId, { signal })
    if (signal.aborted) return
    message.success('图片已删除')
    emit('saved', null)
  } catch (e) {
    if (!signal.aborted) message.error(e instanceof Error ? e.message : '删除图片失败')
  } finally {
    busy.value = undefined
  }
}
</script>

<template>
  <div class="image-actions">
    <input ref="input" type="file" hidden multiple :accept="formats.join(',')" @change="upload">
    <n-button size="small" :loading="busy === 'upload'" :disabled="!!busy" @click="input?.click()">
      上传图片
    </n-button>
    <span>JPG、PNG、GIF、BMP · 单张上限 10 MB、3200 万像素</span>
    <n-popconfirm
      v-if="image && !image.rskuId" :key="image.imageId" positive-text="确认删除" negative-text="取消"
      :positive-button-props="{ type: 'error', loading: busy === 'delete' }" :style="{ maxWidth: 'min(300px, 85vw)' }"
      @positive-click="remove"
    >
      <template #trigger>
        <n-button text type="error" size="small" class="remove" :disabled="!!busy">删除当前图片</n-button>
      </template>
      {{ imageRemovalNote(detail, index) }}
    </n-popconfirm>
    <div v-if="failures.length" role="alert">
      <n-button text size="small" @click="failures = []">关闭</n-button>
      <div v-for="(line, i) in failures" :key="i">{{ line }}</div>
    </div>
  </div>
</template>

<style scoped>
.image-actions { display: flex; align-items: center; gap: 8px 12px; flex-wrap: wrap; margin-top: 14px; font-size: 12px; container-type: inline-size; }
.image-actions > span { color: var(--rsdp-text-secondary); }
.remove { margin-left: auto; }
[role=alert] { order: 2; width: 100%; max-height: 140px; overflow: auto; color: var(--rsdp-error); }
[role=alert] button { float: right; margin-left: 8px; }
@container (max-width: 495px) {
  .image-actions > span { order: 1; width: 100%; }
}
</style>
