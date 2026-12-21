import { expect, it, vi } from 'vitest'
import { apiClient } from './client'
import { patchProductSixDimTag, updateProduct } from './product'

vi.mock('./client', () => ({
  apiClient: { put: vi.fn(), patch: vi.fn() }
}))

it('隔断复核信息随更新成功结果返回，普通成功不提示', async () => {
  const message = '已保存。请核对屏片'
  vi.mocked(apiClient.put).mockResolvedValueOnce({ data: { code: 200, message } })
  vi.mocked(apiClient.patch).mockResolvedValueOnce({ data: { code: 200, message: 'success' } })
  expect(await updateProduct('p1', { sixDimTagChanges: { C: ['PD-片间铰链'] } })).toBe(message)
  expect(await patchProductSixDimTag('p1', 'C', [])).toBeUndefined()
})
