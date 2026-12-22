import type { OcrResult, ProductDetail, ProductUpdateRequest } from '@/types/product'
import type { RspuVariant } from '@/types/variant'
import { SIX_DIM_KEYS } from '@/composables/useSixDimCatalog'
import { formatDimensions } from './jsonDisplay'
import { sameSixDimValues, sixDimValues } from './sixDimLabels'

type Master = ProductDetail['rspu']
type ReviewFields = Pick<Master, 'productName' | 'productTypeCode' | 'sixDimTags' | 'updatedAt'>

export type DimensionCertainty = 'clear' | 'inferred' | 'unknown'
export type ReviewCertainty = Partial<Record<string, DimensionCertainty>>

/** 等级只对应任务建议，不用整图置信度或人工修订后的主档推断旧任务。 */
export function reviewCertainty(result?: Record<string, unknown>): ReviewCertainty {
  const levels = result?.sixDimCertainty
  if (!levels || typeof levels !== 'object' || !result?.sixDimSuggestions) return {}
  const tags = reviewTags(result.sixDimSuggestions)
  const out: ReviewCertainty = {}
  for (const key of SIX_DIM_KEYS) {
    const level = (levels as Record<string, unknown>)[key]
    if (tags[key].length && (level === 'clear' || level === 'inferred')) out[key] = level
    if (!tags[key].length && level === 'unknown') out[key] = level
  }
  return out
}

export function reviewTags(source: unknown): Record<string, string[]> {
  const tags = (source ?? {}) as Record<string, unknown>
  return Object.fromEntries(SIX_DIM_KEYS.map(key => {
    const value = tags[key]
    const values = typeof value === 'string' || Array.isArray(value) ? sixDimValues(value) : []
    return [key, values.filter(item => typeof item === 'string' && item.trim())]
  }))
}

/** 旧任务未标明依据的候选只供追溯，不预填。 */
export function reviewSuggestions(result?: { sixDimSuggestions?: unknown; sixDimCertainty?: unknown }) {
  const tags = reviewTags(result?.sixDimSuggestions)
  const levels = result?.sixDimCertainty as Record<string, unknown> | undefined
  for (const key of SIX_DIM_KEYS) {
    if (levels?.[key] !== 'clear' && levels?.[key] !== 'inferred') tags[key] = []
  }
  return tags
}

export function reviewDraft(master: ReviewFields, recommendation?: Record<string, unknown>) {
  const tags = reviewTags(master.sixDimTags)
  const suggestions = reviewSuggestions(recommendation)
  for (const key of SIX_DIM_KEYS) {
    if (!tags[key].length) tags[key] = suggestions[key]
  }
  const type = recommendation?.suggestedType
  return {
    productName: master.productName ?? '',
    productTypeCode: master.productTypeCode || (typeof type === 'string' ? type : ''),
    tags
  }
}

/** 只提交人工变更。空数组表示主动清空，核对无修改时不写人工保护标记。 */
export function reviewChanges(master: ReviewFields, draft: ReturnType<typeof reviewDraft>): ProductUpdateRequest | null {
  const initial = reviewDraft(master)
  const changes: ProductUpdateRequest = {}
  if (initial.productName.trim() !== draft.productName.trim()) changes.productName = draft.productName.trim()
  if (initial.productTypeCode !== draft.productTypeCode) changes.productTypeCode = draft.productTypeCode
  const keys = SIX_DIM_KEYS.filter(key => !sameSixDimValues(initial.tags[key], draft.tags[key]))
  if (keys.length) changes.sixDimTagChanges = Object.fromEntries(keys.map(key => [key, draft.tags[key]]))
  return Object.keys(changes).length ? { ...changes, expectedUpdatedAt: master.updatedAt } : null
}

function sizeLabel(value: unknown): string {
  if (typeof value === 'string' && value.trim() && !value.trim().startsWith('{')) return value.trim()
  if (!value || typeof value !== 'object' && typeof value !== 'string') return ''
  const formatted = formatDimensions(typeof value === 'string' ? value : JSON.stringify(value))
  return formatted === '-' || formatted.startsWith('{') ? '' : formatted
}

function comparableSize(value: string) {
  return value.toLowerCase().replace(/\s/g, '').replace(/(?:mm|毫米)$/, '').replace(/[x*]/g, '×')
    .replace(/[~～至]/g, '-').replace(/[φø]/g, 'Φ')
}

/** 比较资料差异，不根据 OCR 覆写尺寸，也不在多变体中猜测图片归属。 */
export function reviewSizes(variants: RspuVariant[], linkedId: string | undefined, masterSize: unknown, ocr?: OcrResult) {
  const active = variants.filter(row => row.status === 'active')
  const row = linkedId ? active.find(item => item.variantId === linkedId) : active.length === 1 ? active[0] : undefined
  const variant = row?.sizeText?.trim() || sizeLabel(row?.dimensions)
  const master = sizeLabel(masterSize)
  const detected = ocr?.dimensionText?.trim() || sizeLabel(ocr?.dimensions)
  const warnings: string[] = []
  if (linkedId && !row) warnings.push('主图关联的变体已不可用，请核对图片归属。')
  if (!linkedId && active.length > 1) warnings.push('有多个在用变体，主图未指定规格。')
  if (row && !variant) warnings.push('当前变体缺少成品尺寸。')
  if (!row && !master && !active.length && !linkedId) warnings.push('缺少成品尺寸，无法判断商品占地。')
  if (variant && master && comparableSize(variant) !== comparableSize(master)) {
    warnings.push('变体尺寸与主档规格表述不同。')
  }
  const reference = linkedId ? variant : master || variant
  if (detected && reference && comparableSize(detected) !== comparableSize(reference)) {
    warnings.push('图片尺寸文字与已存规格不同，请核对单位、可调范围和商品主体。')
  }
  return { variant, master, detected, warnings }
}
