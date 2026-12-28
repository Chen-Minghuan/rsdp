<script setup lang="ts">
import { ref, computed, watch, nextTick, onUnmounted } from 'vue'
import { NButton, NCheckbox, NEmpty, NInput, NSelect, NSpace, NTag } from 'naive-ui'
import { entryIdentity, entrySearchText } from '@/utils/entryIdentity'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import EntryRowChoices from './EntryRowChoices.vue'
import ExcelRowInspector from './ExcelRowInspector.vue'
import { getExcelAiPreviewImageUrl } from '@/api/product'
import type { PreviewDataGroup, PreviewDataRow, PreviewRowImage } from '@/types/product'

interface Props {
  previewData: PreviewDataRow[]
  previewGroups: PreviewDataGroup[]
  productHeaders: string[]
  variantHeaders: string[]
  previewEdits: Record<string, import('@/types/product').PreviewEdit>
  rowImageOverrides: Record<number, string[]>
  rowCategorySelections: Record<number, string>
  rowCategorySourceTags: Record<number, string>
  categoryMode: string | null
  categorySelectOptions: { label: string; value: string }[]
  skippedRows: Set<number>
  undeterminedCategoryRowIndexes: number[]
  showOnlyUndetermined: boolean
  /** 失败重导：只看上次导入失败的行（行号集合来自结果页失败明细） */
  showOnlyFailed: boolean
  failedRowIndexes: number[]
  mappingResponse: import('@/types/product').ExcelAiMappingResponse | null
  standardFieldOptions: { label: string; value: string }[]
  copiedImageRowIndex: number | null
}

const props = defineProps<Props>()
const entry = useEntryTask()
const excel = useExcelImportStore()
defineExpose({ locate })
function model(g: PreviewDataGroup) {
  return entryIdentity(excel, byRow.value.get(g.representativeRowIndex)).externalCode ?? g.externalCode
}
const byRow = computed(() => new Map(props.previewData.map(r => [r.rowIndex, r])))
function productTitle(group: PreviewDataGroup) {
  if (!props.mappingResponse?.entryTask) return group.productName
  const row = group.representativeRowIndex
  return entry.specs[row]?.name ?? byRow.value.get(row)?.suggestedName ?? group.productName ?? ''
}
function suggestedTitle(group: PreviewDataGroup) {
  const row = group.representativeRowIndex
  const category = props.categorySelectOptions.find(o => o.value === (props.rowCategorySelections[row] || excel.categoryHint))?.label
  return [category, model(group)].filter(Boolean).join(' ')
}
function currentName(group: PreviewDataGroup) {
  const title = productTitle(group)
  if (entry.specs[group.representativeRowIndex]?.name == null && title === model(group)) return ''
  return title ?? ''
}
function locate(row: number) {
  const group = props.previewGroups.find(g => g.variants.some(v => v.rowIndex === row))
  if (!group) return
  searchKeyword.value = ''
  currentGroupRowIndex.value = groupKey(group)
}
function editName(group: PreviewDataGroup) {
  const task = props.mappingResponse?.batchId
  return (name: string) => {
    if (task === props.mappingResponse?.batchId && currentGroup.value === group) setProductName(group, name)
  }
}
function setProductName(group: PreviewDataGroup, name: string) {
  for (const item of group.variants) {
    entry.specs[item.rowIndex] ??= { imageRole: 'variant', shareWith: [], primary: false }
    entry.specs[item.rowIndex].name = name
  }
}

const emit = defineEmits<{
  'update:showOnlyUndetermined': [value: boolean]
  'update:showOnlyFailed': [value: boolean]
  'update:previewEdit': [payload: { rowIndex: number; header: string; value: string | null }]
  'toggleSkipRow': [rowIndex: number]
  'setRowsSkipped': [rowIndexes: number[], skipped: boolean]
  // P0-1：组级品类设置（组内全部非跳过行）
  'setGroupCategory': [rowIndexes: number[], value: string | null]
  // P0-2/§13：勾选多组后批量设置品类
  'setGroupsCategory': [groups: PreviewDataGroup[], value: string | null]
  'previewImage': [src: string]
  'uploadRowImage': [rowIndex: number, file: File]
  'deleteRowImage': [rowIndex: number, tempImageKey: string]
  'copyRowImages': [rowIndex: number]
  'pasteRowImages': [targetRowIndex: number]
}>()

const currentGroupRowIndex = ref<number | null>(null)
const searchKeyword = ref('')

const checkedGroupKeys = ref<Set<number>>(new Set())
const batchCategoryCode = ref<string | null>(null)

function groupKey(group: PreviewDataGroup): number {
  return group.representativeRowIndex
}

function toggleGroupChecked(group: PreviewDataGroup, checked: boolean) {
  const next = new Set(checkedGroupKeys.value)
  if (checked) {
    next.add(groupKey(group))
  } else {
    next.delete(groupKey(group))
  }
  checkedGroupKeys.value = next
}

const checkedGroups = computed(() =>
  props.previewGroups.filter(g => checkedGroupKeys.value.has(groupKey(g)))
)

/** 勾选组的全部非跳过变体行数（批量设置按钮文案用） */
const checkedRowCount = computed(() =>
  checkedGroups.value.reduce(
    (sum, g) => sum + g.variants.filter(v => !props.skippedRows.has(v.rowIndex)).length, 0)
)

function applyBatchCategory() {
  if (!batchCategoryCode.value || checkedGroups.value.length === 0) return
  emit('setGroupsCategory', checkedGroups.value, batchCategoryCode.value)
  checkedGroupKeys.value = new Set()
  batchCategoryCode.value = null
}

function clearCheckedGroups() {
  checkedGroupKeys.value = new Set()
}

function isGroupSkipped(group: PreviewDataGroup) {
  return group.variants.every(variant => props.skippedRows.has(variant.rowIndex))
}

const checkedSkippedGroups = computed(() => checkedGroups.value.filter(isGroupSkipped))
const skippedGroupCount = computed(() => props.previewGroups.filter(isGroupSkipped).length)

function setCheckedGroupsSkipped(skipped: boolean) {
  const groups = skipped ? checkedGroups.value : checkedSkippedGroups.value
  emit('setRowsSkipped', groups.flatMap(group => group.variants.map(variant => variant.rowIndex)), skipped)
  clearCheckedGroups()
}

const searchRows = computed(() => new Map(props.previewData.map(r => [r.rowIndex, entrySearchText(excel, r, entry.specs[r.rowIndex])])))
const filteredGroups = computed(() => {
  let groups = props.previewGroups
  if (props.showOnlyFailed && props.failedRowIndexes.length > 0) {
    groups = groups.filter(g =>
      g.variants.some(v => props.failedRowIndexes.includes(v.rowIndex))
    )
  }
  if (props.showOnlyUndetermined) {
    groups = groups.filter(g =>
      g.variants.some(v => props.undeterminedCategoryRowIndexes.includes(v.rowIndex))
    )
  }
  const kw = searchKeyword.value.normalize('NFKC').trim().toLowerCase()
  if (!kw) return groups
  return groups.filter(g => {
    const externalMatch = (model(g) ?? '').toLowerCase().includes(kw)
    const nameMatch = productTitle(g)?.toLowerCase().includes(kw)
    const variantMatch = g.variants.some(v =>
      searchRows.value.get(v.rowIndex)?.includes(kw) || Object.values(v.rawValues).some(val => String(val).toLowerCase().includes(kw))
    )
    return externalMatch || nameMatch || variantMatch || g.variants.some(v => String(v.rowIndex) === kw)
  })
})

const displayedGroups = computed(() => filteredGroups.value)

watch(displayedGroups, (groups) => {
  const keys = groups.map(groupKey)
  checkedGroupKeys.value = new Set(keys.filter(key => checkedGroupKeys.value.has(key)))
  if (currentGroupRowIndex.value == null || !keys.includes(currentGroupRowIndex.value)) {
    currentGroupRowIndex.value = keys[0] ?? null
  }
}, { immediate: true })

const currentGroup = computed(() =>
  displayedGroups.value.find(group => groupKey(group) === currentGroupRowIndex.value) ?? null
)

/** 当前商品在展示列表中的位次（1-based；0 = 未选中） */
const currentGroupOrdinal = computed(() =>
  displayedGroups.value.findIndex(group => groupKey(group) === currentGroupRowIndex.value) + 1
)

function goPrevious() {
  if (currentGroupOrdinal.value > 1) {
    currentGroupRowIndex.value = groupKey(displayedGroups.value[currentGroupOrdinal.value - 2])
  }
}

function goNext() {
  if (currentGroupOrdinal.value > 0 && currentGroupOrdinal.value < displayedGroups.value.length) {
    currentGroupRowIndex.value = groupKey(displayedGroups.value[currentGroupOrdinal.value])
  }
}

function groupStatus(group: PreviewDataGroup): { text: string; type: 'default' | 'success' | 'warning' | 'info' } {
  if (isGroupSkipped(group)) {
    return { text: '已取消导入', type: 'default' }
  }
  const hasUndetermined = group.variants.some(v => props.undeterminedCategoryRowIndexes.includes(v.rowIndex))
  if (hasUndetermined) {
    return { text: '品类未确定', type: 'warning' }
  }
  const hasEdit = group.variants.some(v =>
    Object.keys(props.previewEdits).some(key => key.startsWith(`${v.rowIndex}:`))
  )
  if (hasEdit) {
    return { text: '已修改', type: 'info' }
  }
  return { text: '已归类', type: 'success' }
}

function categoryLabel(code: string | undefined): string {
  if (!code) return '未选择'
  return props.categorySelectOptions.find(c => c.value === code)?.label ?? code
}

/** 已懒加载的缩略图缓存：rowIndex -> PreviewRowImage[] */
const loadedThumbnails = ref<Map<number, PreviewRowImage[]>>(new Map())
/** 正在加载缩略图的行，防止重复请求 */
const loadingThumbnails = ref<Set<number>>(new Set())

async function loadRowThumbnails(rowIndex: number, batchId: string) {
  if (loadedThumbnails.value.has(rowIndex) || loadingThumbnails.value.has(rowIndex)) {
    return
  }
  loadingThumbnails.value.add(rowIndex)
  try {
    const { getExcelAiPreviewRowImages } = await import('@/api/product')
    const images = await getExcelAiPreviewRowImages(batchId, rowIndex)
    loadedThumbnails.value.set(rowIndex, images)
  } catch (e) {
    loadedThumbnails.value.set(rowIndex, [])
    console.error(`加载第 ${rowIndex} 行缩略图失败`, e)
  } finally {
    loadingThumbnails.value.delete(rowIndex)
  }
}

// 清单只预取可见范围附近的缩略图，与右侧检查器共享同一缓存。
const observer = new IntersectionObserver(items => {
  for (const item of items) {
    if (!item.isIntersecting) continue
    const row = Number((item.target as HTMLElement).dataset.imageRow)
    if (props.mappingResponse) void loadRowThumbnails(row, props.mappingResponse.batchId)
    observer.unobserve(item.target)
  }
}, { rootMargin: '160px' })
const vThumbnail = {
  mounted(el: HTMLElement) { if (el.dataset.imageRow) observer.observe(el) },
  unmounted(el: HTMLElement) { observer.unobserve(el) }
}
onUnmounted(() => observer.disconnect())

function thumbnails(row: number) {
  const loaded = loadedThumbnails.value.get(row)
  if (!loaded && props.mappingResponse) void loadRowThumbnails(row, props.mappingResponse.batchId)
  return loaded
}

function groupThumbnail(group: PreviewDataGroup): string | null {
  const overrides = props.rowImageOverrides[group.representativeRowIndex] ?? []
  if (overrides.length > 0 && props.mappingResponse) {
    return getExcelAiPreviewImageUrl(props.mappingResponse.batchId, overrides[0])
  }
  const metaImages = group.images ?? []
  if (metaImages.length === 0) {
    return null
  }
  const imageRowIndex = group.imageRowIndex || group.representativeRowIndex
  const loaded = loadedThumbnails.value.get(imageRowIndex)
  if (!loaded) return metaImages[0].thumbnailBase64 ?? null
  return loaded.find(image => image.imageKey === metaImages[0].imageKey)?.thumbnailBase64
    ?? metaImages[0].thumbnailBase64 ?? null
}

function onPreviewEdit(payload: { rowIndex: number; header: string; value: string | null }) {
  emit('update:previewEdit', payload)
}

function onSetGroupCategory(rowIndexes: number[], value: string | null) {
  emit('setGroupCategory', rowIndexes, value)
}

function onUploadRowImage(rowIndex: number, file: File) {
  emit('uploadRowImage', rowIndex, file)
}

function onDeleteRowImage(rowIndex: number, tempImageKey: string) {
  emit('deleteRowImage', rowIndex, tempImageKey)
}

function onUpdateShowOnlyUndetermined(value: boolean) {
  emit('update:showOnlyUndetermined', value)
}

function onUpdateShowOnlyFailed(value: boolean) {
  emit('update:showOnlyFailed', value)
}
const list = ref<HTMLElement>()
const detail = ref<HTMLElement>()
watch(currentGroupRowIndex, async () => {
  await nextTick()
  const item = list.value?.querySelector<HTMLElement>('.active')
  if (item && list.value) {
    const offset = item.getBoundingClientRect().top - list.value.getBoundingClientRect().top
    if (offset < 0) list.value.scrollTop += offset
    else if (offset + item.offsetHeight > list.value.clientHeight) list.value.scrollTop += offset + item.offsetHeight - list.value.clientHeight
  }
  if (detail.value) detail.value.scrollTop = 0
})
</script>

<template>
  <div class="bar">
    <n-space align="center">
      <strong>商品清单 · {{ previewGroups.length }} 款</strong>
      <span>{{ previewData.length }} 行商品数据</span>
      <n-tag v-if="skippedRows.size" size="small">已跳过 {{ skippedGroupCount }} 款 / {{ skippedRows.size }} 行</n-tag>
      <n-checkbox :checked="showOnlyUndetermined" @update:checked="onUpdateShowOnlyUndetermined">
        只看待归类（{{ undeterminedCategoryRowIndexes.length }} 行）
      </n-checkbox>
      <n-checkbox v-if="failedRowIndexes.length" :checked="showOnlyFailed" @update:checked="onUpdateShowOnlyFailed">
        只看失败行（{{ failedRowIndexes.length }}）
      </n-checkbox>
    </n-space>
    <n-space align="center">
      <n-button size="small" :disabled="currentGroupOrdinal <= 1" @click="goPrevious">← 上一款</n-button>
      <span>{{ currentGroupOrdinal }} / {{ displayedGroups.length }}</span>
      <n-button size="small" :disabled="!currentGroup || currentGroupOrdinal === displayedGroups.length" @click="goNext">下一款 →</n-button>
    </n-space>
  </div>
  <div class="tools">
    <n-input v-model:value="searchKeyword" placeholder="搜索品名、型号、行号或规格" clearable />
    <n-space v-if="displayedGroups.length > 0" align="center" wrap>
      <n-checkbox
        :checked="checkedGroupKeys.size > 0 && checkedGroupKeys.size === displayedGroups.length"
        :indeterminate="checkedGroupKeys.size > 0 && checkedGroupKeys.size < displayedGroups.length"
        @update:checked="(checked: boolean) => {
          checkedGroupKeys = checked ? new Set(displayedGroups.map(g => groupKey(g))) : new Set()
        }"
      >
        全选当前列表
      </n-checkbox>
      <template v-if="checkedGroupKeys.size > 0">
        <n-tag type="info" :bordered="false">已选择 {{ checkedGroupKeys.size }} 件商品</n-tag>
        <n-select
          v-if="categoryMode"
          v-model:value="batchCategoryCode"
          :options="categorySelectOptions"
          placeholder="批量设置商品品类"
          filterable
          size="small"
          style="width: 200px;"
        />
        <n-button v-if="categoryMode" size="small" type="primary" :disabled="!batchCategoryCode || checkedRowCount === 0" @click="applyBatchCategory">
          应用到所选
        </n-button>
        <n-button v-if="checkedRowCount > 0" size="small" type="warning" secondary @click="setCheckedGroupsSkipped(true)">
          跳过所选
        </n-button>
        <n-button v-if="checkedSkippedGroups.length > 0" size="small" @click="setCheckedGroupsSkipped(false)">
          恢复所选
        </n-button>
        <n-button size="small" @click="clearCheckedGroups">清除选择</n-button>
      </template>
    </n-space>
  </div>
  <div class="workspace">
    <aside ref="list" aria-label="待处理商品">
      <n-empty v-if="!displayedGroups.length" description="没有匹配的商品" />
      <div
        v-for="group in displayedGroups" :key="groupKey(group)" class="item"
        :class="{ active: currentGroupRowIndex === groupKey(group) }" @click="currentGroupRowIndex = groupKey(group)"
      >
        <n-checkbox
          :checked="checkedGroupKeys.has(groupKey(group))" :aria-label="'选择' + productTitle(group)"
          @click.stop @update:checked="(checked: boolean) => toggleGroupChecked(group, checked)"
        />
        <button
          v-thumbnail type="button" :aria-current="currentGroupRowIndex === groupKey(group)"
          :data-image-row="group.images?.length ? group.imageRowIndex || group.representativeRowIndex : undefined"
        >
          <img v-if="groupThumbnail(group)" :src="groupThumbnail(group)!" alt="" loading="lazy">
          <span v-else class="blank">{{ group.images?.length ? '图像预览' : '待补图' }}</span>
          <span class="meta">
            <b>{{ productTitle(group) || '第 ' + groupKey(group) + ' 行' }}</b>
            <small>{{ model(group) || categoryLabel(rowCategorySelections[group.representativeRowIndex]) }} · {{ group.variants.length }} 行</small>
          </span>
          <n-tag v-if="groupStatus(group).type !== 'success'" :type="groupStatus(group).type" :bordered="false" size="small">{{ groupStatus(group).text }}</n-tag>
        </button>
      </div>
    </aside>
    <div ref="detail" class="detail">
      <n-empty v-if="!currentGroup" description="请调整筛选条件" />
      <EntryRowChoices v-if="mappingResponse?.entryTask && currentGroup" :group="currentGroup" :rows="previewData" @locate="locate" />
      <ExcelRowInspector
        v-if="currentGroup" :key="(mappingResponse?.batchId ?? '') + ':' + groupKey(currentGroup)"
        :group="currentGroup"
        :thumbnails="thumbnails"
        :product-headers="productHeaders"
        :variant-headers="variantHeaders"
        :preview-edits="previewEdits"
        :row-image-overrides="rowImageOverrides"
        :row-category-selections="rowCategorySelections"
        :row-category-source-tags="rowCategorySourceTags"
        :category-mode="categoryMode"
        :category-select-options="categorySelectOptions"
        :skipped-rows="skippedRows"
        :mapping-response="mappingResponse"
        :standard-field-options="standardFieldOptions"
        :copied-image-row-index="copiedImageRowIndex"
        @update:preview-edit="onPreviewEdit"
        @toggle-skip-row="$emit('toggleSkipRow', $event)"
        @set-rows-skipped="(rowIndexes, skipped) => $emit('setRowsSkipped', rowIndexes, skipped)"
        @set-group-category="onSetGroupCategory"
        @preview-image="$emit('previewImage', $event)"
        @upload-row-image="onUploadRowImage"
        @delete-row-image="onDeleteRowImage"
        @copy-row-images="$emit('copyRowImages', $event)"
        @paste-row-images="$emit('pasteRowImages', $event)"
      >
        <template v-if="mappingResponse?.entryTask" #name>
          <div>
            商品名称 <small v-if="entry.specs[currentGroup.representativeRowIndex]?.name == null">
              {{ currentName(currentGroup) ? '建议名称，可修改' : suggestedTitle(currentGroup) ? '建议使用 ' + suggestedTitle(currentGroup) : '待补名称' }}
            </small>
            <n-input
              :value="currentName(currentGroup)" placeholder="填写商品名称" :maxlength="96"
              :on-update:value="editName(currentGroup)" @keyup.enter="goNext"
            />
          </div>
        </template>
      </ExcelRowInspector>
    </div>
  </div>
</template>

<style scoped>
.bar, .tools, .item, button { display: flex; align-items: center; }
.bar, .tools { padding: 14px 20px; gap: 12px; flex-wrap: wrap; }
.bar { justify-content: space-between; }
.bar span, small, .blank { color: var(--rsdp-text-secondary); font-size: 13px; }
strong { font-size: 17px; }
.tools { padding-top: 0; gap: 20px; }
.tools > .n-input { max-width: 280px; }
.workspace { display: grid; grid-template-columns: clamp(274px, 23vw, 340px) minmax(0,1fr); height: clamp(440px, calc(100dvh - 344px), 1040px); grid-template-rows: minmax(0,1fr); border-top: 1px solid var(--rsdp-border); }
aside, .detail { overflow-y: auto; min-width: 0; }
aside { border-right: 1px solid var(--rsdp-border); }
.detail { padding: clamp(14px, 1.6vw, 28px); }
.item { gap: 10px; padding: 0 14px; border-left: 3px solid transparent; cursor: pointer; border-bottom: 1px solid var(--rsdp-border); }
.item:hover { background: var(--rsdp-bg); }
.item.active { background: var(--rsdp-success-bg); border-left-color: var(--rsdp-success); }
button { background: none; border: 0; text-align: left; font: inherit; color: inherit; min-width: 0; flex: 1; padding: 12px 0; gap: 12px; cursor: pointer; }
img, .blank { width: 62px; height: 56px; object-fit: contain; background: white; border-radius: 6px; flex: none; }
.blank { display: grid; place-items: center; background: var(--rsdp-bg); }
.meta { display: grid; gap: 5px; flex: 1; min-width: 0; }
.meta > * { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.meta b { font-weight: 550; }
.n-empty { margin: 40px auto; }
@media(max-width: 850px) {
  .workspace { height: auto; display: block; }
  aside { max-height: 200px; border-bottom: 1px solid var(--rsdp-border); }
  .detail { overflow: visible; }
  .bar, .tools { padding-inline: 12px; }
}
</style>
