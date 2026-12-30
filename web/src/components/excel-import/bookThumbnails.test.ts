import { beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { effectScope, nextTick, ref } from 'vue'
import { getExcelAiPreviewRowImages } from '@/api/product'
import { useExcelImportStore } from '@/stores/excelImport'
import type { PreviewDataGroup, PreviewDataRow, PreviewRowImage } from '@/types/product'
import { bookThumbnails, getRailImage } from './bookThumbnails'
import { getBookRowImages, cachedRowImages } from './rowImages'
import { cleanPhotos } from './cleanPhotos'
import { useBookPictures } from './useBookPictures'

vi.mock('@/api/product', () => ({
  getExcelAiPreviewRowImages: vi.fn(),
  getExcelAiPreviewImageUrl: (batch: string, key: string) => batch + '/' + key,
}))
beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
})

function photo(key: string, primaryCandidate = true): PreviewRowImage {
  return { imageKey: key, columnHeader: primaryCandidate ? '商品图片' : '木色', contentHash: key, primaryCandidate }
}
function sample() {
  const rows: PreviewDataRow[] = [3, 4, 5].map((rowIndex) => ({
    rowIndex,
    rawValues: {},
    mappedFieldByHeader: {},
    images: [photo('wood', false)],
  }))
  rows[1].images.push(photo('cabinet'))
  const group: PreviewDataGroup = {
    representativeRowIndex: 3,
    imageRowIndex: 4,
    images: [photo('cabinet')],
    productMappedFieldByHeader: {},
    productRawValues: {},
    variants: rows.slice(0, 2),
    externalCode: 'B5302',
  }
  const groups = new Map([[3, group], [4, group]])
  return { groups, rows }
}

it('匹配列表与清洗和比对共享同一批次的行请求，切换来源后重新读取', async () => {
  const load = vi.mocked(getExcelAiPreviewRowImages)
  load.mockResolvedValue([photo('a')])
  const first = getBookRowImages('batch', 4)
  expect(getBookRowImages('batch', 4)).toBe(first)
  await first
  expect(getBookRowImages('batch', 4)).toBe(first)
  await getBookRowImages('other', 4)
  useExcelImportStore().previewData = sample().rows
  await getBookRowImages('batch', 4)
  expect(load).toHaveBeenCalledTimes(3)
})

it('网络失败可以重试，图片键不符不会错用同一行第一张色卡', async () => {
  const load = vi.mocked(getExcelAiPreviewRowImages)
  load.mockRejectedValueOnce(Error('offline')).mockResolvedValue([{ ...photo('wood', false), thumbnailBase64: '木色图' }])
  const image = { batch: 'ab', row: 4, key: 'cabinet' }
  await expect(getRailImage(image)).rejects.toThrow('offline')
  expect(await getRailImage(image)).toBe('')
  expect(load).toHaveBeenCalledTimes(2)
})

it('合并单元格取正确的商品图来源，避免把木色图当主图', async () => {
  const { rows, groups } = sample()
  const load = vi.mocked(getExcelAiPreviewRowImages)
  load.mockResolvedValue([
    { ...photo('wood', false), thumbnailBase64: '木色图' },
    { ...photo('cabinet'), thumbnailBase64: '柜子' },
  ])
  const images = bookThumbnails('ab', rows, groups, {}, {})
  expect(load).not.toHaveBeenCalled()
  expect(images.get(3)).toEqual({ batch: 'ab', row: 4, key: 'cabinet' })
  expect(images.has(5)).toBe(false)
  expect(await getRailImage(images.get(3)!)).toBe('柜子')
  expect(await getRailImage(images.get(4)!)).toBe('柜子')
  expect(load).toHaveBeenCalledTimes(1)
  expect(load).toHaveBeenCalledWith('ab', 4)
})

it('同款中排除的错图对整组生效，优先显示提交的覆盖图', async () => {
  const { rows, groups } = sample()
  const specs = {
    3: {
      primary: false, shareWith: [], imageRole: 'variant',
      pictures: { cabinet: { role: 'variant', targets: [], primary: false } },
    },
  }
  expect(bookThumbnails('ab', rows, groups, {}, specs).size).toBe(0)
  const overrides = { 3: ['wrong', 'main'], 4: ['variant'] }
  useExcelImportStore().rowImageOverrides = overrides
  vi.mocked(getExcelAiPreviewRowImages)
    .mockResolvedValueOnce([{ ...photo('wrong'), contentHash: 'cabinet' }, photo('main')])
    .mockResolvedValueOnce([photo('variant')])
  expect(bookThumbnails('ab', rows, groups, overrides, specs).size).toBe(0)
  await Promise.all([getBookRowImages('ab', 3), getBookRowImages('ab', 4)])
  const images = bookThumbnails('ab', rows, groups, overrides, specs)
  expect(images.get(3)).toEqual({ src: 'ab/main' })
  expect(images.get(4)).toEqual({ src: 'ab/variant' })
  expect(cleanPhotos(groups.get(3)!, overrides, specs, 'ab').custom).toEqual(['main'])
})

it('上传后旧请求不能覆盖新图片，删除最后一张后重新读取原图', async () => {
  const excel = useExcelImportStore()
  let resolveOld!: (items: PreviewRowImage[]) => void
  const load = vi.mocked(getExcelAiPreviewRowImages)
    .mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
    .mockResolvedValueOnce([photo('new')])
    .mockResolvedValueOnce([photo('original')])
  const first = getBookRowImages('ab', 3)
  excel.rowImageOverrides[3] = ['new']
  await getBookRowImages('ab', 3)
  resolveOld([photo('old')])
  await first
  expect(cachedRowImages('ab', 3)?.[0].imageKey).toBe('new')
  delete excel.rowImageOverrides[3]
  expect(cachedRowImages('ab', 3)).toBeUndefined()
  await getBookRowImages('ab', 3)
  expect(cachedRowImages('ab', 3)?.[0].imageKey).toBe('original')
  expect(load).toHaveBeenCalledTimes(3)
})

it('缺少主图键时不把色卡作为旧工作表的商品图', async () => {
  vi.mocked(getExcelAiPreviewRowImages).mockResolvedValue([{ ...photo('wood', false), thumbnailBase64: '木色' }])
  expect(await getRailImage({ batch: 'ab', row: 4 })).toBe('')
})

it('画册比图只用有效商品图，主图排除后不会回退到色板，换图和删除立即同步', async () => {
  const scope = effectScope()
  try {
    const excel = useExcelImportStore()
    const { rows, groups } = sample()
    excel.previewData = rows
    const active = ref(false)
    const pictures = scope.run(() => useBookPictures('ab', ref(), ref(), ref(1), ref(4),
      ref(groups.get(4)), ref(rows[1]), ref([3, 4]), ref(false), ref(''), active))!
    const load = vi.mocked(getExcelAiPreviewRowImages)
    load.mockResolvedValueOnce(rows[1].images).mockResolvedValueOnce([photo('new')]).mockResolvedValueOnce(rows[1].images)
    active.value = true
    await nextTick()
    await vi.waitFor(() => expect(pictures.anchor.value?.imageKey).toBe('cabinet'))
    pictures.toggleOriginal('cabinet')
    expect(pictures.anchor.value).toBeUndefined()
    pictures.toggleOriginal('cabinet')
    expect(pictures.anchor.value?.imageKey).toBe('cabinet')
    excel.rowImageOverrides[4] = ['new']
    await vi.waitFor(() => expect(pictures.anchor.value?.imageKey).toBe('new'))
    delete excel.rowImageOverrides[4]
    await vi.waitFor(() => expect(pictures.anchor.value?.imageKey).toBe('cabinet'))
    expect(load).toHaveBeenCalledTimes(3)
  } finally {
    scope.stop()
  }
})
