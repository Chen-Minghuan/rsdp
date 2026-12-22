import type { EditableRoom, RoomBBox } from '@/types/floorPlan'

/** 框最小边长（归一化），小于视为误触。 */
export const MIN_BOX_SIZE = 0.01

// ---------- 拖拽状态机 ----------
export type ResizeHandle = 'nw' | 'n' | 'ne' | 'e' | 'se' | 's' | 'sw' | 'w'
export const RESIZE_HANDLES: ResizeHandle[] = ['nw', 'n', 'ne', 'e', 'se', 's', 'sw', 'w']

/** 解析 polygon 为点数组（三兼容：嵌套点对 [[x,y],...]（后端实际格式）/ 点对象 [{x,y}] / 平铺数组 [x1,y1,...]）。 */
export function parsePolygonPoints(polygon: EditableRoom['polygon']): Array<{ x: number; y: number }> {
  if (!polygon || polygon.length === 0) return []
  const first = polygon[0]
  // 嵌套点对：[[x1,y1],[x2,y2],...]
  if (Array.isArray(first)) {
    return (polygon as Array<[number, number]>)
      .filter(p => Array.isArray(p) && typeof p[0] === 'number' && typeof p[1] === 'number')
      .map(p => ({ x: p[0], y: p[1] }))
  }
  // 平铺数组：[x1,y1,x2,y2,...]
  if (typeof first === 'number') {
    const nums = polygon as number[]
    const pts: Array<{ x: number; y: number }> = []
    for (let i = 0; i + 1 < nums.length; i += 2) {
      pts.push({ x: nums[i], y: nums[i + 1] })
    }
    return pts
  }
  // 点对象数组：[{x,y},...]
  return (polygon as Array<{ x: number; y: number }>).filter(p => typeof p?.x === 'number' && typeof p?.y === 'number')
}

/** 标签面积文本：优先后端精确面积 areaM2，缺省按宽×深估算。 */
export function polygonAreaText(room: EditableRoom): string {
  const a = room.areaM2 ?? (room.widthMm && room.depthMm ? (room.widthMm * room.depthMm) / 1_000_000 : null)
  return a ? `${a.toFixed(2)}㎡` : ''
}

export function clamp(v: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, v))
}

export function bboxStyle(bbox: RoomBBox | null) {
  return {
    left: `${(bbox?.x ?? 0) * 100}%`,
    top: `${(bbox?.y ?? 0) * 100}%`,
    width: `${(bbox?.w ?? 0) * 100}%`,
    height: `${(bbox?.h ?? 0) * 100}%`
  }
}

/** resize 方向数学：e/s 扩右下、w/n 移动左上并补偿宽高，均钳制最小边长与图内范围。 */
export function applyResize(orig: RoomBBox, handle: ResizeHandle, dx: number, dy: number): RoomBBox {
  let { x, y, w, h } = orig
  if (handle.includes('e')) w = clamp(orig.w + dx, MIN_BOX_SIZE, 1 - x)
  if (handle.includes('s')) h = clamp(orig.h + dy, MIN_BOX_SIZE, 1 - y)
  if (handle.includes('w')) {
    const newX = clamp(orig.x + dx, 0, orig.x + orig.w - MIN_BOX_SIZE)
    w = orig.w + (orig.x - newX)
    x = newX
  }
  if (handle.includes('n')) {
    const newY = clamp(orig.y + dy, 0, orig.y + orig.h - MIN_BOX_SIZE)
    h = orig.h + (orig.y - newY)
    y = newY
  }
  return { x, y, w, h }
}

// ---------- 边缘吸附（move / resize / draw 共用） ----------

/** 吸附阈值（屏幕像素）：换算归一化时除以 img 可视宽高（rect 含 zoom，放大后手感一致）。 */
export const SNAP_SCREEN_PX = 8

/** 吸附上下文：目标边集合（其他框四边 + 图片四边 + 标定线）与归一化阈值。 */
export interface SnapContext {
  xt: number[]
  yt: number[]
  thrX: number
  thrY: number
}

/** 单值吸附：取最近且未超阈值的目标；命中返回吸附值与参考线位置。 */
export function snapValue(v: number, targets: number[], thr: number): { value: number; guide: number | null } {
  let best: number | null = null
  let bestDist = thr
  for (const t of targets) {
    const d = Math.abs(v - t)
    if (d <= bestDist) {
      bestDist = d
      best = t
    }
  }
  return best === null ? { value: v, guide: null } : { value: best, guide: best }
}

/** move 吸附：左右边分别对 x 目标、上下边对 y 目标，取距离更近的一侧；吸附后重新钳制图内。 */
export function snapMoveBox(
  x: number, y: number, w: number, h: number, ctx: SnapContext
): { x: number; y: number; gv: number[]; gh: number[] } {
  const gv: number[] = []
  const gh: number[] = []
  const left = snapValue(x, ctx.xt, ctx.thrX)
  const right = snapValue(x + w, ctx.xt, ctx.thrX)
  if (left.guide !== null && (right.guide === null || Math.abs(x - left.guide) <= Math.abs(x + w - right.guide))) {
    x = left.guide
    gv.push(left.guide)
  } else if (right.guide !== null) {
    x = right.guide - w
    gv.push(right.guide)
  }
  const top = snapValue(y, ctx.yt, ctx.thrY)
  const bottom = snapValue(y + h, ctx.yt, ctx.thrY)
  if (top.guide !== null && (bottom.guide === null || Math.abs(y - top.guide) <= Math.abs(y + h - bottom.guide))) {
    y = top.guide
    gh.push(top.guide)
  } else if (bottom.guide !== null) {
    y = bottom.guide - h
    gh.push(bottom.guide)
  }
  return { x: clamp(x, 0, 1 - w), y: clamp(y, 0, 1 - h), gv, gh }
}

/** resize 吸附：仅被拖的边对目标吸附（w/n 边吸附时以固定对边补偿宽高）。 */
export function snapResizeBox(
  box: RoomBBox, handle: ResizeHandle, orig: RoomBBox, ctx: SnapContext
): { box: RoomBBox; gv: number[]; gh: number[] } {
  let { x, y, w, h } = box
  const gv: number[] = []
  const gh: number[] = []
  if (handle.includes('e')) {
    const s = snapValue(x + w, ctx.xt, ctx.thrX)
    if (s.guide !== null) {
      w = clamp(s.guide - x, MIN_BOX_SIZE, 1 - x)
      gv.push(s.guide)
    }
  }
  if (handle.includes('w')) {
    const s = snapValue(x, ctx.xt, ctx.thrX)
    if (s.guide !== null) {
      const right = orig.x + orig.w
      const nx = clamp(s.guide, 0, right - MIN_BOX_SIZE)
      w = right - nx
      x = nx
      gv.push(s.guide)
    }
  }
  if (handle.includes('s')) {
    const s = snapValue(y + h, ctx.yt, ctx.thrY)
    if (s.guide !== null) {
      h = clamp(s.guide - y, MIN_BOX_SIZE, 1 - y)
      gh.push(s.guide)
    }
  }
  if (handle.includes('n')) {
    const s = snapValue(y, ctx.yt, ctx.thrY)
    if (s.guide !== null) {
      const bottom = orig.y + orig.h
      const ny = clamp(s.guide, 0, bottom - MIN_BOX_SIZE)
      h = bottom - ny
      y = ny
      gh.push(s.guide)
    }
  }
  return { box: { x, y, w, h }, gv, gh }
}
