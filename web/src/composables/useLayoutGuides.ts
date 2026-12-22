import type { Ref } from 'vue'
import { computed } from 'vue'
import { cameraSize } from '@/utils/manualCanvasCamera'
import {
  manualRectContainedByUnion, manualPlacementZones, manualPolygonSegments, manualRectsOverlap,
  manualZoneWallClearances, unionManualRects
} from '@/utils/manualLayoutGeometry'
import type { ManualFloorPlanLayout, ManualLayoutRect, ManualLayoutRoom } from '@/types/floorPlan'
import { buildDimensionVisual } from '@/components/floorplan/layoutDimensions'

function handlesFor(part?: ManualLayoutRect | null) {
  if (!part) return []
  const centerX = part.x + part.w / 2
  const centerY = part.y + part.h / 2
  return [
    { position: 'nw' as const, x: part.x, y: part.y },
    { position: 'n' as const, x: centerX, y: part.y },
    { position: 'ne' as const, x: part.x + part.w, y: part.y },
    { position: 'e' as const, x: part.x + part.w, y: centerY },
    { position: 'se' as const, x: part.x + part.w, y: part.y + part.h },
    { position: 's' as const, x: centerX, y: part.y + part.h },
    { position: 'sw' as const, x: part.x, y: part.y + part.h },
    { position: 'w' as const, x: part.x, y: centerY }
  ]
}

interface Options {
  props: { layout: ManualFloorPlanLayout }
  selectedRoom: Ref<ManualLayoutRoom | null | undefined>
  selectedPart: Ref<ManualLayoutRect | null | undefined>
  selectedZone: Ref<ManualLayoutRect | null | undefined>
  canvasPixelSize: Ref<{ width: number; height: number }>
  zoom: Ref<number>
  panX: Ref<number>
  panY: Ref<number>
  tool: Ref<string>
  furnitureOutsideIds: Ref<Set<string>>
}

export function useLayoutGuides({
  props, selectedRoom, selectedPart, selectedZone, canvasPixelSize, zoom, panX, panY, tool,
  furnitureOutsideIds
}: Options) {
  const handleSize = computed(() => 180 / zoom.value)
  const resizeHandles = computed(() => handlesFor(selectedPart.value))
  const zoneResizeHandles = computed(() => handlesFor(selectedZone.value))

  const dimensionGuide = computed(() => {
    const part = selectedPart.value
    if (!part) return null
    const offset = 300 / zoom.value
    const labelOffset = 150 / zoom.value
    const tick = 70 / zoom.value
    const above = part.y - panY.value >= offset * 2
    const left = part.x - panX.value >= offset * 2
    const horizontalY = above ? part.y - offset : part.y + part.h + offset
    const verticalX = left ? part.x - offset : part.x + part.w + offset
    return {
      horizontalY,
      horizontalTextY: horizontalY + (above ? -labelOffset : labelOffset),
      verticalX,
      verticalTextX: verticalX + (left ? -labelOffset : labelOffset),
      tick
    }
  })

  const dimensionFontSize = computed(() => 160 / zoom.value)

  const cameraViewport = computed(() => ({
    widthPx: canvasPixelSize.value.width,
    heightPx: canvasPixelSize.value.height,
    initialWidthMm: props.layout.canvas.widthMm,
    initialHeightMm: props.layout.canvas.heightMm
  }))
  const zoomLabel = computed(() => {
    const percent = zoom.value * 100
    return `${percent >= 10 ? Math.round(percent) : Number(percent.toPrecision(3))}%`
  })
  const visibleSize = computed(() => cameraSize(cameraViewport.value, zoom.value))
  const viewBox = computed(() => `${panX.value} ${panY.value} ${visibleSize.value.width} ${visibleSize.value.height}`)
  const gridPixels = computed(() => props.layout.canvas.gridMm * Math.min(
    canvasPixelSize.value.width / visibleSize.value.width,
    canvasPixelSize.value.height / visibleSize.value.height
  ))
  const showMinorGrid = computed(() => gridPixels.value >= 7)
  const showMajorGrid = computed(() => gridPixels.value * 5 >= 9)

  const roomResults = computed(() => new Map(
    props.layout.rooms.map(room => [room.clientId, unionManualRects(room.parts)])
  ))

  const roomDimensionGuides = computed(() => {
    const room = selectedRoom.value
    if (!room || tool.value === 'edit-parts') return []
    const polygon = roomResults.value.get(room.clientId)?.polygon ?? []
    return manualPolygonSegments(polygon).map(segment => buildDimensionVisual(segment, {
      zoom: zoom.value, panX: panX.value, panY: panY.value, ...visibleSize.value
    }))
  })

  const wallClearances = computed(() => {
    const room = selectedRoom.value
    if (!room || !selectedZone.value || !roomResults.value.get(room.clientId)?.valid ||
        !manualRectContainedByUnion(selectedZone.value, room.parts)) return []
    return manualZoneWallClearances(selectedZone.value, roomResults.value.get(room.clientId)?.polygon ?? [])
  })

  const wallClearanceLabels = { top: '上方', right: '右侧', bottom: '下方', left: '左侧' }

  const overlapRoomIds = computed(() => {
    const ids = new Set<string>()
    props.layout.rooms.forEach((room, index) => {
      props.layout.rooms.slice(index + 1).forEach(other => {
        if (manualRectsOverlap(room.parts, other.parts)) {
          ids.add(room.clientId)
          ids.add(other.clientId)
        }
      })
    })
    return ids
  })

  const layoutProblems = computed(() => {
    const problems: string[] = []
    props.layout.rooms.forEach(room => {
      const result = roomResults.value.get(room.clientId)
      if (!result?.valid) problems.push(`${room.label || '未命名空间'}：${result?.reason ?? '轮廓无效'}`)
      manualPlacementZones(room).forEach((zone, index) => {
        if (!manualRectContainedByUnion(zone, room.parts)) {
          problems.push(`${room.label || '未命名空间'}：布置区 ${index + 1} 必须完全位于空间轮廓内`)
        }
      })
    })
    if (overlapRoomIds.value.size > 0) problems.push('不同空间之间存在面积重叠，请调整或执行合并')
    if (furnitureOutsideIds.value.size > 0) problems.push(`${furnitureOutsideIds.value.size} 件规划家具超出所属空间，请调整位置或尺寸`)
    return problems
  })

  return {
    handleSize, resizeHandles, zoneResizeHandles, dimensionGuide, dimensionFontSize, cameraViewport,
    zoomLabel, visibleSize, viewBox, showMinorGrid, showMajorGrid, roomResults, roomDimensionGuides,
    wallClearances, wallClearanceLabels, overlapRoomIds, layoutProblems
  }
}
