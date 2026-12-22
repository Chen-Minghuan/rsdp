import type { DesignerFloorPlanFurniture, DesignerFloorPlanRoom, FloorPlanBBox, FloorPlanPolygon } from '~/types/floorPlan'

/**
 * AI 户型搭配流程页（/ai-match）：
 * 图片/PDF 保持游客同步识别；DWG/DXF 与图片+CAD 双文件模式同时支持游客临时凭证链路
 * 和登录设计师 /floor-plan/** 持久化链路，设计师可继续保存空间校对结果与历史记录。
 */

export interface AnalyzeRoom {
  roomId?: string
  roomType: string
  roomName: string
  widthMm?: number | null
  depthMm?: number | null
  areaM2?: number | null
  dimensionText?: string | null
  confidence: string
  bbox?: FloorPlanBBox | null
  polygon?: FloorPlanPolygon | null
  labelPoint?: { x: number, y: number } | null
}

export interface SchemeItem {
  rspuId: string
  productName?: string
  categoryPath?: string
  positioningLabel?: string
  retailPrice?: number
  primaryImageUrl?: string
}

export interface SchemeResult {
  reasoning?: string
  totalRetailPrice?: number
  items: SchemeItem[]
}

export interface AnalyzeResponse {
  rooms: AnalyzeRoom[]
}

/** 上传限制与后端 ImageUploadValidator 一致：jpg/png/pdf ≤10MB（accept 属性可被绕过，必须 JS 层校验） */
export const ACCEPT_TYPES = ['image/jpeg', 'image/png', 'application/pdf']
export const MAX_FILE_SIZE = 10 * 1024 * 1024
export const MAX_CAD_FILE_SIZE = 20 * 1024 * 1024

export const ROOM_TYPE_OPTIONS = [
  { value: 'LIVING_ROOM', label: '客厅' },
  { value: 'DINING_ROOM', label: '餐厅' },
  { value: 'BEDROOM', label: '卧室' },
  { value: 'KITCHEN', label: '厨房' },
  { value: 'BATHROOM', label: '卫生间' },
  { value: 'BALCONY', label: '阳台' },
  { value: 'STUDY_ROOM', label: '书房' },
  { value: 'HALLWAY', label: '过道' },
  { value: 'OTHER', label: '其他' }
]

export function isPdfFile(file: File): boolean {
  return file.type === 'application/pdf' || /\.pdf$/i.test(file.name)
}

export function isCadFile(file: File): boolean {
  return /\.(dwg|dxf)$/i.test(file.name)
}

export function mapDesignerRoom(room: DesignerFloorPlanRoom): AnalyzeRoom {
  const option = ROOM_TYPE_OPTIONS.find(item => item.value === room.roomType)
  return {
    roomId: room.roomId,
    roomType: room.roomType,
    roomName: room.label || option?.label || room.roomType,
    widthMm: room.widthMm,
    depthMm: room.depthMm,
    areaM2: room.areaM2,
    dimensionText: room.dimensionText,
    confidence: room.dimensionConfidence || 'low',
    bbox: room.bbox,
    polygon: room.polygon,
    labelPoint: room.labelPoint
  }
}

const FURNITURE_CATEGORY_TEXT: Record<string, string> = {
  SOFA: '沙发', BED: '床', TABLE: '桌几', CHAIR: '椅凳', CABINET: '柜类',
  DESK: '书桌', TV_CABINET: '电视柜', NIGHTSTAND: '床头柜', BENCH: '长凳',
  OTHER: '其他', UNKNOWN: '待识别'
}

export function furnitureCategoryText(category: string): string {
  return FURNITURE_CATEGORY_TEXT[category] ?? category
}

export function furnitureDimsText(item: DesignerFloorPlanFurniture): string {
  const w = item.geometryWidthMm, d = item.geometryDepthMm
  if (!w || !d) return '暂无尺寸'
  const area = (w * d / 1e6).toFixed(2)
  return `${w}×${d}mm · ${area}㎡`
}

export function visionBadgeClass(item: DesignerFloorPlanFurniture): string {
  const c = item.visionConfidence
  if (c == null) return ''
  return c >= 0.85 ? 'vis-high' : c >= 0.6 ? 'vis-mid' : 'vis-low'
}

/** 家具占地轮廓缩略图 viewBox（毫米坐标 + 10% 边距）。 */
export function furnitureThumbViewBox(item: DesignerFloorPlanFurniture): string {
  const poly = item.footprintPolygon
  if (!poly || poly.length === 0) return '0 0 100 100'
  const xs = poly.map(p => p[0])
  const ys = poly.map(p => p[1])
  const minX = Math.min(...xs), maxX = Math.max(...xs)
  const minY = Math.min(...ys), maxY = Math.max(...ys)
  const margin = Math.max(maxX - minX, maxY - minY, 1) * 0.1
  return `${minX - margin} ${minY - margin} ${(maxX - minX) + margin * 2} ${(maxY - minY) + margin * 2}`
}

export function furnitureThumbPoints(item: DesignerFloorPlanFurniture): string {
  return (item.footprintPolygon ?? []).map(p => `${p[0]},${p[1]}`).join(' ')
}
