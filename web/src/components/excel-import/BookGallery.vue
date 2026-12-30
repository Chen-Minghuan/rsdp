<script setup lang="ts">
import { computed, ref } from 'vue'
import { NButton, NImage, NSelect } from 'naive-ui'
import { pdf } from '@/api/pdfEntry'
import type { Draft, Task } from '@/types/pdfEntry'
import type { RelatedPhoto } from '@/utils/bookRelated'
import type { EntryPicture } from '@/types/entryTask'
import { galleryAssets, galleryPages, readablePages, savedOriginal, type GalleryRole } from '@/utils/bookGallery'

const props = defineProps<{
  task: Task
  draft: Draft
  selected?: Record<string, EntryPicture>
  staged?: RelatedPhoto[]
  unavailable: Set<string>
  disabled: boolean
}>()
defineEmits<{
  use: [page: number, source: string, role: GalleryRole]
  remove: [id: string]
  unstage: [photo: RelatedPhoto]
  more: []
}>()
const filter = ref(0)
const pages = computed(() => readablePages(props.task))
const relevant = computed(() => galleryPages(pages.value, props.draft))
const types = { style: '整款图', scene: '场景图', detail: '细节图' } as const
const options = computed(() => [
  { label: '本款及相邻无型号页', value: 0 },
  ...pages.value.map((p) => ({ label: '第 ' + p.number + ' 页', value: p.number })),
])
const cards = computed(() => {
  const shown = filter.value
    ? pages.value.filter((p) => p.number === filter.value)
    : relevant.value.filter(
        (p) => p.hints.length <= 1 || p.hints.every((h) => !!h.model && h.model === props.draft.item.model),
      )
  return shown.flatMap((p) =>
    galleryAssets(p).map(({ asset, label }) => {
      const id = savedOriginal(props.task, props.draft, p.number, asset.id)
      const staged = props.staged?.find(item => item.asset.id === asset.id)
      const role = staged?.role || (id && props.selected?.[id]?.role)
      const codes = new Set(p.hints.map((h) => h.model).filter(Boolean))
      const hint = !codes.size ? '未标型号' : codes.size > 1 ? '同页多款' : [...codes][0]
      return {
        page: p.number,
        asset,
        label,
        hint,
        id,
        role,
        staged,
        unverified: !codes.size || codes.size > 1 || !codes.has(props.draft.item.model),
        used: !!id && props.unavailable.has(id),
      }
    }),
  )
})
</script>
<template>
  <section class="gallery" aria-label="场景与细节">
    <header>
      <strong>场景与细节</strong>
      <n-select v-model:value="filter" aria-label="浏览已读画册页" size="small" :options="options" />
      <n-button text @click="$emit('more')">补读其他页</n-button>
    </header>
    <p v-if="!filter && !cards.length">此款只读到了多款同页的目录。请补读商品介绍页和相邻页，也可以从上方按页选图。</p>
    <p v-else>核对外形与材质后，点击图片下方的用途选图。场景图和细节图只补充当前行，保留原主图。</p>
    <div class="grid">
      <article v-for="c in cards" :key="c.page + ':' + c.asset.id" :class="{ picked: c.role }">
        <n-image
          object-fit="contain"
          :img-props="{ loading: 'lazy' }"
          :src="pdf.image(task, c.asset.id)"
          :alt="'第 ' + c.page + ' 页' + c.label"
        />
        <div class="source">
          第 {{ c.page }} 页 · {{ c.label }}
          <span :class="{ warning: c.unverified }">{{ c.hint }}</span>
        </div>
        <div class="choices">
          <span v-if="c.used">同款其他行已选用</span>
          <template v-else-if="c.role">
            <b>{{
              c.role === 'style'
                ? '已选整款图'
                : c.role === 'scene'
                  ? '已选场景图'
                  : c.role === 'detail'
                    ? '已选细节图'
                    : '已选用'
            }}</b>
            <n-button text :disabled="disabled" @click="c.staged ? $emit('unstage', c.staged) : $emit('remove', c.id!)">移除</n-button>
          </template>
          <template v-else>
            <n-button
              v-for="(label, type) in types"
              :key="type"
              size="small"
              :disabled="disabled"
              @click="$emit('use', c.page, c.asset.id, type)"
            >
              {{ label }}
            </n-button>
          </template>
        </div>
      </article>
    </div>
  </section>
</template>
<style scoped>
.gallery {
  padding: 8px 0 14px;
  font-size: 13px;
}
header,
.choices,
.source {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
header strong {
  font-size: 16px;
}
header .n-select {
  width: 184px;
  margin-left: auto;
}
p {
  margin: 6px 0 14px;
  color: #676767;
}
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 245px), 1fr));
  gap: 12px;
}
article {
  border: 1px solid var(--rsdp-border);
  border-radius: 10px;
  overflow: hidden;
  background: white;
}
.picked {
  border-color: #91b09d;
  background: var(--rsdp-success-bg);
}
.n-image {
  display: flex;
  width: 100%;
  height: clamp(148px, 21vh, 232px);
  background: white;
}
.n-image :deep(img) {
  width: 100%;
  height: 100%;
}
.source,
.choices {
  justify-content: space-between;
  margin: 10px 12px;
}
.source span,
.choices b {
  color: #365846;
}
.source .warning {
  color: #995009;
}
.choices {
  min-height: 28px;
}
.choices .n-button:not(.n-button--text-type) {
  flex: 1;
  padding-inline: 8px;
}
</style>
