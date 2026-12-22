import { describe, expect, it } from 'vitest'
import { applyResize, MIN_BOX_SIZE, parsePolygonPoints, snapMoveBox } from './roomGeometry'

describe('户型编辑器几何规则', () => {
  it('兼容三种历史多边形格式，忽略不成对的尾部坐标', () => {
    const points = [{ x: 1, y: 2 }, { x: 4, y: 5 }]
    expect(parsePolygonPoints([[1, 2], [4, 5]])).toEqual(points)
    expect(parsePolygonPoints([1, 2, 4, 5, 6])).toEqual(points)
    expect(parsePolygonPoints(points)).toEqual(points)
  })

  it('拖动左上角时固定对角并保留最小尺寸', () => {
    const resized = applyResize({ x: 0.1, y: 0.2, w: 0.3, h: 0.4 }, 'nw', 1, 1)
    expect(resized.w).toBeCloseTo(MIN_BOX_SIZE)
    expect(resized.h).toBeCloseTo(MIN_BOX_SIZE)
    expect(resized.x + resized.w).toBeCloseTo(0.4)
    expect(resized.y + resized.h).toBeCloseTo(0.6)
  })

  it('移动时就近吸附并将未吸附的方向限制在画布内', () => {
    const box = snapMoveBox(0.19, -0.2, 0.3, 0.2, { xt: [0.2], yt: [], thrX: 0.02, thrY: 0.02 })
    expect(box).toEqual({ x: 0.2, y: 0, gv: [0.2], gh: [] })
  })
})
