import { expect, it, vi } from 'vitest'
import { uploadClient } from './client'
import { uploadProductImages } from './product'

vi.mock('./client', () => ({
  apiClient: {},
  uploadClient: { post: vi.fn().mockResolvedValue({ data: { data: { taskId: 't1' } } }) }
}))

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
