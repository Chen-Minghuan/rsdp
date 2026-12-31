import dayjs from 'dayjs'
import type { DictItem, ProductTypeOption } from '@/types/dict'
import type { ProductDetail } from '@/types/product'
import { safeParseJson } from './jsonDisplay'

export function categoryPathText(raw?: string) {
  const path = safeParseJson(raw)
  return Array.isArray(path) ? path.filter(Boolean).join(' / ') : raw?.trim() || ''
}

export function productTypeLabel(code: string | undefined, types: ProductTypeOption[]) {
  if (!code) return '未设置'
  return types.find(item => item.code === code)?.name || code
}

export function dictLabel(options: DictItem[] | undefined, code?: string, fallback?: string) {
  return options?.find(item => item.dictCode === code)?.dictName || fallback || code || ''
}

export function dimensionLabel(key: string, value: string, dicts: Record<string, DictItem[]>) {
  if (key !== 'E') return dictLabel(dicts[key], value)
  const source = value.startsWith('material:') ? 'material' : value.startsWith('fabric:') ? 'fabric' : ''
  if (!source) return value
  return dictLabel(dicts[source], value.slice(source.length + 1)) + (source === 'material' ? ' · 材质' : ' · 面料')
}

export function displayTime(value?: string) {
  return value && dayjs(value).isValid() ? dayjs(value).format('YYYY-MM-DD HH:mm:ss') : value
}

const money = new Intl.NumberFormat('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
export function priceText(value?: number | null) {
  return value == null ? '—' : '¥' + money.format(value)
}

/** 同一规格可有多种用途。仅在图片没有正式绑定时回退旧的单规格字段。 */
export function imageVariantIds(image: ProductDetail['images'][number], bindings: ProductDetail['imageBindings']) {
  const links = bindings?.filter(link => link.imageId === image.imageId)
  if (!links?.length) return image.variantId ? [image.variantId] : []
  return [...new Set(links.flatMap(link => link.variantId ? [link.variantId] : []))]
}

export function imageRemovalNote(detail: Pick<ProductDetail, 'images' | 'imageBindings'>, index: number) {
  const image = detail.images[index]
  const variants = imageVariantIds(image, detail.imageBindings)
  let text = `删除第 ${index + 1} 张${image.primary ? '主图' : '图片'}？`
  if (variants.length) text += `此图将从 ${variants.length} 个规格中移除。`
  if (detail.images.length === 1) text += '删除后商品将没有图片。'
  else if (image.primary) text += '系统会从剩余图片中另选主图，如无合适图片则留空。'
  return text
}

/** HSV 转 HSL，兼容饱和度和明度同时按比例或百分数存储。 */
export function colorSwatch(hsv?: number[]) {
  if (!Array.isArray(hsv) || hsv.length < 3 || !hsv.every(Number.isFinite)) return
  const [h, sat, val] = hsv
  const scale = sat <= 1 && val <= 1 ? 1 : 100
  const v = val / scale
  const l = v * (1 - sat / scale / 2)
  const s = l > 0 && l < 1 ? (v - l) / Math.min(l, 1 - l) : 0
  return `hsl(${h} ${s * 100}% ${l * 100}%)`
}
