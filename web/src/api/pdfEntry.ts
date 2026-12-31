import { apiClient, uploadClient, type ApiResult } from './client'
import { PDF_ENTRY_MAX_MB } from '@/utils/constants'
import type { Asset, Draft, Frame, Page, Plan, Receipt, RecordRow, Subject, Task, Workspace } from '@/types/pdfEntry'
const root = '/v1/products/pdf-entry'
async function get<T>(path: string) {
  return (await apiClient.get<ApiResult<T>>(root + path)).data.data
}
async function post<T>(path: string, body: unknown, params = {}, signal?: AbortSignal) {
  return (await apiClient.post<ApiResult<T>>(root + '/' + path, body, { params, timeout: 180000, signal })).data.data
}
export const pdf = {
  list: () => get<RecordRow[]>(''),
  resume: (id: string) => get<Task>('/' + encodeURIComponent(id)),
  async upload(file: File, progress: (percent: number) => void, signal?: AbortSignal) {
    if (!file.name.toLowerCase().endsWith('.pdf')) throw new Error('请选择 PDF 格式的画册')
    if (file.size > PDF_ENTRY_MAX_MB * 1024 * 1024)
      throw new Error(`画册不能超过 ${PDF_ENTRY_MAX_MB} MB，请拆分后上传`)
    const body = new FormData()
    body.append('file', file)
    return (
      await uploadClient.post<ApiResult<Task>>(root, body, {
        signal,
        onUploadProgress: (e) => progress(Math.round((100 * e.loaded) / (e.total || file.size))),
      })
    ).data.data
  },
  image: (t: Task, id: string) => '/api' + root + '/' + t.task + '/images/' + id,
  parse: (t: Task, page: number, correction: number, retry: boolean, signal?: AbortSignal) =>
    post<Page>(t.task + '/pages/' + page, null, { revision: t.revision, correction, retry }, signal),
  detect: (t: Task, id: string) => post<{ subjects: Subject[] }>(t.task + '/images/' + id + '/detect', null),
  crop: (t: Task, f: Frame) =>
    post<Asset>(
      t.task + '/crop',
      { page: f.page, source: f.source, version: f.version + 1, box: f.box },
      { revision: t.revision },
    ),
  save: (t: Task, drafts: Draft[], workspace: Workspace) =>
    post<Task>(t.task + '/save', {
      revision: t.revision,
      items: drafts.filter((d) => !d.target).map((d) => d.item),
      workspace,
    }),
  preview: (t: Task, ids: string[]) => post<Plan>(t.task + '/preview', { revision: t.revision, ids }),
  confirm: (t: Task, r: Receipt) => post<Task>(t.task + '/confirm', r),
  discard: (t: Task) => post<boolean>(t.task + '/discard', null, { revision: t.revision }),
}
