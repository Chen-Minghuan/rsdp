import type { ProductSummary } from '@/types/product'

/** 三态字符串转布尔（null 不过滤）。 */
export function toTriBool(value: string | null): boolean | undefined {
  return value === 'true' ? true : value === 'false' ? false : undefined
}

/** categoryPath 为 JSON 数组字符串，展示为「一级 / 二级」。 */
export function formatCategoryPath(raw: string): string {
  if (!raw) return '-'
  try {
    const arr = JSON.parse(raw)
    if (Array.isArray(arr)) return arr.join(' / ')
  } catch {
    /* 非 JSON 时原样展示 */
  }
  return raw
}

export function levelTagType(code?: string): 'success' | 'info' | 'warning' | 'error' | 'default' {
  switch ((code || '').toUpperCase()) {
    case 'A': return 'success'
    case 'B': return 'info'
    case 'C': return 'warning'
    case 'S': return 'error'
    default: return 'default'
  }
}

// ---------- 选品篮 ----------
export function toSelectionItem(row: ProductSummary) {
  return {
    rspuId: row.rspuId,
    productName: row.productName || formatCategoryPath(row.categoryPath),
    rspuCode: row.rspuCode,
    primaryImageUrl: row.primaryImageUrl,
    retailPrice: row.retailPrice,
    minFactoryPrice: row.minFactoryPrice
  }
}
