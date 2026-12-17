import { expect, it } from 'vitest'
import { changeEntryType, entrySixDimPayload } from './entrySixDim'

it('工厂新建未填或选后清空时不改变请求内容', () => {
  const emptySelections: Record<string, string[]>[] = [{}, { C: [], E: [] }]
  for (const sixDimTags of emptySelections) {
    expect(JSON.stringify(entrySixDimPayload({ productTypeCode: '', sixDimTags }))).toBe('{}')
  }
  expect(JSON.stringify(entrySixDimPayload({ productTypeCode: 'FIXED_SCREEN', sixDimTags: {} })))
    .toBe('{"productTypeCode":"FIXED_SCREEN"}')
})

it('切换或清除类型仅保留 E，重选原类型保留录入结果', () => {
  const E = ['material:MESH', 'fabric:WB']
  const form = { productTypeCode: 'ROOM_DIVIDER', sixDimTags: { A: ['PD-双片折屏'], C: [], E } }
  changeEntryType(form, 'ROOM_DIVIDER')
  expect(entrySixDimPayload(form)).toEqual({
    productTypeCode: 'ROOM_DIVIDER', sixDimTags: { A: ['PD-双片折屏'], E }
  })
  changeEntryType(form, 'SLIDING_PARTITION')
  expect(form.sixDimTags).toEqual({ E })
  form.sixDimTags.A = ['PD-单片直立']
  changeEntryType(form, '')
  expect(form.sixDimTags).toEqual({ E })
})
