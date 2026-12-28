import { describe, expect, it } from 'vitest'
import { displayField, rowNumbers, sizeHint, sourceUnit, unitConflict } from './entryDisplay'

describe('录入清单展示', () => {
  it('保留不连续的原表行段，不误包含第 50 行', () => {
    expect(rowNumbers([51, 48, 49, 47, 51, 52, 55])).toBe('47–49、51–52、55')
    expect(rowNumbers([])).toBe('')
  })

  it('只允许整段都是厘米异常时快捷确认，不隐藏其他问题', () => {
    const error = '行按表头厘米换算后尺寸异常，建议核实本段是否为毫米'
    const note = '第 42 ' + error + '、第 43 ' + error
    expect(unitConflict(note)).toEqual([42, 43])
    expect(unitConflict(note + '、第 42 行缺产品等级')).toEqual([])
    expect(unitConflict(undefined)).toEqual([])
  })

  it('预览原表、圆桌和人工指定单位，保留单元格明示单位优先', () => {
    expect(sizeHint('260*105*76H', sourceUnit('产品尺寸 SIZE（CM）'))).toBe('2600 × 1050 × 760 mm')
    expect(sizeHint('直径135 × 76H', sourceUnit('尺寸(厘米)'))).toBe('Φ1350 × 760 mm')
    expect(sizeHint('1500*900*760', 'mm')).toBe('1500 × 900 × 760 mm')
    expect(sizeHint('1.5 x 0.9 x 0.76 m', 'cm')).toBe('1500 × 900 × 760 mm')
    expect(sizeHint('L52*W41.5*H78(坐高45)CM')).toBe('520 × 415 × 780 mm')
    expect(sizeHint('Ｗ９００＊Ｄ３９０＊Ｈ１８５０', 'mm')).toBe('900 × 390 × 1850 mm')
    expect(sizeHint('W900*D390*H1850')).toBe('')
    expect(sizeHint('260*105*76H')).toBe('')
    expect(sizeHint('260*105*76H、200*90*75H', 'cm')).toBe('')
  })

  it('映射下拉和编辑页使用相同的中文字段名称', () => {
    expect(displayField('externalCode,productName')).toBe('型号与品名')
    expect(displayField('dimensions', '尺寸文字 (dimensions)（W*D*H）')).toBe('尺寸文字')
  })
})
