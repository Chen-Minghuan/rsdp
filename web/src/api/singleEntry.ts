import { apiClient, uploadClient, type ApiResult } from './client'
import type { Advice, Form, Original, Task, Summary } from '@/types/singleEntry'

const root = '/v1/products/single-entry'
async function get<T>(path: string, params = {}) {
  return (await apiClient.get<ApiResult<T>>(root + path, { params })).data.data
}
async function post<T>(path: string, body: unknown, params = {}) {
  return (await apiClient.post<ApiResult<T>>(root + path, body, { params, timeout: 120000 })).data.data
}
type Temp = { id: string; width: number; height: number; hash: string }
export const single = {
  list: () =>
    get<
      {
        task: string
        saved: string
        revision: number
        name: string | null
        editing: boolean
        cover: string | null
        variants: number
        ready: number
      }[]
    >(''),
  original: (target: string, factory: string | null) =>
    get<Original>('/original/' + encodeURIComponent(target), { factory }),
  resume: (id: string) => get<Task>('/' + encodeURIComponent(id)),
  save: (task: Task | undefined, original: Original | undefined, factory: string | null, form: Form) =>
    post<Task>('', {
      task: task?.task,
      revision: task?.revision || 0,
      target: original?.target,
      version: original?.version,
      factory,
      form
    }),
  discard: (t: Task) => post<boolean>('/' + t.task + '/discard', null, { revision: t.revision }),
  preview: (t: Task) => post<Summary>('/' + t.task + '/preview', null, { revision: t.revision }),
  confirm: (t: Task, token: string, requestId: string) => post<string>('/' + t.task + '/confirm', { token, requestId }),
  async upload(file: File, signal?: AbortSignal) {
    const body = new FormData()
    body.append('file', file)
    return (await uploadClient.post<ApiResult<Temp>>(root + '/media', body, { signal })).data.data
  },
  image: (id: string) => (id.includes(':') ? '/api/v1/images/' + id.split(':')[0] : '/api' + root + '/media/' + id),
  crop: (id: string, box: { x: number; y: number; width: number; height: number }) =>
    post<Temp>('/media/' + id + '/crop', box),
  suggest: (id: string, form: Form) =>
    post<Advice>('/media/' + id + '/suggest', null, { category: form.categoryCode, type: form.productTypeCode })
}
