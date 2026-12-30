<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NButton } from 'naive-ui'
import { pdf } from '@/api/pdfEntry'
import type { Draft, Frame, Task } from '@/types/pdfEntry'
import { frame, preferredOriginal, sourceOptions } from '@/utils/pdfEntry'
import PdfPageImages from '@/components/product/PdfPageImages.vue'
import PdfSubjectCanvas from '@/components/product/PdfSubjectCanvas.vue'

const props = defineProps<{ task: Task; draft: Draft; disabled: boolean; initial?: string }>()
const emit = defineEmits<{ crop: [frame: Frame, use: boolean] }>()
const pageNo = defineModel<number>({ required: true })
const source = ref(props.initial || '')
const selected = ref('')
const boxes = ref<Frame[]>([])
const currentFrame = computed(() => boxes.value.find((b) => b.id === selected.value))
const page = computed(() => props.task.book.pages.find((p) => p.number === pageNo.value))
const wholePage = computed(() => !props.draft.item.model || !page.value?.text.trim())
const asset = computed(
  () =>
    page.value?.images.find((a) => a.id === source.value) ||
    (!source.value && !wholePage.value && preferredOriginal(page.value)) ||
    page.value?.preview,
)
watch(pageNo, () => {
  source.value = ''
})
watch([source, pageNo, () => props.task.revision], () => {
  boxes.value = []
  selected.value = ''
})
function crop(use: boolean) {
  if (asset.value)
    emit('crop', currentFrame.value || frame(pageNo.value, asset.value.id, { x: 0, y: 0, width: 1, height: 1 }), use)
}
</script>
<template>
  <div class="crop">
    <div class="bar">
      <select v-model="pageNo" aria-label="候选来源页">
        <option v-for="n in draft.item.pages" :key="n" :value="n">P{{ n }}</option>
      </select>
      <select
        v-if="page?.preview"
        :value="asset?.id"
        aria-label="选择图片"
        @change="source = ($event.target as HTMLSelectElement).value"
      >
        <option v-for="o in sourceOptions(page)" :key="o.value" :value="o.value">{{ o.label }}</option>
      </select>
      <n-button v-if="asset && (currentFrame || asset !== page?.preview)" size="small" type="primary" :disabled="disabled" @click="crop(true)">
        {{ currentFrame ? '选框' : '此图' }}用作整款图
      </n-button>
      <n-button v-if="asset" size="small" :disabled="disabled" @click="crop(false)">
        {{ currentFrame ? '保存选框' : '保存整图' }}至画册
      </n-button>
    </div>
    <PdfPageImages
      v-if="page?.preview && asset"
      :task="task"
      :page="page"
      :current="asset.id"
      :disabled="disabled"
      @choose="source = $event"
    />
    <small v-if="asset && asset === page?.preview">点选上方单品图，或在整页拖框选中一件商品。</small>
    <div v-if="asset" class="stage">
      <PdfSubjectCanvas
        v-model="selected"
        :asset="asset"
        :src="pdf.image(task, asset.id)"
        :page="pageNo"
        :frames="boxes"
        :locked="[]"
        @add="boxes = [$event]"
      />
    </div>
    <p class="excerpt">{{ page?.text.trim() || '本页无文字层，请手工核对' }}</p>
  </div>
</template>
<style scoped>
.crop {
  min-width: 0;
  margin: 12px 0;
}
.bar {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
select {
  padding: 5px;
  border: 1px solid var(--rsdp-border);
  border-radius: 6px;
  max-width: 100%;
}
.stage {
  height: clamp(290px, 40vh, 520px);
}
.excerpt {
  max-height: 76px;
  overflow: auto;
  white-space: pre-line;
  color: var(--rsdp-text-secondary);
  font-size: 12px;
}
</style>
