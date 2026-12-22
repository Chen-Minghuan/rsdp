/** 按原始时间显示到分钟，不做时区换算。 */
export function formatTime(value?: string): string {
  if (!value) return '-'
  return value.replace('T', ' ').slice(0, 16)
}

// 订单固定两位小数，汇总金额允许省略末尾零。缺失报价和汇总零值的展示含义不同。
export function formatOrderPrice(value?: number): string {
  if (value == null) return '-'
  return `¥${Number(value).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
}

export function formatProjectAmount(value?: number | null): string {
  if (value == null) return '¥0'
  return `¥${Number(value).toLocaleString('zh-CN', { minimumFractionDigits: 0, maximumFractionDigits: 2 })}`
}

export function formatProductPrice(price?: number): string {
  return price != null ? `¥ ${Number(price).toFixed(2)}` : '-'
}

export function formatQuotePrice(value: number | undefined): string {
  if (value == null || Number.isNaN(value)) return '-'
  return `¥${value.toFixed(2)}`
}
