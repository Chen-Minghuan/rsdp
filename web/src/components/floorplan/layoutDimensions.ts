import type { FurnitureTemplate } from '@/utils/manualFurniture'
import type { ManualPolygonSegment } from '@/utils/manualLayoutGeometry'
import type { ManualFurnitureItem } from '@/types/floorPlan'

interface DimensionVisual {
  key: string
  x1: number
  y1: number
  x2: number
  y2: number
  sourceX1: number
  sourceY1: number
  sourceX2: number
  sourceY2: number
  tick1X1: number
  tick1Y1: number
  tick1X2: number
  tick1Y2: number
  tick2X1: number
  tick2Y1: number
  tick2X2: number
  tick2Y2: number
  textX: number
  textY: number
  rotation: number
  label: string
  fontSize: number
}

export function buildDimensionVisual(segment: ManualPolygonSegment, viewport: { zoom: number; panX: number; panY: number; width: number; height: number }): DimensionVisual {
  const offset = 220 / viewport.zoom
  const labelOffset = 100 / viewport.zoom
  const tick = 55 / viewport.zoom
  const margin = 80 / viewport.zoom
  let normalX = segment.outwardX
  let normalY = segment.outwardY
  const midpointX = (segment.from.x + segment.to.x) / 2
  const midpointY = (segment.from.y + segment.to.y) / 2
  const candidateX = midpointX + normalX * (offset + labelOffset)
  const candidateY = midpointY + normalY * (offset + labelOffset)
  if (candidateX < viewport.panX + margin || candidateX > viewport.panX + viewport.width - margin ||
      candidateY < viewport.panY + margin || candidateY > viewport.panY + viewport.height - margin) {
    normalX *= -1
    normalY *= -1
  }
  const x1 = segment.from.x + normalX * offset
  const y1 = segment.from.y + normalY * offset
  const x2 = segment.to.x + normalX * offset
  const y2 = segment.to.y + normalY * offset
  return {
    key: `${segment.from.x}-${segment.from.y}-${segment.to.x}-${segment.to.y}`,
    x1,
    y1,
    x2,
    y2,
    sourceX1: segment.from.x,
    sourceY1: segment.from.y,
    sourceX2: segment.to.x,
    sourceY2: segment.to.y,
    tick1X1: x1 - normalX * tick,
    tick1Y1: y1 - normalY * tick,
    tick1X2: x1 + normalX * tick,
    tick1Y2: y1 + normalY * tick,
    tick2X1: x2 - normalX * tick,
    tick2Y1: y2 - normalY * tick,
    tick2X2: x2 + normalX * tick,
    tick2Y2: y2 + normalY * tick,
    textX: midpointX + normalX * (offset + labelOffset),
    textY: midpointY + normalY * (offset + labelOffset),
    rotation: segment.orientation === 'vertical' ? -90 : 0,
    label: `${Math.round(segment.lengthMm).toLocaleString()} mm`,
    fontSize: (segment.lengthMm < 700 ? 105 : 160) / viewport.zoom
  }
}

export function thumbnailItem(template: FurnitureTemplate): ManualFurnitureItem {
  return {
    id: `thumbnail-${template.id}`,
    templateId: template.id,
    roomClientId: '',
    xMm: template.widthMm / 2,
    yMm: template.depthMm / 2,
    widthMm: template.widthMm,
    depthMm: template.depthMm,
    rotationDeg: 0,
    ...(template.kind === 'l-desk' || template.kind === 'rounded-l-desk' || template.kind === 'u-desk' ? { wingWidthMm: 550 } : {}),
    ...(template.heightMm ? { heightMm: template.heightMm } : {})
  }
}

export function thumbnailViewBox(template: FurnitureTemplate): string {
  const padding = Math.max(template.widthMm, template.depthMm) * 0.09
  return `${-padding} ${-padding} ${template.widthMm + padding * 2} ${template.depthMm + padding * 2}`
}
