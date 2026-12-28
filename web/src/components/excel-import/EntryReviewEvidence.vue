<script setup lang="ts">
import { computed } from 'vue'
import { NButton, NImage, NImageGroup } from 'naive-ui'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import { getExcelAiPreviewImageUrl } from '@/api/product'
import { entryIdentity } from '@/utils/entryIdentity'
import { rowNumbers, sizeHint, sourceUnit } from '@/utils/entryDisplay'
import type { EntryDraft } from '@/types/entryTask'

const props = defineProps<{ draft: EntryDraft; millimeters: number[] }>()
defineEmits<{ clean: [number] }>()
const excel = useExcelImportStore()
const entry = useEntryTask()
const rows = computed(() => props.draft.rows.filter(n => !excel.skippedRows.has(n)))
const sources = computed(() => rows.value.map(n => {
  const index = entry.book?.rows[n]?.sourceRow ?? n
  const row = excel.previewData.find(r => r.rowIndex === index)
  const group = excel.previewGroups.find(g => g.variants.some(v => v.rowIndex === index))
  const spec = entry.specs[n]
  const identity = entryIdentity(excel, row)
  const value = (h: string) => row && excel.getPreviewCellValue(row, h)?.trim()
  const header = (fields: string[]) => Object.keys(excel.confirmedMapping)
    .find(h => excel.confirmedMapping[h]?.split(',').some(f => fields.includes(f.trim())) && value(h))
  const dimensionHeader = header(['dimensions'])
  const dimensions = dimensionHeader && value(dimensionHeader)
  const unit = spec?.unit || sourceUnit(dimensionHeader ?? '')
  const measure = dimensions && sizeHint(dimensions, props.millimeters.includes(n) ? 'mm' : unit)
  const size = dimensions && !sourceUnit(dimensions) && unit && !props.millimeters.includes(n) ? dimensions + ' ' + unit : dimensions
  const material = header(['materialCode', 'materialTags']) || Object.keys(row?.rawValues ?? {})
    .find(h => /材质|用料|面料/.test(h) && !excel.priceColumnRoles[h] && value(h))
  const finish = spec?.finish ?? row?.suggestedFinish ?? (material && value(material))
  const structure = spec?.structure || row?.suggestedStructure || value(header(['variantDisplayName', 'sizeCode']) ?? '')
  const color = value(header(['colorCode']) ?? '') || row?.colorOptions?.join('、')
  const prices = Object.keys(excel.priceColumnRoles).filter(h => excel.priceColumnRoles[h] === 'factory' && value(h))
    .map(h => ({ header: h, value: value(h) }))
  const overrides = excel.rowImageOverrides[index] ?? row?.overrideImageAssetIds ?? []
  const originals = [...(group?.images ?? []), ...(row?.images ?? [])]
  const photos = overrides.length ? overrides.map(key => ({ key, thumbnail: undefined }))
    : originals.map(p => ({ key: p.imageKey, thumbnail: p.thumbnailBase64 }))
  return {
    n, index, photos, prices, omitted: spec?.omitQuote,
    model: identity.externalCode, name: spec?.name || identity.productName || row?.suggestedName || group?.productName,
    size, measure, finish, structure: structure !== dimensions ? structure : '', color
  }
}))
const images = computed(() => [...new Map(sources.value.flatMap(s => s.photos).map(p => [p.key, p])).values()]
  .map(p => ({ ...p, src: getExcelAiPreviewImageUrl(entry.task!.id, p.key) })))
const first = computed(() => sources.value[0])
</script>

<template>
  <article v-if="first" class="evidence">
    <header>
      <strong>{{ draft.rows[0] < 0 ? '画册拆款' : first.name || first.model || '未填品名' }}</strong>
      <span>原表第 {{ rowNumbers(sources.map(s => s.index)) }} 行</span>
    </header>
    <div class="comparison">
      <div class="photos">
        <n-image-group>
          <n-image
            v-for="p in images" :key="p.key" :src="p.thumbnail || p.src" :preview-src="p.src"
            object-fit="contain" :alt="(first.name || '商品') + ' · 查看原图'"
          >
            <template #error>图片加载失败</template>
          </n-image>
        </n-image-group>
        <span v-if="!images.length">原表无图</span>
      </div>
      <div class="facts">
        <div v-for="s in sources" :key="s.n" class="row">
          <strong v-if="sources.length > 1">第 {{ s.index }} 行</strong>
          <dl>
            <dt>厂号</dt><dd>{{ s.model || '未提供' }}</dd>
            <dt>尺寸</dt><dd>{{ s.size || '未提供' }}<template v-if="millimeters.includes(s.n) && s.measure"> → {{ s.measure }}</template></dd>
            <template v-if="s.structure"><dt>规格</dt><dd>{{ s.structure }}</dd></template>
            <dt>材质</dt><dd>{{ s.finish || '未提供' }}</dd>
            <template v-if="s.color"><dt>颜色</dt><dd>{{ s.color }}</dd></template>
            <dt>出厂价</dt>
            <dd v-if="s.omitted || s.n < 0">不采用</dd>
            <dd v-else-if="s.prices.length > 1">
              <details>
                <summary>{{ s.prices.length }} 档报价</summary>
                <div v-for="p in s.prices" :key="p.header">{{ p.header }} · {{ p.value }}</div>
              </details>
            </dd>
            <dd v-else>{{ s.prices[0]?.value || '无报价' }}</dd>
          </dl>
          <n-button v-if="s.n > 0" text size="small" @click="$emit('clean', s.n)">修改第 {{ s.n }} 行 →</n-button>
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
.photos { display: grid; grid-template-columns: repeat(3, minmax(0,1fr)); align-self: start; gap: 4px; }
.photos > span, .photos :deep(.n-image) { display: grid; place-items: center; aspect-ratio: 1; background: var(--rsdp-bg); border-radius: 6px; }
.photos > span, .photos :deep(.n-image:first-child) { grid-column: 1 / -1; }
.photos :deep(img) { width: 100%; height: 100%; min-height: 0; min-width: 0; }
.row + .row { margin-top: 12px; padding-top: 10px; border-top: 1px solid var(--rsdp-border); }
dl { margin: 0 0 8px; display: grid; grid-template-columns: 44px minmax(0,1fr); gap: 4px 10px; font-size: 13px; font-variant-numeric: tabular-nums; }
dd { margin: 0; white-space: pre-line; }
summary { cursor: pointer; }
@media (max-width: 560px) {
  .evidence { padding: 10px; }
  .comparison { gap: 10px; grid-template-columns: 28% minmax(0,1fr); }
}
</style>
