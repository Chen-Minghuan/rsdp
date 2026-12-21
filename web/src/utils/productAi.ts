import type { AiAction, ProductAiRow } from '@/types/productAi'

export const aiFilters = [
  { value: 'pending', label: '有建议待复核' }, { value: 'missing', label: '六维不完整' },
  { value: 'unrecognized', label: '主图未识别' }, { value: 'running', label: '识别中' },
  { value: 'failed', label: '有失败步骤' }, { value: 'noImage', label: '缺少主图' }
]

export function aiLabel(row: ProductAiRow) {
  if (row.running) return '处理中'
  if (!row.imageId) return '缺少主图'
  if (row.canAdopt) return '识别成功 · 待复核'
  if (row.saved) return row.automatic ? '六维已智能采纳' : '六维已保存'
  if (row.reviewReason) return row.reviewReason
  if (row.failed) return '有失败步骤'
  if (row.legacy || row.visionReady) return '已识别'
  return '主图未识别'
}

export function eligibleFor(row: ProductAiRow, action: AiAction) {
  if (!row.imageId || row.running) return false
  if (action === 'adopt') return !!row.canAdopt
  if (action === 'retry') return row.retryable ?? !!row.failed
  if (action === 'missing') return !(row.legacy || (row.visionReady && row.current))
  return true
}
