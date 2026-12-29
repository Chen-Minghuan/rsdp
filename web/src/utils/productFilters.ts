import dayjs from 'dayjs'
import type { ProductListParams } from '@/types/product'
import type { DimensionKey, FilterChoices, FilterOption, ProductFilters } from '@/types/productFilters'
import { sourceOptions } from './catalogSource'
import { aiFilters } from './productAi'
import { toTriBool } from './productList'

function emptyShape(): Pick<ProductFilters, 'dims' | 'productTypeCode' | 'sixDimMatch'> {
  return {
    productTypeCode: null, sixDimMatch: 'all',
    dims: { A: [], B: [], C: [], D: [], E: [], F: [] }
  }
}

export function emptyProductFilters(): ProductFilters {
  return {
    categoryCode: null, productLevel: null, styleCode: null, sceneCode: null, materialTag: null,
    supplierCode: '', rspuCode: '', priceMin: null, priceMax: null, hasPrimaryImage: null,
    aiStatus: null, pendingClassification: false, sourceChannel: null, createdRange: null,
    ...emptyShape()
  }
}

/** 标签移除后，已应用条件可能含嵌套的 Vue 代理。逐项复制可编辑的数组，避免草稿污染列表。 */
export function copyProductFilters(filters: ProductFilters): ProductFilters {
  const dims = { ...filters.dims }
  for (const key of Object.keys(dims) as DimensionKey[]) dims[key] = [...dims[key]]
  return { ...filters, dims, createdRange: filters.createdRange ? [...filters.createdRange] : null }
}

/** 切换分类时清除旧分类的类型和特征。整体应用草稿时保留新分类下刚选的值。 */
export function changeCategory(filters: ProductFilters, categoryCode: string | null): ProductFilters {
  return filters.categoryCode === categoryCode ? filters : { ...filters, categoryCode, ...emptyShape() }
}

export function productFilterParams(f: ProductFilters, canUpdate: boolean): ProductListParams {
  const { A, B, C, D, E, F } = f.dims
  return {
    categoryCode: f.categoryCode || undefined,
    productLevel: f.productLevel || undefined,
    positioningLabel: f.styleCode || undefined,
    sceneCode: f.sceneCode || undefined,
    materialTag: f.materialTag || undefined,
    supplierCode: f.supplierCode.trim() || undefined,
    rspuCode: f.rspuCode.trim() || undefined,
    priceMin: f.priceMin ?? undefined,
    priceMax: f.priceMax ?? undefined,
    hasPrimaryImage: toTriBool(f.hasPrimaryImage),
    aiStatus: canUpdate ? f.aiStatus || undefined : undefined,
    pendingClassification: f.pendingClassification || undefined,
    sourceChannel: f.sourceChannel || undefined,
    createdFrom: f.createdRange ? dayjs(f.createdRange[0]).format('YYYY-MM-DD') : undefined,
    createdTo: f.createdRange ? dayjs(f.createdRange[1]).format('YYYY-MM-DD') : undefined,
    productTypeCode: f.productTypeCode || undefined,
    dimA: A.join(',') || undefined, dimB: B.join(',') || undefined, dimC: C.join(',') || undefined,
    dimD: D.join(',') || undefined, dimE: E.join(',') || undefined, dimF: F.join(',') || undefined,
    sixDimMatch: f.sixDimMatch
  }
}

export function productFilterTags(
  f: ProductFilters, choices: FilterChoices, types: FilterOption[],
  dimension: (key: DimensionKey) => { label: string; options: FilterOption[] },
  canUpdate: boolean
) {
  const tags: { key: string; text: string; clear: Partial<ProductFilters> }[] = []
  function name(options: FilterOption[], code: string) {
    return options.find(o => o.value === code)?.label ?? code
  }
  function add(key: keyof ProductFilters, label: string, options: FilterOption[] = []) {
    const value = f[key]
    if (typeof value !== 'string' || !value.trim()) return
    tags.push({
      key, text: label + ' · ' + name(options, value),
      clear: key === 'categoryCode' ? { categoryCode: null, ...emptyShape() }
        : { [key]: key === 'supplierCode' || key === 'rspuCode' ? '' : null }
    })
  }
  add('categoryCode', '分类', choices.category)
  add('productTypeCode', '类型', types)
  add('styleCode', '风格', choices.style)
  add('materialTag', '材质', choices.material)
  add('sceneCode', '场景', choices.scene)
  add('productLevel', '等级', choices.level)
  add('supplierCode', '供应商')
  add('rspuCode', 'SPU')
  if (canUpdate) add('aiStatus', 'AI', aiFilters)
  add('sourceChannel', '来源', sourceOptions)
  if (f.hasPrimaryImage) tags.push({
    key: 'image', text: f.hasPrimaryImage === 'true' ? '有主图' : '无主图', clear: { hasPrimaryImage: null }
  })
  if (f.pendingClassification) tags.push({
    key: 'pending', text: '待归类', clear: { pendingClassification: false }
  })
  if (f.priceMin != null || f.priceMax != null) {
    const range = f.priceMin == null ? '≤ ¥' + f.priceMax : f.priceMax == null
      ? '≥ ¥' + f.priceMin : '¥' + f.priceMin + ' – ' + f.priceMax
    tags.push({ key: 'price', text: '价格 · ' + range, clear: { priceMin: null, priceMax: null } })
  }
  if (f.createdRange) tags.push({
    key: 'created', text: '创建 · ' + f.createdRange.map(t => dayjs(t).format('YYYY-MM-DD')).join(' 至 '),
    clear: { createdRange: null }
  })
  for (const key of Object.keys(f.dims) as DimensionKey[]) {
    const values = f.dims[key]
    if (!values.length) continue
    const { label, options } = dimension(key)
    const text = values.map(v => name(options, v)).join(f.sixDimMatch === 'all' ? ' 且 ' : ' 或 ')
    tags.push({ key, text: label + ' · ' + text, clear: { dims: { ...f.dims, [key]: [] } } })
  }
  return tags
}
