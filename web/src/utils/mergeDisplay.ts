/** 相似度档位着色：≥99% 几乎同款（红），≥95% 高相似（橙），其余灰 */
export function similarityTagType(similarity: number): 'error' | 'warning' | 'default' {
  if (similarity >= 0.99) return 'error'
  if (similarity >= 0.95) return 'warning'
  return 'default'
}

export function formatCategoryPath(raw: string | null): string {
  if (!raw) return '-'
  try {
    const arr = JSON.parse(raw)
    if (Array.isArray(arr)) return arr.join(' / ')
  } catch { /* 非 JSON 原样展示 */ }
  return raw
}
