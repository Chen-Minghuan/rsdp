import { apiClient, type ApiResult } from './client'
import type { AiAction, AiOutcome, ProductAiRow } from '@/types/productAi'

const base = '/v1/products/ai-review'

export async function previewAi(ids: string[]) {
  return (await apiClient.post<ApiResult<ProductAiRow[]>>(base + '/preview', { ids })).data.data
}

export async function applyAi(action: AiAction, rows: ProductAiRow[], extras: boolean) {
  const items = rows.map(({ rspuId, taskId, suggestionTaskId, imageId, revision }) => ({
    rspuId, taskId: action === 'adopt' ? suggestionTaskId ?? taskId : taskId, imageId, revision
  }))
  return (await apiClient.post<ApiResult<AiOutcome>>(base + '/execute', { action, items, extras }, { timeout: 180000 })).data.data
}
