<script setup lang="ts">
import { computed, ref } from 'vue'
import type { ProductDetail } from '@/types/product'
import type { ProductAiRow } from '@/types/productAi'
import { currentTagAdvice } from '@/utils/productAi'
import type { DictItem } from '@/types/dict'
import { getSixDimSchema, sixDimValues } from '@/utils/sixDimLabels'
import { SIX_DIM_KEYS, useSixDimCatalog } from '@/composables/useSixDimCatalog'
import { categoryPathText, colorSwatch, dictLabel, dimensionLabel, productTypeLabel } from '@/utils/productDetail'
import { materialChoices, productMaterials } from '@/utils/productMaterials'
import { entryTermHint, entryTypeHint } from '@/utils/sixDimGuidance'
import { needsArmCheck } from '@/utils/seatEvidence'
import SeatSideReview from './SeatSideReview.vue'

const props = defineProps<{
  detail: ProductDetail
  advice?: ProductAiRow
  canEdit?: boolean
  styleOptions: DictItem[]
  materialOptions: DictItem[]
  fabricOptions: DictItem[]
  sceneOptions: DictItem[]
  colorOptions: DictItem[]
  priceBandOptions: DictItem[]
}>()
const emit = defineEmits<{ saved: [] }>()

const rspu = computed(() => props.detail.rspu)
const category = computed(() => rspu.value.categoryCode)
const type = computed(() => rspu.value.productTypeCode)
const schema = computed(() => getSixDimSchema(category.value))
const { types, profiles, dicts, error, typesLoading, scopedOptions } = useSixDimCatalog(category, type)
const selectedType = computed(() => types.value.find(item => item.code === type.value))
const categoryName = computed(() => {
  const name = schema.value.categoryName
  if (name && name !== category.value && schema.value.categoryCode === category.value) return name
  return categoryPathText(rspu.value.categoryPath).split(' / ').at(-1) || category.value || '未设置'
})
const swatch = computed(() => colorSwatch(rspu.value.colorPrimaryHsv))
const facts = computed(() => {
  const r = rspu.value
  const styles = props.detail.styleCodes?.length ? props.detail.styleCodes : [r.positioningLabel]
  const names = (items: DictItem[], codes?: string[]) =>
    codes?.filter(Boolean).map(code => dictLabel(items, code)).join('、')
  const material = productMaterials(r.materialTags, materialChoices(props.materialOptions), r.description)
  const materialName = names(props.materialOptions, material.codes)
  const styleText = styles.filter(Boolean).map((code, index) =>
    dictLabel(props.styleOptions, code) + (!index && styles.length > 1 ? '（主）' : '')
  ).join('、')
  return [
    { label: '风格定位', value: styleText || '未设置' },
    { label: '适用场景', value: names(props.sceneOptions, r.sceneTags) || '未设置' },
    { label: '产品材质', value: materialName || '未设置' },
    { label: '材质原文', value: material.source },
    { label: '面料', value: names(props.fabricOptions, r.fabricTags) || '未设置' },
    { label: '主色', value: dictLabel(props.colorOptions, r.colorPrimaryName) || (swatch.value ? '未命名' : ''), color: swatch.value },
    { label: '辅色', value: dictLabel(props.colorOptions, r.colorSecondary) },
    { label: '参考价格带', value: dictLabel(props.priceBandOptions, r.referencePriceBand) },
    { label: '质保期限', value: r.warrantyYears != null ? r.warrantyYears + ' 年' : '' }
  ].filter(row => row.value)
})

const expanded = ref(false)
const notes = computed(() => [...new Set(profiles.value.map(p => p.layoutNote).filter(Boolean))])
const dimensions = computed(() => {
  const dictionaries = { ...dicts.value, material: props.materialOptions, fabric: props.fabricOptions }
  const hint = entryTypeHint(type.value, profiles.value)
  const advice = props.canEdit && currentTagAdvice(props.advice, props.detail)
  return SIX_DIM_KEYS.map(key => {
    const values = sixDimValues(rspu.value.sixDimTags?.[key])
    const alternatives = advice ? advice.alternatives?.[key] ?? [] : []
    const descriptions = profiles.value.map(p => p.dims[key]?.description).filter(Boolean)
    const terms = values.map(value => {
      const [source, code] = key === 'E' ? value.split(':') : [key, value]
      const item = dicts.value[source]?.find(d => d.dictCode === code)
      const help = item && entryTermHint(source + ':' + code, item)
      return help ? item.dictName + ' · ' + help : ''
    })
    return {
      key,
      label: schema.value.dims[key]?.label || '维度 ' + key,
      value: values.map(value => dimensionLabel(key, value, dictionaries)).join('、'),
      inferred: advice && advice.automaticDimensions?.includes(key) && advice.inferredDimensions?.includes(key),
      alternatives: alternatives.filter(code => !values.includes(code) && scopedOptions(key).some(o => o.value === code))
        .map(code => dimensionLabel(key, code, dictionaries)).join('、'),
      help: [...new Set([
        ...(descriptions.length ? descriptions : [schema.value.dims[key]?.description]),
        hint?.dim === key ? hint.hint : '', ...terms
      ].filter(Boolean))]
    }
  })
})
</script>

<template>
  <dl class="facts">
    <div><dt>一级品类</dt><dd>{{ categoryName }}</dd></div>
    <div><dt>二级品类</dt><dd class="type" :title="type">{{ typesLoading && type ? '加载中…' : productTypeLabel(type, types) }}</dd></div>
    <div v-for="row in facts" :key="row.label">
      <dt>{{ row.label }}</dt>
      <dd><i v-if="row.color" :style="{ backgroundColor: row.color }" />{{ row.value }}</dd>
    </div>
  </dl>
  <div class="dim-title">
    <h2>六维特征</h2>
    <button type="button" :aria-expanded="expanded" @click="expanded = !expanded">
      {{ expanded ? '收起释义' : '字典释义' }} <span aria-hidden="true">{{ expanded ? '−' : '＋' }}</span>
    </button>
  </div>
  <dl class="dimensions">
    <div v-for="dim in dimensions" :key="dim.key">
      <dt><b>{{ dim.key }}</b>{{ dim.label }}</dt>
      <dd :class="{ missing: !dim.value }">
        {{ dim.value || '未标注' }}
        <span v-if="dim.inferred" class="inferred">推测</span>
        <small v-if="dim.alternatives">备选 · {{ dim.alternatives }}</small>
      </dd>
    </div>
  </dl>
  <SeatSideReview
    v-if="canEdit && category === 'FS' && type === 'ARMCHAIR' && needsArmCheck(rspu.sixDimTags?.C)"
    :master="rspu" :dining="types.some(t => t.code === 'DINING_CHAIR') && dicts.C?.some(d => d.dictCode === 'FS-无扶手' && d.status !== 'disabled')"
    @saved="emit('saved')"
  />
  <p v-if="error" role="alert">部分字典加载失败，已保留原始编码。{{ error }}</p>
  <div v-if="expanded" class="definitions">
    <p v-if="selectedType?.aliases?.length">类型别名 · {{ selectedType.aliases.join('、') }}</p>
    <p v-for="note in notes" :key="note">核对提示 · {{ note }}</p>
    <div v-for="dim in dimensions" :key="dim.key">
      <strong>{{ dim.key }} · {{ dim.label }}</strong>
      <p v-for="line in dim.help" :key="line">{{ line }}</p>
    </div>
  </div>
</template>

<style scoped>
dl { display: grid; margin: 0; gap: 12px 22px; }
dt { color: #66706d; font-size: 13px; }
dd { margin: 0; line-height: 1.6; text-wrap: pretty; }
.facts { grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr); }
.facts > div { display: flex; gap: 10px; align-items: baseline; overflow-wrap: anywhere; }
.facts dt { flex: 0 0 68px; }
.facts dd { white-space: pre-wrap; }
.type { font-weight: 600; color: #365f51; }
i { display: inline-block; width: 13px; height: 13px; border-radius: 4px; box-shadow: inset 0 0 0 1px #0002; margin-right: 7px; vertical-align: -1px; }
.dim-title { border-top: 1px solid var(--rsdp-border); margin: 20px 0 14px; padding-top: 16px; display: flex; justify-content: space-between; align-items: center; }
h2 { margin: 0; font-size: 16px; }
button { border: none; cursor: pointer; background: none; color: #416656; padding: 3px; font: inherit; font-size: 13px; }
button:hover { text-decoration: underline; }
.dimensions { grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px 18px; }
.dimensions dt { display: flex; align-items: center; gap: 7px; margin-bottom: 4px; }
.dimensions small { display: block; margin-top: 3px; color: var(--rsdp-text-secondary); font-size: 12px; overflow-wrap: anywhere; }
.inferred { display: inline-block; margin-left: 4px; color: #76552c; background: #faf3e8; border-radius: 4px; font-size: 12px; padding: 0 5px; }
b { text-align: center; width: 19px; font: 600 12px/19px var(--rsdp-font-mono); background: #eaf1ec; color: #426353; border-radius: 5px; }
.missing { color: var(--rsdp-text-secondary); }
.definitions { padding: 16px; margin-top: 16px; background: var(--rsdp-serve-bg); border-radius: 8px; font-size: 13px; line-height: 1.7; }
.definitions div { margin-top: 10px; }
.definitions p { margin: 2px 0; color: #525c58; }
@media (max-width: 1100px) {
  .facts { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .facts > div { display: block; }
  .dimensions { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
