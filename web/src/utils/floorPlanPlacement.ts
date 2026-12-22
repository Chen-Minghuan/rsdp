import { parseDimensionTextMm } from './floorPlanDimensions'
import type { EditableRoom, SofaWallDirection } from '@/types/floorPlan'

/** 步骤 4 摆放示意中的单个产品占位矩形（mm 坐标系，原点在目标空间框左上角）。 */
interface PlacementItem {
  key: string
  name: string
  x: number
  y: number
  w: number
  d: number
}

/** 步骤 4 摆放示意的空间分组（多空间方案时每空间一块；单空间恒为单组，行为不变）。 */
export interface PlacementGroup {
  roomId: string
  roomName: string
  room: EditableRoom
  items: PlacementItem[]
}

// ---------- 步骤 4：产品摆放示意 ----------

/**
 * 解析变体 dimensions 为宽×深（mm）。
 * 优先按结构化 JSON（{"w":560,"d":580,"unit":"mm"}）解析；
 * 存量非结构化原文（如 "2200×900×450" / "4.2m*3.8m"）取前两段数字，小于 100 视为米制换算。
 * 解析失败返回 null（该产品跳过不画）。
 */
export function parseDimsMm(dimensions?: string | null): { w: number; d: number } | null {
  if (!dimensions) return null
  try {
    const dim = JSON.parse(dimensions) as { w?: number; d?: number }
    if (dim && typeof dim.w === 'number' && typeof dim.d === 'number' && dim.w > 0 && dim.d > 0) {
      return { w: dim.w, d: dim.d }
    }
  } catch {
    // 非 JSON 原文走正则兜底
  }
  return parseDimensionTextMm(dimensions)
}

/** 将 mm 坐标矩形钳制到空间范围内（产品大于空间时按空间上限绘制）。 */
function clampRect(rect: { x: number; y: number; w: number; d: number }, roomW: number, roomD: number) {
  const w = Math.min(rect.w, roomW)
  const d = Math.min(rect.d, roomD)
  return {
    ...rect,
    w,
    d,
    x: Math.min(Math.max(rect.x, 0), roomW - w),
    y: Math.min(Math.max(rect.y, 0), roomD - d)
  }
}

/**
 * 简化布局（KISS）：沙发贴所选墙居中，茶几居中于沙发前（400mm 通道），
 * 电视柜贴沙发对面墙，休闲椅排在沙发旁；其余品类不参与绘制。
 */
export function layoutPlacements(
  products: Array<{ key: string; name: string; categoryCode: string; dims: { w: number; d: number } }>,
  roomW: number,
  roomD: number,
  wall: SofaWallDirection
): PlacementItem[] {
  const alongWidth = wall !== 'depth'
  const placed: PlacementItem[] = []
  const sofa = products.find(p => p.categoryCode === 'SF')
  let sofaRect: { x: number; y: number; w: number; d: number } | null = null
  if (sofa) {
    // 沙发长度沿墙方向：开间墙沿 x 轴，进深墙沿 y 轴（旋转 90°）
    sofaRect = alongWidth
      ? { x: (roomW - sofa.dims.w) / 2, y: 0, w: sofa.dims.w, d: sofa.dims.d }
      : { x: 0, y: (roomD - sofa.dims.w) / 2, w: sofa.dims.d, d: sofa.dims.w }
    placed.push({ key: sofa.key, name: sofa.name, ...clampRect(sofaRect, roomW, roomD) })
  }
  const teaTable = products.find(p => p.categoryCode === 'TB')
  if (teaTable && sofaRect) {
    const rect = alongWidth
      ? { x: sofaRect.x + (sofaRect.w - teaTable.dims.w) / 2, y: sofaRect.y + sofaRect.d + 400, w: teaTable.dims.w, d: teaTable.dims.d }
      : { x: sofaRect.x + sofaRect.w + 400, y: sofaRect.y + (sofaRect.d - teaTable.dims.w) / 2, w: teaTable.dims.d, d: teaTable.dims.w }
    placed.push({ key: teaTable.key, name: teaTable.name, ...clampRect(rect, roomW, roomD) })
  }
  const tvCabinet = products.find(p => p.categoryCode === 'FC')
  if (tvCabinet) {
    const rect = alongWidth
      ? { x: (roomW - tvCabinet.dims.w) / 2, y: roomD - tvCabinet.dims.d, w: tvCabinet.dims.w, d: tvCabinet.dims.d }
      : { x: roomW - tvCabinet.dims.d, y: (roomD - tvCabinet.dims.w) / 2, w: tvCabinet.dims.d, d: tvCabinet.dims.w }
    placed.push({ key: tvCabinet.key, name: tvCabinet.name, ...clampRect(rect, roomW, roomD) })
  }
  products
    .filter(p => p.categoryCode === 'FS')
    .forEach((chair, i) => {
      const base = sofaRect ?? { x: 0, y: 0, w: 0, d: 0 }
      const rect = alongWidth
        ? { x: base.x + base.w + 300, y: base.y + i * (chair.dims.d + 200), w: chair.dims.w, d: chair.dims.d }
        : { x: base.x + i * (chair.dims.d + 200), y: base.y + base.d + 300, w: chair.dims.d, d: chair.dims.w }
      placed.push({ key: `${chair.key}-${i}`, name: chair.name, ...clampRect(rect, roomW, roomD) })
    })
  return placed
}

/** 摆放示意矩形定位（mm → 相对户型图百分比）。 */
export function placementStyle(item: PlacementItem, room: EditableRoom) {
  const bbox = room.bbox
  if (!bbox || !room.widthMm || !room.depthMm) return {}
  return {
    left: `${(bbox.x + (item.x / room.widthMm) * bbox.w) * 100}%`,
    top: `${(bbox.y + (item.y / room.depthMm) * bbox.h) * 100}%`,
    width: `${(item.w / room.widthMm) * bbox.w * 100}%`,
    height: `${(item.d / room.depthMm) * bbox.h * 100}%`
  }
}
