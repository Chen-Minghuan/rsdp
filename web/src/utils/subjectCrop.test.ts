import { expect, it } from 'vitest'
import { imagePoint, subjectRect } from './subjectCrop'

it('把显示区域映射到原图，反向拖动和越界松开也不会纳入框外像素', () => {
  const rect = { left: 40, top: 60, width: 400, height: 200 }
  const a = imagePoint({ x: 340, y: 180 }, rect)
  const b = imagePoint({ x: 0, y: 80 }, rect)
  expect(subjectRect(a, b, 1200, 600)).toEqual({ x: 0, y: 60, width: 900, height: 300 })
  expect(subjectRect(b, a, 1200, 600)).toEqual(subjectRect(a, b, 1200, 600))
  expect(imagePoint({ x: 600, y: 600 }, rect)).toEqual({ x: 1, y: 1 })
})

it('原图为奇数宽时贴边不溢出，点击不产生有效区域', () => {
  const a = { x: 0.5, y: 0.5 }
  expect(subjectRect(a, { x: 1, y: 1 }, 501, 301)).toEqual({ x: 251, y: 151, width: 250, height: 150 })
  expect(subjectRect(a, a, 501, 301).width).toBe(0)
})
