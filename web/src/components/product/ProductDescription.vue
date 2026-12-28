<script setup lang="ts">
import { computed } from 'vue'
import type { RspuVariant } from '@/types/variant'
import type { ProductDetail, OcrResult } from '@/types/product'
import { toKeyValuePairs, toRawText, safeParseJson, formatDimensions } from '@/utils/jsonDisplay'

const props = defineProps<{ detail: ProductDetail; variants?: RspuVariant[] }>()
const sizes = computed(() => [...new Set((props.variants ?? []).filter(v => v.dimensions).map(v => formatDimensions(v.dimensions)))])
const rspu = computed(() => props.detail.rspu)
const materialText = computed(() => {
  if (rspu.value.materialTags?.length && rspu.value.fabricTags?.length) return ''
  for (const rec of props.detail.recognitions ?? []) {
    const ocr = safeParseJson(rec.parsedOcr) as OcrResult | undefined
    if (ocr?.materialDescription?.trim()) return ocr.materialDescription.trim()
  }
  return ''
})

const labels: Record<string, string> = {
  dimensions: '原表规格', width: '宽度', depth: '深度', height: '高度', weight: '重量',
  size: '规格', material: '材质', color: '颜色', brand: '品牌', model: '型号', unit: '单位'
}
const specs = computed(() => toKeyValuePairs(rspu.value.keySpecs)?.map(({ key, value }) => ({
  key, name: labels[key] || key,
  value: key === 'dimensions' ? formatDimensions(value).replace(/(\d)\s*[*xX]\s*(?=\d)/g, '$1 × ') : value
})))
const raw = computed(() => {
  const text = toRawText(rspu.value.keySpecs)
  return ['{}', '[]'].includes(text) ? '' : text
})
// 导入的编号段落常用连续空格分隔，只在显示时整理。
const description = computed(() => rspu.value.description?.trim()
  .replace(/[ \t]{2,}(?=\d{1,2}[,，、.])/g, '\n').replace(/^(\d{1,2})[,，、]+/gm, '$1、'))
</script>

<template>
  <section v-if="description || materialText || specs || raw || sizes.length" class="description">
    <div v-if="specs || raw || sizes.length" class="specs">
      <h2>关键规格</h2>
      <dl v-if="sizes.length"><div><dt>变体尺寸</dt><dd>{{ sizes.join('、') }}</dd></div></dl>
      <dl v-if="specs">
        <div v-for="spec in specs" :key="spec.key"><dt>{{ spec.name }}</dt><dd>{{ spec.value }}</dd></div>
      </dl>
      <p v-else>{{ raw }}</p>
    </div>
    <div v-if="description || materialText" class="copy">
      <h2>产品说明</h2>
      <p v-if="description">{{ description }}</p>
      <p v-if="materialText" class="ocr">材质识别原文 · {{ materialText }}</p>
    </div>
  </section>
</template>

<style scoped>
.description { display: flex; gap: 22px 40px; flex-wrap: wrap; margin-top: 26px; border-top: 1px solid var(--rsdp-border); padding-top: 20px; }
.specs { flex: 1 1 240px; }
.copy { flex: 3 1 510px; }
h2 { margin: 0 0 10px; font-size: 16px; }
dl, dd, p { margin: 0; }
dl div { display: flex; gap: 16px; margin-bottom: 6px; }
dt, .ocr { color: var(--rsdp-text-secondary); }
p { white-space: pre-line; line-height: 1.9; color: #48504d; }
</style>
