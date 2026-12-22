import { describe, expect, it } from 'vitest'
import { parseDimensionTextMm } from './floorPlanDimensions'
import { layoutPlacements, parseDimsMm } from './floorPlanPlacement'

describe('空间标注与商品摆放', () => {
  it('图纸和历史商品尺寸使用相同的毫米换算规则', () => {
    for (const text of ['4200×3800', '4.2m*3.8m', '4200mm x 3800mm x 800mm']) {
      expect(parseDimensionTextMm(text)).toEqual({ w: 4200, d: 3800 })
      expect(parseDimsMm(text)).toEqual(parseDimensionTextMm(text))
    }
    expect(parseDimsMm('{"w":60,"d":80,"unit":"mm"}')).toEqual({ w: 60, d: 80 })
    expect(parseDimsMm('待测量')).toBeNull()
    expect(parseDimensionTextMm(null)).toBeNull()
  })

  it('改用进深墙后沙发和茶几一起旋转，间隔保持 400 毫米', () => {
    const items = [
      { key: 'sofa', name: '沙发', categoryCode: 'SF', dims: { w: 2000, d: 800 } },
      { key: 'table', name: '茶几', categoryCode: 'TB', dims: { w: 900, d: 500 } }
    ]
    const [sofa, table] = layoutPlacements(items, 4000, 3000, 'depth')
    expect(sofa).toMatchObject({ x: 0, y: 500, w: 800, d: 2000 })
    expect(table).toMatchObject({ x: 1200, y: 1050, w: 500, d: 900 })
  })
})
