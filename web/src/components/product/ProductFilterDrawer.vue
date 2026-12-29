<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  NButton, NCheckbox, NCollapse, NCollapseItem, NDatePicker, NDrawer, NDrawerContent,
  NForm, NFormItem, NInput, NInputNumber, NSelect
} from 'naive-ui'
import type { FilterChoices, ProductFilters } from '@/types/productFilters'
import { SIX_DIM_KEYS, useSixDimCatalog } from '@/composables/useSixDimCatalog'
import { matchSixDimOption } from '@/utils/sixDimDictionary'
import { getSixDimSchema } from '@/utils/sixDimLabels'
import { sourceOptions } from '@/utils/catalogSource'
import { aiFilters } from '@/utils/productAi'
import { changeCategory, copyProductFilters, emptyProductFilters } from '@/utils/productFilters'

const props = defineProps<{
  applied: ProductFilters
  choices: FilterChoices
  canUpdate: boolean
  platformStaff: boolean
}>()
const show = defineModel<boolean>('show', { required: true })
const emit = defineEmits<{ apply: [filters: ProductFilters] }>()
const draft = ref(emptyProductFilters())
const category = computed(() => draft.value.categoryCode)
const schema = computed(() => getSixDimSchema(category.value ?? undefined))
const { types, options, loading, typesLoading, error } = useSixDimCatalog(category)
const imageOptions = [{ label: '有主图', value: 'true' }, { label: '无主图', value: 'false' }]
const matchOptions = [{ label: '同维全部满足', value: 'all' }, { label: '同维任一满足', value: 'any' }]
const priceLabel = computed(() => props.platformStaff ? '最低出厂价' : '零售参考价')
const invalidPrice = computed(() => {
  const { priceMin, priceMax } = draft.value
  return priceMin != null && priceMax != null && priceMin > priceMax
})

watch(show, open => {
  if (open) draft.value = copyProductFilters(props.applied)
}, { immediate: true })

function apply() {
  if (invalidPrice.value) return
  draft.value.supplierCode = draft.value.supplierCode.trim()
  draft.value.rspuCode = draft.value.rspuCode.trim()
  emit('apply', draft.value)
  show.value = false
}
</script>

<template>
  <n-drawer v-model:show="show" width="min(440px, 100vw)" placement="right">
    <n-drawer-content title="筛选商品" closable>
      <n-form class="filter-form" label-placement="top" :show-feedback="false">
        <n-collapse accordion default-expanded-names="basic" arrow-placement="right">
          <n-collapse-item title="基本属性" name="basic">
            <div class="fields">
              <n-form-item label="商品分类">
                <n-select
                  :value="draft.categoryCode" :options="choices.category" clearable filterable placeholder="全部分类"
                  @update:value="code => draft = changeCategory(draft, code)"
                />
              </n-form-item>
              <n-form-item label="风格">
                <n-select v-model:value="draft.styleCode" :options="choices.style" clearable filterable placeholder="不限" />
              </n-form-item>
              <n-form-item label="材质">
                <n-select v-model:value="draft.materialTag" :options="choices.material" clearable filterable placeholder="不限" />
              </n-form-item>
              <n-form-item label="场景">
                <n-select v-model:value="draft.sceneCode" :options="choices.scene" clearable filterable placeholder="不限" />
              </n-form-item>
              <n-form-item class="wide" :label="priceLabel + '（元）'">
                <div class="range">
                  <n-input-number v-model:value="draft.priceMin" :min="0" :show-button="false" placeholder="最低价" clearable />
                  <span>至</span>
                  <n-input-number v-model:value="draft.priceMax" :min="0" :show-button="false" placeholder="最高价" clearable />
                </div>
              </n-form-item>
            </div>
          </n-collapse-item>

          <n-collapse-item v-if="category" name="shape" :title="(schema.categoryName || '家具') + ' · 形态特征'">
            <p v-if="error" class="error" role="alert">{{ error }}</p>
            <div class="fields">
              <n-form-item v-if="types.length || typesLoading" class="wide" label="二级产品类型">
                <n-select
                  v-model:value="draft.productTypeCode" :loading="typesLoading"
                  :options="types.map(t => ({ label: t.name, value: t.code, aliases: t.aliases }))"
                  :filter="matchSixDimOption" clearable filterable placeholder="不限"
                />
              </n-form-item>
              <n-form-item v-for="key in SIX_DIM_KEYS" :key="key" :label="schema.dims[key]?.label || '维度 ' + key">
                <n-select
                  v-model:value="draft.dims[key]" :options="options(key)" :filter="matchSixDimOption"
                  :loading="loading" :disabled="loading || !!error" multiple clearable filterable placeholder="不限"
                />
              </n-form-item>
              <n-form-item class="wide" label="六维匹配">
                <n-select v-model:value="draft.sixDimMatch" :options="matchOptions" />
              </n-form-item>
            </div>
          </n-collapse-item>

          <n-collapse-item title="供应商与编码" name="codes">
            <div class="fields">
              <n-form-item label="供应商编码">
                <n-input v-model:value="draft.supplierCode" placeholder="如 A019" clearable @keydown.enter.prevent="apply" />
              </n-form-item>
              <n-form-item label="SPU 编码">
                <n-input v-model:value="draft.rspuCode" placeholder="如 BD-TBD-0050" clearable @keydown.enter.prevent="apply" />
              </n-form-item>
              <n-form-item class="wide" label="产品等级">
                <n-select v-model:value="draft.productLevel" :options="choices.level" clearable placeholder="不限" />
              </n-form-item>
            </div>
          </n-collapse-item>

          <n-collapse-item :title="canUpdate ? 'AI 识别与主图' : '主图与归类'" name="assets">
            <div class="fields">
              <n-form-item v-if="canUpdate" label="AI 识别状态">
                <n-select v-model:value="draft.aiStatus" :options="aiFilters" clearable placeholder="不限" />
              </n-form-item>
              <n-form-item label="主图">
                <n-select v-model:value="draft.hasPrimaryImage" :options="imageOptions" clearable placeholder="不限" />
              </n-form-item>
              <n-checkbox v-model:checked="draft.pendingClassification" class="wide">仅看未发码或有疑似同款的商品</n-checkbox>
            </div>
          </n-collapse-item>

          <n-collapse-item title="录入信息" name="source">
            <div class="fields">
              <n-form-item class="wide" label="录入来源">
                <n-select v-model:value="draft.sourceChannel" :options="sourceOptions" clearable placeholder="全部来源" />
              </n-form-item>
              <n-form-item class="wide" label="创建时间">
                <n-date-picker v-model:value="draft.createdRange" type="daterange" clearable style="width:100%" />
              </n-form-item>
            </div>
          </n-collapse-item>
        </n-collapse>
      </n-form>
      <template #footer>
        <div class="footer">
          <p v-if="invalidPrice" role="alert" class="error">最低价不能高于最高价</p>
          <n-button @click="draft = emptyProductFilters()">重置筛选</n-button>
          <n-button type="primary" :disabled="invalidPrice" @click="apply">应用筛选</n-button>
        </div>
      </template>
    </n-drawer-content>
  </n-drawer>
</template>

<style scoped>
.fields, .footer, .range { display: grid; gap: 14px 12px; width: 100%; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.filter-form :deep(.n-form-item-label) { font-size: 13px; color: var(--rsdp-text-secondary); }
.filter-form :deep(.n-collapse-item__header-main) { justify-content: space-between; font-weight: 600; }
.filter-form :deep(.n-base-selection-tags) { max-width: 100%; }
.fields { padding: 2px 0 4px; }
.range { grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr); align-items: center; color: var(--rsdp-text-secondary); }
.footer { grid-template-columns: auto 1fr; gap: 10px; }
.wide, .error { grid-column: 1 / -1; }
.error { color: var(--rsdp-error); margin: 0; font-size: 13px; }
@media (max-width: 390px) {
  .fields { grid-template-columns: minmax(0, 1fr); }
}
</style>
