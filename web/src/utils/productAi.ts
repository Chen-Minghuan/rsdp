import type { AiAction, ProductAiRow } from '@/types/productAi'
import type { ProductDetail } from '@/types/product'

/** 只为当前商品、同一版本主图显示备选，不复用旧任务或换图前的结果。 */
export function currentTagAdvice(row: ProductAiRow | undefined, detail: ProductDetail) {
  const cover = detail.images?.find(image => image.primary)
  if (!row?.current || !row.visionReady || row.historical || row.running || row.autoPending || row.reviewBlocked
    || row.rspuId !== detail.rspu.rspuId || row.category !== detail.rspu.categoryCode
    || !cover || cover.imageId !== row.imageId || row.revision == null || cover.contentRevision !== row.revision) return
  return row
}

export const aiFilters = [
  { value: 'pending', label: '有建议待复核' }, { value: 'missing', label: '六维不完整' },
  { value: 'unrecognized', label: '主图未识别' }, { value: 'running', label: '识别中' },
  { value: 'failed', label: '有失败步骤' }, { value: 'noImage', label: '缺少主图' }
]

export function aiLabel(row: ProductAiRow) {
  if (row.running) return '处理中'
  if (row.autoPending) return '智能采纳中'
  if (!row.imageId) return '缺少主图'
  if (row.mode !== 'smart' && row.canAdopt) return '识别成功 · 待复核'
  const automatic = row.automaticDimensions?.length
  const fullyAutomatic = automatic == null ? row.automatic : automatic === 6
  if (row.saved) return fullyAutomatic ? '六维已智能采纳' : '六维已保存'
  if (row.mode === 'smart' && row.current) {
    if (row.historical) return '历史识别结果'
    if (row.reviewBlocked) return row.reviewReason || '无法自动保存'
    if (!row.pendingDimensions?.length) return '保留人工修改'
    return (automatic ? '已自动保存 ' + automatic + ' 维 · ' : '') + '缺 ' + row.pendingDimensions.length + ' 维'
  }
  if (automatic && row.pendingDimensions?.length) return '已自动保存 ' + automatic + ' 维 · 待复核 ' + row.pendingDimensions.length + ' 维'
  if (row.reviewReason) return row.reviewReason
  if (row.failed) return '有失败步骤'
  if (row.legacy || row.visionReady) return '已识别'
  return '主图未识别'
}

export function eligibleFor(row: ProductAiRow, action: AiAction) {
  if (!row.imageId || row.running || row.autoPending) return false
  if (action === 'vector') return row.vectorReady === false
  if (action === 'fill') return !!row.suggestionTaskId && !!row.missingFields?.length
  if (action === 'adopt') return !!row.canAdopt
  if (action === 'retry') return row.retryable ?? !!row.failed
  if (action === 'missing') return !(row.legacy || (row.visionReady && row.current))
  return true
}

export const aiFields: Record<string, string> = {
  type: '二级类型', style: '风格', color: '主色', material: '材质', fabric: '面料', scene: '场景'
}

export const verdictOptions = [
  { value: 'correct', label: '正确' }, { value: 'incorrect', label: '错误' }, { value: 'corrected', label: '错误且已人工修正' }
]

/** 已写入的独立字段也有采纳记录。排除后续人工改动和已重新出现的空项。 */
export function automaticLabels(row: ProductAiRow) {
  const extras = ['scene', 'color', 'fabric'].filter(key =>
    row.fieldSaves?.[key]?.mode === 'automatic' && !row.fieldEdits?.[key] && !row.missingFields?.includes(key))
  return [...(row.automaticDimensions || []), ...extras.map(key => aiFields[key])]
}

export function aiEstimate(action: AiAction, rows: ProductAiRow[]) {
  let chats = 0
  let vectors = 0
  let cost = 0
  let unknown = false
  for (const row of rows) {
    const vision = action === 'missing' || action === 'recognize' || (action === 'retry' && row.retryVision)
    const vector = action === 'vector' || (action === 'retry' && row.retryVector)
    if (vision) {
      const n = row.fillType ? 2 : 1
      chats += n
      if (row.chatEstimate == null) unknown = true
      else cost += row.chatEstimate * n
    }
    if (vector) {
      vectors++
      if (row.vectorEstimate == null) unknown = true
      else cost += row.vectorEstimate
    }
  }
  return { chats, vectors, cost: unknown ? null : Number(cost.toFixed(8)) }
}

export function aiRatio(part: number, total: number) {
  return total ? (part * 100 / total).toFixed(1) + '%' : '—'
}

export function reviewFields(row: ProductAiRow) {
  const text = (v?: string | string[]) => Array.isArray(v) ? v.join('、') : v || '—'
  return Object.entries(row.fieldSuggestions || {}).map(([key, values]) => {
    const saved = row.fieldSaves?.[key]
    const edit = row.fieldEdits?.[key]
    return {
      key, name: aiFields[key] || key, suggestion: text(values),
      saved: saved && (saved.mode === 'automatic' ? '智能保存 ' : '人工确认保存 ') + text(saved.value),
      edited: edit && (edit.kind === 'cleared' ? '后续人工清空' : '人工改为 ' + text(edit.value)),
    }
  })
}
