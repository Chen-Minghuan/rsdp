<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NButton } from 'naive-ui'
import type { Asset, Frame, Rect } from '@/types/pdfEntry'
import { adjust, clamp, frame, outputSize, sameBox } from '@/utils/pdfEntry'
const props = defineProps<{ asset: Asset; src: string; page: number; frames: Frame[]; locked: number[] }>()
const selected = defineModel<string>()
const emit = defineEmits<{ add: [f: Frame]; select: [f: Frame] }>()
const zoom = ref(1),
  pan = ref(false),
  view = ref<HTMLElement>(),
  surface = ref<HTMLElement>()
const current = computed(() => props.frames.find((f) => f.id === selected.value))
let drag: { x: number; y: number; mode: string; box: Rect; f?: Frame; left: number; top: number } | undefined
watch(
  [() => props.src, () => props.page],
  () => {
    zoom.value = 1
    pan.value = false
    cancel()
  },
)
function begin(e: PointerEvent, f?: Frame, mode = 'move') {
  if (!surface.value || !view.value || e.button > 1 || drag) return
  if (f) {
    selected.value = f.id
    emit('select', f)
  }
  const panning = pan.value || e.button === 1
  if (!panning && f?.owner && props.locked.includes(f.owner)) return
  const r = surface.value.getBoundingClientRect()
  const box = f
    ? { ...f.box }
    : { x: clamp((e.clientX - r.left) / r.width), y: clamp((e.clientY - r.top) / r.height), width: 0, height: 0 }
  drag = {
    x: e.clientX,
    y: e.clientY,
    mode: panning ? 'pan' : f ? mode : 'se',
    box,
    f,
    left: view.value.scrollLeft,
    top: view.value.scrollTop,
  }
  surface.value.setPointerCapture(e.pointerId)
}
const draft = ref<Rect>()
function move(e: PointerEvent) {
  if (!drag || !surface.value || !view.value) return
  const dx = e.clientX - drag.x,
    dy = e.clientY - drag.y
  if (drag.mode === 'pan') {
    view.value.scrollTo(drag.left - dx, drag.top - dy)
    return
  }
  const r = surface.value.getBoundingClientRect()
  draft.value = adjust(drag.box, dx / r.width, dy / r.height, drag.mode)
}
function cancel() {
  drag = undefined
  draft.value = undefined
}
function finish() {
  const b = draft.value
  if (drag && b && b.width > 0.002 && b.height > 0.002) {
    if (drag.f) {
      if (sameBox(drag.f.box, b)) return cancel()
      drag.f.box = b
      drag.f.changed = true
    } else {
      const f = frame(props.page, props.asset.id, b)
      emit('add', f)
      selected.value = f.id
    }
  }
  drag = undefined
  draft.value = undefined
}
function style(b: Rect) {
  return { left: b.x * 100 + '%', top: b.y * 100 + '%', width: b.width * 100 + '%', height: b.height * 100 + '%' }
}
</script>
<template>
  <div class="canvas">
    <div class="zoom">
      <n-button size="tiny" :type="pan ? 'default' : 'primary'" @click="pan = false">框选</n-button>
      <n-button size="tiny" :type="pan ? 'primary' : 'default'" @click="pan = true">平移</n-button>
      <n-button size="tiny" :disabled="zoom <= 0.5" @click="zoom -= 0.25">−</n-button>
      <n-button text title="适应窗口" @click="zoom = 1">{{ Math.round(zoom * 100) }}%</n-button>
      <n-button size="tiny" :disabled="zoom >= 4" @click="zoom += 0.25">＋</n-button>
      <small>{{ asset.width }} × {{ asset.height }} px
        <template v-if="draft || current"> → {{ outputSize(draft || current!.box, asset.width, asset.height) }} px</template>
      </small>
    </div>
    <div ref="view" class="view">
      <div
        ref="surface"
        class="surface"
        :style="{
          width: 'min(' + zoom * 100 + 'cqw,' + (zoom * 100 * asset.width) / asset.height + 'cqh)',
          aspectRatio: asset.width + '/' + asset.height,
          cursor: pan ? 'grab' : 'crosshair',
        }"
        @pointerdown.prevent="begin($event)"
        @pointermove="move"
        @pointerup="finish"
        @pointercancel="cancel"
      >
        <img :src="src" alt="画册选区原图" draggable="false">
        <button
          v-for="(f, i) in frames"
          :key="f.id"
          class="box"
          :class="{ active: f === current }"
          :style="style(f.box)"
          :aria-label="f.label"
          @pointerdown.stop.prevent="begin($event, f)"
          @click="selected = f.id"
        >
          <span>{{ i + 1 }} · {{ f.label }}</span>
          <template v-if="current === f">
            <i
              v-for="corner in ['nw', 'ne', 'sw', 'se']"
              :key="corner"
              :class="corner"
              @pointerdown.stop.prevent="begin($event, f, corner)"
            />
          </template>
        </button>
        <div v-if="draft" class="box ghost" :style="style(draft)" />
      </div>
    </div>
  </div>
</template>
<style scoped>
.canvas {
  display: flex;
  flex-direction: column;
  gap: 8px;
  height: 100%;
  min-height: 260px;
}
.zoom {
  display: flex;
  gap: 6px;
  align-items: center;
  flex-wrap: wrap;
}
small {
  margin-left: auto;
  color: var(--rsdp-text-secondary);
}
.view {
  flex: 1;
  overflow: auto;
  container-type: size;
  display: flex;
  background: var(--rsdp-bg);
  border-radius: 6px;
}
.surface {
  position: relative;
  margin: auto;
  flex: none;
  touch-action: none;
  user-select: none;
}
img {
  position: absolute;
  width: 100%;
  height: 100%;
  pointer-events: none;
}
.box {
  position: absolute;
  padding: 0;
  border: 2px solid #217863;
  box-shadow: 0 0 0 1px white;
  background: #21786312;
  cursor: move;
  touch-action: none;
}
span {
  position: absolute;
  top: 0;
  left: 0;
  white-space: nowrap;
  font-size: 12px;
  background: #217863;
  color: white;
  padding: 2px 5px;
  pointer-events: none;
}
.active,
.ghost {
  border-color: #2057cf;
  z-index: 2;
  background: #2057cf16;
}
.active span {
  background: #2057cf;
}
.ghost {
  pointer-events: none;
  border-style: dashed;
}
i {
  width: 12px;
  height: 12px;
  background: white;
  border: 2px solid #2057cf;
  position: absolute;
  cursor: nwse-resize;
}
.nw,
.ne {
  top: -7px;
}
.sw,
.se {
  bottom: -7px;
}
.nw,
.sw {
  left: -7px;
}
.ne,
.se {
  right: -7px;
}
.ne,
.sw {
  cursor: nesw-resize;
}
</style>
