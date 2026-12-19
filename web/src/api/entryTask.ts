import { apiClient, type ApiResult } from './client'
import type { EntryForm, EntryRecord, EntrySummary, EntryTask } from '@/types/entryTask'

const base = '/v1/products/entry-tasks'
export async function listEntries() {
  return (await apiClient.get<ApiResult<EntryRecord[]>>(base)).data.data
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
