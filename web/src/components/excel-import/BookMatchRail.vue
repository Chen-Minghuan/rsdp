<script setup lang="ts">
import { computed, h, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useMediaQuery } from '@vueuse/core'
import { NInput, NSelect, type SelectRenderLabel } from 'naive-ui'
import BookRailThumb from './BookRailThumb.vue'
import type { ReviewRow } from './useBookQueue'

const props = defineProps<{ rows: ReviewRow[]; current?: number; later: Set<number>; adopted?: Map<number, number> }>()
defineEmits<{ choose: [n: number] }>()
const term = ref('')
const all = ref(true)
const narrow = useMediaQuery('(max-width: 800px)')
const rail = ref<HTMLElement>()
const labels = { exact: '推荐', review: '待核对', done: '已确认', none: '未找到', disabled: '不可用' }
const adoptedCount = (r: ReviewRow) => r.status === 'disabled' ? 0 : props.adopted?.get(r.value) ?? 0
const actionable = (r: ReviewRow) => !adoptedCount(r) && (r.status === 'exact' || r.status === 'review')
function status(r: ReviewRow) {
  const count = adoptedCount(r)
  if (count) return '已选 ' + count + ' 图'
  if (props.later.has(r.value) && actionable(r)) return '稍后'
  return r.series && r.status === 'review' ? '核对尾号' : labels[r.status]
}
const todo = computed(() => props.rows.filter(actionable))
// 采纳后匹配分组会变化，全部列表仍按原表顺序，避免正在看的商品跳位。
const ordered = computed(() => props.rows.slice().sort((a, b) => a.value - b.value))
const visible = computed(() => {
  const q = term.value.trim().toLowerCase()
  if (q) return ordered.value.filter((r) => (r.label + ' 第 ' + r.value + ' 行').toLowerCase().includes(q))
  return all.value ? ordered.value : todo.value
})
const mobileOptions = computed(() => ordered.value.map((r) => ({
  value: r.value, label: r.label + ' · 第 ' + r.value + ' 行 · ' + status(r), thumbnail: r.thumbnail,
})))
const mobileLabel: SelectRenderLabel = (option) => [
  h(BookRailThumb, { image: option.thumbnail as ReviewRow['thumbnail'], mini: true }),
  String(option.label),
]

const loaded = ref(new Set<number>())
const observer = new IntersectionObserver((entries) => {
  for (const event of entries) {
    if (!event.isIntersecting) continue
    loaded.value.add(Number((event.target as HTMLElement).dataset.row))
    observer.unobserve(event.target)
  }
}, { rootMargin: '120px' })
const vThumbnail = {
  mounted(el: HTMLElement) { observer.observe(el) },
  unmounted(el: HTMLElement) { observer.unobserve(el) },
}
onBeforeUnmount(() => observer.disconnect())

function filterRows(showAll: boolean) {
  all.value = showAll
  term.value = ''
}
function reveal() {
  const list = rail.value
  const active = list?.querySelector<HTMLButtonElement>('button[aria-current="true"]')
  if (!list || !active) return
  // 弹窗入场时仍在缩放，用列表内布局坐标，避免按缩放后的屏幕距离滚动。
  const top = active.offsetTop
  const bottom = top + active.offsetHeight
  if (top < list.scrollTop || bottom > list.scrollTop + list.clientHeight) {
    list.scrollTop = (top + bottom - list.clientHeight) / 2
  }
}
function sync() {
  if (!visible.value.some((r) => r.value === props.current)) term.value = ''
  if (!todo.value.some((r) => r.value === props.current)) all.value = true
}
sync()
watch(() => props.current, sync)
watch([all, term, narrow, () => props.current], reveal, { flush: 'post' })
onMounted(reveal)
</script>

<template>
  <aside>
    <header v-if="!narrow">
      <div class="filters">
        <button
          :aria-pressed="all"
          @click="filterRows(true)"
        >
          全部 {{ rows.length }}
        </button>
        <button
          :aria-pressed="!all"
          @click="filterRows(false)"
        >
          待核对 {{ todo.length }}
        </button>
      </div>
      <n-input size="small" v-model:value="term" clearable placeholder="搜索全部型号、品名或行号" />
    </header>
    <div v-if="!narrow" class="items" ref="rail">
      <button v-for="r in visible" :key="r.value" :aria-current="r.value === current" @click="$emit('choose', r.value)">
        <span class="photo" v-thumbnail :data-row="r.value">
          <BookRailThumb v-if="loaded.has(r.value)" :image="r.thumbnail" />
        </span>
        <strong :title="r.label">{{ r.label }}</strong>
        <small>第 {{ r.value }} 行</small>
        <span class="state" :class="adoptedCount(r) ? 'done' : r.status">{{ status(r) }}</span>
      </button>
      <p v-if="!visible.length">{{ term ? '没有符合的商品' : '这里已核对完，可查看全部行' }}</p>
    </div>
    <div v-else class="mobile">
      <n-select
        :value="current"
        filterable
        :options="mobileOptions"
        :render-label="mobileLabel"
        placeholder="选择 Excel 商品"
        @update:value="(n) => $emit('choose', n)"
      />
    </div>
  </aside>
</template>

<style scoped>
aside {
  background: var(--rsdp-bg);
  border-right: 1px solid var(--rsdp-border);
  display: flex;
  flex-direction: column;
  min-height: 0;
  min-width: 0;
}
header {
  padding: 16px 14px 10px;
}
.filters {
  display: flex;
  padding: 3px;
  border-radius: 8px;
  background: var(--rsdp-menu-bg);
  margin-bottom: 12px;
}
button {
  cursor: pointer;
  color: inherit;
  border: 0;
  background: transparent;
  font: inherit;
  border-radius: 6px;
}
.filters button {
  flex: 1;
  color: #626262;
  padding: 5px 0;
  font-size: 13px;
}
.filters button[aria-pressed='true'] {
  background: white;
  color: var(--rsdp-text);
  box-shadow: 0 1px 3px #0001;
  font-weight: bold;
}
.items {
  position: relative;
  overflow: auto;
  padding: 0 10px 14px;
}
.items button {
  display: grid;
  grid-template-columns: 54px minmax(0, 1fr) auto;
  grid-template-rows: 22px 21px;
  align-items: center;
  width: 100%;
  text-align: left;
  gap: 3px 10px;
  padding: 10px;
  margin-bottom: 3px;
}
.items button:hover {
  background: #00000008;
}
.items button[aria-current='true'] {
  background: var(--rsdp-success-bg);
  box-shadow: inset 3px 0 var(--rsdp-success);
}
strong {
  grid-column: 2 / -1;
  font-size: 14px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.photo {
  grid-row: 1 / 3;
  height: 46px;
  background: white;
  border-radius: 6px;
}
.state {
  font-size: 12px;
  color: var(--rsdp-text-secondary);
}
.exact,
.done {
  color: #436351;
}
.review {
  color: #975219;
}
small,
p {
  color: #676767;
  font-size: 12px;
}
p {
  text-align: center;
}
@media (max-width: 980px) {
  .items { padding-inline: 6px; }
  .items button { grid-template-columns: 42px minmax(0, 1fr) auto; padding-inline: 8px; gap: 3px 6px; }
  strong { font-size: 13px; }
}
@media (max-width: 800px) {
  aside {
    border: 0;
  }
  .mobile {
    padding: 8px 14px;
  }
}
</style>
