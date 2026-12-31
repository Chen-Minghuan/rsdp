<script setup lang="ts">
import { computed } from 'vue'
import { NCheckbox, NImage, NImageGroup, NSelect } from 'naive-ui'
import { pdf } from '@/api/pdfEntry'
import { single } from '@/api/singleEntry'
import type { Task, Draft } from '@/types/pdfEntry'
import type { BookMatch } from '@/types/entryTask'
import { savedOriginal, type GalleryRole } from '@/utils/bookGallery'
import { relatedPhotos, visualPhotos, type RelatedPhoto } from '@/utils/bookRelated'
import type { VisualHit } from '@/utils/bookVisualMatch'

const props = defineProps<{
  task: Task
  draft: Draft
  attached?: BookMatch
  visual?: VisualHit
  suggestion?: RelatedPhoto['asset']
  alternatives: RelatedPhoto['asset'][]
  selected: RelatedPhoto[]
  needsReview: boolean
  unavailable: Set<string>
  disabled: boolean
  loading: boolean
  empty: string
  roles: { value: string; label: string }[]
  browsing: boolean
  hasOriginal: boolean
}>()
const emit = defineEmits<{
  change: [photo: RelatedPhoto | undefined, id: string | undefined, role: GalleryRole | undefined]
  browse: []
  crop: []
}>()
const options = computed(() => props.roles.filter((r) => ['style', 'detail', 'scene'].includes(r.value)))
type Card = {
  src: string
  page?: number
  id?: string
  photo?: RelatedPhoto
  role: string
  selected: boolean
  reason: string
}
const cards = computed(() => {
  const { task, draft, attached } = props
  const result: Card[] = []
  const choices = new Map(props.selected.map((p) => [p.asset.id, p]))
  const related = relatedPhotos(task, draft, props.suggestion, props.alternatives)
  const matched = props.visual ? visualPhotos(task, draft, props.visual) : []
  const sources = new Map(matched.map((p) => [p.asset.id, p]))
  for (const p of [...related, ...props.selected]) if (!sources.has(p.asset.id)) sources.set(p.asset.id, p)
  const shown = new Set<string>()
  for (const [key, p] of sources) {
    const id = savedOriginal(task, draft, p.page, key)
    const chosen = choices.get(key)
    const decision = id && attached?.pictures[id]
    if (id) shown.add(id)
    result.push({
      src: pdf.image(task, p.asset.id),
      id,
      photo: p,
      page: p.page,
      role: (decision && decision.role) || chosen?.role || p.role,
      selected: !!decision || !!chosen,
      reason: p.reason,
    })
  }
  for (const picture of draft.item.form.pictures) {
    const id = picture.id
    if (shown.has(id)) continue
    const decision = attached?.pictures[id]
    const frame = task.book.workspace?.frames.find((f) => f.owner === draft.item.key && f.picture === id)
    result.push({
      src: single.image(id),
      id,
      page: frame?.page,
      role: decision?.role || picture.role,
      selected: !!decision,
      reason: '画册已存图片',
    })
  }
  return result
})
const count = computed(() => cards.value.filter((c) => c.selected).length)
const awaiting = computed(() => props.needsReview || (props.attached && !props.attached.checked))
const primary = computed(() => Object.values(props.attached?.pictures ?? {}).some((p) => p.primary))
const label = (c: Card) => props.roles.find((r) => r.value === c.role)?.label || '补充图'
function toggle(c: Card, checked: boolean) {
  const role = options.value.some((o) => o.value === c.role) ? (c.role as GalleryRole) : 'scene'
  emit('change', c.photo, c.id, checked ? role : undefined)
}
</script>
<template>
  <section class="related" aria-label="相关画册图">
    <header>
      <h3>相关画册图</h3>
      <div v-if="cards.length" class="result" role="status">
        <strong v-if="count">{{ awaiting ? '待确认' : '已采纳' }} {{ count }} / {{ cards.length }} 张</strong>
        <strong v-else>未采纳画册图</strong>
        <span>{{
          primary
            ? '使用指定主图，报价沿用 Excel'
            : hasOriginal
              ? '保留 Excel 主图和报价'
              : 'Excel 无可用主图，保留原报价'
        }}</span>
      </div>
      <button type="button" @click="emit('browse')">{{ browsing ? '收起选图' : '从其他页选图' }}</button>
    </header>
    <n-image-group v-if="cards.length">
      <div class="grid" :class="{ solo: cards.length === 1 }">
        <article v-for="c in cards" :key="c.src" :class="{ picked: c.selected }">
          <n-image
            :src="c.src"
            object-fit="contain"
            :alt="(c.page ? '第 ' + c.page + ' 页' : '画册') + label(c)"
            :img-props="{ loading: 'lazy' }"
          >
            <template #error>原图加载失败</template>
          </n-image>
          <div class="meta">
            <div class="line">
              <span>{{ c.page ? '第 ' + c.page + ' 页' : '画册' }}</span>
              <span v-if="c.id && unavailable.has(c.id)" class="warn">同款其他行已选</span>
              <span v-else-if="!c.selected && c.photo && !c.photo.auto" class="warn">{{ c.reason }}</span>
              <span v-else-if="c.photo">{{ c.photo.asset.width }} × {{ c.photo.asset.height }}</span>
            </div>
            <div class="line">
              <n-checkbox
                :checked="c.selected"
                :disabled="disabled || !!(c.id && unavailable.has(c.id))"
                :aria-label="(c.selected ? '取消采纳' : '采纳') + label(c)"
                @update:checked="(v) => toggle(c, v)"
              >
                {{ c.selected ? (awaiting ? '已选' : '已采纳') : '采纳' }}
              </n-checkbox>
              <n-select
                v-if="c.selected && options.some((o) => o.value === c.role)"
                size="small"
                :disabled="disabled"
                :value="c.role"
                :options="options"
                aria-label="图片用途"
                @update:value="(v) => emit('change', c.photo, c.id, v)"
              />
              <span v-else>{{ label(c) }}</span>
            </div>
          </div>
        </article>
      </div>
    </n-image-group>
    <div v-else class="empty">
      <span>{{ loading ? '正在查找同款图片…' : empty || '暂未找到唯一对应的图片' }}</span>
      <button v-if="!loading" type="button" @click="emit('crop')">查看原页并裁剪</button>
    </div>
  </section>
</template>
<style scoped>
.related {
  display: grid;
  gap: 12px;
  min-width: 0;
}
header,
.line,
.result {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.line {
  justify-content: space-between;
}
header {
  gap: 14px;
}
header button {
  margin-left: auto;
}
h3 {
  margin: 0;
  font-size: 16px;
  line-height: 26px;
}
button {
  border: 0;
  background: transparent;
  padding: 4px;
  color: #365846;
  font: inherit;
  cursor: pointer;
  font-size: 13px;
}
button:hover {
  text-decoration: underline;
}
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(230px, 100%), 1fr));
  gap: 14px;
}
article {
  min-width: 0;
  border: 1px solid var(--rsdp-border);
  border-radius: 10px;
  overflow: hidden;
  background: #fff;
}
article.picked {
  border-color: #91af9d;
  background: #f2f7f3;
}
.n-image {
  width: 100%;
  height: var(--photo-height, clamp(146px, 25dvh, 236px));
  background: white;
  display: flex;
  align-items: center;
  justify-content: center;
}
.solo .n-image {
  height: var(--photo-height, clamp(170px, 27dvh, 248px));
}
.n-image :deep(img) {
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.meta {
  padding: 12px 14px;
  display: grid;
  gap: 8px;
}
.line {
  font-size: 13px;
  min-height: 22px;
}
.line:first-child {
  color: #636763;
  font-size: 12px;
}
.line:last-child {
  min-height: 29px;
}
.warn {
  color: #914715;
}
.n-select {
  width: 98px;
}
.picked :deep(.n-checkbox__label) {
  color: #365846;
  font-weight: 600;
}
.result {
  font-size: 13px;
  color: #606562;
  gap: 12px;
}
.result strong {
  color: #365846;
  font-size: 13px;
}
.empty {
  min-height: 164px;
  display: grid;
  place-content: center;
  text-align: center;
  gap: 8px;
  background: #f8f9f8;
  color: #646965;
  border-radius: 10px;
}
@media (max-width: 1100px) {
  .grid {
    grid-template-columns: repeat(auto-fit, minmax(min(192px, 100%), 1fr));
    gap: 8px;
  }
  .meta {
    padding: 8px;
  }
}
</style>
