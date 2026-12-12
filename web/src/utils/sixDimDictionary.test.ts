import { describe, expect, it } from 'vitest'
import { filterSixDimItems, matchSixDimOption, sixDimChoices } from './sixDimDictionary'

const desk = { dictCode: 'OF-职员桌', dictName: '职员桌', parentCode: 'OF' }
const straight = { dictCode: 'OF-直线', dictName: '直线', parentCode: 'OF' }
const booth = { dictCode: 'OF-圆角舱', dictName: '圆角舱', parentCode: 'OF' }
const sofa = { dictCode: 'SF-L型/转角组合', dictName: 'L型/转角组合', parentCode: 'SF' }
const items = [desk, straight, booth, sofa]

describe('six-dimensional dictionary scopes', () => {
  it('only offers the historical mixed shape in filters', () => {
    const old = { ...sofa, status: 'disabled' }
    expect(sixDimChoices([old], 'SF', 'A', true)).toEqual([])
    expect(sixDimChoices([old], 'SF', 'A', false)[0].label).toContain('历史')
    expect(sixDimChoices([desk], 'OF', 'A', true)).toEqual([])
    expect(sixDimChoices([desk], 'OF', 'A', false)[0].label).toContain('历史')
  })
  it('keeps retired terms accessible without mixing them into active choices', () => {
    const retired = { ...booth, status: 'disabled' }
    expect(filterSixDimItems([straight, retired], 'OF', 'A', false)).toEqual([straight])
    expect(filterSixDimItems([retired], 'OF', 'A', false, undefined, true)).toEqual([retired])
  })

  it('searches the displayed term, original code and common names independently', () => {
    const option = { value: 'OF-可调扶手', label: '多向可调扶手', aliases: ['多轴扶手'] }
    expect(matchSixDimOption('多 轴', option)).toBe(true)
    expect(matchSixDimOption('of-可调', option)).toBe(true)
    expect(matchSixDimOption('多向', option)).toBe(true)
    expect(matchSixDimOption('固定', option)).toBe(false)
  })

  it('separates old office category values from current A outlines', () => {
    expect(filterSixDimItems(items, 'OF', 'A', false)).toEqual([straight, booth])
    expect(filterSixDimItems(items, 'OF', 'A', true)).toEqual([desk])
    expect(filterSixDimItems(items, null, 'A', false)).toEqual([straight, booth, sofa])
  })

  it('keeps other dimensions independent and respects the exact assigned codes', () => {
    expect(filterSixDimItems(items, 'OF', 'B', false)).toEqual([desk, straight, booth])
    expect(filterSixDimItems(items, 'OF', 'A', false, new Set([desk.dictCode, straight.dictCode, sofa.dictCode])))
      .toEqual([straight])
    expect(filterSixDimItems(items, 'OF', 'A', false, new Set())).toEqual([])
  })
})
