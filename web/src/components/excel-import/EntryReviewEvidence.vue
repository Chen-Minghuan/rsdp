<script setup lang="ts">
import { computed, ref } from 'vue'
import { cleanPhotos, splitRowPhotos } from './cleanPhotos'
import EntrySwatches from './EntrySwatches.vue'
import { NButton, NImage, NImageGroup } from 'naive-ui'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import { getExcelAiPreviewImageUrl } from '@/api/product'
import { entryIdentity } from '@/utils/entryIdentity'
import { rowNumbers, sizeHint, sourceUnit } from '@/utils/entryDisplay'
import type { EntryDraft } from '@/types/entryTask'
import type { DictItem } from '@/types/dict'
import type { ReviewGroup } from '@/utils/entryResolution'
import EntrySizeField from './EntrySizeField.vue'
import EntryRowFields from './EntryRowFields.vue'
import { useEntryRowEdit } from './useEntryRowEdit'

const props = defineProps<{ draft: EntryDraft; categories: DictItem[]; review?: ReviewGroup }>()
const excel = useExcelImportStore()
const entry = useEntryTask()
const { supportsEditing } = useEntryRowEdit()
const expanded = ref<number>()
const millimeters = computed(() => props.review?.action === 'mm' ? props.review.rows : [])
const rows = computed(() => props.draft.rows.filter(n => !excel.skippedRows.has(n)))
const sources = computed(() => rows.value.map(n => {
  const index = entry.book?.rows[n]?.sourceRow ?? n
  const row = excel.previewData.find(r => r.rowIndex === index)
  const group = entry.groupsByRow.get(index)
  const spec = entry.specs[n]
  const identity = entryIdentity(excel, row)
  const value = (h: string) => row && excel.getPreviewCellValue(row, h)?.trim()
  const header = (fields: string[]) => Object.keys(excel.confirmedMapping)
    .find(h => excel.confirmedMapping[h]?.split(',').some(f => fields.includes(f.trim())) && value(h))
  const dimensionHeader = header(['dimensions'])
  const dimensions = dimensionHeader && value(dimensionHeader)
  const unit = spec?.unit || sourceUnit(dimensionHeader ?? '')
  const measure = dimensions && sizeHint(dimensions, millimeters.value.includes(n) ? 'mm' : unit)
  const size = dimensions && !sourceUnit(dimensions) && unit && !millimeters.value.includes(n) ? dimensions + ' ' + unit : dimensions
  const material = header(['materialCode', 'materialTags']) || Object.keys(row?.rawValues ?? {})
    .find(h => /材质|用料|面料/.test(h) && !excel.priceColumnRoles[h] && value(h))
  const finish = spec?.finish ?? row?.suggestedFinish ?? (material && value(material))
  const structure = spec?.structure || row?.suggestedStructure || value(header(['variantDisplayName', 'sizeCode']) ?? '')
  const color = value(header(['colorCode']) ?? '') || row?.colorOptions?.join('、')
  const prices = Object.keys(excel.priceColumnRoles).filter(h => excel.priceColumnRoles[h] === 'factory' && value(h))
    .map(h => ({ header: h, value: value(h), original: row?.rawValues[h]?.trim() }))
  const focus = props.review?.rows.includes(n) ? props.review.action : undefined
  const sizeIssue = focus === 'dimensions' || focus === 'mm' || focus === 'shared'
  const form = focus === 'category' || focus === 'price' ? focus : undefined
  const style = group && cleanPhotos(group, excel.rowImageOverrides, entry.specs, excel.mappingResponse?.batchId, index)
  const overrides = style?.custom ?? excel.rowImageOverrides[index] ?? []
  const { images: originals, swatches } = splitRowPhotos(
    [...(style?.images ?? []), ...(excel.rowImageOverrides[index]?.length ? [] : row?.images ?? [])],
    entry.specs, rows.value, n)
  const photos = style?.overridden || overrides.length ? overrides.map(key => ({ key, thumbnail: undefined }))
    : originals.map(p => ({ key: p.imageKey, thumbnail: p.thumbnailBase64 }))
  return {
    n, index, row, photos, swatches, prices, omitted: spec?.omitQuote, sizeIssue, form, canEdit: row && index === n && supportsEditing(n),
    model: identity.externalCode, perRow: !!group?.variantModelPrefix,
    name: spec?.name || identity.productName || row?.suggestedName || group?.productName,
    size, measure, finish, structure: structure !== dimensions ? structure : '', color
  }
}))
const images = computed(() => [...new Map(sources.value.flatMap(s => s.photos).map(p => [p.key, p])).values()]
  .map(p => ({ ...p, src: getExcelAiPreviewImageUrl(entry.task!.id, p.key) })))
const first = computed(() => sources.value[0])
const ordered = computed(() => [...sources.value].sort((a, b) =>
  Number(!!(b.sizeIssue || b.form)) - Number(!!(a.sizeIssue || a.form))))
</script>

<template>
  <article v-if="first" class="evidence">
    <header>
      <strong>{{ draft.rows[0] < 0 ? '画册拆款' : first.name || first.model || '未填品名' }}</strong>
      <span>原表第 {{ rowNumbers(sources.map(s => s.index)) }} 行</span>
    </header>
    <div class="comparison" :class="{ 'per-row': first.perRow }">
      <div v-if="!first.perRow" class="photos">
        <n-image-group>
          <n-image
            v-for="p in images" :key="p.key" :src="p.thumbnail || p.src" :preview-src="p.src"
            object-fit="contain" :alt="(first.name || '商品') + ' · 查看原图'"
          >
            <template #error>图片加载失败</template>
          </n-image>
        </n-image-group>
        <span v-if="!images.length">暂无商品图</span>
      </div>
      <div class="facts" :inert="entry.busy">
        <div v-for="s in ordered" :key="s.n" class="row" :class="{ attention: s.sizeIssue || s.form }">
          <div class="row-heading">
            <template v-if="s.perRow">
              <n-image
                v-for="p in s.photos" :key="p.key" :src="p.thumbnail || getExcelAiPreviewImageUrl(entry.task!.id, p.key)"
                :preview-src="getExcelAiPreviewImageUrl(entry.task!.id, p.key)" width="84" height="60"
                object-fit="contain" :alt="s.model + ' 规格图'"
              />
              <span v-if="!s.photos.length">暂无规格图</span>
            </template>
            <strong>第 {{ s.index }} 行</strong>
            <span v-if="s.sizeIssue || s.form" class="issue">{{ review?.issue }}</span>
            <span v-if="s.model">厂号 {{ s.model }}</span>
            <span v-if="!s.omitted && s.n > 0 && s.prices.length === 1">
              出厂价 {{ s.prices[0].value }}
              <template v-if="s.prices[0].original && s.prices[0].original !== s.prices[0].value">（原表 {{ s.prices[0].original }}）</template>
            </span>
            <n-button
              v-if="s.canEdit" size="small" secondary :aria-expanded="expanded === s.n"
              @click="expanded = expanded === s.n ? undefined : s.n"
            >
              {{ expanded === s.n ? '收起编辑' : s.sizeIssue ? '编辑其他字段' : '编辑本行' }}
            </n-button>
          </div>
          <dl v-if="!s.canEdit || (!s.sizeIssue && expanded !== s.n) || s.prices.length !== 1 || s.omitted">
            <template v-if="!s.model"><dt>厂号</dt><dd>未提供</dd></template>
            <template v-if="!s.canEdit || (!s.sizeIssue && expanded !== s.n)"><dt>尺寸</dt><dd>{{ s.size || '未提供' }}</dd></template>
            <template v-if="s.structure"><dt>规格</dt><dd>{{ s.structure }}</dd></template>
            <dt>材质</dt><dd>{{ s.finish || '未提供' }}</dd>
            <template v-if="s.color"><dt>颜色</dt><dd>{{ s.color }}</dd></template>
            <template v-if="s.swatches.length">
              <dt>细节图</dt>
              <dd><EntrySwatches :batch="entry.task?.id ?? ''" :images="s.swatches" :code="s.row?.swatchCode" /></dd>
            </template>
            <dt v-if="s.omitted || s.n < 0 || s.prices.length !== 1">出厂价</dt>
            <dd v-if="s.omitted || s.n < 0">不采用</dd>
            <dd v-else-if="s.prices.length > 1">
              <details>
                <summary>{{ s.prices.length }} 档报价</summary>
                <div v-for="p in s.prices" :key="p.header">{{ p.header }} · {{ p.value }}</div>
              </details>
            </dd>
            <dd v-else-if="!s.prices.length">无报价</dd>
          </dl>
          <template v-if="s.canEdit && s.row">
            <EntrySizeField
              v-if="s.sizeIssue || expanded === s.n" :row="s.row"
              :note="s.sizeIssue && review?.action === 'dimensions' ? draft.note : undefined"
            />
            <p v-if="millimeters.includes(s.n) && s.measure" class="conversion">若原值已是毫米，将按 {{ s.measure }} 读取</p>
            <EntryRowFields
              v-if="s.form || expanded === s.n" :row="s.row" :categories="categories"
              :mode="expanded === s.n ? undefined : s.form"
            />
          </template>
        </div>
      </div>
    </div>
  </article>
</template>

<style scoped>
.evidence { min-width: 0; padding: 14px 16px; border: 1px solid var(--rsdp-border); border-radius: 8px; overflow-wrap: anywhere; }
header { display: flex; flex-wrap: wrap; gap: 4px 10px; align-items: baseline; margin-bottom: 12px; }
header strong { font-size: 16px; }
header span, dt, .photos { color: var(--rsdp-text-secondary); font-size: 13px; }
.comparison { display: grid; grid-template-columns: minmax(88px, min(36%, 142px)) minmax(0, 1fr); gap: 16px; }
.comparison.per-row { grid-template-columns: minmax(0, 1fr); }
.photos { display: grid; grid-template-columns: repeat(3, minmax(0,1fr)); align-self: start; gap: 4px; }
.photos > span, .photos :deep(.n-image) { display: grid; place-items: center; aspect-ratio: 1; background: var(--rsdp-bg); border-radius: 6px; }
.photos > span, .photos :deep(.n-image:first-child) { grid-column: 1 / -1; }
.photos :deep(img) { width: 100%; height: 100%; min-height: 0; min-width: 0; }
.facts, .row { display: grid; align-content: start; grid-template-columns: minmax(0,1fr); gap: 10px; }
.row { padding: 4px 12px; }
.row + .row:not(.attention) { border-top: 1px solid var(--rsdp-border); padding-top: 10px; }
.row.attention { border-radius: 8px; padding-block: 12px; background: color-mix(in srgb, var(--rsdp-warning-bg) 32%, var(--rsdp-card-bg)); border-left: 3px solid var(--rsdp-warning); }
.row-heading { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 14px; font-size: 13px; }
.row-heading strong { font-size: 15px; }
.row-heading :deep(.n-button) { margin-left: auto; border-radius: var(--rsdp-radius); padding-inline: 12px; }
.issue { background: var(--rsdp-warning-bg); color: var(--rsdp-warning); padding: 2px 8px; border-radius: 5px; }
.conversion { margin: 0; font-size: 13px; }
dl { margin: 0; display: grid; grid-template-columns: 44px minmax(0,1fr); gap: 4px 10px; font-size: 13px; font-variant-numeric: tabular-nums; }
dd { margin: 0; white-space: pre-line; }
summary { cursor: pointer; }
@media (max-width: 760px) {
  .evidence { padding: 10px; }
  .comparison { gap: 10px; grid-template-columns: minmax(0,1fr); }
  .photos { display: flex; flex-wrap: wrap; }
  .photos > span, .photos :deep(.n-image) { width: 64px; }
  .row { padding-inline: 8px; }
}
</style>
