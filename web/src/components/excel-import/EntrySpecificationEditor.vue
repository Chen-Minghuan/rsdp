<script setup lang="ts">
import {
  NAlert, NButton, NCheckbox, NEmpty, NImage, NInput,
  NInputNumber, NSelect, NSpace, NTag, NText
} from 'naive-ui'
import { computed, ref } from 'vue'
import { entryIdentity } from '@/utils/entryIdentity'
import { reviewNameRows } from '@/utils/entryVariantGroups'
import { getExcelAiPreviewImageUrl } from '@/api/product'
import { getBookRowImages } from './rowImages'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask, suggestEntryKind } from '@/stores/entryTask'
import { findEntrySupplies } from '@/api/entryTask'
import type { EntryPicture, EntrySpec, EntrySupply } from '@/types/entryTask'

const props = defineProps<{ rows: number[] }>()
const entry = useEntryTask()
const excel = useExcelImportStore()
const sources = computed(() => new Map(excel.previewData.map(item => [item.rowIndex, item])))
// 只在实际修改时初始化。展示建议、打开图片和切换行不写入表单。
function editRow(row: number): EntrySpec {
  if (!entry.specs[row]) entry.specs[row] = { imageRole: 'variant', primary: false, shareWith: [] }
  return entry.specs[row]
}
function suggestions(row: number) {
  const source = sources.value.get(row)
  const spec = entry.specs[row]
  return [
    { field: 'name', label: '品名', value: row === props.rows[0] ? source?.suggestedName : undefined },
    { field: 'structure', label: '结构', value: source?.suggestedStructure },
    { field: 'finish', label: '材质', value: source?.suggestedFinish }
  ].filter(s => s.value && !spec?.[s.field as 'name' | 'structure' | 'finish'])
}
function editName(value: string) {
  for (const n of reviewNameRows(props.rows, entry.groupsByRow)) editRow(n).name = value
}
function adopt(row: number, field: string, value?: string) {
  if (value && field === 'name') editName(value)
  if (value && (field === 'structure' || field === 'finish')) editRow(row)[field] = value
}
function noModel(row: number) {
  return !entryIdentity(excel, sources.value.get(row)).externalCode
}
function confirmModel(row: number, value: boolean) {
  const missing = noModel(row)
  for (const n of props.rows) {
    const spec = editRow(n)
    spec.missingModel = value && missing && noModel(n) && spec.rowAction !== 'join'
    spec.pendingModel = value && !missing
  }
}
function suggestion(row: number) {
  const source = sources.value.get(row)
  return suggestEntryKind(source?.entryRole, source?.suggestedStructure)
}
const suggestedRows = computed(() => props.rows.filter(row =>
  suggestion(row) && !entry.specs[row]?.kind && !entry.specs[row]?.components?.length))
function applySuggestions() {
  for (const row of suggestedRows.value) {
    const kind = suggestion(row)
    if (kind) setKind(row, kind)
  }
}
function commonUnit(unit: string) {
  for (const row of props.rows) {
    if (!entry.specs[row]?.unit) editRow(row).unit = unit
  }
}
import EntryGeometry from '@/components/product/EntryGeometry.vue'
import { kinds, roles } from '@/utils/entryOptions'
function modelLabel(row: number) {
  return entry.groupsByRow.get(row)?.variantModelPrefix && entryIdentity(excel, sources.value.get(row)).externalCode
}
const options = computed(() => props.rows.map(value => {
  const s = entry.specs[value]
  return { value, label: ['第 ' + value + ' 行', modelLabel(value), s?.structure, s?.direction].filter(Boolean).join(' · ') }
}))
const modules = computed(() => options.value.filter(o => entry.specs[o.value]?.kind === 'module'))
function setKind(row: number, kind: EntrySpec['kind']) {
  const s = editRow(row)
  s.kind = kind
  if (kind !== 'bundle') s.components = []
  if (kind !== 'module') {
    for (const r of props.rows) {
      const other = entry.specs[r]
      if (other?.components) other.components = other.components.filter(item => item.row !== row)
    }
  }
}
function choose(row: number, selection: number[]) {
  const spec = editRow(row)
  spec.components = selection.map(n => ({ row: n, quantity: spec.components?.find(c => c.row === n)?.quantity ?? 1 }))
}

const optionsBySupply = ref<Record<string, EntrySupply>>({})
const results = ref<EntrySupply[]>([])
const searching = ref(false)
let seq = 0
async function searchSupplies(keyword = '') {
  const task = entry.task
  if (!task) return
  const current = ++seq
  searching.value = true
  try {
    const matches = await findEntrySupplies(task.id, keyword)
    if (task !== entry.task || current !== seq) return
    results.value = matches
    for (const option of matches) optionsBySupply.value[option.supply] = option
  } catch {
    error.value = '无法读取本厂可售单品，请重新搜索'
  } finally {
    if (current === seq) searching.value = false
  }
}
function chooseSupplies(row: number, values: string[]) {
  const spec = editRow(row)
  spec.components = values.map(supply => spec.components?.find(c => c.supply === supply)
    ?? { row: 0, quantity: 1, supply, version: optionsBySupply.value[supply].version })
}

const nonPrimaryRoles = new Set(['dimension', 'scene', 'detail'])
interface Photo { hash: string; src?: string | null; original: string; rows: number[]; swatch: boolean }
const photos = ref<Photo[]>([])
const loading = ref(false)
const loaded = ref(false)
const error = ref('')
const decisions = computed(() => {
  const map = new Map<string, EntryPicture>()
  for (const row of props.rows) {
    for (const [hash, choice] of Object.entries(entry.specs[row]?.pictures ?? {})) map.set(hash, choice)
  }
  return map
})
const cards = computed(() => photos.value.map(p => ({ ...p, choice: decisions.value.get(p.hash) })))
const shared = computed(() => new Set(entry.previewGroups
  .filter(g => excel.skippedRows.has(g.imageRowIndex) && g.variants.some(v => props.rows.includes(v.rowIndex)))
  .flatMap(g => g.images.map(img => img.contentHash))))
const missing = (hash: string) => !shared.value.has(hash) && !photos.value.some(p => p.hash === hash)
const stale = computed(() => loaded.value && [...decisions.value.keys()].some(missing))
function remove(hash: string) {
  for (const row of props.rows) {
    const choices = entry.specs[row]?.pictures
    if (choices) delete choices[hash]
  }
}
function edit(photo: Photo) {
  const spec = editRow(photo.rows[0])
  spec.pictures ??= {}
  spec.pictures[photo.hash] = { role: photo.swatch ? 'detail' : spec.imageRole, targets: [...photo.rows], primary: false }
}
function clearStale() {
  for (const hash of decisions.value.keys()) if (missing(hash)) remove(hash)
}
async function load() {
  const task = entry.task
  if (!task || loading.value) return
  loading.value = true
  error.value = ''
  try {
    const found = new Map<string, Photo>()
    for (const row of props.rows) {
      if (task !== entry.task) return
      for (const img of await getBookRowImages(task.id, row)) {
        const hash = img.contentHash
        if (!hash) continue
        const photo = found.get(hash) ?? {
          hash, src: img.thumbnailBase64, original: getExcelAiPreviewImageUrl(task.id, img.imageKey), rows: [] as number[],
          swatch: !!sources.value.get(row)?.images.find(meta => meta.imageKey === img.imageKey)?.swatch
        }
        if (!photo.rows.includes(row)) photo.rows.push(row)
        found.set(hash, photo)
      }
    }
    photos.value = [...found.values()]
    loaded.value = true
  } catch {
    error.value = '未能读取图片，请重试'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="editor">
    <n-text depth="3">可选本款模块或本厂已建档单品。整套有独立报价时按套计价，选择不采用本行报价后按明细计价。</n-text>
    <n-button v-if="suggestedRows.length" size="small" @click="applySuggestions">
      采用 {{ suggestedRows.length }} 行模块与整套建议
    </n-button>
    <n-space v-if="rows.length > 1" align="center">
      <n-text depth="3">补齐本组未指定单位</n-text>
      <n-button v-for="unit in ['mm','cm','m']" :key="unit" size="small" @click="commonUnit(unit)">{{ unit }}</n-button>
    </n-space>
    <div v-for="row in rows" :key="row" class="spec">
      <n-space v-if="suggestions(row).length" align="center">
        <n-text depth="3">第 {{ row }} 行建议</n-text>
        <n-button v-for="s in suggestions(row)" :key="s.field" size="small" class="suggestion" secondary @click="adopt(row, s.field, s.value)">
          采用{{ s.label }} · {{ s.value }}
        </n-button>
      </n-space>
      <n-space align="center">
        <n-input v-if="row === rows[0]" :value="entry.specs[row]?.name" @update:value="editName" :maxlength="96" :placeholder="sources.get(row)?.suggestedName || '商品名称'" style="width: 208px" />
        <n-input :value="entry.specs[row]?.finish" @update:value="(v: string) => editRow(row).finish = v" :maxlength="64" placeholder="变体材质 / 台面" style="width: 192px" />
        <n-input :value="entry.specs[row]?.priceTier" @update:value="(v: string) => editRow(row).priceTier = v" :maxlength="96" placeholder="单列报价档位" style="width: 156px" />
        <n-text v-if="sources.get(row)?.colorOptions?.length" depth="3">可选 {{ sources.get(row)?.colorOptions?.join('、') }}</n-text>
      </n-space>
      <n-space align="center">
        <n-checkbox :checked="entry.specs[row]?.sharedPrice ?? false" @update:checked="(v: boolean) => editRow(row).sharedPrice = v">可选尺寸确认共价</n-checkbox>
        <n-checkbox :checked="entry.specs[row]?.omitQuote ?? false" @update:checked="(v: boolean) => editRow(row).omitQuote = v">不采用本行报价</n-checkbox>
        <n-checkbox
          v-if="row === rows[0]" :checked="noModel(row) ? !!entry.specs[row]?.missingModel : !!entry.specs[row]?.pendingModel"
          @update:checked="(value: boolean) => confirmModel(row, value)"
        >
          {{ noModel(row) ? '未提供厂家型号，确认独立建档，稍后补号' : '独立建档，厂号待校正' }}
        </n-checkbox>
      </n-space>
      <n-space>
        <n-text v-for="(origin, field) in sources.get(row)?.inherited" :key="field" depth="3">{{ field }} 沿用第 {{ origin }} 行</n-text>
        <n-text v-for="(status, field) in sources.get(row)?.formulaStatus" :key="field" depth="3">{{ field }} · {{ status }}</n-text>
      </n-space>
      <n-space align="center">
        <strong>第 {{ row }} 行 {{ modelLabel(row) }}</strong>
        <n-tag v-if="suggestion(row) === 'module'" type="info">建议原子模块</n-tag>
        <n-tag v-if="suggestion(row) === 'bundle'" type="warning">请核对整套计价</n-tag>
        <n-select
          :value="entry.specs[row]?.kind ?? 'single'" :options="kinds" style="width: 130px"
          @update:value="(v: EntrySpec['kind']) => setKind(row, v)"
        />
        <entry-geometry :structure="entry.specs[row]?.structure" @update:structure="(v: string) => editRow(row).structure = v" :direction="entry.specs[row]?.direction" @update:direction="(v: string) => editRow(row).direction = v" :unit="entry.specs[row]?.unit" @update:unit="(v: string) => editRow(row).unit = v" />
      </n-space>
      <n-space v-if="entry.specs[row]?.kind === 'bundle'" align="center">
        <n-select
          v-if="!entry.specs[row].components?.some(c => c.supply) && modules.length"
          multiple clearable :options="modules" :value="entry.specs[row].components?.map(c => c.row) ?? []"
          style="min-width: 265px" placeholder="勾选组成模块，可只报整套价" @update:value="(v: number[]) => choose(row, v)"
        />
        <n-select
          v-if="!entry.specs[row].components?.some(c => !c.supply)"
          multiple filterable remote clearable :loading="searching" style="min-width: 280px; max-width: 480px"
          :options="results.map(s => ({ value: s.supply, label: s.label }))"
          :value="entry.specs[row].components?.map(c => c.supply ?? '') ?? []"
          placeholder="输入本厂型号、商品名称或供应编码"
          @focus="searchSupplies()" @search="searchSupplies" @update:value="(v: string[]) => chooseSupplies(row, v)"
        />
        <n-space v-for="part in entry.specs[row].components" :key="part.supply ?? part.row" align="center">
          {{ part.supply ? optionsBySupply[part.supply]?.label ?? part.supply : '第 ' + part.row + ' 行' }} ×
          <n-input-number v-model:value="part.quantity" :min="1" :max="999" :precision="0" style="width: 108px" />
        </n-space>
      </n-space>
      <n-space align="center">
        <n-text depth="3">行图默认</n-text>
        <n-select
          :value="entry.specs[row]?.imageRole ?? 'variant'" :options="roles" style="width: 128px"
          @update:value="(v: string) => { editRow(row).imageRole = v; if (nonPrimaryRoles.has(v)) editRow(row).primary = false }"
        />
        <n-select
          v-if="rows.length > 1 && entry.specs[row]?.imageRole !== 'style'"
          :value="entry.specs[row]?.shareWith ?? []" @update:value="(v: number[]) => editRow(row).shareWith = v" multiple clearable placeholder="同时用于其他规格"
          style="min-width: 185px" :options="options.filter(o => o.value !== row)"
        />
        <n-checkbox :checked="entry.specs[row]?.primary ?? false" @update:checked="(v: boolean) => editRow(row).primary = v" :disabled="nonPrimaryRoles.has(entry.specs[row]?.imageRole ?? 'variant')">首图作主图</n-checkbox>
      </n-space>
    </div>
    <n-space align="center">
      <n-button secondary :loading="loading" @click="load">{{ loaded ? '重新读取图片' : '逐张核对图片' }}</n-button>
      <n-text depth="3">已单独指定 {{ decisions.size }} 张。单图设置优先，未勾选规格的图片仅保留来源。</n-text>
    </n-space>
    <n-alert v-if="error" type="error">{{ error }}</n-alert>
    <n-text v-if="shared.size" depth="3">有款图位于跳过的行，请在数据清洗中核对保留方式。</n-text>
    <n-alert v-if="stale" type="warning">
      部分图片已更换，请核对后
      <n-button text @click="clearStale">清除失效设置</n-button>
    </n-alert>
    <n-empty v-if="loaded && !photos.length" description="没有可预览的行图" />
    <div v-for="p in cards" :key="p.hash" class="photo">
      <n-image :src="p.src || p.original" :preview-src="p.original" width="78" height="66" object-fit="contain" />
      <n-text>原表 {{ p.rows.join('、') }} 行{{ p.swatch && !p.choice ? ' · 细节图' : '' }}</n-text>
      <n-button v-if="!p.choice" size="small" @click="edit(p)">单独指定</n-button>
      <template v-else>
        <n-select
          v-model:value="p.choice.role" :options="roles" style="width: 130px"
          @update:value="(v: string) => { if (p.choice && nonPrimaryRoles.has(v)) p.choice.primary = false }"
        />
        <n-select
          v-if="p.choice.role !== 'style'" v-model:value="p.choice.targets" multiple clearable
          :options="options" style="min-width: 222px" placeholder="仅留来源，不展示"
        />
        <n-checkbox v-model:checked="p.choice.primary" :disabled="nonPrimaryRoles.has(p.choice.role)">用作主图</n-checkbox>
        <n-button text @click="remove(p.hash)">恢复行设置</n-button>
      </template>
    </div>
  </div>
</template>

<style scoped>
.editor, .spec { display: grid; gap: 10px; padding: 10px 0; }
.suggestion { max-width: min(460px, 72vw); white-space: normal; height: auto; padding: 6px 10px; }
.suggestion :deep(.n-button__content) { white-space: normal; overflow-wrap: anywhere; line-height: 1.45; }
.spec { border-bottom: 1px solid var(--rsdp-border); }
.photo { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
</style>
