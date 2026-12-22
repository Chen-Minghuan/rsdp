<script setup lang="ts">
import { NButton, NInput, NInputNumber, NSelect } from 'naive-ui'
import { computed, ref, toRaw, watch } from 'vue'
import { useResizeObserver } from '@vueuse/core'
import { fitCamera, zoomCameraAt } from '@/utils/manualCanvasCamera'
import {
  furnitureCatalogTemplates, furnitureById, furnitureBounds, furnitureCategories, furnitureInsideRoom,
  furnitureOverlap, newFurnitureItem
} from '@/utils/manualFurniture'
import {
  manualRectContainedByUnion, manualPlacementZones, updateManualLayoutPart, updateManualPlacementZone,
  setManualPlacementZones, polygonPath, unionManualRects
} from '@/utils/manualLayoutGeometry'
import type { ManualFloorPlanLayout, ManualFurnitureItem, ManualLayoutRect, ManualLayoutRoom } from '@/types/floorPlan'
import { thumbnailItem, thumbnailViewBox } from '@/components/floorplan/layoutDimensions'
import { useFurnitureEditing } from '@/components/floorplan/useFurnitureEditing'
import { useLayoutGuides } from '@/composables/useLayoutGuides'
import ManualFurnitureGlyph from './ManualFurnitureGlyph.vue'

interface Props {
  layout: ManualFloorPlanLayout
  roomTypeOptions: Array<{ label: string; value: string }>
  readonly?: boolean
  /** 户型已确认时锁定空间几何，但仍允许编辑规划家具。 */
  geometryReadonly?: boolean
}

const props = defineProps<Props>()
const emit = defineEmits<{
  'update:layout': [layout: ManualFloorPlanLayout]
}>()

type Tool = 'select' | 'pan' | 'draw-room' | 'draw-part' | 'placement' | 'edit-parts' | 'edit-zone' | 'furniture'
type ResizeHandle = 'n' | 'ne' | 'e' | 'se' | 's' | 'sw' | 'w' | 'nw'
const tool = ref<Tool>('select')
const selectedRoomIds = ref<string[]>([])
const selectedPartId = ref<string | null>(null)
const selectedZoneIndex = ref(0)
const selectedFurnitureId = ref<string | null>(null)
const selectedFurnitureIds = ref<string[]>([])
const selectedTemplateId = ref<string | null>(null)
const furniturePreview = ref<{ id: string; xMm: number; yMm: number } | null>(null)
const history = ref<ManualFloorPlanLayout[]>([])
const future = ref<ManualFloorPlanLayout[]>([])
const svgRef = ref<SVGSVGElement | null>(null)
const propertiesRef = ref<HTMLElement | null>(null)
const canvasPixelSize = ref({ width: 1000, height: 700 })
const initialFitDone = ref(false)
const zoom = ref(1)
const panX = ref(0)
const panY = ref(0)
const draftRect = ref<ManualLayoutRect | null>(null)
const editingZone = ref<{ roomId: string; index: number } | null>(null)
const roomMoveOffset = ref<{ roomId: string; dx: number; dy: number } | null>(null)
const editFeedback = ref<{ type: 'error' | 'success'; message: string } | null>(null)
const showPlacementZone = ref(true)
const showWallClearances = ref(false)

useResizeObserver(svgRef, entries => {
  const size = entries[0]?.contentRect
  if (size?.width && size.height) {
    canvasPixelSize.value = { width: size.width, height: size.height }
    if (!initialFitDone.value) {
      initialFitDone.value = true
      resetView()
    }
  }
})

type DragState =
  | { kind: 'draw'; startX: number; startY: number }
  | { kind: 'move-part'; roomId: string; partId: string; startX: number; startY: number; original: ManualLayoutRect }
  | { kind: 'move-room'; roomId: string; startX: number; startY: number; originalParts: ManualLayoutRect[]; dx: number; dy: number }
  | { kind: 'resize'; roomId: string; partId: string; handle: ResizeHandle; original: ManualLayoutRect }
  | { kind: 'move-zone'; roomId: string; zoneIndex: number; startX: number; startY: number; original: ManualLayoutRect }
  | { kind: 'resize-zone'; roomId: string; zoneIndex: number; handle: ResizeHandle; original: ManualLayoutRect }
  | { kind: 'pan'; screenX: number; screenY: number; originalX: number; originalY: number }
  | { kind: 'move-furniture'; itemId: string; startX: number; startY: number; original: ManualFurnitureItem }
let drag: DragState | null = null

const selectedRoom = computed(() => {
  if (selectedRoomIds.value.length !== 1) return null
  return props.layout.rooms.find(room => room.clientId === selectedRoomIds.value[0]) ?? null
})
const geometryLocked = computed(() => props.readonly || props.geometryReadonly)
const furnitureItems = computed(() => props.layout.furniture ?? [])
const selectedFurniture = computed(() => selectedFurnitureIds.value.length === 1
  ? furnitureItems.value.find(item => item.id === selectedFurnitureId.value) ?? null : null)
const selectedFurnitureItems = computed(() => selectedFurnitureIds.value
  .map(id => furnitureItems.value.find(item => item.id === id))
  .filter((item): item is ManualFurnitureItem => item !== undefined))
const selectedFurnitureTemplate = computed(() => selectedFurniture.value ? furnitureById.get(selectedFurniture.value.templateId) : null)
const selectedFurnitureBounds = computed(() => selectedFurniture.value ? furnitureBounds(renderedFurniture(selectedFurniture.value)) : null)
const furnitureOutsideIds = computed(() => new Set(furnitureItems.value.filter(item => {
  const room = props.layout.rooms.find(candidate => candidate.clientId === item.roomClientId)
  return !room || !furnitureInsideRoom(item, room)
}).map(item => item.id)))
const furnitureOverlapIds = computed(() => {
  const ids = new Set<string>()
  furnitureItems.value.forEach((item, index) => furnitureItems.value.slice(index + 1).forEach(other => {
    if (item.roomClientId === other.roomClientId && furnitureOverlap(item, other)) {
      ids.add(item.id)
      ids.add(other.id)
    }
  }))
  return ids
})

const selectedPart = computed(() => {
  if (!selectedRoom.value || !selectedPartId.value) return null
  return selectedRoom.value.parts.find(part => part.id === selectedPartId.value) ?? null
})

const selectedZones = computed(() => selectedRoom.value ? manualPlacementZones(selectedRoom.value) : [])
const selectedZone = computed(() => selectedZones.value[selectedZoneIndex.value] ?? selectedZones.value[0] ?? null)

const {
  handleSize, resizeHandles, zoneResizeHandles, dimensionGuide, dimensionFontSize, cameraViewport,
  zoomLabel, visibleSize, viewBox, showMinorGrid, showMajorGrid, roomResults, roomDimensionGuides,
  wallClearances, wallClearanceLabels, overlapRoomIds, layoutProblems
} = useLayoutGuides({
  props, selectedRoom, selectedPart, selectedZone, canvasPixelSize, zoom, panX, panY, tool,
  furnitureOutsideIds
})

const selectedRoomNumber = computed(() => {
  if (!selectedRoom.value) return null
  const index = props.layout.rooms.findIndex(room => room.clientId === selectedRoom.value?.clientId)
  return index >= 0 ? String(index + 1).padStart(2, '0') : null
})

const activeToolDescription = computed(() => ({
  select: '点选完整空间并整体拖动，外轮廓会标出每一段长度',
  pan: '拖动画布查看任意方向；也可用鼠标中键平移',
  'draw-room': '在画布上拖出一个新空间',
  'draw-part': '拖出矩形并与当前空间相交或共边',
  placement: '在空间内部框出新布置区；新画的区域会保留已有区域',
  'edit-zone': '点击布置区拖动位置；拖动四角或边中控制点调整大小',
  'edit-parts': '选择组成块后，可单独移动、缩放或精确输入尺寸',
  furniture: selectedFurnitureIds.value.length > 1
    ? `已选 ${selectedFurnitureIds.value.length} 件家具，可在右侧快捷排布`
    : selectedTemplateId.value ? '点击空间内放置所选图例；尺寸可在右侧修改'
      : '点击已摆放家具可拖动；Shift / Ctrl 点击可多选后快捷排布'
}[tool.value]))

watch(
  () => props.layout.rooms.map(room => `${room.clientId}:${room.parts.map(part => part.id).join(',')}`),
  () => {
    const roomIds = props.layout.rooms.map(room => room.clientId)
    const stillSelected = selectedRoomIds.value.filter(id => roomIds.includes(id))
    selectedRoomIds.value = stillSelected.length ? stillSelected : roomIds.slice(0, 1)
    const room = selectedRoom.value
    if (tool.value !== 'edit-parts' || !room?.parts.some(part => part.id === selectedPartId.value)) {
      selectedPartId.value = null
    }
  },
  { immediate: true }
)

watch(tool, value => {
  if (value !== 'edit-parts') selectedPartId.value = null
  if (value !== 'furniture') selectedTemplateId.value = null
})

watch(() => props.geometryReadonly, locked => {
  if (locked && !props.readonly) tool.value = 'furniture'
}, { immediate: true })

watch(() => selectedRoom.value?.clientId, () => { selectedZoneIndex.value = 0 }, { flush: 'sync' })
watch(selectedFurnitureId, id => {
  if (id) propertiesRef.value?.scrollTo({ top: 0, behavior: 'smooth' })
})
watch(() => furnitureItems.value.map(item => item.id).join(','), () => {
  const ids = new Set(furnitureItems.value.map(item => item.id))
  selectedFurnitureIds.value = selectedFurnitureIds.value.filter(id => ids.has(id))
  if (!selectedFurnitureId.value || !ids.has(selectedFurnitureId.value)) {
    selectedFurnitureId.value = selectedFurnitureIds.value.at(-1) ?? null
  }
})

function selectFurniture(ids: string[]) {
  selectedFurnitureIds.value = ids
  selectedFurnitureId.value = ids.at(-1) ?? null
}

function cloneLayout(layout = props.layout): ManualFloorPlanLayout {
  return structuredClone(toRaw(layout))
}

function commit(next: ManualFloorPlanLayout) {
  if (!props.geometryReadonly && !props.readonly) {
    next.version = 3
    next.canvas.mode = 'unbounded'
  }
  history.value.push(cloneLayout())
  if (history.value.length > 80) history.value.shift()
  future.value = []
  emit('update:layout', next)
}

function undo() {
  const previous = history.value.pop()
  if (!previous) return
  future.value.push(cloneLayout())
  emit('update:layout', previous)
}

function redo() {
  const next = future.value.pop()
  if (!next) return
  history.value.push(cloneLayout())
  emit('update:layout', next)
}

function handleEditorKeydown(event: KeyboardEvent) {
  if (props.readonly || !(event.ctrlKey || event.metaKey) || event.altKey) return
  const target = event.target
  if (target instanceof Element && target.closest('input, textarea, [contenteditable="true"]')) return
  const key = event.key.toLowerCase()
  if (key === 'z' && !event.shiftKey && history.value.length) {
    event.preventDefault()
    undo()
  } else if (((key === 'z' && event.shiftKey) || key === 'y') && future.value.length) {
    event.preventDefault()
    redo()
  }
}

function focusCanvas() {
  svgRef.value?.focus({ preventScroll: true })
}

function handleCanvasPointerCapture(event: PointerEvent) {
  focusCanvas()
  if (event.button !== 1) return
  event.preventDefault()
  event.stopPropagation()
  drag = { kind: 'pan', screenX: event.clientX, screenY: event.clientY,
    originalX: panX.value, originalY: panY.value }
  capturePointer(event)
}

function snap(value: number): number {
  const grid = props.layout.canvas.gridMm
  return Math.round(value / grid) * grid
}

function activateTool(nextTool: Tool) {
  if (geometryLocked.value && !['furniture', 'pan', 'select'].includes(nextTool)) return
  editFeedback.value = null
  tool.value = nextTool
  if (nextTool === 'edit-parts') selectedPartId.value = null
}

function togglePlacementZone() {
  showPlacementZone.value = !showPlacementZone.value
  if (!showPlacementZone.value) showWallClearances.value = false
}

function showFeedback(type: 'error' | 'success', message: string) {
  editFeedback.value = { type, message }
}

function validateRoomAfterPartEdit(room: ManualLayoutRoom): string | null {
  const result = unionManualRects(room.parts)
  if (!result.valid) return result.reason ?? '调整后无法形成完整空间轮廓'
  if (manualPlacementZones(room).some(zone => !manualRectContainedByUnion(zone, room.parts))) {
    return '调整后布置区会超出空间，已恢复原状态'
  }
  return null
}

function applyPartEdit(roomId: string, partId: string, rect: ManualLayoutRect) {
  const next = cloneLayout()
  const room = next.rooms.find(item => item.clientId === roomId)
  if (!room || !updateManualLayoutPart(room, partId, rect)) return
  const problem = validateRoomAfterPartEdit(room)
  if (problem) {
    showFeedback('error', `${problem}，本次修改未保存`)
    return
  }
  commit(next)
  showFeedback('success', '组成块已更新，空间外轮廓保持完整')
}

function applyZoneEdit(roomId: string, zoneIndex: number, rect: ManualLayoutRect) {
  const next = cloneLayout()
  const room = next.rooms.find(item => item.clientId === roomId)
  if (!room) return
  const original = manualPlacementZones(room)[zoneIndex]
  if (!original || (original.x === rect.x && original.y === rect.y &&
      original.w === rect.w && original.h === rect.h)) return
  if (!updateManualPlacementZone(room, zoneIndex, rect)) {
    showFeedback('error', '布置区必须完整留在当前空间内，本次调整已撤销')
    return
  }
  commit(next)
  showFeedback('success', `布置区 ${zoneIndex + 1} 已更新`)
}

function roomTransform(roomId: string): string | undefined {
  const preview = roomMoveOffset.value
  return preview?.roomId === roomId ? `translate(${preview.dx} ${preview.dy})` : undefined
}

function worldPoint(event: PointerEvent): { x: number; y: number } | null {
  const svg = svgRef.value
  if (!svg) return null
  const matrix = svg.getScreenCTM()
  if (!matrix) return null
  const screenPoint = svg.createSVGPoint()
  screenPoint.x = event.clientX
  screenPoint.y = event.clientY
  const point = screenPoint.matrixTransform(matrix.inverse())
  return {
    x: snap(point.x),
    y: snap(point.y)
  }
}

function beginCanvasPointer(event: PointerEvent) {
  if (props.readonly) return
  if (tool.value === 'pan') {
    drag = { kind: 'pan', screenX: event.clientX, screenY: event.clientY, originalX: panX.value, originalY: panY.value }
    capturePointer(event)
    return
  }
  if (tool.value === 'select') {
    selectedRoomIds.value = []
    selectedPartId.value = null
    selectFurniture([])
    return
  }
  if (tool.value === 'furniture') {
    const point = worldPoint(event)
    if (point && selectedTemplateId.value) placeFurniture(selectedTemplateId.value, point.x, point.y)
    else selectFurniture([])
    return
  }
  if (geometryLocked.value) return
  if (tool.value === 'edit-zone') return
  if ((tool.value === 'draw-part' || tool.value === 'placement') && !selectedRoom.value) return
  const point = worldPoint(event)
  if (!point) return
  draftRect.value = { id: null, x: point.x, y: point.y, w: 0, h: 0 }
  drag = { kind: 'draw', startX: point.x, startY: point.y }
  capturePointer(event)
}

function capturePointer(event: PointerEvent) {
  svgRef.value?.setPointerCapture(event.pointerId)
}

function isMultiSelectEvent(event: MouseEvent | PointerEvent): boolean {
  return event.shiftKey || event.ctrlKey || event.metaKey
}

function beginRoomMove(event: PointerEvent, room: ManualLayoutRoom) {
  event.stopPropagation()
  if (props.readonly) {
    selectRoom(event, room)
    return
  }
  if (tool.value === 'furniture') {
    selectedRoomIds.value = [room.clientId]
    beginCanvasPointer(event)
    return
  }
  if (geometryLocked.value) {
    selectRoom(event, room)
    return
  }
  if (tool.value !== 'select') {
    beginCanvasPointer(event)
    return
  }
  if (isMultiSelectEvent(event)) {
    selectRoom(event, room)
    return
  }
  selectRoom(event, room)
  const result = roomResults.value.get(room.clientId)
  if (!result?.valid) {
    showFeedback('error', '该空间轮廓当前无效，请进入“编辑轮廓”修复组成块')
    return
  }
  const point = worldPoint(event)
  if (!point) return
  drag = {
    kind: 'move-room',
    roomId: room.clientId,
    startX: point.x,
    startY: point.y,
    originalParts: room.parts.map(part => ({ ...part })),
    dx: 0,
    dy: 0
  }
  roomMoveOffset.value = { roomId: room.clientId, dx: 0, dy: 0 }
  capturePointer(event)
}

function beginPartMove(event: PointerEvent, room: ManualLayoutRoom, part: ManualLayoutRect) {
  event.stopPropagation()
  if (props.readonly) return
  if (tool.value !== 'edit-parts') {
    if (tool.value === 'select') {
      selectRoom(event, room)
      if (!roomResults.value.get(room.clientId)?.valid) {
        showFeedback('error', '该空间轮廓当前无效，请进入“编辑轮廓”修复组成块')
      }
      return
    }
    beginCanvasPointer(event)
    return
  }
  if (isMultiSelectEvent(event)) {
    selectRoom(event, room)
    return
  }
  selectRoom(event, room, part.id ?? null)
  if (!part.id) return
  const point = worldPoint(event)
  if (!point) return
  drag = { kind: 'move-part', roomId: room.clientId, partId: part.id, startX: point.x, startY: point.y, original: { ...part } }
  capturePointer(event)
}

function beginPartResize(event: PointerEvent, handle: ResizeHandle) {
  event.stopPropagation()
  if (isMultiSelectEvent(event) && selectedRoom.value) {
    selectRoom(event, selectedRoom.value)
    return
  }
  if (props.readonly || tool.value !== 'edit-parts' || !selectedRoom.value || !selectedPart.value?.id) return
  drag = {
    kind: 'resize',
    roomId: selectedRoom.value.clientId,
    partId: selectedPart.value.id,
    handle,
    original: { ...selectedPart.value }
  }
  capturePointer(event)
}

function beginZoneMove(event: PointerEvent, room: ManualLayoutRoom, index: number) {
  event.stopPropagation()
  if (props.readonly || tool.value !== 'edit-zone') return
  selectedRoomIds.value = [room.clientId]
  selectedZoneIndex.value = index
  const original = manualPlacementZones(room)[index]
  const point = worldPoint(event)
  if (!original || !point) return
  drag = { kind: 'move-zone', roomId: room.clientId, zoneIndex: index,
    startX: point.x, startY: point.y, original: { ...original } }
  editingZone.value = { roomId: room.clientId, index }
  draftRect.value = { ...original }
  capturePointer(event)
}

function beginZoneResize(event: PointerEvent, handle: ResizeHandle) {
  event.stopPropagation()
  if (props.readonly || tool.value !== 'edit-zone' || !selectedRoom.value || !selectedZone.value) return
  drag = { kind: 'resize-zone', roomId: selectedRoom.value.clientId,
    zoneIndex: selectedZoneIndex.value, handle, original: { ...selectedZone.value } }
  editingZone.value = { roomId: selectedRoom.value.clientId, index: selectedZoneIndex.value }
  draftRect.value = { ...selectedZone.value }
  capturePointer(event)
}

function handlePointerMove(event: PointerEvent) {
  if (!drag) return
  if (drag.kind === 'pan') {
    const svg = svgRef.value
    if (!svg) return
    const rect = svg.getBoundingClientRect()
    panX.value = drag.originalX - ((event.clientX - drag.screenX) / rect.width) * visibleSize.value.width
    panY.value = drag.originalY - ((event.clientY - drag.screenY) / rect.height) * visibleSize.value.height
    return
  }
  const point = worldPoint(event)
  if (!point) return
  if (drag.kind === 'move-furniture') {
    furniturePreview.value = {
      id: drag.itemId,
      xMm: snap(drag.original.xMm + point.x - drag.startX),
      yMm: snap(drag.original.yMm + point.y - drag.startY)
    }
    return
  }
  if (drag.kind === 'draw') {
    draftRect.value = {
      id: null,
      x: Math.min(drag.startX, point.x),
      y: Math.min(drag.startY, point.y),
      w: Math.abs(point.x - drag.startX),
      h: Math.abs(point.y - drag.startY)
    }
    return
  }
  if (drag.kind === 'resize' || drag.kind === 'resize-zone') {
    const minimum = props.layout.canvas.gridMm
    let left = drag.original.x
    let top = drag.original.y
    let right = drag.original.x + drag.original.w
    let bottom = drag.original.y + drag.original.h
    if (drag.handle.includes('w')) left = Math.min(right - minimum, point.x)
    if (drag.handle.includes('e')) right = Math.max(left + minimum, point.x)
    if (drag.handle.includes('n')) top = Math.min(bottom - minimum, point.y)
    if (drag.handle.includes('s')) bottom = Math.max(top + minimum, point.y)
    draftRect.value = {
      ...drag.original,
      x: left,
      y: top,
      w: right - left,
      h: bottom - top
    }
    return
  }
  if (drag.kind === 'move-room') {
    drag.dx = snap(point.x - drag.startX)
    drag.dy = snap(point.y - drag.startY)
    roomMoveOffset.value = { roomId: drag.roomId, dx: drag.dx, dy: drag.dy }
    return
  }
  const x = drag.original.x + point.x - drag.startX
  const y = drag.original.y + point.y - drag.startY
  draftRect.value = { ...drag.original, x: snap(x), y: snap(y) }
}

function handlePointerUp() {
  if (!drag) return
  const currentDrag = drag
  drag = null
  editingZone.value = null
  if (currentDrag.kind === 'pan') return
  if (currentDrag.kind === 'move-furniture') {
    const preview = furniturePreview.value
    furniturePreview.value = null
    if (preview && (preview.xMm !== currentDrag.original.xMm || preview.yMm !== currentDrag.original.yMm)) {
      applyFurnitureEdit(currentDrag.itemId, { xMm: preview.xMm, yMm: preview.yMm })
    }
    return
  }
  if (currentDrag.kind === 'move-room') {
    roomMoveOffset.value = null
    if (currentDrag.dx === 0 && currentDrag.dy === 0) return
    const next = cloneLayout()
    const room = next.rooms.find(item => item.clientId === currentDrag.roomId)
    if (!room) return
    room.parts.forEach(part => {
      part.x += currentDrag.dx
      part.y += currentDrag.dy
    })
    setManualPlacementZones(room, manualPlacementZones(room).map(zone => ({
      ...zone, x: zone.x + currentDrag.dx, y: zone.y + currentDrag.dy
    })))
    next.furniture = (next.furniture ?? []).map(item => item.roomClientId === room.clientId
      ? { ...item, xMm: item.xMm + currentDrag.dx, yMm: item.yMm + currentDrag.dy } : item)
    commit(next)
    showFeedback('success', '已整体移动空间，所有布置区保持相对位置')
    return
  }
  const rect = draftRect.value
  draftRect.value = null
  if (!rect) return
  if (currentDrag.kind === 'move-zone' || currentDrag.kind === 'resize-zone') {
    applyZoneEdit(currentDrag.roomId, currentDrag.zoneIndex, rect)
    return
  }
  if (currentDrag.kind === 'move-part' || currentDrag.kind === 'resize') {
    applyPartEdit(currentDrag.roomId, currentDrag.partId, rect)
    return
  }
  if (rect.w < props.layout.canvas.gridMm || rect.h < props.layout.canvas.gridMm) return
  const next = cloneLayout()
  let addedZoneCount = 0
  if (tool.value === 'draw-room') {
    const roomId = `room-${Date.now()}`
    const part = { ...rect, id: `part-${Date.now()}` }
    next.rooms.push({
      clientId: roomId,
      label: `空间 ${next.rooms.length + 1}`,
      roomType: 'LIVING_ROOM',
      parts: [part],
      placementZone: { ...part, id: null },
      placementZones: [{ ...part, id: null }]
    })
    selectedRoomIds.value = [roomId]
    selectedPartId.value = null
  } else if (tool.value === 'draw-part' && selectedRoom.value) {
    const room = next.rooms.find(item => item.clientId === selectedRoom.value?.clientId)
    if (room) {
      const part = { ...rect, id: `part-${Date.now()}` }
      room.parts.push(part)
      const problem = validateRoomAfterPartEdit(room)
      if (problem) {
        showFeedback('error', `${problem}，请让新形状与原空间相交或共享一段边`)
        return
      }
      selectedPartId.value = null
    }
  } else if (tool.value === 'placement' && selectedRoom.value) {
    const room = next.rooms.find(item => item.clientId === selectedRoom.value?.clientId)
    if (room) {
      if (!manualRectContainedByUnion(rect, room.parts)) {
        showFeedback('error', '布置区必须完全位于空间内部，本次绘制未保存')
        return
      }
      const zones = [...manualPlacementZones(room), { ...rect, id: null }]
      setManualPlacementZones(room, zones)
      selectedZoneIndex.value = zones.length - 1
      addedZoneCount = zones.length
    }
  }
  commit(next)
  activateTool('select')
  if (addedZoneCount > 0) {
    showFeedback('success', `已添加布置区 ${addedZoneCount}，之前的布置区仍保留`)
  }
}

function selectRoom(event: PointerEvent | MouseEvent, room: ManualLayoutRoom, partId: string | null = null) {
  event.stopPropagation()
  selectFurniture([])
  if (isMultiSelectEvent(event)) {
    selectedRoomIds.value = selectedRoomIds.value.includes(room.clientId)
      ? selectedRoomIds.value.filter(id => id !== room.clientId)
      : [...selectedRoomIds.value, room.clientId]
  } else {
    selectedRoomIds.value = [room.clientId]
    selectedPartId.value = tool.value === 'edit-parts' ? partId : null
    return
  }
  selectedPartId.value = null
}

function selectRoomFromPanel(event: MouseEvent, room: ManualLayoutRoom) {
  selectRoom(event, room)
  activateTool('select')
}

function mergeSelectedRooms() {
  if (geometryLocked.value) return
  if (selectedRoomIds.value.length < 2) return
  const selected = props.layout.rooms.filter(room => selectedRoomIds.value.includes(room.clientId))
  const next = cloneLayout()
  const first = selected[0]
  const mergedId = `room-${Date.now()}`
  const parts = selected.flatMap(room => room.parts.map(part => ({ ...part, id: `part-${Date.now()}-${Math.random().toString(36).slice(2, 7)}` })))
  const union = unionManualRects(parts)
  if (!union.valid) {
    showFeedback('error', `${union.reason ?? '这些空间无法形成完整轮廓'}，请先让它们相交或共享一段边`)
    return
  }
  const largest = [...parts].sort((a, b) => b.w * b.h - a.w * a.h)[0]
  const zones = selected.flatMap(room => manualPlacementZones(room).map(zone => ({ ...zone })))
  if (!zones.length && largest) zones.push({ ...largest, id: null })
  next.rooms = next.rooms.filter(room => !selectedRoomIds.value.includes(room.clientId))
  next.rooms.push({
    clientId: mergedId,
    label: selected.map(room => room.label).filter(Boolean).join(' + ') || '合并空间',
    roomType: first.roomType,
    parts,
    placementZone: zones[0] ?? null,
    placementZones: zones
  })
  next.furniture = (next.furniture ?? []).map(item => selectedRoomIds.value.includes(item.roomClientId)
    ? { ...item, roomClientId: mergedId } : item)
  selectedRoomIds.value = [mergedId]
  selectedPartId.value = null
  activateTool('select')
  commit(next)
  showFeedback('success', '空间已合并，默认只显示完整外轮廓')
}

function removeSelected() {
  if (geometryLocked.value) return
  if (!selectedRoomIds.value.length) return
  const next = cloneLayout()
  if (selectedRoom.value && selectedPartId.value && selectedRoom.value.parts.length > 1) {
    const room = next.rooms.find(item => item.clientId === selectedRoom.value?.clientId)
    if (room) {
      room.parts = room.parts.filter(part => part.id !== selectedPartId.value)
      const problem = validateRoomAfterPartEdit(room)
      if (problem) {
        showFeedback('error', `${problem}，该组成块未删除`)
        return
      }
      selectedPartId.value = null
    }
  } else {
    next.rooms = next.rooms.filter(room => !selectedRoomIds.value.includes(room.clientId))
    next.furniture = (next.furniture ?? []).filter(item => !selectedRoomIds.value.includes(item.roomClientId))
    selectedRoomIds.value = []
    selectedPartId.value = null
  }
  commit(next)
}

function removeSelectedZone(index: number) {
  if (!selectedRoom.value) return
  const next = cloneLayout()
  const room = next.rooms.find(item => item.clientId === selectedRoom.value?.clientId)
  if (!room) return
  const zones = manualPlacementZones(room).filter((_, zoneIndex) => zoneIndex !== index)
  setManualPlacementZones(room, zones)
  selectedZoneIndex.value = Math.min(selectedZoneIndex.value, Math.max(0, zones.length - 1))
  commit(next)
}

function makePrimaryZone(index: number) {
  if (!selectedRoom.value || index === 0) return
  const next = cloneLayout()
  const room = next.rooms.find(item => item.clientId === selectedRoom.value?.clientId)
  if (!room) return
  const zones = [...manualPlacementZones(room)]
  const [chosen] = zones.splice(index, 1)
  if (!chosen) return
  setManualPlacementZones(room, [chosen, ...zones])
  selectedZoneIndex.value = 0
  commit(next)
}

function updateSelectedRoom(field: 'label' | 'roomType', value: string) {
  if (geometryLocked.value) return
  if (!selectedRoom.value) return
  const next = cloneLayout()
  const room = next.rooms.find(item => item.clientId === selectedRoom.value?.clientId)
  if (room) room[field] = value
  commit(next)
}

function updatePart(field: 'x' | 'y' | 'w' | 'h', value: number | null) {
  if (geometryLocked.value) return
  if (!selectedRoom.value || !selectedPart.value || value === null || !Number.isFinite(value)) return
  const next = cloneLayout()
  const room = next.rooms.find(item => item.clientId === selectedRoom.value?.clientId)
  const part = room?.parts.find(item => item.id === selectedPart.value?.id)
  if (!room || !part || !part.id) return
  const nextRect = { ...part }
  nextRect[field] = field === 'w' || field === 'h'
    ? Math.max(1, Math.round(value)) : Math.round(value)
  applyPartEdit(room.clientId, part.id, nextRect)
}

function updateZone(field: 'x' | 'y' | 'w' | 'h', value: number | null) {
  if (geometryLocked.value) return
  if (!selectedRoom.value || !selectedZone.value || value === null || !Number.isFinite(value)) return
  const rect = { ...selectedZone.value }
  const exact = Math.round(value)
  if (field === 'x') rect.x = exact
  if (field === 'y') rect.y = exact
  if (field === 'w') rect.w = Math.max(1, exact)
  if (field === 'h') rect.h = Math.max(1, exact)
  applyZoneEdit(selectedRoom.value.clientId, selectedZoneIndex.value, rect)
}

function zoomBy(factor: number, anchorX = canvasPixelSize.value.width / 2, anchorY = canvasPixelSize.value.height / 2) {
  const next = zoomCameraAt({ x: panX.value, y: panY.value, zoom: zoom.value }, cameraViewport.value,
    factor, anchorX, anchorY)
  panX.value = next.x
  panY.value = next.y
  zoom.value = next.zoom
}

function handleWheel(event: WheelEvent) {
  const rect = svgRef.value?.getBoundingClientRect()
  if (!rect) return
  zoomBy(Math.exp(-event.deltaY * 0.0015), event.clientX - rect.left, event.clientY - rect.top)
}

function resetView() {
  const parts = props.layout.rooms.flatMap(room => room.parts)
  const bounds = parts.length ? {
    minX: Math.min(...parts.map(part => part.x)),
    minY: Math.min(...parts.map(part => part.y)),
    maxX: Math.max(...parts.map(part => part.x + part.w)),
    maxY: Math.max(...parts.map(part => part.y + part.h))
  } : undefined
  const next = fitCamera(cameraViewport.value, bounds)
  panX.value = next.x
  panY.value = next.y
  zoom.value = next.zoom
}

function renderedFurniture(item: ManualFurnitureItem): ManualFurnitureItem {
  return furniturePreview.value?.id === item.id ? { ...item, ...furniturePreview.value } : item
}

function chooseFurnitureTemplate(templateId: string) {
  selectFurniture([])
  activateTool('furniture')
  selectedTemplateId.value = templateId
}

function placeFurniture(templateId: string, xMm: number, yMm: number) {
  const template = furnitureById.get(templateId)
  const room = selectedRoom.value
  if (!template || !room) {
    showFeedback('error', '请先选择要摆放家具的空间')
    return
  }
  const item = newFurnitureItem(template, room.clientId, xMm, yMm)
  if (!furnitureInsideRoom(item, room)) {
    showFeedback('error', '该家具超出当前空间，请在更宽敞的位置放置或调整规格')
    return
  }
  const next = cloneLayout()
  next.version = Math.max(2, next.version) as ManualFloorPlanLayout['version']
  next.furniture = [...(next.furniture ?? []), item]
  commit(next)
  selectFurniture([item.id])
  showFeedback('success', `已放置${template.name}，可在右侧修改长宽`)
}

function beginFurnitureMove(event: PointerEvent, item: ManualFurnitureItem) {
  event.stopPropagation()
  if (isMultiSelectEvent(event)) {
    const currentRoomId = selectedFurnitureItems.value[0]?.roomClientId
    if (currentRoomId && currentRoomId !== item.roomClientId) {
      showFeedback('error', '快捷排布只能选择同一空间内的家具')
      return
    }
    selectFurniture(selectedFurnitureIds.value.includes(item.id)
      ? selectedFurnitureIds.value.filter(id => id !== item.id)
      : [...selectedFurnitureIds.value, item.id])
    selectedRoomIds.value = [item.roomClientId]
    selectedTemplateId.value = null
    tool.value = 'furniture'
    return
  }
  selectedRoomIds.value = [item.roomClientId]
  selectFurniture([item.id])
  selectedTemplateId.value = null
  tool.value = 'furniture'
  if (props.readonly) return
  const point = worldPoint(event)
  if (!point) return
  drag = { kind: 'move-furniture', itemId: item.id, startX: point.x, startY: point.y, original: { ...item } }
  capturePointer(event)
}

const {
  applyFurnitureEdit,
  updateFurnitureDimension,
  applyFurnitureSize,
  rotateSelectedFurniture,
  duplicateSelectedFurniture,
  deleteSelectedFurniture,
  arrangeSelectedFurniture
} = useFurnitureEditing({
  cloneLayout,
  showFeedback,
  commit,
  selectedFurniture,
  props,
  selectFurniture,
  selectedFurnitureId,
  selectedFurnitureItems,
  selectedTemplateId,
  activateTool
})

function areaText(room: ManualLayoutRoom): string {
  return `${((roomResults.value.get(room.clientId)?.areaMm2 ?? 0) / 1_000_000).toFixed(2)}㎡`
}
</script>

<template>
  <div class="manual-layout-editor" :class="{ 'is-readonly': readonly }" @keydown="handleEditorKeydown">
    <header class="editor-topbar">
      <div>
        <span class="editor-eyebrow">LAYOUT EDITOR</span>
        <strong>{{ geometryReadonly ? '家具摆放工作台' : '空间绘制工作台' }}</strong>
      </div>
      <div class="view-controls">
        <n-button size="small" quaternary aria-label="缩小画布" @click="zoomBy(0.8)">−</n-button>
        <span class="manual-scale">{{ zoomLabel }}</span>
        <n-button size="small" quaternary aria-label="放大画布" @click="zoomBy(1.25)">＋</n-button>
        <n-button size="small" quaternary @click="resetView">适应内容</n-button>
      </div>
    </header>

    <div class="manual-workspace">
      <aside v-if="!readonly" class="manual-toolrail" aria-label="绘图工具">
        <span class="tool-group-label">基础</span>
        <button class="tool-button" :class="{ active: tool === 'select' }" :aria-pressed="tool === 'select'" @click="activateTool('select')">
          <span class="tool-symbol">↖</span><span>选择</span>
        </button>
        <button
          class="tool-button"
          :class="{ active: tool === 'pan' }"
          :aria-pressed="tool === 'pan'"
          title="拖动查看任意方向，也可用鼠标中键平移"
          @click="activateTool('pan')"
        >
          <span class="tool-symbol">✥</span><span>移动画布</span>
        </button>
        <span class="tool-group-label">绘制</span>
        <button class="tool-button" :class="{ active: tool === 'draw-room' }" :aria-pressed="tool === 'draw-room'" :disabled="geometryLocked" @click="activateTool('draw-room')">
          <span class="tool-symbol">□</span><span>新空间</span>
        </button>
        <button class="tool-button" :class="{ active: tool === 'draw-part' }" :aria-pressed="tool === 'draw-part'" :disabled="geometryLocked || !selectedRoom" @click="activateTool('draw-part')">
          <span class="tool-symbol">＋</span><span>拼形状</span>
        </button>
        <button class="tool-button" :class="{ active: tool === 'placement' }" :aria-pressed="tool === 'placement'" :disabled="geometryLocked || !selectedRoom" @click="activateTool('placement')">
          <span class="tool-symbol">▧</span><span>新增布置区</span>
        </button>
        <span class="tool-group-label">编辑</span>
        <button class="tool-button" :class="{ active: tool === 'edit-zone' }" :aria-pressed="tool === 'edit-zone'" :disabled="geometryLocked || !selectedRoom || !selectedZones.length" @click="activateTool('edit-zone')">
          <span class="tool-symbol">◇</span><span>调整布置区</span>
        </button>
        <button class="tool-button" :class="{ active: tool === 'edit-parts' }" :aria-pressed="tool === 'edit-parts'" :disabled="geometryLocked || !selectedRoom" @click="activateTool('edit-parts')">
          <span class="tool-symbol">⌜</span><span>编辑轮廓</span>
        </button>
        <button class="tool-button" :disabled="geometryLocked || selectedRoomIds.length < 2" @click="mergeSelectedRooms">
          <span class="tool-symbol">合</span><span>{{ selectedRoomIds.length > 1 ? `合并 ${selectedRoomIds.length}` : '合并' }}</span>
        </button>
        <button class="tool-button danger" :disabled="geometryLocked || !selectedRoomIds.length" @click="removeSelected">
          <span class="tool-symbol">×</span><span>删除</span>
        </button>
        <span class="tool-group-label">办公布置</span>
        <button class="tool-button" :class="{ active: tool === 'furniture' }" :aria-pressed="tool === 'furniture'" :disabled="!selectedRoom" @click="activateTool('furniture')">
          <span class="tool-symbol">▤</span><span>摆家具</span>
        </button>
      </aside>

      <section class="canvas-column">
        <div class="canvas-guide">
          <span class="guide-indicator" />
          <span class="guide-description">{{ activeToolDescription }}</span>
          <span class="guide-shortcut">拖拽 {{ layout.canvas.gridMm }}mm · 输入 1mm</span>
          <div v-if="!readonly" class="canvas-history-controls" aria-label="画布操作历史">
            <n-button size="tiny" secondary :disabled="!history.length" title="撤销上一步（Ctrl+Z）" @click="undo">↶ 撤销</n-button>
            <n-button size="tiny" secondary :disabled="!future.length" title="重做（Ctrl+Shift+Z）" @click="redo">↷ 重做</n-button>
          </div>
        </div>
        <div v-if="editFeedback" class="editor-feedback" :class="editFeedback.type" role="status">
          {{ editFeedback.message }}
        </div>
        <div class="manual-canvas-shell">
          <svg
            ref="svgRef"
            class="manual-canvas"
            tabindex="0"
            aria-label="空间布局画布"
            :class="{
              'is-panning': tool === 'pan',
              'is-drawing': tool === 'draw-room' || tool === 'draw-part' || tool === 'placement',
              'is-editing-parts': tool === 'edit-parts' || tool === 'edit-zone'
            }"
            :viewBox="viewBox"
            preserveAspectRatio="xMidYMid meet"
            @pointerdown.capture="handleCanvasPointerCapture"
            @pointerdown="beginCanvasPointer"
            @pointermove="handlePointerMove"
            @pointerup="handlePointerUp"
            @pointercancel="handlePointerUp"
            @wheel.prevent="handleWheel"
          >
            <defs>
              <pattern id="manual-grid-small" :width="layout.canvas.gridMm" :height="layout.canvas.gridMm" patternUnits="userSpaceOnUse">
                <path v-if="showMinorGrid" :d="`M ${layout.canvas.gridMm} 0 L 0 0 0 ${layout.canvas.gridMm}`" class="grid-minor" fill="none" />
              </pattern>
              <pattern id="manual-grid-large" :width="layout.canvas.gridMm * 5" :height="layout.canvas.gridMm * 5" patternUnits="userSpaceOnUse">
                <rect v-if="showMinorGrid" :width="layout.canvas.gridMm * 5" :height="layout.canvas.gridMm * 5" fill="url(#manual-grid-small)" />
                <path v-if="showMajorGrid" :d="`M ${layout.canvas.gridMm * 5} 0 L 0 0 0 ${layout.canvas.gridMm * 5}`" class="grid-major" fill="none" />
              </pattern>
            </defs>
            <rect :x="panX" :y="panY" :width="visibleSize.width" :height="visibleSize.height" fill="url(#manual-grid-large)" />

            <g
              v-for="room in layout.rooms"
              :key="room.clientId"
              :transform="roomTransform(room.clientId)"
              @pointerdown.stop="event => selectRoom(event, room)"
            >
              <path
                v-if="roomResults.get(room.clientId)?.valid"
                :d="polygonPath(roomResults.get(room.clientId)?.polygon ?? [])"
                class="room-outline"
                :class="{
                  selected: selectedRoomIds.includes(room.clientId),
                  overlap: overlapRoomIds.has(room.clientId),
                  movable: tool === 'select' && !readonly
                }"
                @pointerdown.stop="event => beginRoomMove(event, room)"
              />
              <rect
                v-for="part in room.parts"
                :key="part.id ?? `${part.x}-${part.y}`"
                :x="part.x"
                :y="part.y"
                :width="part.w"
                :height="part.h"
                class="room-part"
                :class="{
                  visible: tool === 'edit-parts' || tool === 'draw-part' || !roomResults.get(room.clientId)?.valid,
                  selected: selectedPartId === part.id && selectedRoomIds.includes(room.clientId),
                  interactive: tool === 'edit-parts' || tool === 'draw-part' || tool === 'placement' || !roomResults.get(room.clientId)?.valid,
                  invalid: !roomResults.get(room.clientId)?.valid
                }"
                @pointerdown="event => beginPartMove(event, room, part)"
              />
              <rect
                v-for="(zone, index) in selectedRoomIds.includes(room.clientId) && (showPlacementZone || tool === 'placement' || tool === 'edit-zone') ? manualPlacementZones(room) : []"
                :key="`zone-${index}`"
                :x="zone.x"
                :y="zone.y"
                :width="zone.w"
                :height="zone.h"
                class="placement-zone"
                :class="{ editing: tool === 'placement' || tool === 'edit-zone', active: selectedZoneIndex === index && selectedRoom?.clientId === room.clientId, interactive: tool === 'edit-zone' && !readonly, previewing: editingZone?.roomId === room.clientId && editingZone.index === index }"
                :pointer-events="tool === 'edit-zone' && !readonly ? 'all' : 'none'"
                @pointerdown="event => beginZoneMove(event, room, index)"
              />
            </g>
            <g v-for="item in furnitureItems" :key="item.id" @pointerdown.stop="event => beginFurnitureMove(event, item)">
              <ManualFurnitureGlyph
                :item="renderedFurniture(item)"
                :selected="selectedFurnitureIds.includes(item.id)"
                :invalid="furnitureOutsideIds.has(item.id)"
              />
            </g>
            <g v-if="selectedFurniture" class="furniture-dimensions" pointer-events="none">
              <template v-if="selectedFurnitureBounds">
                <line :x1="selectedFurnitureBounds.x" :y1="selectedFurnitureBounds.y - 180 / zoom" :x2="selectedFurnitureBounds.x + selectedFurnitureBounds.w" :y2="selectedFurnitureBounds.y - 180 / zoom" />
                <line :x1="selectedFurnitureBounds.x - 180 / zoom" :y1="selectedFurnitureBounds.y" :x2="selectedFurnitureBounds.x - 180 / zoom" :y2="selectedFurnitureBounds.y + selectedFurnitureBounds.h" />
                <text :x="selectedFurnitureBounds.x + selectedFurnitureBounds.w / 2" :y="selectedFurnitureBounds.y - 260 / zoom" :font-size="145 / zoom" text-anchor="middle">{{ selectedFurnitureBounds.w.toLocaleString() }} mm</text>
                <text :x="selectedFurnitureBounds.x - 250 / zoom" :y="selectedFurnitureBounds.y + selectedFurnitureBounds.h / 2" :font-size="145 / zoom" text-anchor="middle" :transform="`rotate(-90 ${selectedFurnitureBounds.x - 250 / zoom} ${selectedFurnitureBounds.y + selectedFurnitureBounds.h / 2})`">{{ selectedFurnitureBounds.h.toLocaleString() }} mm</text>
              </template>
            </g>
            <g
              v-if="showPlacementZone && showWallClearances && selectedRoom && wallClearances.length"
              class="clearance-layer"
              :transform="roomTransform(selectedRoom.clientId)"
              pointer-events="none"
            >
              <g v-for="clearance in wallClearances" :key="clearance.side">
                <line
                  v-if="clearance.distanceMm > 0"
                  :x1="clearance.zonePoint.x" :y1="clearance.zonePoint.y"
                  :x2="clearance.wallPoint.x" :y2="clearance.wallPoint.y"
                  class="clearance-line"
                />
                <text
                  v-if="clearance.distanceMm * zoom >= 650"
                  :x="(clearance.zonePoint.x + clearance.wallPoint.x) / 2"
                  :y="(clearance.zonePoint.y + clearance.wallPoint.y) / 2"
                  :font-size="150 / zoom"
                  :transform="clearance.side === 'top' || clearance.side === 'bottom'
                    ? `rotate(-90 ${(clearance.zonePoint.x + clearance.wallPoint.x) / 2} ${(clearance.zonePoint.y + clearance.wallPoint.y) / 2})`
                    : undefined"
                  class="clearance-text"
                  text-anchor="middle"
                  dominant-baseline="middle"
                >{{ clearance.distanceMm.toLocaleString() }} mm</text>
              </g>
            </g>
            <g
              v-if="selectedRoom && roomDimensionGuides.length"
              class="dimension-layer room-dimensions"
              :transform="roomTransform(selectedRoom.clientId)"
              pointer-events="none"
            >
              <g v-for="guide in roomDimensionGuides" :key="guide.key">
                <line :x1="guide.sourceX1" :y1="guide.sourceY1" :x2="guide.x1" :y2="guide.y1" class="dimension-extension" />
                <line :x1="guide.sourceX2" :y1="guide.sourceY2" :x2="guide.x2" :y2="guide.y2" class="dimension-extension" />
                <line :x1="guide.x1" :y1="guide.y1" :x2="guide.x2" :y2="guide.y2" class="dimension-line" />
                <line :x1="guide.tick1X1" :y1="guide.tick1Y1" :x2="guide.tick1X2" :y2="guide.tick1Y2" class="dimension-line" />
                <line :x1="guide.tick2X1" :y1="guide.tick2Y1" :x2="guide.tick2X2" :y2="guide.tick2Y2" class="dimension-line" />
                <text
                  :x="guide.textX"
                  :y="guide.textY"
                  :font-size="guide.fontSize"
                  :transform="guide.rotation ? `rotate(${guide.rotation} ${guide.textX} ${guide.textY})` : undefined"
                  class="dimension-text"
                  text-anchor="middle"
                  dominant-baseline="middle"
                >{{ guide.label }}</text>
              </g>
            </g>
            <g v-if="tool === 'edit-parts' && selectedPart && dimensionGuide" class="dimension-layer" pointer-events="none">
              <line
                :x1="selectedPart.x"
                :y1="dimensionGuide.horizontalY"
                :x2="selectedPart.x + selectedPart.w"
                :y2="dimensionGuide.horizontalY"
                class="dimension-line"
              />
              <line
                :x1="selectedPart.x"
                :y1="dimensionGuide.horizontalY - dimensionGuide.tick"
                :x2="selectedPart.x"
                :y2="dimensionGuide.horizontalY + dimensionGuide.tick"
                class="dimension-line"
              />
              <line
                :x1="selectedPart.x + selectedPart.w"
                :y1="dimensionGuide.horizontalY - dimensionGuide.tick"
                :x2="selectedPart.x + selectedPart.w"
                :y2="dimensionGuide.horizontalY + dimensionGuide.tick"
                class="dimension-line"
              />
              <text
                :x="selectedPart.x + selectedPart.w / 2"
                :y="dimensionGuide.horizontalTextY"
                :font-size="dimensionFontSize"
                class="dimension-text"
                text-anchor="middle"
                dominant-baseline="middle"
              >{{ Math.round(selectedPart.w).toLocaleString() }} mm</text>
              <line
                :x1="dimensionGuide.verticalX"
                :y1="selectedPart.y"
                :x2="dimensionGuide.verticalX"
                :y2="selectedPart.y + selectedPart.h"
                class="dimension-line"
              />
              <line
                :x1="dimensionGuide.verticalX - dimensionGuide.tick"
                :y1="selectedPart.y"
                :x2="dimensionGuide.verticalX + dimensionGuide.tick"
                :y2="selectedPart.y"
                class="dimension-line"
              />
              <line
                :x1="dimensionGuide.verticalX - dimensionGuide.tick"
                :y1="selectedPart.y + selectedPart.h"
                :x2="dimensionGuide.verticalX + dimensionGuide.tick"
                :y2="selectedPart.y + selectedPart.h"
                class="dimension-line"
              />
              <text
                :x="dimensionGuide.verticalTextX"
                :y="selectedPart.y + selectedPart.h / 2"
                :font-size="dimensionFontSize"
                :transform="`rotate(-90 ${dimensionGuide.verticalTextX} ${selectedPart.y + selectedPart.h / 2})`"
                class="dimension-text"
                text-anchor="middle"
                dominant-baseline="middle"
              >{{ Math.round(selectedPart.h).toLocaleString() }} mm</text>
            </g>
            <g v-if="!readonly && tool === 'edit-parts' && selectedPart" class="resize-handles">
              <rect
                v-for="handle in resizeHandles"
                :key="handle.position"
                :x="handle.x - handleSize / 2"
                :y="handle.y - handleSize / 2"
                :width="handleSize"
                :height="handleSize"
                :class="['resize-handle', handle.position]"
                @pointerdown="event => beginPartResize(event, handle.position)"
              />
            </g>
            <g v-if="!readonly && tool === 'edit-zone' && selectedZone && selectedRoom && !editingZone" class="resize-handles zone-resize-handles" :transform="roomTransform(selectedRoom.clientId)">
              <rect
                v-for="handle in zoneResizeHandles"
                :key="handle.position"
                :x="handle.x - handleSize / 2"
                :y="handle.y - handleSize / 2"
                :width="handleSize"
                :height="handleSize"
                :class="['resize-handle', handle.position]"
                @pointerdown="event => beginZoneResize(event, handle.position)"
              />
            </g>
            <rect
              v-if="draftRect"
              :x="draftRect.x"
              :y="draftRect.y"
              :width="draftRect.w"
              :height="draftRect.h"
              :class="['draft-rect', { 'zone-draft': tool === 'edit-zone' }]"
              pointer-events="none"
            />
          </svg>
        </div>
        <footer class="canvas-statusbar">
          <span>无限画布 · 无固定边界 · 滚轮缩放 · 中键平移</span>
          <span>{{ tool === 'furniture' ? '规划家具：选模板后点击放置；Shift / Ctrl + 点击可多选已有家具' : tool === 'edit-parts' ? '轮廓编辑模式：点击虚线组成块后调整' : tool === 'edit-zone' ? '布置区编辑模式：拖动区域或控制点' : '空间模式：拖动即整体移动；Shift + 点击可多选空间' }}</span>
        </footer>
      </section>

      <aside ref="propertiesRef" class="manual-properties">
        <section v-if="selectedFurnitureItems.length > 1" class="property-section furniture-selection">
          <div class="section-heading"><div><span>SELECTED OBJECTS</span><strong>已选 {{ selectedFurnitureItems.length }} 件家具</strong></div><b>多选</b></div>
          <small>{{ selectedFurnitureItems.map(item => furnitureById.get(item.templateId)?.name ?? item.templateId).join(' · ') }}</small>
          <button type="button" @click="selectFurniture([])">取消选择</button>
        </section>
        <section v-if="selectedFurniture && selectedFurnitureTemplate" class="property-section furniture-detail">
          <div class="section-heading"><div><span>SELECTED OBJECT</span><strong>{{ selectedFurnitureTemplate.name }}</strong></div><b>已选家具</b></div>
          <div class="part-grid">
            <label><span>{{ selectedFurnitureTemplate.kind === 'round-table' || selectedFurnitureTemplate.kind === 'plant' ? '直径' : '长度' }} mm</span><n-input-number :value="selectedFurniture.widthMm" :min="100" :max="10000" :show-button="false" :disabled="readonly" @update:value="value => updateFurnitureDimension('widthMm', value)" /></label>
            <label v-if="selectedFurnitureTemplate.kind !== 'round-table' && selectedFurnitureTemplate.kind !== 'plant'"><span>进深 mm</span><n-input-number :value="selectedFurniture.depthMm" :min="100" :max="10000" :show-button="false" :disabled="readonly" @update:value="value => updateFurnitureDimension('depthMm', value)" /></label>
            <label v-if="selectedFurnitureTemplate.kind === 'l-desk' || selectedFurnitureTemplate.kind === 'rounded-l-desk' || selectedFurnitureTemplate.kind === 'u-desk'"><span>侧翼桌面宽 mm</span><n-input-number :value="selectedFurniture.wingWidthMm ?? 550" :min="100" :show-button="false" :disabled="readonly" @update:value="value => updateFurnitureDimension('wingWidthMm', value)" /></label>
            <label v-if="selectedFurnitureTemplate.heightMm"><span>柜体高度 mm</span><n-input-number :value="selectedFurniture.heightMm ?? selectedFurnitureTemplate.heightMm" :min="selectedFurnitureTemplate.heightMinMm" :max="selectedFurnitureTemplate.heightMaxMm" :show-button="false" :disabled="readonly" @update:value="value => updateFurnitureDimension('heightMm', value)" /></label>
          </div>
          <div v-if="selectedFurnitureTemplate.sizeOptions?.length" class="furniture-size-options">
            <span>参考常用规格 · 点击后仍可手动微调</span>
            <div>
              <button
                v-for="[widthMm, depthMm] in selectedFurnitureTemplate.sizeOptions" :key="`${widthMm}-${depthMm}`"
                type="button" :disabled="readonly" :aria-pressed="selectedFurniture.widthMm === widthMm && selectedFurniture.depthMm === depthMm"
                @click="applyFurnitureSize(widthMm, depthMm)"
              >
                {{ widthMm }} × {{ depthMm }}
              </button>
            </div>
          </div>
          <span class="furniture-position">中心坐标 {{ selectedFurniture.xMm }} × {{ selectedFurniture.yMm }} mm · 朝向 {{ selectedFurniture.rotationDeg }}°</span>
          <div v-if="!readonly" class="furniture-actions">
            <button type="button" @click="rotateSelectedFurniture">旋转 90°</button>
            <button type="button" @click="duplicateSelectedFurniture">复制</button>
            <button type="button" @click="deleteSelectedFurniture">删除</button>
          </div>
          <small v-if="furnitureOverlapIds.has(selectedFurniture.id)" class="furniture-warning">与其他家具占地重叠，请核对摆放关系。</small>
        </section>
        <section v-if="!readonly" class="property-section furniture-catalog">
          <div class="section-heading"><div><span>OFFICE OBJECTS</span><strong>办公家具图例</strong></div><b>{{ furnitureCatalogTemplates.length }} 种</b></div>
          <small>先选空间和图例，再点击画布放置。卡片示意与画布使用同一套参数化线稿。</small>
          <details v-for="category in furnitureCategories" :key="category" :open="category === furnitureCategories[0]">
            <summary>{{ category }}<span>{{ furnitureCatalogTemplates.filter(entry => entry.category === category).length }} 款</span></summary>
            <div class="furniture-template-grid">
              <button
                v-for="template in furnitureCatalogTemplates.filter(entry => entry.category === category)"
                :key="template.id" type="button" :disabled="!selectedRoom"
                :class="{ active: selectedTemplateId === template.id }"
                :aria-pressed="selectedTemplateId === template.id"
                :title="`${template.name} · ${template.widthMm} × ${template.depthMm} mm${template.heightMm ? ` · 高 ${template.heightMm} mm` : ''}`"
                @click="chooseFurnitureTemplate(template.id)"
              >
                <svg class="furniture-template-preview" :viewBox="thumbnailViewBox(template)" aria-hidden="true">
                  <ManualFurnitureGlyph :item="thumbnailItem(template)" />
                </svg>
                <span class="furniture-template-copy"><b>{{ template.name }}</b><small>{{ template.widthMm }} × {{ template.depthMm }}</small><small v-if="template.heightMm">高 {{ template.heightMinMm === 1500 ? '≥1500' : template.heightMaxMm === 400 ? '≤400' : '401–1500' }} mm</small></span>
              </button>
            </div>
          </details>
          <div class="subsection-title"><span>选中家具快捷排布</span><b>已选 {{ selectedFurnitureIds.length }} 件</b></div>
          <small class="furniture-arrangement-hint">先将家具摆到画布，再按 Shift / Ctrl 点击多选同一空间中的家具。按选择顺序排布，只改位置，不新增或替换家具。</small>
          <div class="furniture-preset-grid">
            <button type="button" :disabled="selectedFurnitureIds.length !== 2" title="只重排选中的 2 件家具" @click="arrangeSelectedFurniture('pair')">双人对坐 · 2 件</button>
            <button type="button" :disabled="selectedFurnitureIds.length !== 4" title="只重排选中的 4 件家具" @click="arrangeSelectedFurniture('island')">四人岛式 · 4 件</button>
            <button type="button" :disabled="selectedFurnitureIds.length !== 6" title="只重排选中的 6 件家具，不自动补会议桌" @click="arrangeSelectedFurniture('meeting')">六人会议 · 6 件</button>
            <button type="button" :disabled="selectedFurnitureIds.length !== 4" title="只重排选中的 4 件家具，不自动补前台或沙发" @click="arrangeSelectedFurniture('reception')">前台接待 · 4 件</button>
          </div>
        </section>
        <section class="property-section space-section">
          <div class="section-heading">
            <div><span>SPACES</span><strong>空间列表</strong></div>
            <b>{{ layout.rooms.length }}</b>
          </div>
          <div v-if="selectedRoomIds.length > 1" class="multi-selection-state">
            <span>已选择</span>
            <b>{{ selectedRoomIds.length }} 个空间</b>
            <small>可点击左侧“合并”</small>
          </div>
          <div v-if="layout.rooms.length" class="space-list">
            <button
              v-for="(room, index) in layout.rooms"
              :key="room.clientId"
              class="space-list-item"
              :class="{ active: selectedRoomIds.includes(room.clientId) }"
              :aria-pressed="selectedRoomIds.includes(room.clientId)"
              title="按 Shift 或 Ctrl 可多选空间"
              @click="event => selectRoomFromPanel(event, room)"
            >
              <span class="space-index">{{ String(index + 1).padStart(2, '0') }}</span>
              <span class="space-name">{{ room.label || '未命名空间' }}</span>
              <span class="space-area">{{ areaText(room) }}</span>
            </button>
          </div>
          <div v-else class="space-empty">还没有空间，请从左侧选择“新空间”开始绘制。</div>
        </section>

        <section v-if="selectedRoom" class="property-section detail-section">
          <div class="section-heading">
            <div><span>DETAILS</span><strong>空间详情</strong></div>
            <b>#{{ selectedRoomNumber }}</b>
          </div>
          <label class="property-field">
            <span>空间名称</span>
            <n-input :value="selectedRoom.label" size="small" :disabled="geometryLocked" @update:value="value => updateSelectedRoom('label', value)" />
          </label>
          <label class="property-field">
            <span>空间类型</span>
            <n-select :value="selectedRoom.roomType" :options="roomTypeOptions" size="small" :disabled="geometryLocked" @update:value="value => updateSelectedRoom('roomType', value)" />
          </label>
          <div class="metric-grid">
            <div><span>面积</span><b>{{ areaText(selectedRoom) }}</b></div>
            <div><span>组成块</span><b>{{ selectedRoom.parts.length }}</b></div>
            <div><span>布置区</span><b>{{ selectedZones.length }} 个</b></div>
          </div>
          <div v-if="selectedZones.length" class="placement-display">
            <div class="subsection-title"><span>布置区</span><b>首个作为主布置区计算家具尺寸</b></div>
            <div class="zone-list">
              <div v-for="(zone, index) in selectedZones" :key="index" class="zone-list-item" :class="{ active: selectedZoneIndex === index }">
                <button type="button" class="zone-select" @click="selectedZoneIndex = index">
                  {{ index === 0 ? '主布置区' : `布置区 ${index + 1}` }} · {{ zone.w }} × {{ zone.h }} mm
                </button>
                <button v-if="index > 0 && !geometryLocked" type="button" title="设为主布置区" @click="makePrimaryZone(index)">设主</button>
                <button v-if="!geometryLocked" type="button" title="删除此布置区" @click="removeSelectedZone(index)">删除</button>
              </div>
            </div>
            <div v-if="!geometryLocked && selectedZone" class="part-grid zone-grid">
              <label><span>X 坐标</span><n-input-number :value="selectedZone.x" :show-button="false" @update:value="value => updateZone('x', value)" /></label>
              <label><span>Y 坐标</span><n-input-number :value="selectedZone.y" :show-button="false" @update:value="value => updateZone('y', value)" /></label>
              <label><span>宽度</span><n-input-number :value="selectedZone.w" :show-button="false" @update:value="value => updateZone('w', value)" /></label>
              <label><span>高度</span><n-input-number :value="selectedZone.h" :show-button="false" @update:value="value => updateZone('h', value)" /></label>
            </div>
            <div class="subsection-title"><span>画布显示</span><b>仅影响显示</b></div>
            <div class="display-options">
              <button type="button" :aria-pressed="showPlacementZone" @click="togglePlacementZone">
                {{ showPlacementZone ? '隐藏布置区' : '显示布置区' }}
              </button>
              <button
                type="button"
                :aria-pressed="showWallClearances"
                :disabled="!showPlacementZone || !wallClearances.length"
                @click="showWallClearances = !showWallClearances"
              >
                {{ showWallClearances ? '隐藏距墙尺寸' : '显示距墙尺寸' }}
              </button>
            </div>
            <div v-if="showPlacementZone && showWallClearances && wallClearances.length" class="clearance-summary">
              <span v-for="clearance in wallClearances" :key="clearance.side">
                {{ wallClearanceLabels[clearance.side] }}最近墙面 <b>{{ clearance.distanceMm.toLocaleString() }} mm</b>
              </span>
              <small>当前选中布置区到各侧最近外墙的距离。</small>
            </div>
          </div>

          <template v-if="!geometryLocked && tool === 'edit-parts' && selectedPart">
            <div class="subsection-title"><span>选中形状块</span><b>mm</b></div>
            <div class="part-grid">
              <label><span>X 坐标</span><n-input-number :value="selectedPart.x" :show-button="false" :disabled="readonly" @update:value="value => updatePart('x', value)" /></label>
              <label><span>Y 坐标</span><n-input-number :value="selectedPart.y" :show-button="false" :disabled="readonly" @update:value="value => updatePart('y', value)" /></label>
              <label><span>宽度</span><n-input-number :value="selectedPart.w" :show-button="false" :disabled="readonly" @update:value="value => updatePart('w', value)" /></label>
              <label><span>高度</span><n-input-number :value="selectedPart.h" :show-button="false" :disabled="readonly" @update:value="value => updatePart('h', value)" /></label>
            </div>
          </template>
          <div v-else-if="tool === 'edit-parts'" class="part-edit-hint">
            点击画布中的虚线组成块，可单独移动、缩放或输入精确尺寸。若调整会使空间断开，系统会自动拒绝并保留原形状。
          </div>
        </section>
        <section v-else class="property-section manual-empty">
          <span class="empty-number">{{ layout.rooms.length ? '↖' : '01' }}</span>
          <b>{{ layout.rooms.length ? '选择一个空间查看详情' : '先画出第一个空间' }}</b>
          <p v-if="layout.rooms.length">从上方空间列表或画布中点选空间，即可编辑名称、类型和组成块尺寸。</p>
          <p v-else>选择左侧“新空间”，在中间画布拖出矩形；选中后可继续拼接出 L / T / U 形。</p>
        </section>

        <section v-if="layoutProblems.length" class="manual-problems">
          <b>确认前需处理</b>
          <span v-for="problem in layoutProblems" :key="problem">{{ problem }}</span>
        </section>
      </aside>
    </div>
  </div>
</template>

<style scoped src="./ManualLayoutEditor.css"></style>
