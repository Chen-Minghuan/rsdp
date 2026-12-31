import { apiClient, uploadClient, type ApiResult } from './client'
import type { EntryForm, EntryRecord, EntrySummary, EntryTask, SupplementRole, SupplementSource, SupplementTarget } from '@/types/entryTask'

const base = '/v1/products/entry-tasks'
export async function listEntries() {
  return (await apiClient.get<ApiResult<EntryRecord[]>>(base)).data.data
}
export async function deleteEntry(id: string, revision: number) {
  return (await apiClient.delete<ApiResult<boolean>>(base + '/' + encodeURIComponent(id), { params: { revision } })).data.data
}
export async function openEntry(id: string) {
  return (await apiClient.get<ApiResult<EntryTask>>(`${base}/${id}`)).data.data
}
export async function saveEntry(form: EntryForm) {
  return (await apiClient.post<ApiResult<EntryTask>>(`${base}/drafts`, form, { timeout: 120000 })).data.data
}
export async function previewEntry(id: string, revision: number, ids: string[]) {
  return (await apiClient.post<ApiResult<EntrySummary>>(`${base}/${id}/preview`, { revision, ids })).data.data
}
export async function confirmEntry(id: string, token: string, requestId: string) {
  return (await apiClient.post<ApiResult<EntryTask>>(`${base}/${id}/confirm`, { token, requestId }, { timeout: 600000 })).data.data
}

export async function joinEntries(factory: string, ids: string[]) {
  return (await apiClient.post<ApiResult<string>>(base + '/collections', ids, { params: { factory }, timeout: 300000 })).data.data
}

export async function reopenMapping(id: string) {
  return (await apiClient.get<ApiResult<import('@/types/product').ExcelAiMappingResponse>>(
    base + '/' + encodeURIComponent(id) + '/mapping', { timeout: 120000 }
  )).data.data
}

export async function findEntrySupplies(id: string, keyword: string) {
  return (await apiClient.get<ApiResult<import('@/types/entryTask').EntrySupply[]>>(
    base + '/' + encodeURIComponent(id) + '/supplies', { params: { keyword } }
  )).data.data
}

export async function entrySuggestions(id: string) {
  return (await apiClient.get<ApiResult<import('@/types/entryTask').EntryAdvice[]>>(
    base + '/' + encodeURIComponent(id) + '/suggestions', { timeout: 120000 }
  )).data.data
}

export interface EntryReview {
  draft: string
  original: string | null
  name: string
  code: string
}

export async function listEntryReviews(id: string) {
  return (await apiClient.get<ApiResult<EntryReview[]>>(base + '/' + encodeURIComponent(id) + '/reviews')).data.data
}
export async function correctEntryModel(id: string, review: EntryReview, model: string) {
  return apiClient.post(base + '/' + encodeURIComponent(id) + '/reviews',
    { draft: review.draft, original: review.original, model })
}
export async function entryInventory(id: string, draft: string, row: number) {
  return (await apiClient.get<ApiResult<string[]>>(base + '/' + encodeURIComponent(id) + '/supplements',
    { params: { draft, row } })).data.data
}
export async function supplementEntryImage(id: string, draft: string, row: number, hash: string, role: string, inventory: string[]) {
  return apiClient.post(base + '/' + encodeURIComponent(id) + '/supplements', { draft, row, hash, role, inventory })
}

const supplementUrl = (id: string) => base + '/' + encodeURIComponent(id) + '/supplement-images'
export async function listSupplementTargets(id: string, signal: AbortSignal) {
  return (await apiClient.get<ApiResult<SupplementTarget[]>>(supplementUrl(id), { signal })).data.data
}

export async function addSupplementPhoto(
  id: string, product: SupplementTarget, role: SupplementRole, source: SupplementSource, signal: AbortSignal,
) {
  const body = new FormData()
  body.append('draft', product.draft)
  body.append('target', product.target)
  body.append('role', role)
  if ('pdfTask' in source) {
    body.append('pdfTask', source.pdfTask)
    body.append('page', String(source.page))
    body.append('asset', source.asset)
  } else {
    body.append('file', source)
  }
  return (await uploadClient.post<ApiResult<{ imageId: string; duplicate: boolean }>>(
    supplementUrl(id), body, { signal },
  )).data.data
}

export async function entryMediaJobs(id: string) {
  return (await apiClient.get<ApiResult<import('@/types/entryTask').EntryMediaJob[]>>(
    base + '/' + encodeURIComponent(id) + '/analysis')).data.data
}

export async function retryEntryMedia(id: string, draft: string, previous: string) {
  return apiClient.post(base + '/' + encodeURIComponent(id) + '/analysis/' + encodeURIComponent(draft) + '/retry',
    null, { params: { previous } })
}

interface MediaResult { processed: number; skipped: string[] }

export async function fillEntryMedia(id: string, drafts: string[], recognize: boolean, vectorize: boolean) {
  return (await apiClient.post<ApiResult<MediaResult>>(base + '/' + encodeURIComponent(id) + '/analysis/missing',
    { drafts, recognize, vectorize })).data.data
}

export async function adoptEntryMedia(id: string, selected: { draft: string; taskId: string; complete?: boolean }[]) {
  return (await apiClient.post<ApiResult<MediaResult>>(base + '/' + encodeURIComponent(id) + '/analysis/adopt',
    selected, { timeout: 180000 })).data.data
}

export async function compareBookText(id: string, revision: number, pdfRevision: number, row: number, candidates: string[]) {
  return (await apiClient.post<ApiResult<import('@/types/entryTask').BookTextAdvice>>(
    base + '/' + encodeURIComponent(id) + '/book-text', { revision, pdfRevision, row, candidates }, { timeout: 75000 },
  )).data.data
}
