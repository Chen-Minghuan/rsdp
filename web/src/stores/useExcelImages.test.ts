import { beforeEach, expect, it, vi } from 'vitest'
import { cloneExcelAiRowImages, setExcelAiRowImageOverrides, uploadExcelAiPreviewImage } from '@/api/product'
import { useExcelImages } from './useExcelImages'

vi.mock('@/api/product', () => ({
  cloneExcelAiRowImages: vi.fn(),
  setExcelAiRowImageOverrides: vi.fn(),
  uploadExcelAiPreviewImage: vi.fn(),
}))
beforeEach(() => { vi.resetAllMocks() })

it('同一行连续删除以刚保存的结果为准，最后一张删完后恢复内嵌图', async () => {
  const images = useExcelImages(() => 'a')
  images.rowImageOverrides.value[5] = ['first', 'second']
  await Promise.all([images.removeRowImage('a', 5, 'first'), images.removeRowImage('a', 5, 'second')])
  expect(vi.mocked(setExcelAiRowImageOverrides).mock.calls).toEqual([['a', 5, ['second']], ['a', 5, []]])
  expect(images.rowImageOverrides.value[5]).toBeUndefined()
})

it('保存失败保留旧图，后续上传和复制不受阻塞', async () => {
  const images = useExcelImages(() => 'a')
  images.rowImageOverrides.value[5] = ['old']
  vi.mocked(setExcelAiRowImageOverrides).mockRejectedValueOnce(Error('failed'))
  await expect(images.removeRowImage('a', 5, 'old')).rejects.toThrow('failed')
  expect(images.rowImageOverrides.value[5]).toEqual(['old'])
  vi.mocked(uploadExcelAiPreviewImage).mockResolvedValueOnce('new')
  vi.mocked(cloneExcelAiRowImages).mockImplementationOnce(async () => [...images.rowImageOverrides.value[5]])
  await Promise.all([images.uploadRowImage('a', 5, {} as File), images.cloneRowImages('a', 5, 6, ['wrong'])])
  expect(cloneExcelAiRowImages).toHaveBeenCalledWith('a', 5, 6, ['wrong'])
  expect(images.rowImageOverrides.value[6]).toEqual(['old', 'new'])
})

it('批次切换后旧请求返回不能改写新批次，同一行的排队操作也会取消', async () => {
  let batch = 'a'
  const images = useExcelImages(() => batch)
  let finish!: () => void
  vi.mocked(setExcelAiRowImageOverrides).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
  images.rowImageOverrides.value[5] = ['old']
  const remove = images.removeRowImage('a', 5, 'old')
  const clone = images.cloneRowImages('a', 6, 5)
  await Promise.resolve()
  batch = 'b'
  images.rowImageOverrides.value[5] = ['current']
  finish()
  await Promise.all([remove, clone])
  expect(images.rowImageOverrides.value[5]).toEqual(['current'])
  expect(cloneExcelAiRowImages).not.toHaveBeenCalled()
})
