import type { FloorPlanDrawingBounds } from '~/types/floorPlan'
import type { Ref } from 'vue'
import { computed, ref, watch } from 'vue'
import type { DesignerFloorPlanAnalysis, DesignerFloorPlanFurniture } from '~/types/floorPlan'
import { type AnalyzeRoom } from '~/utils/matchDisplay'

interface Options {
  designerAnalysis: Ref<DesignerFloorPlanAnalysis | null>
  designerAnalysisId: Ref<string>
  rooms: Ref<AnalyzeRoom[]>
  viewerBounds: Ref<FloorPlanDrawingBounds | null>
  visitorCadAccessToken: Ref<string>
  errorMessage: Ref<string>
  noticeMessage: Ref<string>
  furnitureReviewOpen: Ref<boolean>
  publicCadFloorPlanApi: ReturnType<typeof usePublicCadFloorPlanApi>
}

export function useFurnitureReview({
  designerAnalysis, designerAnalysisId, rooms, viewerBounds, visitorCadAccessToken, errorMessage,
  noticeMessage, furnitureReviewOpen, publicCadFloorPlanApi
}: Options) {
  // ---------- 家具提取（P1：几何事实 + 按需 AI 命名） ----------

  const showSuppressedFurniture = ref(false)
  const furnitureEnriching = ref(false)

  /** 全部家具候选（CAD 通道；无家具为空数组）。 */
  const furnitureRoomIds = computed(() => new Set(rooms.value
    .filter(r => ['LIVING', 'LIVING_ROOM', 'DINING', 'DINING_ROOM', 'KITCHEN'].includes(r.roomType.toUpperCase()))
    .map(r => r.roomId)))
  const furnitureNameEdits = ref<Record<string, string>>({})
  const furnitureImageFailures = ref<Record<string, boolean>>({})
  function furnitureCropStyle(item: DesignerFloorPlanFurniture): Record<string, string> | null {
    const bounds = viewerBounds.value
    const points = item.footprintPolygon
    if (!bounds || !points?.length) return null
    const spanX = bounds.maxX - bounds.minX, spanY = bounds.maxY - bounds.minY
    if (spanX <= 0 || spanY <= 0) return null
    const minX = Math.min(...points.map(p => p[0])), maxX = Math.max(...points.map(p => p[0]))
    const minY = Math.min(...points.map(p => p[1])), maxY = Math.max(...points.map(p => p[1]))
    const size = Math.max(maxX - minX, maxY - minY, 1) * 1.15
    const x = (minX + maxX - size) / 2, y = (minY + maxY + size) / 2
    return {
      width: `${spanX / size * 100}%`, height: `${spanY / size * 100}%`,
      left: `${-(x - bounds.minX) / size * 100}%`, top: `${-(bounds.maxY - y) / size * 100}%`
    }
  }
  const furnitureCropUrl = computed(() => designerAnalysis.value?.previewUrl || '')
  function furnitureDisplayName(item: DesignerFloorPlanFurniture): string {
    return furnitureNameEdits.value[item.furnitureId]?.trim() || item.semanticLabel || ''
  }
  watch(designerAnalysisId, id => {
    furnitureNameEdits.value = {}
    furnitureImageFailures.value = {}
    if (import.meta.client && id) {
      try { furnitureNameEdits.value = JSON.parse(localStorage.getItem(`furniture-names:${id}`) || '{}') }
      catch { furnitureNameEdits.value = {} }
    }
  }, { immediate: true })
  watch(furnitureNameEdits, names => {
    if (import.meta.client && designerAnalysisId.value) {
      try { localStorage.setItem(`furniture-names:${designerAnalysisId.value}`, JSON.stringify(names)) } catch { /* 浏览器存储禁用时保留当前页编辑。 */ }
    }
  }, { deep: true })
  const furnitureAll = computed<DesignerFloorPlanFurniture[]>(
    () => (designerAnalysis.value?.furniture ?? []).filter(f => f.roomId && furnitureRoomIds.value.has(f.roomId))
  )
  const selectedFurnitureIds = ref<string[]>([])
  watch(furnitureAll, items => {
    const ids = new Set(items.map(item => item.furnitureId))
    selectedFurnitureIds.value = selectedFurnitureIds.value.filter(id => ids.has(id))
  })
  watch(designerAnalysisId, () => { selectedFurnitureIds.value = [] })
  function toggleFurniture(id: string) {
    furnitureReviewOpen.value = true
    selectedFurnitureIds.value = selectedFurnitureIds.value.includes(id)
      ? selectedFurnitureIds.value.filter(value => value !== id)
      : [...selectedFurnitureIds.value, id]
  }

  /** 默认展示：VALID 且非重复副本；REJECTED/DUPLICATE 收进"已抑制"。 */
  const furnitureValid = computed(() =>
    furnitureAll.value.filter(f =>
      (f.candidateStatus ?? 'VALID') === 'VALID' && f.duplicateStatus !== 'DUPLICATE')
  )
  const furnitureSuppressed = computed(() =>
    furnitureAll.value.filter(f => !furnitureValid.value.includes(f))
  )
  /** 已有任一视觉识别结果（决定按钮显隐与"识别中"态）。 */
  const hasVisionResults = computed(() => furnitureAll.value.some(f => f.visionConfidence != null))
  const furnitureNamedCount = computed(() =>
    furnitureValid.value.filter(f => furnitureDisplayName(f) || (f.category !== 'UNKNOWN' && f.category !== 'OTHER')).length)
  const furnitureReviewCount = computed(() =>
    furnitureValid.value.filter(f =>
      f.category === 'OTHER'
      || (f.visionConfidence != null && f.visionConfidence >= 0.6 && f.visionConfidence < 0.85)).length)
  const furnitureUnknownCount = computed(() =>
    furnitureValid.value.filter(f => f.category === 'UNKNOWN').length)

  function furnitureRoomLabel(roomId?: string | null): string {
    if (!roomId) return '未归属'
    return rooms.value.find(r => r.roomId === roomId)?.roomName ?? '未归属'
  }

  /** 按需触发"AI 识别家具名称"（游客 CAD 通道；幂等）。 */
  async function enrichFurnitureNow() {
    if (!designerAnalysisId.value || !visitorCadAccessToken.value) return
    furnitureEnriching.value = true
    errorMessage.value = ''
    try {
      const summary = await publicCadFloorPlanApi.enrichFurniture(designerAnalysisId.value, visitorCadAccessToken.value)
      designerAnalysis.value = await publicCadFloorPlanApi.getAnalysis(
        designerAnalysisId.value, visitorCadAccessToken.value)
      noticeMessage.value = summary.processedGroups > 0
        ? '家具名称识别完成，请复核识别结果'
        : '暂无可识别家具，请先检查客厅、餐厅、厨房的房间归属与家具轮廓'

    } catch (e) {
      errorMessage.value = e instanceof Error ? e.message : '家具名称识别失败，请稍后重试'
    } finally {
      furnitureEnriching.value = false
    }
  }

  return {
    showSuppressedFurniture, furnitureEnriching, furnitureNameEdits, furnitureImageFailures,
    furnitureCropStyle, furnitureCropUrl, furnitureDisplayName, selectedFurnitureIds, toggleFurniture,
    furnitureValid, furnitureSuppressed, hasVisionResults, furnitureNamedCount, furnitureReviewCount,
    furnitureUnknownCount, furnitureRoomLabel, enrichFurnitureNow
  }
}
