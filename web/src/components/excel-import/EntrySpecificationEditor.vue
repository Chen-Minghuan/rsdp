<script setup lang="ts">
import { computed, ref } from 'vue'
import { getExcelAiPreviewRowImages } from '@/api/product'
import { useEntryTask } from '@/stores/entryTask'
import type { EntryPicture, EntrySpec } from '@/types/entryTask'

const props = defineProps<{ rows: number[] }>()
const entry = useEntryTask()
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
    <n-text depth="3">仅可组合本款同厂的模块。整套有独立报价时按套计价，无独立报价时保留模块和数量。</n-text>
    <div v-for="row in rows" :key="row" class="spec">
      <n-space align="center">
        <strong>第 {{ row }} 行</strong>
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
          multiple clearable :options="modules" :value="entry.specs[row].components?.map(c => c.row) ?? []"
          style="min-width: 265px" placeholder="勾选组成模块，可只报整套价" @update:value="(v: number[]) => choose(row, v)"
        />
        <n-space v-for="part in entry.specs[row].components" :key="part.row" align="center">
          第 {{ part.row }} 行 ×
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
