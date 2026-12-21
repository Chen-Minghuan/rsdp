<script setup lang="ts">
import { computed, ref, watch, type Ref } from 'vue'
import { NButton, NModal, NSpace } from 'naive-ui'
import { imagePoint, renderSubject, subjectRect, type Point } from '@/utils/subjectCrop'

const props = defineProps<{ source: File; disabled: boolean; inlineCrop?: boolean }>()
const emit = defineEmits<{ crop: [rect: { x: number; y: number; width: number; height: number }] }>()
const confirmed = defineModel<File | null>({ required: true })
const open = ref(false)
const image = ref<HTMLImageElement>()
const draft = ref<File | null>(null)
const start = ref<Point>()
const end = ref<Point>()
const error = ref('')
const pending = ref(false)
let pointer: number | undefined
let generation = 0

function previewUrl(file: Readonly<Ref<File | null>>) {
  const url = ref('')
  watch(file, (value, _, onCleanup) => {
    const current = value ? URL.createObjectURL(value) : ''
    url.value = current
    if (current) onCleanup(() => URL.revokeObjectURL(current))
  }, { immediate: true })
  return url
}

const sourceUrl = previewUrl(computed(() => props.source))
const thumbnail = previewUrl(confirmed)
const preview = previewUrl(draft)
const box = computed(() => {
  if (!start.value || !end.value || !image.value) return null
  const { naturalWidth: w, naturalHeight: h } = image.value
  const r = subjectRect(start.value, end.value, w, h)
  return { left: r.x / w * 100 + '%', top: r.y / h * 100 + '%', width: r.width / w * 100 + '%', height: r.height / h * 100 + '%' }
})

function reset() {
  generation++
  pointer = undefined
  start.value = end.value = undefined
  draft.value = null
  error.value = ''
  pending.value = false
}

watch(() => props.source, () => { open.value = false })
watch(open, reset)

function point(event: PointerEvent) {
  return imagePoint(event, (event.currentTarget as HTMLElement).getBoundingClientRect())
}

function begin(event: PointerEvent) {
  if (!event.isPrimary || event.button !== 0 || !image.value?.naturalWidth) return
  reset()
  const target = event.currentTarget as HTMLElement
  target.setPointerCapture(event.pointerId)
  pointer = event.pointerId
  start.value = end.value = point(event)
}

function move(event: PointerEvent) {
  if (event.pointerId === pointer) end.value = point(event)
}

async function finish(event: PointerEvent) {
  if (event.pointerId !== pointer || !start.value || !image.value) return
  pointer = undefined
  end.value = point(event)
  const current = generation
  pending.value = true
  try {
    const file = await renderSubject(image.value, start.value, end.value)
    if (current === generation) draft.value = file
  } catch (e) {
    if (current === generation) error.value = e instanceof Error ? e.message : '生成预览失败，请重新框选'
  } finally {
    if (current === generation) pending.value = false
  }
}

function confirm() {
  if (!draft.value || props.disabled) return
  if (props.inlineCrop && start.value && end.value && image.value) {
    const { naturalWidth: w, naturalHeight: h } = image.value
    const rect = subjectRect(start.value, end.value, w, h)
    emit('crop', { x: rect.x / w, y: rect.y / h, width: rect.width / w, height: rect.height / h })
  } else confirmed.value = draft.value
  open.value = false
}
</script>

<template>
  <n-button v-if="inlineCrop" size="small" :disabled="disabled" @click="open = true">裁剪</n-button>
  <div v-else class="subject">
    <img :src="thumbnail || sourceUrl" :alt="confirmed ? '已确认的主体图' : '首张图片'">
    <div class="info">
      <strong>{{ confirmed ? '已确认主体' : '首图识别' }}</strong>
      <div class="hint">
        {{ confirmed ? '只用已选区域识别和提取文字，原图另存。框外尺寸请在下方填写。' : '场景图中只录一件时，可手动框选。未框选时由 AI 自动判断主体。' }}
      </div>
    </div>
    <n-space>
      <n-button :disabled="disabled" @click="open = true">{{ confirmed ? '重新框选' : '框选商品主体' }}</n-button>
      <n-button v-if="confirmed" :disabled="disabled" @click="confirmed = null">恢复自动识别</n-button>
    </n-space>
  </div>
  <n-modal v-model:show="open" preset="card" title="框选商品主体" style="width: min(920px, 94vw)">
    <p class="instructions">在首图上拖动，框住完整商品，尽量避开其他家具。松开后查看预览，重新拖动可修改。</p>
    <div class="workspace">
      <div class="stage">
        <div
          class="surface" @pointerdown.prevent="begin" @pointermove="move" @pointerup="finish"
          @lostpointercapture="pointer === $event.pointerId && reset()"
        >
          <img ref="image" :src="sourceUrl" draggable="false" alt="待框选的首图" @error="error = '无法读取图片，请更换首图'">
          <div v-if="box" class="selection" :style="box" />
        </div>
      </div>
      <div class="result">
        <strong>识别主图预览</strong>
        <img v-if="preview" :src="preview" alt="选区预览">
        <span v-else class="hint" aria-live="polite">{{ error || (pending ? '正在生成预览…' : '拖动框选后显示') }}</span>
      </div>
    </div>
    <template #footer>
      <n-space justify="end">
        <n-button @click="open = false">取消</n-button>
        <n-button type="primary" :disabled="!draft || disabled" @click="confirm">确认主体</n-button>
      </n-space>
    </template>
  </n-modal>
</template>

<style scoped>
.subject { display: flex; align-items: center; gap: 14px; padding: 12px; background: var(--rsdp-bg); flex-wrap: wrap; }
.subject img { width: 84px; height: 72px; object-fit: contain; background: white; }
.info { flex: 1 1 240px; }
.hint { font-size: 13px; color: var(--rsdp-text-secondary); }
.instructions { margin: 0 0 14px; }
.workspace { display: grid; grid-template-columns: minmax(0, 3fr) minmax(160px, 1fr); gap: 16px; }
.stage, .result { display: flex; align-items: center; justify-content: center; background: var(--rsdp-bg); }
.surface { position: relative; cursor: crosshair; user-select: none; touch-action: none; overflow: hidden; }
.surface img { display: block; max-width: 100%; max-height: 56vh; pointer-events: none; }
.selection { position: absolute; outline: 2px solid white; outline-offset: -2px; box-shadow: 0 0 0 100vmax var(--rsdp-mask); pointer-events: none; }
.result { flex-direction: column; gap: 12px; padding: 12px; }
.result img { max-width: 100%; max-height: 42vh; object-fit: contain; }
@media (max-width: 640px) {
  .workspace { grid-template-columns: minmax(0, 1fr); }
  .surface img { max-height: 38vh; }
  .result img { max-height: 16vh; }
}
</style>
