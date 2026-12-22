import {
  arrangeFurnitureItems,
  FURNITURE_ARRANGEMENT_COUNTS,
  furnitureById,
  furnitureInsideRoom
} from '@/utils/manualFurniture'
import type { FurnitureArrangement } from '@/utils/manualFurniture'
import type { ManualFloorPlanLayout, ManualFurnitureItem } from '@/types/floorPlan'
import type { Ref } from 'vue'

interface Options {
  cloneLayout: () => ManualFloorPlanLayout
  showFeedback: (type: 'error' | 'success', message: string) => void
  commit: (layout: ManualFloorPlanLayout) => void
  selectedFurniture: Ref<ManualFurnitureItem | null>
  props: { layout: ManualFloorPlanLayout; readonly?: boolean }
  selectFurniture: (ids: string[]) => void
  selectedFurnitureId: Ref<string | null>
  selectedFurnitureItems: Ref<ManualFurnitureItem[]>
  selectedTemplateId: Ref<string | null>
  activateTool: (tool: 'furniture' | 'select') => void
}

export function useFurnitureEditing({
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
}: Options) {
  function applyFurnitureEdit(itemId: string, changes: Partial<ManualFurnitureItem>) {
    const next = cloneLayout()
    const item = next.furniture?.find(candidate => candidate.id === itemId)
    if (!item) return
    Object.assign(item, changes)
    const template = furnitureById.get(item.templateId)
    if (template && (template.kind === 'l-desk' || template.kind === 'rounded-l-desk' || template.kind === 'u-desk') &&
      (item.wingWidthMm == null || item.wingWidthMm >= Math.min(item.widthMm, item.depthMm) / 2)) {
      showFeedback('error', '调整后的短边需大于侧翼桌面宽的两倍')
      return
    }
    if (item.heightMm != null && (!template?.heightMm || item.heightMm < (template.heightMinMm ?? 100) ||
      item.heightMm > (template.heightMaxMm ?? 3000))) {
      showFeedback('error', '高度不符合所选柜体图例的范围')
      return
    }
    const room = next.rooms.find(candidate => candidate.clientId === item.roomClientId)
    if (!room || !furnitureInsideRoom(item, room)) {
      showFeedback('error', '调整后家具会超出所属空间，本次修改已撤销')
      return
    }
    next.version = Math.max(2, next.version) as ManualFloorPlanLayout['version']
    commit(next)
  }

  function updateFurnitureDimension(field: 'widthMm' | 'depthMm' | 'wingWidthMm' | 'heightMm', value: number | null) {
    const item = selectedFurniture.value
    if (!item || value === null || !Number.isFinite(value)) return
    const rounded = Math.round(value)
    if (field === 'heightMm') {
      applyFurnitureEdit(item.id, { heightMm: rounded })
      return
    }
    if (rounded < 100 || rounded > 10000) {
      showFeedback('error', '家具尺寸需在 100～10000 mm 之间')
      return
    }
    const template = furnitureById.get(item.templateId)
    const isRound = template?.kind === 'round-table' || template?.kind === 'plant'
    if (template && (template.kind === 'l-desk' || template.kind === 'rounded-l-desk' || template.kind === 'u-desk') && field !== 'wingWidthMm' &&
      (item.wingWidthMm ?? 550) >= Math.min(field === 'widthMm' ? rounded : item.widthMm, field === 'depthMm' ? rounded : item.depthMm) / 2) {
      showFeedback('error', '调整后的短边需大于侧翼桌面宽的两倍')
      return
    }
    if (isRound && field !== 'wingWidthMm') {
      applyFurnitureEdit(item.id, { widthMm: rounded, depthMm: rounded })
    } else if (field === 'wingWidthMm') {
      if (rounded >= Math.min(item.widthMm, item.depthMm) / 2) {
        showFeedback('error', '侧翼桌面宽必须小于家具短边的一半')
        return
      }
      applyFurnitureEdit(item.id, { wingWidthMm: rounded })
    } else applyFurnitureEdit(item.id, { [field]: rounded })
  }

  function applyFurnitureSize(widthMm: number, depthMm: number) {
    const item = selectedFurniture.value
    if (!item) return
    applyFurnitureEdit(item.id, { widthMm, depthMm })
  }

  function rotateSelectedFurniture() {
    const item = selectedFurniture.value
    if (!item) return
    applyFurnitureEdit(item.id, { rotationDeg: ((item.rotationDeg + 90) % 360) as ManualFurnitureItem['rotationDeg'] })
  }

  function duplicateSelectedFurniture() {
    const item = selectedFurniture.value
    if (!item) return
    const room = props.layout.rooms.find(candidate => candidate.clientId === item.roomClientId)
    if (!room) return
    const copy = { ...item, id: `furniture-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      xMm: item.xMm + props.layout.canvas.gridMm * 2, yMm: item.yMm + props.layout.canvas.gridMm * 2 }
    if (!furnitureInsideRoom(copy, room)) {
      showFeedback('error', '附近空间不足，无法复制；可先移动原家具')
      return
    }
    const next = cloneLayout()
    next.furniture = [...(next.furniture ?? []), copy]
    commit(next)
    selectFurniture([copy.id])
  }

  function deleteSelectedFurniture() {
    if (!selectedFurnitureId.value) return
    const next = cloneLayout()
    next.furniture = (next.furniture ?? []).filter(item => item.id !== selectedFurnitureId.value)
    commit(next)
    selectFurniture([])
  }

  function arrangeSelectedFurniture(arrangement: FurnitureArrangement) {
    const count = FURNITURE_ARRANGEMENT_COUNTS[arrangement]
    const chosen = selectedFurnitureItems.value
    if (chosen.length !== count) {
      showFeedback('error', `请先在画布上多选 ${count} 件已摆放的家具`)
      return
    }
    const room = props.layout.rooms.find(candidate => candidate.clientId === chosen[0]?.roomClientId)
    if (!room || chosen.some(item => item.roomClientId !== room.clientId)) {
      showFeedback('error', '快捷排布只能选择同一空间内的家具')
      return
    }
    const arranged = arrangeFurnitureItems(chosen, arrangement, props.layout.canvas.gridMm)
    if (arranged.some(item => !furnitureInsideRoom(item, room))) {
      showFeedback('error', '当前排布会使选中家具超出所属空间；请先将家具移到更宽敞的位置')
      return
    }
    const positions = new Map(arranged.map(item => [item.id, { xMm: item.xMm, yMm: item.yMm }]))
    const next = cloneLayout()
    next.furniture = (next.furniture ?? []).map(item => positions.has(item.id)
      ? { ...item, ...positions.get(item.id)! } : item)
    commit(next)
    selectedTemplateId.value = null
    activateTool('furniture')
    showFeedback('success', `已排布选中的 ${count} 件家具；款式、尺寸和朝向保持不变`)
  }

  return {
    applyFurnitureEdit,
    updateFurnitureDimension,
    applyFurnitureSize,
    rotateSelectedFurniture,
    duplicateSelectedFurniture,
    deleteSelectedFurniture,
    arrangeSelectedFurniture
  }
}
