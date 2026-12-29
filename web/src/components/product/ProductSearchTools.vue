<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useMediaQuery } from '@vueuse/core'
import { NButton, NInput, NSelect, NTag } from 'naive-ui'
import { storeToRefs } from 'pinia'
import { useProductListQueryStore } from '@/stores/productListQuery'
import type { FilterChoices, ProductFilters } from '@/types/productFilters'
import { changeCategory, productFilterTags } from '@/utils/productFilters'
import { getSixDimSchema } from '@/utils/sixDimLabels'
import { useSixDimCatalog } from '@/composables/useSixDimCatalog'
import ProductFilterDrawer from './ProductFilterDrawer.vue'

const props = defineProps<{
  choices: FilterChoices
  canUpdate: boolean
  platformStaff: boolean
  uploading: boolean
  selected: boolean
  recycled: boolean
}>()
const emit = defineEmits<{ search: []; image: [event: Event] }>()
const query = useProductListQueryStore()
const { filters, keyword, imageSearchId, entryBatch } = storeToRefs(query)
const text = ref(keyword.value)
const file = ref<HTMLInputElement>()
const show = ref(false)
const compact = useMediaQuery('(max-width: 430px)')
const shapeCategory = computed(() => {
  const f = filters.value
  return f.productTypeCode || Object.values(f.dims).some(values => values.length) ? f.categoryCode : null
})
const { types, options } = useSixDimCatalog(shapeCategory)
const tags = computed(() => productFilterTags(
  filters.value, props.choices, types.value.map(t => ({ label: t.name, value: t.code })),
  key => ({
    label: getSixDimSchema(filters.value.categoryCode ?? undefined).dims[key]?.label || '维度 ' + key,
    options: options(key)
  }), props.canUpdate
))
const hasTags = computed(() => tags.value.length || imageSearchId.value || entryBatch.value)

watch(keyword, value => { text.value = value })
watch(imageSearchId, value => { if (value) text.value = '' })

function submit() {
  if (props.uploading) return
  keyword.value = text.value.trim()
  if (keyword.value) imageSearchId.value = undefined
  emit('search')
}

function updateText(value: string) {
  text.value = value
  if (!value && keyword.value) submit()
}

function apply(next: ProductFilters) {
  filters.value = next
  submit()
}

function clearFilters() {
  query.clearFilters()
  submit()
}
</script>

<template>
  <div v-if="selected" class="batch-bar">
    <slot />
  </div>
  <div v-else-if="!recycled" class="tools">
    <n-input
      class="product-search" :value="text" :maxlength="300" clearable :disabled="uploading"
      :placeholder="compact ? '搜商品、SPU 或供应商' : '搜索商品名、描述、SPU 或供应商编码'"
      :input-props="{ 'aria-label': '搜索商品名、描述、SPU 或供应商编码' }"
      @update:value="updateText" @keydown.enter="event => { if (!event.isComposing) submit() }"
    >
      <template #prefix>
        <button type="button" class="search-trigger" aria-label="搜索" title="搜索（Enter）" :disabled="uploading" @click="submit">
          <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.5" cy="10.5" r="7.5" /><path d="m16 16 5 5" /></svg>
        </button>
      </template>
      <template #suffix>
        <n-button text class="camera" aria-label="搜图" :loading="uploading" @click="file?.click()">
          <template #icon>
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M3 7h4l2-3h6l2 3h4a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1Z" />
              <circle cx="12" cy="13" r="3.5" />
            </svg>
          </template>
          <span>搜图</span>
        </n-button>
      </template>
    </n-input>
    <input ref="file" type="file" accept="image/jpeg,image/png,image/webp,image/gif,image/bmp" hidden @change="emit('image', $event)">
    <n-select
      class="category" :value="filters.categoryCode" :options="choices.category" placeholder="全部分类"
      clearable filterable :disabled="uploading" @update:value="code => apply(changeCategory(filters, code))"
    />
    <n-button class="filter-action" :disabled="uploading" @click="show = true">
      <template #icon>
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="M3 6h4m4 0h10M3 12h10m4 0h4M3 18h3m4 0h11" />
          <circle cx="9" cy="6" r="2" /><circle cx="15" cy="12" r="2" /><circle cx="8" cy="18" r="2" />
        </svg>
      </template>
      筛选<span v-if="tags.length" class="badge">{{ tags.length }}</span>
    </n-button>
  </div>
  <div v-if="!recycled && hasTags" class="active-filters" aria-label="已应用的筛选条件">
    <n-tag v-if="entryBatch" size="small" :bordered="false" :closable="!uploading" @close="entryBatch = undefined; submit()">
      本次录入 · {{ entryBatch.slice(-8) }}
    </n-tag>
    <n-tag v-if="imageSearchId" size="small" :bordered="false" :closable="!uploading" @close="imageSearchId = undefined; submit()">参考图搜索</n-tag>
    <n-tag
      v-for="tag in tags" :key="tag.key" size="small" :bordered="false" :closable="!uploading"
      @close="apply({ ...filters, ...tag.clear })"
    >
      {{ tag.text }}
    </n-tag>
    <n-button text size="small" :disabled="uploading" @click="clearFilters">清空筛选</n-button>
  </div>
  <ProductFilterDrawer
    v-model:show="show" :applied="filters" :choices="choices" :can-update="canUpdate"
    :platform-staff="platformStaff" @apply="apply"
  />
</template>

<style scoped>
.tools, .batch-bar, .active-filters { display: flex; align-items: center; gap: 10px; }
.tools, .batch-bar { padding: 15px 0; min-height: 66px; }
.batch-bar, .active-filters { flex-wrap: wrap; }
.active-filters { margin: -3px 0 14px; gap: 8px; }
.active-filters :deep(.n-tag) { max-width: 100%; height: auto; min-height: 24px; padding: 3px 8px; }
.active-filters :deep(.n-tag__content) { white-space: normal; overflow-wrap: anywhere; line-height: 1.4; }
.active-filters .n-button { color: var(--rsdp-text-secondary); }
.product-search { flex: 1; min-width: 0; max-width: 580px; }
.product-search :deep(.n-input__placeholder), .category :deep(.n-base-selection-placeholder) { color: var(--rsdp-text-secondary); }
.category { width: 146px; }
.badge { font-size: 12px; margin-left: 6px; font-weight: 600; }
svg { width: 17px; height: 17px; fill: none; stroke: currentColor; stroke-width: 1.7; stroke-linecap: round; stroke-linejoin: round; }
.search-trigger { display: flex; padding: 3px 5px 3px 0; color: var(--rsdp-text-secondary); border: 0; background: transparent; cursor: pointer; }
.search-trigger:hover { color: var(--rsdp-primary); }
.camera { padding-left: 12px; margin-left: 9px; border-left: 1px solid var(--rsdp-border); font-size: 13px; }
@media (max-width: 700px) {
  .tools { flex-wrap: wrap; gap: 8px; }
  .product-search { flex: 1 0 100%; max-width: none; }
  .category { flex: 1; min-width: 0; }
  .batch-bar { gap: 7px; }
}
@media (max-width: 430px) {
  .camera span { display: none; }
  .product-search { font-size: 13px; }
}
</style>
