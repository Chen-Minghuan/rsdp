import { effectScope, nextTick, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import { listProductTypeProfiles } from '@/api/dict'
import type { SixDimTypeProfile } from '@/types/dict'
import { useSixDimCatalog } from './useSixDimCatalog'

vi.mock('@/api/dict', () => ({
  listAllDicts: async () => ['圆片座', '直线'].map(name => ({
    dictName: name, dictCode: 'OF-' + name, parentCode: 'OF'
  })),
  listDicts: async () => [{ dictCode: 'WB', dictName: '网布' }],
  listProductTypes: async () => [],
  listProductTypeProfiles: vi.fn()
}))

function profile(name: string): SixDimTypeProfile {
  return {
    code: name, name, layoutNote: '',
    dims: { A: { optionCodes: ['OF-' + name], description: name }, C: { optionCodes: [], description: '' } }
  }
}

describe('二级品类切换', () => {
  it('等待词表期间不放开整类选项，迟到的旧响应不覆盖新范围', async () => {
    const scope = effectScope()
    const type = ref('DESK')
    let finish!: (rows: SixDimTypeProfile[]) => void
    vi.mocked(listProductTypeProfiles)
      .mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce([profile('圆片座')])
    const catalog = scope.run(() => useSixDimCatalog(ref('OF'), type))!
    try {
      await new Promise(resolve => setTimeout(resolve, 0))
      expect(catalog.loading.value).toBe(true)
      expect(catalog.scopedOptions('A')).toEqual([])
      type.value = 'CHAIR'
      await nextTick()
      await nextTick()
      finish([profile('直线')])
      await nextTick()
      expect(catalog.loading.value).toBe(false)
      expect(catalog.scopedOptions('A').map(item => item.value)).toEqual(['OF-圆片座'])
      expect(catalog.scopedOptions('C')).toEqual([])
      expect(catalog.scopedOptions('E').map(item => item.value)).toEqual(['material:WB', 'fabric:WB'])
      type.value = ''
      await nextTick()
      expect(catalog.scopedOptions('A')).toHaveLength(2)
    } finally {
      scope.stop()
    }
  })

  it('专属词表加载失败时不提供通用选项', async () => {
    vi.mocked(listProductTypeProfiles).mockRejectedValueOnce(new Error('offline'))
    const scope = effectScope()
    const catalog = scope.run(() => useSixDimCatalog(ref('OF'), ref('DESK')))!
    try {
      await nextTick()
      expect(catalog.error.value).toContain('专属六维词表加载失败')
      expect(catalog.scopedOptions('A')).toEqual([])
    } finally {
      scope.stop()
    }
  })
})
