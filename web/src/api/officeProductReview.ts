import { apiClient, type ApiResult } from '@/api/client'
import type {
  OfficeReviewBatch, OfficeReviewDecision, OfficeReviewItem, OfficeReviewMatch, OfficeReviewState
} from '@/types/officeProductReview'

const basePath = '/v1/office-product-reviews'
const displayPricesPath = `${basePath}/display-prices`

export interface OfficeDisplayPrice {
  rspuId: string
  variantId: string
  amount: number
}

export async function listOfficePriceWorkspaces() {
  const { data } = await apiClient.get<ApiResult<string[]>>(`${displayPricesPath}/workspaces`)
  return data.data
}

export async function listOfficeDisplayPrices(workspaceId: string, rspuId: string) {
  const { data } = await apiClient.get<ApiResult<OfficeDisplayPrice[]>>(displayPricesPath, { params: { workspaceId, rspuId } })
  return data.data
}

export async function changeOfficeDisplayPrice(workspaceId: string, variantId: string, amount: number | null) {
  const path = `${displayPricesPath}/${encodeURIComponent(variantId)}`
  const options = { params: { workspaceId } }
  if (amount === null) await apiClient.delete(path, options)
  else await apiClient.put(path, { amount }, options)
}

export async function listOfficeReviewBatches(page: number) {
  const { data } = await apiClient.get<ApiResult<{ total: number, size: number, page: number, rows: OfficeReviewBatch[] }>>(
    basePath, { params: { page } })
  return data.data
}

export async function getOfficeReviewBatch(reviewId: string) {
  const { data } = await apiClient.get<ApiResult<{ batch: OfficeReviewBatch, items: OfficeReviewItem[] }>>(
    `${basePath}/${encodeURIComponent(reviewId)}`)
  return data.data
}

export async function listOfficeReviewMatches(itemId: string) {
  const { data } = await apiClient.get<ApiResult<OfficeReviewMatch[]>>(`${basePath}/items/${encodeURIComponent(itemId)}/matches`)
  return data.data
}

export async function decideOfficeReviewItem(itemId: string, decision: OfficeReviewDecision) {
  const { data } = await apiClient.post<ApiResult<{ id: string, state: OfficeReviewState, rspuId: string | null }>>(
    `${basePath}/items/${encodeURIComponent(itemId)}/decision`, decision)
  return data.data
}

export function officeReviewImageUrl(itemId: string, imageId: string) {
  return `/api${basePath}/items/${encodeURIComponent(itemId)}/images/${encodeURIComponent(imageId)}`
}
