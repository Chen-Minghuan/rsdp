import { computed } from 'vue'
import type { EditableRoom, FloorPlanDrawingBounds } from '@/types/floorPlan'
import type { EditableFurniture, SceneTargetCandidate } from '@/types/floorPlanScene'
import { furnitureAnchorMm, isFurnitureOutOfScene, mmPointToNormalized } from '@/utils/floorPlanScene'
import { parsePolygonPoints } from '@/components/floorplan/roomGeometry'

interface Drawing {
  rooms: EditableRoom[]
  furniture?: EditableFurniture[]
  drawingBounds?: FloorPlanDrawingBounds | null
}

export function useDrawingOverlays(props: Drawing) {
  const polygonRooms = computed(() =>
    props.rooms.filter(r => r.polygon && (r.polygon as unknown[]).length > 0)
  )

  /** 毫米坐标 → 归一化（drawingBounds 为基准）。CAD 坐标系 y 轴向上、图片像素 y 轴向下，必须翻转 y。 */
  function normalizePolygonPoint(p: { x: number; y: number }): { x: number; y: number } {
    return mmPointToNormalized(p, props.drawingBounds as FloorPlanDrawingBounds)
  }

  /** SVG points 属性（viewBox 0 0 100 100 百分比坐标）。 */
  function polygonPointsAttr(room: EditableRoom): string {
    return parsePolygonPoints(room.polygon)
      .map(p => {
        const n = normalizePolygonPoint(p)
        return `${n.x * 100},${n.y * 100}`
      })
      .join(' ')
  }

  /** 多边形质心（归一化），代号/面积标签锚点。 */
  function polygonCentroid(room: EditableRoom): { x: number; y: number } {
    if (room.labelPoint) return normalizePolygonPoint(room.labelPoint)
    const pts = parsePolygonPoints(room.polygon)
    if (pts.length === 0) return { x: 0.5, y: 0.5 }
    let sx = 0
    let sy = 0
    pts.forEach(p => {
      const n = normalizePolygonPoint(p)
      sx += n.x
      sy += n.y
    })
    return { x: sx / pts.length, y: sy / pts.length }
  }

  // ---------- 家具叠加层（CAD Scene 通道；与多边形共用 drawingBounds 换算与 y 翻转） ----------

  /** 可绘制家具（有占地轮廓或锚点且未超界）；list-only 项（无几何）与超界误检项不上画布。 */
  const drawableFurniture = computed(() =>
    (props.furniture ?? []).filter(f =>
      ((f.footprintPolygon && f.footprintPolygon.length >= 3) || f.position) &&
      !isFurnitureOutOfScene(f, props.drawingBounds)
    )
  )

  /** 家具占地轮廓 SVG points 属性（嵌套点对，毫米 → 归一化百分比）。 */
  function furniturePointsAttr(item: EditableFurniture): string {
    return (item.footprintPolygon ?? [])
      .filter(p => Array.isArray(p) && typeof p[0] === 'number' && typeof p[1] === 'number')
      .map(p => {
        const n = normalizePolygonPoint({ x: p[0], y: p[1] })
        return `${n.x * 100},${n.y * 100}`
      })
      .join(' ')
  }

  /** 家具锚点（轮廓质心 ?? position）的归一化定位（标签/无轮廓标记用）。 */
  function furnitureAnchorStyle(item: EditableFurniture) {
    const anchor = furnitureAnchorMm(item)
    if (!anchor) return {}
    const n = normalizePolygonPoint(anchor)
    return { left: `${n.x * 100}%`, top: `${n.y * 100}%` }
  }
  // ---------- 目标场景候选叠加框 ----------

  /** 候选范围框（毫米 bounds → 归一化百分比矩形；y 翻转）。 */
  function candidateBoundsStyle(candidate: SceneTargetCandidate) {
    const b = props.drawingBounds as FloorPlanDrawingBounds
    const spanX = b.maxX - b.minX || 1
    const spanY = b.maxY - b.minY || 1
    return {
      left: `${((candidate.bounds.minX - b.minX) / spanX) * 100}%`,
      top: `${(1 - (candidate.bounds.maxY - b.minY) / spanY) * 100}%`,
      width: `${((candidate.bounds.maxX - candidate.bounds.minX) / spanX) * 100}%`,
      height: `${((candidate.bounds.maxY - candidate.bounds.minY) / spanY) * 100}%`
    }
  }

  return {
    polygonRooms, polygonPointsAttr, polygonCentroid, drawableFurniture, furniturePointsAttr,
    furnitureAnchorStyle, candidateBoundsStyle
  }
}
