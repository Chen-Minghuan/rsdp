import dayjs from 'dayjs'
import type { DictItem, ProductTypeOption } from '@/types/dict'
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
