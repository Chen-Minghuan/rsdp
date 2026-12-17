import { describe, expect, it } from 'vitest'
import { categoryPathText, colorSwatch, dictLabel, dimensionLabel, displayTime, priceText, productTypeLabel } from './productDetail'

describe('商品档案显示', () => {
  it('格式化旧品类路径，二级类型独立取自本品类字典', () => {
    expect(categoryPathText('["家具","沙发"]')).toBe('家具 / 沙发')
    expect(categoryPathText('休闲椅')).toBe('休闲椅')
    expect(productTypeLabel('STRAIGHT_SOFA', [{ code: 'STRAIGHT_SOFA', name: '直排沙发' }])).toBe('直排沙发')
    expect(productTypeLabel(undefined, [])).toBe('未设置')
    expect(productTypeLabel('ARCHIVED', [])).toBe('ARCHIVED')
  })

  it('保留同名材质和面料的来源，不推断无来源历史值', () => {
    const dicts = {
      material: [{ dictCode: 'M1', dictName: '网布' }],
      fabric: [{ dictCode: 'F1', dictName: '网布' }]
    }
    expect(dimensionLabel('E', 'material:M1', dicts)).toBe('网布 · 材质')
    expect(dimensionLabel('E', 'fabric:F1', dicts)).toBe('网布 · 面料')
    expect(dimensionLabel('E', '网布', dicts)).toBe('网布')
    expect(dimensionLabel('E', 'material:OLD', dicts)).toBe('OLD · 材质')
  })

  it('字典不可用时保留六维原码，变体可回退到录入原文', () => {
    expect(dimensionLabel('A', 'SF-旧型', {})).toBe('SF-旧型')
    expect(dimensionLabel('A', 'SF-X', { A: [{ dictCode: 'SF-X', dictName: '一字型' }] })).toBe('一字型')
    expect(dictLabel([], 'OLD', '胡桃木')).toBe('胡桃木')
  })

  it('区分未返回价格与零值，时间保留到秒', () => {
    expect(priceText(null)).toBe('—')
    expect(priceText(0)).toBe('¥0.00')
    expect(priceText(19058)).toBe('¥19,058.00')
    expect(displayTime('2026-11-17T16:30:15.306696')).toBe('2026-11-17 16:30:15')
  })

  it('兼容两种 HSV 刻度与黑白极值', () => {
    expect(colorSwatch([25, 1, 0.8])).toBe(colorSwatch([25, 100, 80]))
    expect(colorSwatch([0, 0, 0])).toBe('hsl(0 0% 0%)')
    expect(colorSwatch([0, 0, 1])).toBe('hsl(0 0% 100%)')
    expect(colorSwatch([])).toBeUndefined()
  })
})
