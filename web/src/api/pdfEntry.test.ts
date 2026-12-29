import { beforeEach, expect, it, vi } from 'vitest'
import { uploadClient } from './client'
import { pdf } from './pdfEntry'

vi.mock('./client', () => ({ uploadClient: { post: vi.fn() } }))

const maxBytes = 200 * 1024 * 1024
function book(name: string, size: number) {
  // 只模拟浏览器报告的大小，测试进程无需分配整本画册。
  return Object.defineProperty(new File(['%PDF'], name), 'size', { value: size })
}

beforeEach(() => vi.clearAllMocks())

it('单独和联合录入共用画册上传，恰好 200 MB 也可建草稿', async () => {
  vi.mocked(uploadClient.post).mockResolvedValueOnce({ data: { data: { task: 'pdf-demo' } } })
  await expect(pdf.upload(book('家具.PDF', maxBytes), vi.fn())).resolves.toEqual({ task: 'pdf-demo' })
  expect(uploadClient.post).toHaveBeenCalledOnce()
  expect(uploadClient.post).toHaveBeenCalledWith('/v1/products/pdf-entry', expect.any(FormData), expect.any(Object))
})

it('超过上限一字节或错误格式均不上传', async () => {
  await expect(pdf.upload(book('家具.pdf', maxBytes + 1), vi.fn())).rejects.toThrow('200 MB')
  await expect(pdf.upload(book('家具.xlsx', 10), vi.fn())).rejects.toThrow('PDF 格式')
  expect(uploadClient.post).not.toHaveBeenCalled()
})
