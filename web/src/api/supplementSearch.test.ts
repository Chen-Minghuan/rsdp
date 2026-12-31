import { beforeEach, expect, it, vi } from 'vitest'
import type { SupplementPhoto } from '@/types/entryTask'
import { apiClient, uploadClient } from './client'
import { createSupplementSearch } from './supplementSearch'

vi.mock('./client', () => ({
  apiClient: { get: vi.fn(), post: vi.fn() },
  uploadClient: { post: vi.fn() },
}))

const local: SupplementPhoto = {
  source: new File(['sample'], '工厂含税价 2399.jpg', { type: 'image/jpeg' }),
  key: 1, title: '家具', src: 'blob:test', original: 'blob:test', reason: '', role: 'style', checked: false,
}
const pdf: SupplementPhoto = {
  ...local, key: 2, source: { pdfTask: 'pdf-1', page: 1, asset: 'asset-1' },
  src: '/api/v1/products/pdf-entry/pdf-1/images/asset-1?thumbnail=true',
}
const signal = new AbortController().signal
const query = vi.mocked(uploadClient.post)
const rank = vi.mocked(apiClient.post)
const thumbnail = vi.mocked(apiClient.get)

beforeEach(() => {
  vi.resetAllMocks()
  query.mockResolvedValue({ data: { data: { searchId: 'query' } } })
  rank.mockResolvedValue({ data: { data: [] } })
})

it('一次编码后按 500 款分批比较，本批内按距离取前三，排除无向量和外部款式', async () => {
  const ids = Array.from({ length: 501 }, (_, n) => 'p' + n)
  rank.mockResolvedValueOnce({ data: { data: [
    { rspuId: 'outside', distance: 0 },
    { rspuId: 'p0', distance: null },
    { rspuId: 'p2', distance: 0.23 },
    { rspuId: 'p1', distance: 0.4 },
    { rspuId: 'p3', distance: 0.18 },
  ] } }).mockResolvedValueOnce({ data: { data: [{ rspuId: 'p500', distance: 0.2 }] } })
  const search = createSupplementSearch()
  expect(await search(local, [...ids, 'p1'], signal)).toEqual(['p3', 'p500', 'p2'])
  expect(query).toHaveBeenCalledOnce()
  const [url, body, options] = query.mock.calls[0]
  expect(url).toBe('/v1/products/catalog-search/queries')
  expect(options?.signal).toBe(signal)
  const form = body as FormData
  expect([...form.keys()]).toEqual(['scope', 'image'])
  const scope = form.get('scope')
  expect(scope).toMatch(/^[a-f0-9]{64}$/)
  expect((form.get('image') as File).name).toBe('reference.jpeg')
  expect(thumbnail).not.toHaveBeenCalled()
  expect(rank).toHaveBeenCalledTimes(2)
  for (const [i, candidateIds] of [ids.slice(0, 500), ids.slice(500)].entries()) {
    expect(rank.mock.calls[i]).toEqual(['/v1/products/catalog-search/rank', { scope, searchId: 'query', candidateIds }, { signal }])
  }
})

it('画册仅取对应缩略图，窗口内共享范围，不同窗口隔离', async () => {
  thumbnail.mockResolvedValue({ data: new Blob(['preview'], { type: 'image/png' }) })
  const search = createSupplementSearch()
  expect(await search(pdf, ['a'], signal)).toEqual([])
  expect(thumbnail).toHaveBeenCalledWith(pdf.src.slice(4), { responseType: 'blob', signal })
  const body = query.mock.calls[0][1] as FormData
  expect(await (body.get('image') as File).text()).toBe('preview')
  await search(local, ['a'], signal)
  await createSupplementSearch()(local, ['a'], signal)
  const scopes = query.mock.calls.map(([, form]) => (form as FormData).get('scope'))
  expect(scopes[0]).toBe(scopes[1])
  expect(scopes[0]).not.toBe(scopes[2])
})

it('没有候选、缩略图来源不符或操作取消时不发送图片', async () => {
  const search = createSupplementSearch()
  expect(await search(local, [], signal)).toEqual([])
  await expect(search({ ...pdf, src: pdf.original }, ['a'], signal)).rejects.toThrow('画册缩略图')
  await expect(search(local, ['a'], AbortSignal.abort())).rejects.toMatchObject({ name: 'AbortError' })
  expect(thumbnail).not.toHaveBeenCalled()
  expect(query).not.toHaveBeenCalled()
})

it('中途撤销授权时停止分页并保留失败原因', async () => {
  rank.mockRejectedValueOnce(new Error('权限不足'))
  const ids = Array.from({ length: 501 }, (_, n) => 'p' + n)
  await expect(createSupplementSearch()(local, ids, signal)).rejects.toThrow('权限不足')
  expect(rank).toHaveBeenCalledOnce()
})
