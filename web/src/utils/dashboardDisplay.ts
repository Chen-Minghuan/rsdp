import { type RecentTaskItem } from '@/api/task'

export function formatPrice(value?: number): string {
  return value != null ? `¥${Number(value).toLocaleString('zh-CN')}` : '暂无报价'
}

const TASK_TYPE_TEXT: Record<string, string> = {
  product_entry: '商品图片识别',
  excel_ai_import: 'Excel AI 导入',
  document_import: 'PDF 导入',
  pdf_import: 'PDF 导入',
  excel_import: 'Excel 导入',
  floor_plan_analysis: '户型图分析'
}

const TASK_STATUS_TEXT: Record<string, string> = {
  pending: '等待中',
  processing: '进行中',
  done: '已完成',
  partial_success: '部分成功',
  failed: '失败'
}

export function taskTypeText(type: string): string {
  return TASK_TYPE_TEXT[type] ?? type
}

export function taskStatusText(status: string): string {
  return TASK_STATUS_TEXT[status] ?? status
}

export function taskDuration(item: RecentTaskItem): string {
  return item.durationSeconds != null ? `${item.durationSeconds}s` : '—'
}
