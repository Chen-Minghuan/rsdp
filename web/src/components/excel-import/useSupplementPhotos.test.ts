import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { effectScope, type EffectScope } from 'vue'
import { addSupplementPhoto, listSupplementTargets } from '@/api/entryTask'
import { pdf } from '@/api/pdfEntry'
import { createSupplementSearch } from '@/api/supplementSearch'
import type { SupplementTarget } from '@/types/entryTask'
import type { Page, Task } from '@/types/pdfEntry'
import * as visual from '@/utils/bookVisual'
import { useSupplementPhotos } from './useSupplementPhotos'

vi.mock('@/api/entryTask', () => ({ listSupplementTargets: vi.fn(), addSupplementPhoto: vi.fn() }))
vi.mock('@/api/supplementSearch', () => ({ createSupplementSearch: vi.fn() }))
vi.mock('@/api/pdfEntry', () => ({
  pdf: { upload: vi.fn(), parse: vi.fn(), resume: vi.fn(), image: (_: Task, id: string) => '/pdf/' + id },
}))

const products: SupplementTarget[] = [
  { draft: 'd1', target: 'desk', name: '书桌', models: ['A11'], code: 'CT-MC-0001', hashes: ['old'], imageId: null },
  { draft: 'd2', target: 'chair', name: '椅子', models: ['B22'], code: 'FS-MC-0002', hashes: [], imageId: null },
]
const image = (name: string) => new File([name], name + '.jpg', { type: 'image/jpeg' })
const book = new File(['pdf'], '画册.PDF', { type: 'application/pdf' })
function task(count = 1, pages: Page[] = []): Task {
  return {
    task: 'pdf1', revision: 1 + pages.length, drafts: [], running: null,
    book: { name: book.name, count, pages, workspace: null },
  }
}
function page(number: number, hashes = ['image' + number]): Page {
  const preview = { id: 'p' + number, hash: 'page' + number, width: 600, height: 800 }
  return {
    number, rotation: 0, correction: 0, text: '', sampled: [], failure: null, preview, thumbnail: preview,
    images: hashes.map((hash, i) => ({ ...preview, hash, id: number + '-' + i })),
    hints: hashes.map((_, image) => ({
      image, model: 'A11', name: null, color: null, material: null, raw: 'A11', size: null, unit: null,
    })),
  }
}

let scope: EffectScope
let flow: ReturnType<typeof useSupplementPhotos>
const save = vi.mocked(addSupplementPhoto)
const parse = vi.mocked(pdf.parse)
beforeEach(() => {
  vi.resetAllMocks()
  vi.spyOn(visual, 'readVisual').mockResolvedValue(undefined)
  vi.spyOn(visual, 'decodeVisual').mockResolvedValue(undefined)
  vi.mocked(listSupplementTargets).mockResolvedValue(products)
  vi.mocked(pdf.upload).mockResolvedValue(task())
  save.mockResolvedValue({ imageId: 'added', duplicate: false })
  scope = effectScope()
  flow = scope.run(() => useSupplementPhotos('batch'))!
})
afterEach(() => {
  scope.stop()
  vi.restoreAllMocks()
})

it('先批量选图再追加画册，同图补齐型号但不覆盖手选商品、改用途、取消勾选或清空', async () => {
  const files = ['A11', 'A11_侧面', 'A11_背面', '未知'].map(image)
  await flow.scan(files, true)
  const [off, changed, cleared, unknown] = flow.photos.value
  expect(flow.selected.value).toHaveLength(3)
  off.checked = false
  flow.assign(changed, 'chair')
  changed.role = 'scene'
  flow.assign(cleared, null)
  parse.mockResolvedValue(page(1, [...flow.photos.value.map(p => p.hash!), 'extra']))
  await flow.scan([book], true)
  expect(flow.photos.value).toHaveLength(5)
  expect(off.checked).toBe(false)
  expect(cleared.target).toBeUndefined()
  expect(unknown.target).toBe('desk')
  expect(save).not.toHaveBeenCalled()
  await flow.save()
  expect(save.mock.calls.map(([, product, role, source]) => [product.target, role, source])).toEqual([
    ['chair', 'scene', files[1]], ['desk', 'style', files[3]],
    ['desk', 'style', { pdfTask: 'pdf1', page: 1, asset: '1-4' }],
  ])
})

it('合并本次重复图片，跳过已有图，移除与退出时仅释放本地预览', async () => {
  const create = vi.spyOn(URL, 'createObjectURL')
  const revoke = vi.spyOn(URL, 'revokeObjectURL')
  parse.mockResolvedValue(page(1, ['old']))
  await flow.scan([image('A11'), image('A11'), image('B22'), book], true)
  expect(flow.photos.value).toHaveLength(3)
  expect(flow.photos.value[2].result).toBe('duplicate')
  expect(revoke).toHaveBeenCalledOnce()
  flow.remove(flow.photos.value[0])
  expect(revoke).toHaveBeenCalledTimes(2)
  await flow.save()
  expect(save).toHaveBeenCalledOnce()
  scope.stop()
  expect(revoke.mock.calls.map(([url]) => url).sort()).toEqual(create.mock.results.map(r => r.value).sort())
})

it('暂停保留已读结果，继续时跳过成功页并仅重试失败页', async () => {
  const failed = { ...page(2), failure: 'parse failed' }
  vi.mocked(pdf.upload).mockResolvedValue(task(3))
  vi.mocked(pdf.resume)
    .mockResolvedValueOnce(task(3, [page(1)]))
    .mockResolvedValueOnce(task(3, [page(1), failed, page(3)]))
  parse.mockImplementationOnce(async () => {
    flow.paused.value = true
    return page(1)
  }).mockResolvedValueOnce(failed).mockResolvedValueOnce(page(3)).mockResolvedValueOnce(page(2))
  await flow.scan([book], true)
  expect(flow.books.value[0].pages).toEqual([2, 3])
  expect(flow.photos.value).toHaveLength(1)
  await flow.scan([], true, flow.books.value[0])
  expect(flow.books.value[0].pages).toEqual([2])
  expect(flow.photos.value).toHaveLength(2)
  await flow.scan([], true, flow.books.value[0])
  expect(parse.mock.calls.map(([, n, , retry]) => [n, retry])).toEqual([[1, false], [2, false], [3, false], [2, true]])
  expect(flow.photos.value).toHaveLength(3)
  expect(flow.books.value).toEqual([])
})

it('仅显式请求 AI 查找未匹配单图，整页和已配对图片不发送，候选需手选', async () => {
  const search = vi.fn().mockResolvedValue(['chair', 'desk'])
  vi.mocked(createSupplementSearch).mockReturnValue(search)
  parse.mockResolvedValue(page(1, []))
  await flow.scan([image('实拍'), image('A11'), book], true)
  expect(search).not.toHaveBeenCalled()
  const photo = flow.photos.value[0]
  await flow.suggest()
  expect(search).toHaveBeenCalledOnce()
  expect(search.mock.calls[0].slice(0, 2)).toEqual([photo, ['desk', 'chair']])
  expect(photo.suggestions).toEqual(['chair', 'desk'])
  expect(photo.target).toBeUndefined()
  expect(flow.selected.value).toHaveLength(1)
  flow.assign(photo, 'chair')
  expect(flow.selected.value).toHaveLength(2)
  expect(save).not.toHaveBeenCalled()
})

it('部分保存失败只重试失败项，服务端判重项与已保存项不重复提交', async () => {
  await flow.scan(['A11', 'B22', 'A11_实拍'].map(image), true)
  save.mockResolvedValueOnce({ imageId: 'new', duplicate: false })
    .mockRejectedValueOnce(new Error('network')).mockResolvedValueOnce({ imageId: 'old', duplicate: true })
  await flow.save()
  expect(flow.photos.value.map(p => p.result)).toEqual(['saved', undefined, 'duplicate'])
  expect(flow.selected.value[0].error).toBeTruthy()
  await flow.save()
  expect(save.mock.calls.map(([, product]) => product.target)).toEqual(['desk', 'chair', 'desk', 'chair'])
  expect(flow.selected.value).toHaveLength(0)
  expect(flow.photos.value[1].error).toBeUndefined()
})

it('无画册权限时仍处理有效图片，重新读取批次后失效的商品不能提交', async () => {
  await flow.scan([image('A11'), book], false)
  expect(pdf.upload).not.toHaveBeenCalled()
  expect(flow.warnings.value).toHaveLength(1)
  expect(flow.selected.value).toHaveLength(1)
  vi.mocked(listSupplementTargets).mockResolvedValue([products[1]])
  await flow.scan([image('实拍')], false)
  expect(flow.photos.value[0].target).toBeUndefined()
  await flow.save()
  expect(save).not.toHaveBeenCalled()
})

it('上传实拍再加画册，不同分辨率但画面相似时提供跨来源候选，不替用户勾选', async () => {
  const feature = { ratio: 1, pixels: new Float32Array([20, 74, 125]) }
  vi.mocked(visual.decodeVisual).mockResolvedValue(feature)
  vi.mocked(visual.readVisual).mockResolvedValue(feature)
  parse.mockResolvedValue(page(1))
  await flow.scan([image('无厂号')], true)
  await flow.scan([book], true)
  const [photo, pdfPhoto] = flow.photos.value
  expect(flow.related.value.get(photo.key)).toBe('desk')
  expect(flow.selected.value).toEqual([pdfPhoto])
  pdfPhoto.checked = false
  expect(flow.related.value.size).toBe(0)
  flow.assign(pdfPhoto, 'chair')
  expect(flow.related.value.get(photo.key)).toBe('chair')
  flow.assign(photo, null)
  expect(flow.related.value.size).toBe(0)
})

it('画册与文件名给同图标了不同型号时取消预选，显示冲突', async () => {
  await flow.scan([image('B22')], true)
  const photo = flow.photos.value[0]
  parse.mockResolvedValue(page(1, [photo.hash!]))
  await flow.scan([book], true)
  expect(photo.target).toBeUndefined()
  expect(photo.checked).toBe(false)
  expect(flow.photos.value).toHaveLength(1)
})

it('后传画册的同图型号不在本批时，不沿用自动匹配，也不覆盖手选商品', async () => {
  await flow.scan([image('A11'), image('B22')], true)
  const [auto, manual] = flow.photos.value
  flow.assign(manual, 'desk')
  const next = page(1, [auto.hash!, manual.hash!])
  for (const hint of next.hints) hint.model = 'X99'
  parse.mockResolvedValue(next)
  await flow.scan([book], true)
  expect(auto.target).toBeUndefined()
  expect(auto.checked).toBe(false)
  expect(flow.selected.value).toEqual([manual])
  expect(manual.target).toBe('desk')
})

it('整页扫描图与先传单图相同时撤销预选，合并后也不发送给 AI', async () => {
  await flow.scan([image('A11')], true)
  const [auto] = flow.photos.value
  const next = page(1, [auto.hash!, 'second'])
  next.bounds = [0, 0, 600, 800]
  for (const asset of next.images) asset.matrix = [600, 0, 0, 800, 0, 0, 600, 800, 0.5, 0.5]
  parse.mockResolvedValue(next)
  await flow.scan([book], true)
  expect(flow.photos.value).toHaveLength(2)
  expect(flow.photos.value.every(p => p.wholePage && !p.target && !p.checked)).toBe(true)
  await flow.suggest()
  expect(createSupplementSearch).not.toHaveBeenCalled()
})
