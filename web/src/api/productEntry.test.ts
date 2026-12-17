import { expect, it, vi } from 'vitest'
import { apiClient, uploadClient } from './client'
import { patchProductSixDimTag, updateProduct, uploadProductImages } from './product'

vi.mock('./client', () => ({
  apiClient: { put: vi.fn(), patch: vi.fn() },
  uploadClient: { post: vi.fn().mockResolvedValue({ data: { data: { taskId: 't1' } } }) }
}))

it('隔断复核信息随更新成功结果返回，普通成功不提示', async () => {
  const message = '已保存。请核对屏片'
  vi.mocked(apiClient.put).mockResolvedValueOnce({ data: { code: 200, message } })
  vi.mocked(apiClient.patch).mockResolvedValueOnce({ data: { code: 200, message: 'success' } })
  expect(await updateProduct('p1', { sixDimTagChanges: { C: ['PD-片间铰链'] } })).toBe(message)
  expect(await patchProductSixDimTag('p1', 'C', [])).toBeUndefined()
})

it('图文录入和确认重复后的强制上传保留同一资料，未填时不传空值', async () => {
  const post = vi.mocked(uploadClient.post)
  const subjectImage = new File(['crop'], 'subject.jpg', { type: 'image/jpeg' })
  for (const force of [false, true]) {
    await uploadProductImages([], 'OF', undefined, force, { description: ' 网背办公椅 ', dimensions: ' 600×675×940 ', subjectImage })
    const data = post.mock.lastCall?.[1] as FormData
    expect(data.get('description')).toBe('网背办公椅')
    expect(data.get('dimensions')).toBe('600×675×940')
    expect(data.get('categoryCode')).toBe('OF')
    expect(data.get('subjectImage')).toBe(subjectImage)
    expect(data.has('force')).toBe(force)
  }
  await uploadProductImages([])
  const data = post.mock.lastCall?.[1] as FormData
  expect(data.has('description')).toBe(false)
  expect(data.has('dimensions')).toBe(false)
  expect(data.has('subjectImage')).toBe(false)
})
