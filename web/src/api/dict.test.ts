import { describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import { updateDict, updateDictStatus } from './dict'

vi.mock('./client', () => ({
  apiClient: {
    put: vi.fn().mockResolvedValue({ data: { data: {} } }),
    patch: vi.fn().mockResolvedValue({ data: { data: {} } })
  }
}))

describe('字典项维护', () => {
  it('编辑和启停时完整传递带斜杠的字典码', async () => {
    const dictCode = 'FS-异形/其他'
    await updateDict('six_dim_A', dictCode, { remark: '轮廓不规则' })
    await updateDictStatus('six_dim_A', dictCode, 'disabled')
    const options = expect.objectContaining({ params: { dictCode } })
    expect(apiClient.put).toHaveBeenCalledWith('/v1/dicts/six_dim_A/by-code', { remark: '轮廓不规则' }, options)
    expect(apiClient.patch).toHaveBeenCalledWith('/v1/dicts/six_dim_A/by-code/status', { status: 'disabled' }, options)
  })
})
