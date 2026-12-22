import { apiClient, type ApiResult } from './client'
import type { AiAction, AiOutcome, ProductAiRow, AiReport, AiReportQuery, AiVerdict } from '@/types/productAi'

const base = '/v1/products/ai-review'

export async function previewAi(ids: string[]) {
  return (await apiClient.post<ApiResult<ProductAiRow[]>>(base + '/preview', { ids })).data.data
}

export async function applyAi(action: AiAction, rows: ProductAiRow[], extras: boolean) {
  const items = rows.map(({ rspuId, taskId, suggestionTaskId, imageId, revision, missingFields }) => ({
    rspuId, taskId: action === 'adopt' || action === 'fill' ? suggestionTaskId : taskId, imageId, revision,
    fields: action === 'fill' ? missingFields : undefined
  }))
  return (await apiClient.post<ApiResult<AiOutcome>>(base + '/execute', { action, items, extras }, { timeout: 180000 })).data.data
}

export async function aiReport(query: AiReportQuery) {
  return (await apiClient.post<ApiResult<AiReport>>(base + '/report', query)).data.data
}

export async function feedbackAi(row: ProductAiRow, verdicts: Record<string, AiVerdict>) {
  const { rspuId, suggestionTaskId: taskId, imageId, revision } = row
  return (await apiClient.post<ApiResult<boolean>>(base + '/feedback', {
    item: { rspuId, taskId, imageId, revision }, verdicts
  })).data.data
}
