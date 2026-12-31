<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import ImageMagnifier from '@/components/ImageMagnifier.vue'
import ProductImageActions from './ProductImageActions.vue'
import type { ProductDetail } from '@/types/product'
import type { RspuVariant } from '@/types/variant'
import { IMAGE_FALLBACK_SRC } from '@/utils/constants'
import { imageVariantIds } from '@/utils/productDetail'

const props = defineProps<{ detail: ProductDetail; variants: RspuVariant[]; canEdit?: boolean }>()
const emit = defineEmits<{ saved: [] }>()
// ---------- 图廊 ----------
const images = computed(() => props.detail.images ?? [])
const activeImageId = ref<string | null>(null)

// 路由切换到另一产品时重置图廊选中态，回退主图
watch(() => props.detail.rspu.rspuId, () => { activeImageId.value = null })

const activeImage = computed(() =>
  images.value.find(img => img.imageId === activeImageId.value)
  ?? images.value.find(img => img.primary)
  ?? images.value[0]
)

const imageTypeTextMap: Record<string, string> = {
  white_bg: '白底图',
  detail: '细节图',
  scene: '场景图',
  anchor: '锚点图',
  original: '原图'
}

function formatFileSize(bytes?: number): string | null {
  if (bytes == null) return null
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(0)} KB`
  return `${bytes} B`
}

/** 缩略图悬浮提示：类型 + 尺寸/格式/大小元信息。 */
function thumbTitle(img: ProductDetail['images'][number]): string {
  const parts = [imageTypeTextMap[img.imageType] || img.imageType || '图片']
  if (img.width && img.height) parts.push(`${img.width}×${img.height}`)
  if (img.format) parts.push(String(img.format).toUpperCase())
  const size = formatFileSize(img.fileSize)
  if (size) parts.push(size)
  return parts.join(' · ')
}

const activeIndex = computed(() => images.value.findIndex(img => img.imageId === activeImage.value?.imageId))
const variantIds = computed(() => activeImage.value ? imageVariantIds(activeImage.value, props.detail.imageBindings) : [])
const variant = computed(() => props.variants.find(v => v.variantId === variantIds.value[0]))
const strip = ref<HTMLElement>()

function saved(id: string | null) {
  activeImageId.value = id
  emit('saved')
}

function revealThumb(index: number) {
  strip.value?.children[index]?.scrollIntoView({ inline: 'nearest', block: 'nearest' })
}

watch(() => images.value.length, () => revealThumb(activeIndex.value), { flush: 'post' })

function step(delta: number, reveal = true) {
  const index = (activeIndex.value + delta + images.value.length) % images.value.length
  activeImageId.value = images.value[index].imageId
  if (reveal) revealThumb(index)
}
</script>

<template>
  <div class="gallery">
    <div v-if="activeImage" class="stage">
      <ImageMagnifier
        :src="`/api/v1/images/${activeImage.imageId}`"
        :fallback-src="IMAGE_FALLBACK_SRC"
        fluid
        :alt="detail.rspu.productName || '产品图'"
      >
        <template #viewer-controls>
          <div class="viewer-nav" @keydown.left.prevent="step(-1, false)" @keydown.right.prevent="step(1, false)">
            <button v-if="images.length > 1" type="button" aria-label="上一张大图" @click="step(-1, false)">‹</button>
            <span>{{ activeIndex + 1 }} / {{ images.length }} · {{ thumbTitle(activeImage) }}</span>
            <button v-if="images.length > 1" type="button" aria-label="下一张大图" @click="step(1, false)">›</button>
          </div>
        </template>
      </ImageMagnifier>
      <span class="caption" :title="thumbTitle(activeImage)">
        {{ activeImage.primary ? '主图' : imageTypeTextMap[activeImage.imageType] || '产品图' }}
        {{ activeIndex + 1 }} / {{ images.length }}
      </span>
    </div>
    <div v-else class="stage placeholder">暂无产品图片</div>
    <div v-if="images.length > 1" class="controls">
      <div ref="strip" class="thumbs">
        <button
          v-for="(img, index) in images" :key="img.imageId" type="button"
          :aria-pressed="img.imageId === activeImage?.imageId"
          :title="thumbTitle(img)" @click="activeImageId = img.imageId"
        >
          <img :src="`/api/v1/images/${img.imageId}`" :alt="`第 ${index + 1} 张${img.primary ? '主图' : '产品图'}`" loading="lazy">
        </button>
      </div>
      <button type="button" aria-label="上一张" @click="step(-1)">‹</button>
      <button type="button" aria-label="下一张" @click="step(1)">›</button>
    </div>
    <p v-if="variantIds.length > 1">关联 {{ variantIds.length }} 个规格</p>
    <p v-else-if="variant">关联变体 · {{ variant.displayName || variant.variantCode || variant.variantId }}</p>
    <ProductImageActions
      v-if="canEdit" :key="detail.rspu.rspuId" :detail="detail" :index="activeIndex" @saved="saved"
    />
  </div>
</template>

<style scoped>
.gallery { min-width: 0; }
.stage {
  position: relative;
  aspect-ratio: 1.32;
  border-radius: 12px;
  background: var(--rsdp-serve-bg);
}
.stage :deep(.magnifier), .stage :deep(img) { border-radius: inherit; }
.stage :deep(.magnifier) { background: white; }
.stage::after {
  content: '';
  position: absolute;
  inset: 0;
  border-radius: inherit;
  background: rgb(41 52 45 / 3%);
  pointer-events: none;
}
.caption {
  position: absolute;
  top: 14px;
  left: 14px;
  padding: 4px 10px;
  border-radius: 6px;
  background: rgb(26 32 29 / 76%);
  color: white;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.placeholder { display: grid; place-items: center; color: var(--rsdp-text-secondary); }
.viewer-nav { display: flex; align-items: center; justify-content: center; padding: 12px; gap: 14px; font-size: 13px; color: #59655e; }
.controls, .thumbs { display: flex; align-items: center; gap: 10px; }
.controls { margin-top: 12px; }
.thumbs { overflow-x: auto; flex: 1; padding: 2px; }
button {
  flex: none;
  cursor: pointer;
  width: 34px;
  height: 34px;
  border: 1px solid var(--rsdp-border);
  border-radius: 50%;
  background: white;
  font: 23px/1 Arial, sans-serif;
}
button:hover { border-color: var(--rsdp-success); }
.thumbs button { width: clamp(56px, 5vw, 76px); height: auto; aspect-ratio: 1; border-radius: 8px; padding: 3px; }
button[aria-pressed=true] { border-color: var(--rsdp-primary); box-shadow: 0 0 0 1px var(--rsdp-primary); }
.thumbs img { display: block; width: 100%; height: 100%; object-fit: contain; border-radius: 5px; }
p { color: var(--rsdp-text-secondary); font-size: 13px; margin: 6px 0 0; }
</style>
