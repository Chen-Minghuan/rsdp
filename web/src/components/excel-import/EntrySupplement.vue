<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NButton, NCheckbox, NDropdown, NModal, NPagination, NPopconfirm, NSpin } from 'naive-ui'
import { useUserStore } from '@/stores/user'
import { PDF_ENTRY_MAX_MB, PERMISSIONS, SUPPLEMENT_ROLES } from '@/utils/constants'
import type { SupplementPhoto } from '@/types/entryTask'
import { photoFormats } from './supplementSources'
import { useSupplementPhotos } from './useSupplementPhotos'
import SupplementRows from './SupplementRows.vue'

const props = defineProps<{ batch: string; factory?: string; disabled: boolean }>()
const user = useUserStore()
const allowPdf = computed(() => user.isPlatformStaff && user.hasPermission(PERMISSIONS.PRODUCT_CREATE)
  && user.hasPermission(PERMISSIONS.PRODUCT_IMPORT))
const {
  photos, targets, related, busy, progress, warnings, notice, books, parsing, paused, searching, pendingSearch,
  editable, selected, scan, save, assign, remove, clear, suggest,
} = useSupplementPhotos(props.batch)
const images = ref<HTMLInputElement>()
const pdf = ref<HTMLInputElement>()
const open = ref(false)
const dragging = ref(false)
const list = ref<HTMLElement>()
const page = ref(1)
const pageSize = 10
const filters = { all: '全部', pending: '待配对', matched: '已配对', failed: '保存失败', saved: '已添加', duplicate: '已跳过' }
type Filter = keyof typeof filters
const filter = ref<Filter>('all')
function status(p: SupplementPhoto): Filter {
  return p.result ?? (p.error ? 'failed' : p.target ? 'matched' : 'pending')
}
const counts = computed(() => {
  const result = { all: photos.value.length, pending: 0, matched: 0, failed: 0, saved: 0, duplicate: 0 }
  for (const p of photos.value) result[status(p)]++
  return result
})
const filtered = computed(() => filter.value === 'all' ? photos.value : photos.value.filter(p => status(p) === filter.value))
const visible = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))
const eligible = computed(() => editable.value.filter(p => p.target))
const chosenProducts = computed(() => new Set(selected.value.map(p => p.target)).size)
const pausedPages = computed(() => books.value.reduce((sum, book) => sum + book.pages.length, 0))
watch(filter, () => { page.value = 1 })
watch([page, filter], () => { list.value?.scrollTo(0, 0) })
watch(() => filtered.value.length, n => {
  if (!n) filter.value = 'all'
  page.value = Math.min(page.value, Math.max(1, Math.ceil(n / pageSize)))
})
function selectAll(checked: boolean) {
  for (const photo of eligible.value) photo.checked = checked
}
function changeRoles(key: string) {
  const role = SUPPLEMENT_ROLES.find(item => item.value === key)
  if (role && !busy.value) for (const photo of selected.value) photo.role = role.value
}
function choose(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  add(files)
}
function drop(event: DragEvent) {
  dragging.value = false
  add(Array.from(event.dataTransfer?.files ?? []))
}
async function add(files: File[]) {
  if (!files.length || busy.value || props.disabled) return
  open.value = true
  filter.value = 'all'
  const start = photos.value.length
  await scan(files, allowPdf.value)
  if (photos.value.length > start && filter.value === 'all') {
    page.value = Math.floor(start / pageSize) + 1
    list.value?.scrollTo(0, 0)
  }
}
async function submit() {
  await save()
  filter.value = counts.value.failed ? 'failed' : counts.value.pending ? 'pending' : 'all'
}
function findSimilar() {
  filter.value = 'pending'
  void suggest()
}
function reset() {
  clear()
  open.value = false
}
</script>

<template>
  <input ref="images" hidden type="file" multiple :accept="photoFormats.join(',')" aria-label="批量选择商品图片" @change="choose">
  <input v-if="allowPdf" ref="pdf" hidden type="file" accept=".pdf" aria-label="选择同厂 PDF 画册" @change="choose">
  <div
    class="start" :class="{ dragging }"
    @dragover.prevent="dragging = true" @dragleave.self="dragging = false" @drop.prevent="drop"
  >
    <div class="intro">
      <strong>批量补图</strong>
      <span v-if="dragging">松开文件，开始匹配本批商品</span>
      <span v-else-if="editable.length">还有 {{ editable.length }} 张未保存，离开此页会清空配对列表。</span>
      <span v-else>按主图和型号自动匹配本批商品，核对后再保存。{{ allowPdf ? '可先传图片，再加同厂 PDF。' : '' }}</span>
    </div>
    <div class="tools">
      <n-button v-if="photos.length || books.length" size="small" :disabled="disabled" @click="open = true">
        {{ editable.length ? '继续核对 ' + editable.length + ' 张' : books.length ? '继续解析 ' + pausedPages + ' 页' : '查看结果' }}
      </n-button>
      <n-button type="primary" :disabled="disabled || busy" @click="images?.click()">
        <template #icon>
          <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
            <rect x="3" y="4" width="18" height="16" rx="2" /><circle cx="8.5" cy="9" r="1.5" /><path d="m3 17 5-4 4 3 4-5 5 6" />
          </svg>
        </template>
        批量上传图片
      </n-button>
      <n-button v-if="allowPdf" :disabled="disabled || busy" @click="pdf?.click()">上传 PDF 画册</n-button>
    </div>
  </div>
  <!-- Esc 留给原图预览和商品下拉框，避免连同配对清单一起关闭。 -->
  <n-modal v-model:show="open" :mask-closable="false" :close-on-esc="false">
    <div class="supplement" role="dialog" aria-label="批量补图" @dragover.prevent @drop.prevent="drop">
      <header>
        <div>
          <h2>批量补图</h2>
          <span v-if="factory">工厂 {{ factory }}</span>
          <span v-if="targets.size">本批 {{ targets.size }} 款</span>
        </div>
        <div class="tools">
          <n-button size="small" :disabled="busy" @click="images?.click()">添加图片</n-button>
          <n-button v-if="allowPdf" size="small" :disabled="busy" @click="pdf?.click()">添加 PDF 画册</n-button>
          <button class="close" type="button" aria-label="关闭补图" :disabled="busy" @click="open = false">×</button>
        </div>
      </header>
      <p class="hint">点击图片放大对比。核对商品和用途，取消勾选不需要的图片。</p>
      <div v-if="busy" class="progress" role="status">
        <n-spin :size="16" /><span>{{ progress }}</span>
        <n-button v-if="parsing || searching" size="small" :disabled="paused" @click="paused = true">
          {{ paused ? '正在暂停…' : '暂停' }}
        </n-button>
      </div>
      <p v-if="notice && !busy" class="notice" :class="{ error: counts.failed }" role="status">{{ notice }}</p>
      <div v-if="warnings.length" class="errors" role="alert">
        <div v-for="(warning, i) in warnings" :key="i">{{ warning }}</div>
      </div>
      <div v-if="!busy && books.length" class="remaining">
        <div v-for="book in books" :key="book.task.task">
          <span>{{ book.task.book.name }} · 还有 {{ book.pages.length }} 页未完成</span>
          <n-button size="small" @click="scan([], allowPdf, book)">继续解析</n-button>
        </div>
      </div>
      <div v-if="photos.length" class="toolbar">
        <nav aria-label="筛选配对结果">
          <button
            v-for="(label, key) in filters" v-show="key === 'all' || counts[key]" :key="key" type="button"
            :aria-pressed="key === filter" @click="filter = key"
          >
            {{ label }} {{ counts[key] }}
          </button>
        </nav>
        <n-popconfirm
          v-if="pendingSearch.length && !busy" positive-text="查找相似款" negative-text="取消" :style="{ maxWidth: 'min(310px, 82vw)' }"
          @positive-click="findSimilar"
        >
          <template #trigger><n-button size="small">AI 找相似款 · {{ pendingSearch.length }} 张</n-button></template>
          将 {{ pendingSearch.length }} 张待配对图片发送给外部模型，可能产生费用。每张最多推荐本批 3 款商品，由你选择。
        </n-popconfirm>
      </div>
      <div v-if="photos.length" ref="list" class="rows">
        <SupplementRows :rows="visible" :targets="targets" :related="related" :busy="busy" @assign="assign" @remove="remove" />
      </div>
      <p v-else-if="!busy" class="empty">
        请选择图片（JPG、PNG、GIF、BMP，每张不超过 10 MB）{{ allowPdf ? '或同厂 PDF 画册（不超过 ' + PDF_ENTRY_MAX_MB + ' MB）' : '' }}。
      </p>
      <div v-if="photos.length" class="pager">
        <n-checkbox
          v-if="eligible.length && (filter === 'all' || filter === 'matched')" :disabled="busy" :checked="selected.length === eligible.length"
          :indeterminate="selected.length > 0 && selected.length < eligible.length" @update:checked="selectAll"
        >
          全选已配对图片{{ photos.length > pageSize ? '（跨页）' : '' }}
        </n-checkbox>
        <n-dropdown
          v-if="selected.length > 1 && (filter === 'all' || filter === 'matched')" trigger="click"
          :disabled="busy" :options="SUPPLEMENT_ROLES" key-field="value" @select="changeRoles"
        >
          <n-button size="small" :disabled="busy">设置所选图片用途 ⌄</n-button>
        </n-dropdown>
        <n-pagination v-if="filtered.length > pageSize" v-model:page="page" :page-size="pageSize" :item-count="filtered.length" :page-slot="5" size="small" />
      </div>
      <footer>
        <div class="summary">
          <strong v-if="selected.length">{{ filter === 'all' ? '已选' : '全部已选' }} {{ selected.length }} 张 · {{ chosenProducts }} 款商品</strong>
          <strong v-else-if="editable.length">请选择商品并勾选要添加的图片</strong>
          <span v-if="editable.length">保留原主图和报价，重复图片自动跳过。</span>
        </div>
        <div class="tools">
          <n-popconfirm v-if="photos.length || books.length" positive-text="清空" negative-text="取消" @positive-click="reset">
            <template #trigger><n-button text size="small" :disabled="busy">清空列表</n-button></template>
            清空本次配对列表？已经添加到商品的图片会保留。
          </n-popconfirm>
          <n-button :disabled="busy" @click="open = false">{{ editable.length || books.length ? '收起' : '关闭' }}</n-button>
          <n-button v-if="editable.length" type="primary" :disabled="busy || !selected.length" @click="submit">
            确认补图{{ selected.length ? ' ' + selected.length + ' 张' : '' }}
          </n-button>
        </div>
      </footer>
    </div>
  </n-modal>
</template>

<style src="./EntrySupplement.css" scoped></style>
