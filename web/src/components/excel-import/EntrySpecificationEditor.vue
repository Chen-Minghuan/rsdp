<script setup lang="ts">
import { computed, ref } from 'vue'
import { getExcelAiPreviewRowImages } from '@/api/product'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask, suggestEntryKind } from '@/stores/entryTask'
import { findEntrySupplies } from '@/api/entryTask'
import type { EntryPicture, EntrySpec, EntrySupply } from '@/types/entryTask'

const props = defineProps<{ rows: number[] }>()
const entry = useEntryTask()
const excel = useExcelImportStore()
const sources = computed(() => new Map(excel.previewData.map(item => [item.rowIndex, item])))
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
    if (!entry.specs[row].unit) entry.specs[row].unit = unit
  }
}
const kinds = [{ label: '普通单件', value: 'single' }, { label: '原子模块', value: 'module' }, { label: '整套 / 预设', value: 'bundle' }]
const roles = ['规格图', '款式封面', '模块图', '组合图', '场景图', '尺寸图', '工厂实拍'].map((label, i) =>
  ({ label, value: ['variant', 'style', 'module', 'bundle', 'scene', 'dimension', 'factory'][i] }))
const options = computed(() => props.rows.map(value => {
  const s = entry.specs[value]
  return { value, label: ['第 ' + value + ' 行', s.structure, s.direction].filter(Boolean).join(' · ') }
}))
const modules = computed(() => options.value.filter(o => entry.specs[o.value].kind === 'module'))
function setKind(row: number, kind: EntrySpec['kind']) {
  const s = entry.specs[row]
  s.kind = kind
  if (kind !== 'bundle') s.components = []
  if (kind !== 'module') {
    for (const r of props.rows) {
      const other = entry.specs[r]
      if (other.components) other.components = other.components.filter(item => item.row !== row)
    }
  }
}
function choose(row: number, selection: number[]) {
  const spec = entry.specs[row]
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
  const spec = entry.specs[row]
  spec.components = values.map(supply => spec.components?.find(c => c.supply === supply)
    ?? { row: 0, quantity: 1, supply, version: optionsBySupply.value[supply].version })
}

interface Photo { hash: string; src?: string | null; rows: number[] }
const photos = ref<Photo[]>([])
const loading = ref(false)
const loaded = ref(false)
const error = ref('')
const decisions = computed(() => {
  const map = new Map<string, EntryPicture>()
  for (const row of props.rows) {
    for (const [hash, choice] of Object.entries(entry.specs[row].pictures ?? {})) map.set(hash, choice)
  }
  return map
})
const cards = computed(() => photos.value.map(p => ({ ...p, choice: decisions.value.get(p.hash) })))
const stale = computed(() => loaded.value && [...decisions.value.keys()].some(hash => !photos.value.some(p => p.hash === hash)))
function remove(hash: string) {
  for (const row of props.rows) {
    const choices = entry.specs[row].pictures
    if (choices) delete choices[hash]
  }
}
function edit(photo: Photo) {
  const spec = entry.specs[photo.rows[0]]
  spec.pictures ??= {}
  spec.pictures[photo.hash] = { role: spec.imageRole, targets: [...photo.rows], primary: false }
}
function clearStale() {
  for (const hash of decisions.value.keys()) if (!photos.value.some(p => p.hash === hash)) remove(hash)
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
      for (const img of await getExcelAiPreviewRowImages(task.id, row)) {
        const hash = img.contentHash
        if (!hash) continue
        const photo = found.get(hash) ?? { hash, src: img.thumbnailBase64, rows: [] as number[] }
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
      <n-space align="center">
        <n-input v-if="row === rows[0]" v-model:value="entry.specs[row].name" :maxlength="96" placeholder="商品名称" style="width: 208px" />
        <n-input v-model:value="entry.specs[row].finish" :maxlength="64" placeholder="变体材质 / 台面" style="width: 192px" />
        <n-input v-model:value="entry.specs[row].priceTier" :maxlength="96" placeholder="单列报价档位" style="width: 156px" />
        <n-text v-if="sources.get(row)?.colorOptions?.length" depth="3">可选 {{ sources.get(row)?.colorOptions?.join('、') }}</n-text>
      </n-space>
      <n-space align="center">
        <n-checkbox v-model:checked="entry.specs[row].sharedPrice">可选尺寸确认共价</n-checkbox>
        <n-checkbox v-model:checked="entry.specs[row].omitQuote">不采用本行报价</n-checkbox>
        <n-checkbox
          v-if="row === rows[0]" :checked="!!entry.specs[row].pendingModel"
          @update:checked="(value: boolean) => rows.forEach(n => { entry.specs[n].pendingModel = value })"
        >
          独立建档，厂号待校正
        </n-checkbox>
      </n-space>
      <n-space>
        <n-text v-for="(origin, field) in sources.get(row)?.inherited" :key="field" depth="3">{{ field }} 沿用第 {{ origin }} 行</n-text>
        <n-text v-for="(status, field) in sources.get(row)?.formulaStatus" :key="field" depth="3">{{ field }} · {{ status }}</n-text>
      </n-space>
      <n-space align="center">
        <strong>第 {{ row }} 行</strong>
        <n-tag v-if="suggestion(row) === 'module'" type="info">建议原子模块</n-tag>
        <n-tag v-if="suggestion(row) === 'bundle'" type="warning">请核对整套计价</n-tag>
        <n-select
          :value="entry.specs[row].kind ?? 'single'" :options="kinds" style="width: 130px"
          @update:value="(v: EntrySpec['kind']) => setKind(row, v)"
        />
        <n-input v-model:value="entry.specs[row].structure" :maxlength="96" placeholder="结构 / 模块 / 构型" style="width: 172px" />
        <n-input v-model:value="entry.specs[row].direction" :maxlength="48" placeholder="方向，例如正视左" style="width: 160px" />
        <n-select
          v-model:value="entry.specs[row].unit" clearable placeholder="原单位" style="width: 105px"
          :options="['mm', 'cm', 'm'].map(value => ({ label: value, value }))"
        />
      </n-space>
      <n-space v-if="entry.specs[row].kind === 'bundle'" align="center">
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
          v-model:value="entry.specs[row].imageRole" :options="roles" style="width: 128px"
          @update:value="(v: string) => { if (['dimension', 'scene'].includes(v)) entry.specs[row].primary = false }"
        />
        <n-select
          v-if="rows.length > 1 && entry.specs[row].imageRole !== 'style'"
          v-model:value="entry.specs[row].shareWith" multiple clearable placeholder="同时用于其他规格"
          style="min-width: 185px" :options="options.filter(o => o.value !== row)"
        />
        <n-checkbox v-model:checked="entry.specs[row].primary" :disabled="['dimension','scene'].includes(entry.specs[row].imageRole)">首图作主图</n-checkbox>
      </n-space>
    </div>
    <n-space align="center">
      <n-button secondary :loading="loading" @click="load">{{ loaded ? '重新读取图片' : '逐张核对图片' }}</n-button>
      <n-text depth="3">已单独指定 {{ decisions.size }} 张。单图设置优先，未勾选规格的图片仅保留来源。</n-text>
    </n-space>
    <n-alert v-if="error" type="error">{{ error }}</n-alert>
    <n-alert v-if="stale" type="warning">
      部分图片已更换，请核对后
      <n-button text @click="clearStale">清除失效设置</n-button>
    </n-alert>
    <n-empty v-if="loaded && !photos.length" description="没有可预览的行图" />
    <div v-for="p in cards" :key="p.hash" class="photo">
      <n-image :src="p.src ?? undefined" width="78" height="66" object-fit="contain" />
      <n-text>原表 {{ p.rows.join('、') }} 行</n-text>
      <n-button v-if="!p.choice" size="small" @click="edit(p)">单独指定</n-button>
      <template v-else>
        <n-select
          v-model:value="p.choice.role" :options="roles" style="width: 130px"
          @update:value="(v: string) => { if (p.choice && ['dimension','scene'].includes(v)) p.choice.primary = false }"
        />
        <n-select
          v-if="p.choice.role !== 'style'" v-model:value="p.choice.targets" multiple clearable
          :options="options" style="min-width: 222px" placeholder="仅留来源，不展示"
        />
        <n-checkbox v-model:checked="p.choice.primary" :disabled="['dimension','scene'].includes(p.choice.role)">用作主图</n-checkbox>
        <n-button text @click="remove(p.hash)">恢复行设置</n-button>
      </template>
    </div>
  </div>
</template>

<style scoped>
.editor, .spec { display: grid; gap: 10px; padding: 10px 0; }
.spec { border-bottom: 1px solid var(--rsdp-border); }
.photo { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
</style>
