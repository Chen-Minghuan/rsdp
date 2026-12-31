import type { SupplementPhoto } from '@/types/entryTask'
import { apiClient, uploadClient, type ApiResult } from './client'

const root = '/v1/products/catalog-search'
const rankLimit = 500
type Hit = { rspuId: string; distance: number | null }

async function referenceImage({ source, src }: SupplementPhoto, signal: AbortSignal) {
  if (!('pdfTask' in source)) return source
  const path = `/v1/products/pdf-entry/${encodeURIComponent(source.pdfTask)}/images/${encodeURIComponent(source.asset)}?thumbnail=true`
  if (src !== '/api' + path) throw new Error('画册缩略图已变化，请重新选择')
  return (await apiClient.get<Blob>(path, { responseType: 'blob', signal })).data
}

/** 同一补图窗口共用查询范围。只在本批可见商品中找相似款，最终归属由用户选择。 */
export function createSupplementSearch() {
  const scope = Array.from(crypto.getRandomValues(new Uint8Array(32)), n => n.toString(16).padStart(2, '0')).join('')
  return async (photo: SupplementPhoto, ids: string[], signal: AbortSignal): Promise<string[]> => {
    signal.throwIfAborted()
    const candidates = [...new Set(ids)]
    if (!candidates.length) return []
    const image = await referenceImage(photo, signal)
    if (!image.size || image.size > 10 * 1024 * 1024) throw new Error('请选择 10 MB 以内的有效图片')
    const form = new FormData()
    form.append('scope', scope)
    // 文件名可能包含厂商或报价，查询只用图片本身。
    form.append('image', image, 'reference.' + image.type.slice('image/'.length))
    signal.throwIfAborted()
    const query = await uploadClient.post<ApiResult<{ searchId: string }>>(root + '/queries', form, { signal })
    const searchId = query.data.data.searchId
    const scores = new Map<string, number>()
    for (let start = 0; start < candidates.length; start += rankLimit) {
      signal.throwIfAborted()
      const candidateIds = candidates.slice(start, start + rankLimit)
      const result = await apiClient.post<ApiResult<Hit[]>>(root + '/rank', { scope, searchId, candidateIds }, { signal })
      for (const { rspuId, distance } of result.data.data) {
        if (distance != null && Number.isFinite(distance)) scores.set(rspuId, distance)
      }
    }
    signal.throwIfAborted()
    return candidates.filter(id => scores.has(id)).sort((a, b) => scores.get(a)! - scores.get(b)!).slice(0, 3)
  }
}
