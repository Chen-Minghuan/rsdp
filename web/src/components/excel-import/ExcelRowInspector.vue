<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { NSelect, NTag, NInput, NButton, NPopover } from 'naive-ui'
import EntrySharedPhotos from './EntrySharedPhotos.vue'
import EntryBookPhotos from './EntryBookPhotos.vue'
import EntryPhotos from './EntryPhotos.vue'
import EntrySwatches from './EntrySwatches.vue'
import ExcelOriginal from './ExcelOriginal.vue'
import { cleanPhotos, excludedHashes, splitRowPhotos, visibleOverrides } from './cleanPhotos'
import { displayField, metreWarning, rowNumbers, sizeHint, sourceUnit } from '@/utils/entryDisplay'
import { entryIdentity } from '@/utils/entryIdentity'
import { sizeInMaterial } from '@/utils/entryBook'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import type { PreviewDataGroup, PreviewRowImage } from '@/types/product'

interface Props {
  thumbnails: (row: number) => PreviewRowImage[] | undefined
  group: PreviewDataGroup | null
  previewEdits: Record<string, import('@/types/product').PreviewEdit>
  rowImageOverrides: Record<number, string[]>
  rowCategorySelections: Record<number, string>
  rowCategorySourceTags: Record<number, string>
  categoryMode: string | null
  categorySelectOptions: { label: string; value: string }[]
  skippedRows: Set<number>
  productHeaders: string[]
  variantHeaders: string[]
  mappingResponse: import('@/types/product').ExcelAiMappingResponse | null
  standardFieldOptions: { label: string; value: string }[]
  copiedImageRowIndex: number | null
}

const props = defineProps<Props>()

const emit = defineEmits<{
  'update:previewEdit': [payload: { rowIndex: number; header: string; value: string | null }]
  'toggleSkipRow': [rowIndex: number]
  'setRowsSkipped': [rowIndexes: number[], skipped: boolean]
  // P0-1：品类按「商品组」设置——组内全部非跳过行一次写入，消灭只改代表行的死胡同
  'setGroupCategory': [rowIndexes: number[], value: string | null]
  'uploadRowImage': [rowIndex: number, file: File]
  'deleteRowImage': [rowIndex: number, tempImageKey: string]
  'copyRowImages': [rowIndex: number]
  'pasteRowImages': [targetRowIndex: number]
}>()

const editedValues = ref<Record<string, string>>({})

const collapsed = ref(false)
const entry = useEntryTask()
const excel = useExcelImportStore()
const rows = computed(() => props.group?.variants.map(v => v.rowIndex) ?? [])
const sourceRows = computed(() => new Map(excel.previewData.map(r => [r.rowIndex, r])))
const productPhotos = computed(() => props.group && cleanPhotos(props.group, props.rowImageOverrides, entry.specs, props.mappingResponse?.batchId))
const excludedImages = computed(() => excludedHashes(entry.specs, rows.value))
const imageReviewHint = computed(() => !productPhotos.value?.hasPhoto &&
  rows.value.map(n => sourceRows.value.get(n)?.imageReviewHint).find(Boolean))
const singlePrice = computed(() => Object.values(excel.priceColumnRoles).filter(role => role === 'factory').length === 1 &&
  !excel.unconfirmedPriceColumns.length)
const currentModel = computed(() => props.group && (props.group.variantModelPrefix && rows.value.length > 1
  ? props.group.variantModelPrefix : entryIdentity(excel, sourceRows.value.get(props.group.representativeRowIndex)).externalCode ?? props.group.externalCode))
const modelHeader = computed(() => props.group?.variantModelPrefix && props.productHeaders.find(h =>
  props.group?.productMappedFieldByHeader[h]?.split(',').some(field => field.trim() === 'externalCode')))
const canRejoin = computed(() => excel.previewGroups.find(g => g.variants.some(v => v.rowIndex === rows.value[0]))
  ?.variants.some(v => !entry.locked.has(v.rowIndex) && entry.specs[v.rowIndex]?.rowAction !== 'independent'))
function toggleIndependent(row: number) {
  const spec = specification(row)
  if (spec.rowAction === 'independent') delete spec.rowAction
  else spec.rowAction = 'independent'
}
const showFinish = computed(() => props.mappingResponse?.entryTask && rows.value.some(row =>
  entry.specs[row]?.finish != null || sourceRows.value.get(row)?.suggestedFinish))
function specification(row: number) {
  return entry.specs[row] ??= { imageRole: 'variant', primary: false, shareWith: [] }
}
const unitOptions = [{ label: '按原表', value: '' }, { label: '毫米 mm', value: 'mm' },
  { label: '厘米 cm', value: 'cm' }, { label: '米 m', value: 'm' }]
const activeRows = computed(() => rows.value.filter(n => !props.skippedRows.has(n)))
// 逐行检查原表，避免商品组只显示代表行时漏掉同组其他规格的错列。改单格不会修复其余报价列。
const shiftedRows = computed(() => activeRows.value.filter(n => {
  const row = sourceRows.value.get(n)
  return row && Object.entries(row.mappedFieldByHeader).some(([h, field]) =>
    field?.split(',').includes('materialTags') && sizeInMaterial(row.rawValues[h]))
}))
const commonUnit = computed(() => {
  const values = new Set(activeRows.value.map(n => entry.specs[n]?.unit || ''))
  return values.size === 1 ? [...values][0] : null
})
function changeUnit(unit: string) {
  for (const n of activeRows.value) specification(n).unit = unit || undefined
}
const priceHeaders = computed(() => new Set(props.mappingResponse?.priceColumns
  .filter(p => !p.manualOnly || excel.priceColumnRoles[p.header] === 'factory').map(p => p.header)))
const columns = computed(() => [...new Set([...props.variantHeaders, ...priceHeaders.value])].filter(header => {
  const mapped = props.group?.variants.some(v => v.mappedFieldByHeader[header])
  return mapped || priceHeaders.value.has(header)
}))
// 入库商品名称在独立输入框编辑。单独的原表品名移到原文区，型号与品名合列仍可校对。
const editableProductHeaders = computed(() => props.productHeaders.filter(header =>
  header !== modelHeader.value && (!props.mappingResponse?.entryTask || props.group?.productMappedFieldByHeader[header]?.trim() !== 'productName')))
const sourceFields = computed(() => new Set(props.mappingResponse?.entryTask
  ? ['productName', 'description', 'materialTags'] : ['description', 'materialTags']))
const rawNotes = computed(() => rows.value.flatMap(n => {
  const values = sourceRows.value.get(n)?.rawValues
  return Object.entries(excel.confirmedMapping)
    .filter(([h,f]) => values?.[h] && f?.split(',').some(k => sourceFields.value.has(k.trim())))
    .map(([h]) => '第 ' + n + ' 行 · ' + h + ' · ' + values?.[h])
}))
function fieldName(header: string, field?: string | null) {
  if (!field) return header
  const label = displayField(field, props.standardFieldOptions.find(o => o.value === field)?.label)
  return field === 'description' || field === 'materialTags' ? label + '（原表 ' + header + '）' : label
}
const dimensions = computed(() => columns.value.find(h => props.group?.variants.some(v => v.mappedFieldByHeader[h] === 'dimensions')))
function preview(row: number, header: string) {
  return sizeHint(currentValue(row, header), entry.specs[row]?.unit || sourceUnit(header))
}
const oversized = computed(() => {
  const h = dimensions.value
  if (!h || sourceUnit(h) !== 'cm') return []
  return activeRows.value.filter(n => !entry.specs[n]?.unit && !sourceUnit(currentValue(n,h)) &&
    Number(preview(n,h).replace('Φ','').split(' ')[0]) >= 10000)
})

watch(() => props.group?.representativeRowIndex, () => {
  editedValues.value = {}
}, { immediate: true })

function displayValue(rowIndex: number, header: string): string {
  const edit = props.previewEdits[`${rowIndex}:${header}`]
  if (edit) return edit.value ?? ''
  if (props.group == null) return ''
  if (header === modelHeader.value) return sourceRows.value.get(rowIndex)?.rawValues[header] ?? ''
  const isProduct = props.productHeaders.includes(header)
  if (isProduct) {
    return props.group.productRawValues[header] ?? ''
  }
  const variant = props.group.variants.find(v => v.rowIndex === rowIndex)
  return variant?.rawValues[header] ?? ''
}

function currentValue(rowIndex: number, header: string): string {
  return editedValues.value[`${rowIndex}:${header}`] ?? displayValue(rowIndex, header)
}

function onFieldBlur(rowIndex: number, header: string) {
  const key = `${rowIndex}:${header}`
  const edited = editedValues.value[key]
  if (edited === undefined) return
  const original = header === modelHeader.value ? sourceRows.value.get(rowIndex)?.rawValues[header] ?? ''
    : props.group?.variants.find(v => v.rowIndex === rowIndex)?.rawValues[header] ?? ''
  if (edited === original && !priceHeaders.value.has(header)) {
    excel.restorePreviewCell(rowIndex, header)
  } else {
    emit('update:previewEdit', { rowIndex, header, value: edited })
  }
  delete editedValues.value[key]
}

const categorySource = computed(() => {
  const row = props.group?.representativeRowIndex
  if (!row) return
  return props.rowCategorySourceTags[row] || (props.rowCategorySelections[row] ? 'saved' : undefined)
})

function sourceTagText(source: string | undefined): string {
  switch (source) {
    case 'saved': return '草稿品类'
    case 'manual': return '人工修改'
    case 'ai': return 'AI 建议'
    case 'name': return '按品名预填'
    case 'dict': return '类别列识别'
    case 'default': return '默认品类'
    default: return '未识别'
  }
}

function sourceTagType(source: string | undefined): 'default' | 'info' | 'success' | 'warning' {
  switch (source) {
    case 'saved': return 'default'
    case 'manual': return 'default'
    case 'ai': return 'info'
    case 'name': return 'success'
    case 'dict': return 'success'
    case 'default': return 'default'
    default: return 'warning'
  }
}

function onProductFieldInput(group: PreviewDataGroup, header: string, value: string) {
  editedValues.value[`${group.representativeRowIndex}:${header}`] = value
}

function onProductFieldBlur(group: PreviewDataGroup, header: string) {
  const rowIndex = group.representativeRowIndex
  const key = `${rowIndex}:${header}`
  const edited = editedValues.value[key]
  if (edited === undefined) return
  emit('update:previewEdit', {
    rowIndex,
    header,
    value: edited
  })
  delete editedValues.value[key]
}

function onVariantFieldInput(rowIndex: number, header: string, value: string) {
  editedValues.value[`${rowIndex}:${header}`] = value
}

function onVariantFieldBlur(rowIndex: number, header: string) {
  onFieldBlur(rowIndex, header)
}

function withThumbnails(metaImages: PreviewRowImage[], imageRowIndex: number): PreviewRowImage[] {
  if (!metaImages.length) return []
  const loaded = props.thumbnails(imageRowIndex)
  if (!loaded) return metaImages
  return metaImages.map(meta => ({
    ...meta,
    thumbnailBase64: loaded.find(image => image.imageKey === meta.imageKey)?.thumbnailBase64
      ?? meta.thumbnailBase64
  }))
}

const variants = computed(() => (props.group?.variants ?? []).map(item => {
  const keys = props.rowImageOverrides[item.rowIndex] ?? []
  const overrides = visibleOverrides(props.mappingResponse?.batchId ?? '', item.rowIndex, keys, excludedImages.value)
  const originals = props.group?.variantModelPrefix ? sourceRows.value.get(item.rowIndex)?.images : item.images
  const { images, swatches } = splitRowPhotos(keys.length ? [] : originals ?? [],
    entry.specs, rows.value, item.rowIndex, !!props.mappingResponse?.entryTask)
  const photo = images.find(i => i.primaryCandidate) ?? images[0]
  return { ...item, images, overrides, hasImage: !!(images.length || overrides.length), photo,
    swatches: withThumbnails(swatches, item.rowIndex), swatchCode: sourceRows.value.get(item.rowIndex)?.swatchCode }
}))
const showSwatches = computed(() => variants.value.some(item => item.swatches.length))

function priceReviewed(n: number, header: string) {
  const row = sourceRows.value.get(n)
  const edit = props.previewEdits[n + ':' + header]
  return !!edit?.value && (row?.formulaStatus?.[header] !== '待核算' || edit.confirmedPrice || edit.value !== row.rawValues[header])
}

function isGroupSkipped(group: PreviewDataGroup): boolean {
  return group.variants.every(v => props.skippedRows.has(v.rowIndex))
}
</script>

<template>
  <article v-if="group && productPhotos" :class="{ focused: collapsed }">
    <EntrySharedPhotos
      v-if="mappingResponse?.entryTask && activeRows.length && skippedRows.has(group.imageRowIndex)"
      :batch="mappingResponse.batchId" :source="group.imageRowIndex" :rows="activeRows" :images="withThumbnails(group.images, group.imageRowIndex)"
    />
    <div v-show="!collapsed" class="overview" :class="{ 'per-row': group.variantModelPrefix }">
      <div v-if="!group.variantModelPrefix">
        <strong v-if="entry.book">Excel 原表图</strong>
        <EntryPhotos
          :embedded-originals="!!mappingResponse?.entryTask"
          :batch="mappingResponse?.batchId ?? ''" :images="withThumbnails(productPhotos.images, productPhotos.imageRow)"
          :overrides="productPhotos.custom" :copyable="productPhotos.hasPhoto"
          :pasteable="copiedImageRowIndex != null"
          @copy="$emit('copyRowImages', productPhotos.custom.length ? productPhotos.customRow : productPhotos.imageRow)"
          @paste="$emit('pasteRowImages', group!.representativeRowIndex)" @upload="$emit('uploadRowImage', group!.representativeRowIndex, $event)"
          @remove="$emit('deleteRowImage', productPhotos.customRow, $event)"
        />
        <small v-if="productPhotos.sharedFromRow" class="photo-note">共用原表第 {{ productPhotos.sharedFromRow }} 行图片</small>
        <small v-else-if="imageReviewHint" class="photo-note warn">{{ imageReviewHint }}</small>
        <EntryBookPhotos v-if="entry.book" :rows="rows" />
      </div>
      <div>
        <div class="headline">
          <h2>{{ currentModel || group.productName || '商品信息' }}</h2>
          <span>原表第 {{ rowNumbers(rows) }} 行</span>
          <n-tag v-if="categoryMode" :type="sourceTagType(categorySource)" size="small" :bordered="false">
            {{ sourceTagText(categorySource) }}
          </n-tag>
        </div>
        <div class="fields">
          <slot name="name" />
          <div v-if="categoryMode">
            商品品类
            <n-select
              :value="rowCategorySelections[group.representativeRowIndex] ?? null" :options="categorySelectOptions"
              placeholder="请选择品类" clearable filterable
              @update:value="(value: string | null) => $emit('setGroupCategory', rows, value)"
            />
          </div>
          <div
            v-for="header in editableProductHeaders" :key="header" :title="header"
            :class="{ wide: group.productMappedFieldByHeader[header] === 'description' }"
          >
            {{ fieldName(header, group.productMappedFieldByHeader[header]) }}
            <n-input
              type="textarea" :autosize="{ minRows: 1, maxRows: 4 }"
              :value="currentValue(group.representativeRowIndex, header)" placeholder="待填写"
              @update:value="(value: string) => onProductFieldInput(group!, header, value)"
              @blur="onProductFieldBlur(group!, header)"
            />
          </div>
        </div>
      </div>
    </div>

    <details v-if="rawNotes.length">
      <summary>{{ mappingResponse?.entryTask ? '查看原表品名、材质与描述' : '查看材质与描述原文' }}</summary>
      <p v-for="line in rawNotes" :key="line" style="white-space: pre-wrap; overflow-wrap: anywhere">{{ line }}</p>
    </details>
    <div class="table-bar">
      <h3><template v-if="collapsed">{{ currentModel || group.productName }} · </template>规格与报价 <small>{{ activeRows.length }} / {{ rows.length }} 行</small></h3>
      <template v-if="dimensions && mappingResponse?.entryTask">
        <span>本款原始单位</span>
        <n-select
          size="small" style="width: 120px" :disabled="!activeRows.length" :options="unitOptions"
          :value="commonUnit" placeholder="各行不同" @update:value="changeUnit"
        />
      </template>
      <n-button size="small" :aria-expanded="!collapsed" @click="collapsed = !collapsed">
        {{ collapsed ? '展开商品信息' : '专注报价' }}
      </n-button>
      <n-button
        v-if="rows.length > 1" size="small"
        @click="$emit('setRowsSkipped', rows, !isGroupSkipped(group!))"
      >
        {{ isGroupSkipped(group) ? '恢复整款' : '跳过整款' }}
      </n-button>
    </div>
    <div v-if="group.variantModelPrefix && rows.length > 1" class="tip">
      同款规格按一款入库，各行保留完整厂号、规格图和报价。不同款可单独建档。
    </div>
    <div v-if="mappingResponse?.entryTask && (productPhotos.usesStyle || singlePrice)" class="tip">
      <template v-if="productPhotos.usesStyle">“沿用款图”使用上方的商品图。</template>
      <template v-if="singlePrice">
        已选 1 列含税出厂价，如有金额差异请逐项核实。
      </template>
    </div>
    <div v-if="shiftedRows.length" class="notice">
      原表第 {{ rowNumbers(shiftedRows) }} 行的材质列出现尺寸，后续报价可能错列。请按原页核对单位、材质和各档报价，未核实的行可先跳过。
    </div>
    <div v-if="oversized.length && mappingResponse?.entryTask" class="notice">
      第 {{ rowNumbers(oversized) }} 行按表头厘米换算后达到 10 米或以上。请核对原表，若本款均为毫米，可在上方统一选择。
    </div>
    <div class="sheet">
      <table>
        <thead>
          <tr>
            <th>原表行</th><th v-if="modelHeader">规格厂号</th><th>规格图</th>
            <th v-if="showSwatches">细节图</th>
            <th v-for="h in columns" :key="h" :title="h">
              {{ priceHeaders.has(h) ? h : fieldName(h, group.variants[0]?.mappedFieldByHeader[h]) }}
              <small v-if="h === dimensions">{{ commonUnit || (commonUnit === null ? '混合单位' : sourceUnit(h)) }}</small>
            </th>
            <th v-if="showFinish">材质 / 配置</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in variants" :key="item.rowIndex" :class="{ skipped: skippedRows.has(item.rowIndex) }">
            <td>{{ item.rowIndex }}</td>
            <td v-if="modelHeader">
              <n-input
                :value="currentValue(item.rowIndex,modelHeader)" :disabled="skippedRows.has(item.rowIndex)"
                :input-props="{ 'aria-label': '第 ' + item.rowIndex + ' 行规格厂号' }"
                @update:value="(value: string) => onVariantFieldInput(item.rowIndex,modelHeader!,value)"
                @blur="onVariantFieldBlur(item.rowIndex,modelHeader)"
              />
              <small v-if="rows.length > 1 || (entry.specs[item.rowIndex]?.rowAction === 'independent' && canRejoin)">
                <n-button text size="small" :disabled="skippedRows.has(item.rowIndex)" @click="toggleIndependent(item.rowIndex)">
                  {{ entry.specs[item.rowIndex]?.rowAction === 'independent' ? '并回 ' + group.variantModelPrefix : '独立建档' }}
                </n-button>
              </small>
            </td>
            <td>
              <div v-if="group.variantModelPrefix && item.hasImage" class="variant-photo">
                <ExcelOriginal
                  :batch="mappingResponse?.batchId ?? ''" :image-key="item.overrides[0] ?? item.photo?.imageKey"
                  :thumbnail="item.photo && withThumbnails([item.photo], item.rowIndex)[0]?.thumbnailBase64"
                  :alt="'第 ' + item.rowIndex + ' 行规格图'"
                />
              </div>
              <n-popover trigger="click" placement="bottom-start" style="width: 208px">
                <template #trigger>
                  <n-button text size="small">{{ item.hasImage ? '查看图片' : !group.variantModelPrefix && productPhotos.hasPhoto ? '沿用款图' : '添加图片' }}</n-button>
                </template>
                <EntryPhotos
                  :embedded-originals="!!mappingResponse?.entryTask"
                  :batch="mappingResponse?.batchId ?? ''" :images="withThumbnails(item.images, item.rowIndex)"
                  :overrides="item.overrides" :copyable="item.hasImage"
                  :pasteable="copiedImageRowIndex != null" compact
                  @copy="$emit('copyRowImages', item.rowIndex)"
                  @paste="$emit('pasteRowImages', item.rowIndex)" @upload="$emit('uploadRowImage', item.rowIndex, $event)"
                  @remove="$emit('deleteRowImage', item.rowIndex, $event)"
                />
              </n-popover>
              <EntryBookPhotos v-if="group.variantModelPrefix && entry.book" :rows="[item.rowIndex]" />
            </td>
            <td v-if="showSwatches" class="swatches">
              <EntrySwatches
                v-if="item.swatches.length" :batch="mappingResponse?.batchId ?? ''"
                :images="item.swatches" :code="item.swatchCode"
              />
              <small v-else>—</small>
            </td>
            <td v-for="h in columns" :key="h" :class="{ money: priceHeaders.has(h), size: h === dimensions }">
              <n-input
                :value="currentValue(item.rowIndex,h)" :disabled="skippedRows.has(item.rowIndex)" :title="h"
                :placeholder="h === dimensions ? '填写尺寸' : '—'"
                @update:value="(value: string) => onVariantFieldInput(item.rowIndex,h,value)"
                @blur="onVariantFieldBlur(item.rowIndex,h)"
              />
              <small v-if="sourceRows.get(item.rowIndex)?.priceDisplays?.[h] != null && priceHeaders.has(h)">
                原表显示 {{ sourceRows.get(item.rowIndex)?.priceDisplays?.[h] || '空白' }} · {{ priceReviewed(item.rowIndex, h) ? '已核实' : '待核实' }}
              </small>
              <small
                v-if="h === dimensions && preview(item.rowIndex,h)"
                :class="{ warn: oversized.includes(item.rowIndex) || preview(item.rowIndex,h) === metreWarning }"
              >
                {{ preview(item.rowIndex,h) }}
              </small>
            </td>
            <td v-if="showFinish">
              <n-input
                :value="entry.specs[item.rowIndex]?.finish ?? sourceRows.get(item.rowIndex)?.suggestedFinish"
                type="textarea" :autosize="{ minRows: 1, maxRows: 4 }" :disabled="skippedRows.has(item.rowIndex)" placeholder="材质 / 配置"
                @update:value="(v: string) => specification(item.rowIndex).finish = v"
              />
            </td>
            <td>
              <n-button size="small" @click="$emit('toggleSkipRow',item.rowIndex)">
                {{ skippedRows.has(item.rowIndex) ? '恢复' : '跳过' }}
              </n-button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-if="dimensions">上方保留原表尺寸，下方预览毫米值。复合尺寸和单行单位可在入库清单里核对。</p>
  </article>
</template>

<style scoped>
.overview { display: grid; grid-template-columns: clamp(172px, 17vw, 246px) minmax(0,1fr); gap: 24px; }
.overview.per-row { grid-template-columns: minmax(0, 1fr); }
.variant-photo { width: 68px; height: 50px; margin-bottom: 4px; }
.photo-note { display: block; margin-top: 5px; text-align: center; line-height: 1.5; }
.headline, .table-bar { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.headline { margin: 0 0 16px; }
h2, h3 { margin: 0; font-size: 20px; font-weight: 600; }
h3 { margin-right: auto; font-size: 16px; }
.headline span, .table-bar span, small, p { font-size: 12px; color: var(--rsdp-text-secondary); font-weight: 400; }
.fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(210px,100%), 1fr)); gap: 14px 18px; font-size: 13px; }
.fields > div, .fields :slotted(div) { min-width: 0; }
.fields :deep(.n-input), .fields :deep(.n-select) { margin-top: 6px; display: flex; }
.wide { grid-column: 1/-1; }
.table-bar { border-top: 1px solid var(--rsdp-border); margin-top: 22px; padding: 18px 0 12px; }
.focused .table-bar { margin-top: 0; padding-top: 0; border: 0; }
.tip { margin-bottom: 10px; font-size: 13px; color: var(--rsdp-text-secondary); }
.sheet { overflow-x: auto; border-radius: 8px; border: 1px solid var(--rsdp-border); }
table { border-spacing: 0; text-align: left; width: 100%; font-size: 13px; font-variant-numeric: tabular-nums; }
th, td { white-space: nowrap; padding: 10px 12px; }
th { background: var(--rsdp-bg); font-weight: 500; }
td { border-top: 1px solid var(--rsdp-border); }
td:first-child, th:first-child { text-align: center; width: 50px; }
td:last-child, td:nth-child(2) { width: 64px; }
td:has(.n-input) { min-width: 130px; }
td.size:has(.n-input) { min-width: 185px; }
td small { display: block; margin-top: 3px; }
td.swatches { width: 120px; }
.money :deep(input) { font-weight: 600; }
tr:hover, .skipped { background: var(--rsdp-serve-bg); }
.skipped td:first-child { text-decoration: line-through; }
.notice, .warn { color: var(--rsdp-warning); }
.notice { padding: 10px 14px; border-radius: 6px; background: var(--rsdp-warning-bg); font-size: 13px; margin-bottom: 10px; }
@media(max-width: 660px) {
  .overview { grid-template-columns: 100%; gap: 16px; }
  .overview:not(.per-row) > :first-child { max-width: 240px; margin: auto; width: 100%; }
}
</style>
