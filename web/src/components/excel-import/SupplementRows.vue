<script setup lang="ts">
import { computed, h } from 'vue'
import { NButton, NCheckbox, NImage, NSelect, type SelectOption } from 'naive-ui'
import type { SupplementPhoto, SupplementTarget } from '@/types/entryTask'
import { SUPPLEMENT_ROLES } from '@/utils/constants'
import { coverUrl } from './supplementSources'

const props = defineProps<{
  rows: SupplementPhoto[]
  targets: Map<string, SupplementTarget>
  related: Map<number, string>
  busy: boolean
}>()
defineEmits<{ assign: [row: SupplementPhoto, value: string | null]; remove: [row: SupplementPhoto] }>()
function label(t: SupplementTarget) {
  return [...t.models.filter(m => !t.name.includes(m)), t.name || t.code].join(' · ')
}
const options = computed(() => [...props.targets.values()].map(t => ({
  value: t.target, label: label(t), code: t.code, image: t.imageId,
})))
function filter(pattern: string, option: SelectOption) {
  return (option.label + ' ' + option.code).toLowerCase().includes(pattern.trim().toLowerCase())
}
function renderLabel(option: SelectOption, selected: boolean) {
  const name = String(option.label || '')
  if (selected) return name
  const src = String(option.image || '')
  return h('div', { style: 'display:flex;align-items:center;gap:8px;min-width:0' }, [
    src ? h('img', { src: coverUrl(src), width: 30, height: 30, alt: '', style: 'object-fit:contain' }) : null,
    h('span', { title: name, style: 'flex:1;overflow:hidden;text-overflow:ellipsis' }, name),
    h('small', { style: 'color:var(--rsdp-text-secondary)' }, String(option.code || '')),
  ])
}
function product(row: SupplementPhoto) {
  return row.target ? props.targets.get(row.target) : undefined
}
function image(id?: string) {
  const cover = id && props.targets.get(id)?.imageId
  return cover ? coverUrl(cover) : undefined
}
function suggestions(row: SupplementPhoto) {
  const linked = props.related.get(row.key)
  const ids = new Set([...(linked ? [linked] : []), ...(row.suggestions ?? [])])
  return [...ids].slice(0, 3).flatMap(id => {
    const item = props.targets.get(id)
    return item ? [item] : []
  })
}
</script>

<template>
  <div v-for="row in rows" :key="row.key" class="pair">
    <div class="source">
      <n-checkbox
        v-model:checked="row.checked" :aria-label="'添加 ' + row.title"
        :disabled="busy || !!row.result || !product(row)"
      />
      <n-image :src="row.src" :preview-src="row.original" :width="76" :height="76" object-fit="contain" :alt="row.title" />
      <div class="caption">
        <div :title="row.title">{{ row.title }}</div>
        <small v-if="row.error" class="error">{{ row.error }}</small>
        <small v-else-if="row.result === 'saved'" class="matched">已添加</small>
        <small v-else-if="row.result === 'duplicate'">已有此图，已跳过</small>
        <small v-else-if="related.has(row.key)" class="pending">
          与{{ 'pdfTask' in row.source ? '已上传图片' : '画册图片' }}相似，点击候选配对
        </small>
        <small v-else :class="row.target ? 'matched' : 'pending'">{{ row.reason }}</small>
      </div>
    </div>
    <span class="arrow" aria-hidden="true">→</span>
    <div class="product">
      <n-image v-if="image(row.target)" :src="image(row.target)" :width="68" :height="68" object-fit="contain" alt="商品主图" />
      <div v-else class="empty">{{ product(row) ? '无主图' : '待配对' }}</div>
      <div class="pick">
        <n-select
          filterable clearable :options="options" :value="row.target || null" :filter="filter"
          :render-label="renderLabel" :disabled="busy || row.result === 'saved'"
          placeholder="搜索型号、商品名或编码" :aria-label="row.title + ' 对应商品'"
          @update:value="v => $emit('assign', row, v)"
        />
        <small v-if="product(row)">{{ product(row)?.code }}</small>
        <div v-else-if="suggestions(row).length" class="suggestions">
          <button
            v-for="item in suggestions(row)" :key="item.target" type="button" :title="label(item)" :disabled="busy"
            :aria-label="'配对到 ' + label(item)" @click="$emit('assign', row, item.target)"
          >
            <img v-if="image(item.target)" :src="image(item.target)" alt="">
            <span>{{ item.models[0] || item.name || item.code }}</span>
          </button>
        </div>
      </div>
    </div>
    <div class="actions">
      <n-select
        v-model:value="row.role" :aria-label="row.title + ' 图片用途'" :options="SUPPLEMENT_ROLES"
        :disabled="busy || !!row.result"
      />
      <n-button v-if="!row.result" text size="small" :disabled="busy" @click="$emit('remove', row)">移除</n-button>
    </div>
  </div>
</template>

<style scoped>
.pair, .source, .product, .actions, .suggestions, .suggestions button { display: flex; align-items: center; gap: 12px; min-width: 0; }
.pair { border-top: 1px solid var(--rsdp-border); padding: 13px 0; }
.source { flex: 1; }
.caption, .pick { min-width: 0; overflow-wrap: anywhere; }
.caption > div { line-height: 1.45; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden; }
small { display: block; margin-top: 4px; font-size: 12px; color: var(--rsdp-text-secondary); }
.matched { color: var(--rsdp-success); }
.pending { color: var(--rsdp-warning); }
.error { color: var(--rsdp-error); }
.arrow { color: var(--rsdp-text-secondary); font-size: 19px; }
.product { flex: 1.22; }
.empty, .pair :deep(.n-image) { flex-shrink: 0; border-radius: 6px; background: var(--rsdp-bg); }
.empty { display: grid; place-items: center; font-size: 12px; width: 68px; height: 68px; color: var(--rsdp-text-secondary); }
.pick { flex: 1; }
.actions { flex-basis: 148px; }
.actions .n-select { width: 106px; }
.actions .n-button { color: var(--rsdp-text-secondary); }
.suggestions { gap: 5px; margin-top: 6px; flex-wrap: wrap; }
.suggestions button { padding: 3px; gap: 4px; border-radius: 5px; cursor: pointer; font: inherit; font-size: 12px; background: white; border: 1px solid var(--rsdp-border); }
.suggestions button:hover { border-color: var(--rsdp-text); }
.suggestions img { width: 38px; height: 38px; object-fit: contain; }
.suggestions span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 60px; }
@media (max-width: 860px) {
  .pair { display: grid; grid-template-columns: minmax(0,1fr) auto; gap: 8px; }
  .source { grid-column: 1 / -1; }
  .product { padding-left: 28px; }
  .arrow { display: none; }
}
@media (max-width: 600px) {
  .pair { grid-template-columns: minmax(0,1fr); }
  .actions { justify-content: space-between; padding-left: 108px; }
}
</style>
