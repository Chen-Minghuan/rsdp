import { computed, ref, type Ref } from 'vue'
import axios from 'axios'
import { getSchemeDetail } from '@/api/scheme'
import { getProductDetail } from '@/api/product'
import { listVariantsByRspu } from '@/api/variant'
import type { EditableRoom, SofaWallDirection } from '@/types/floorPlan'
import { type PlacementGroup, parseDimsMm, layoutPlacements } from '@/utils/floorPlanPlacement'

interface Options {
  targetRooms: Ref<EditableRoom[]>
  editorImageUrl: Ref<string>
  signal: AbortSignal
  schemeId: Ref<string>
  roomTypeName: (code: string) => string
  sofaWall: Ref<SofaWallDirection>
}

export function useFloorPlanPlacement({ targetRooms, editorImageUrl, signal, schemeId, roomTypeName, sofaWall }: Options) {
  // ---------- 步骤 4：产品摆放示意（纯前端） ----------
  const placementGroups = ref<PlacementGroup[]>([])
  const placementLoading = ref(false)

  /** 可绘制摆放示意的目标空间（需带 bbox 与尺寸，不满足的空间跳过）。 */
  const placementRooms = computed(() =>
    targetRooms.value.filter(r => r.bbox && r.widthMm && r.depthMm)
  )

  /** 步骤 4 摆放示意展示条件：需有本地原图 + 至少一个可绘制空间（PDF/历史页跳入无原图时整块隐藏）。 */
  const canShowPlacement = computed(() => !!editorImageUrl.value && placementRooms.value.length > 0)

  /** 拉取单个方案产品的品类与宽深尺寸（详情或尺寸拉取失败返回 null，跳过不画）。 */
  async function fetchPlacementSource(
    item: { rspuId: string; rspuName: string; spaceTag?: string | null }
  ): Promise<{ key: string; name: string; categoryCode: string; spaceTag: string | null; dims: { w: number; d: number } } | null> {
    try {
      const [detail, variants] = await Promise.all([
        getProductDetail(item.rspuId, { signal }),
        listVariantsByRspu(item.rspuId, { signal })
      ])
      const dims = variants.map(v => parseDimsMm(v.dimensions)).find(d => d !== null)
      if (!dims) return null
      return {
        key: item.rspuId,
        name: item.rspuName,
        categoryCode: detail.rspu.categoryCode,
        spaceTag: item.spaceTag ?? null,
        dims
      }
    } catch (e) {
      if (axios.isCancel(e)) throw e
      return null
    }
  }

  /**
   * 方案生成成功后拉取方案明细与产品尺寸，按目标空间分组计算摆放示意：
   * 产品按空间分区标签（spaceTag）匹配空间类型名归组，匹配不到的归入第一个空间；
   * 无本地原图（PDF/历史页跳入）或空间无 bbox/尺寸时对应空间跳过。
   */
  async function loadPlacement() {
    placementGroups.value = []
    const roomsToDraw = placementRooms.value
    if (!editorImageUrl.value || roomsToDraw.length === 0) return
    placementLoading.value = true
    try {
      const scheme = await getSchemeDetail(schemeId.value, { signal })
      const sources = (await Promise.all(
        (scheme.items ?? []).map(item => fetchPlacementSource(item))
      )).filter((s): s is NonNullable<typeof s> => s !== null)
      const buckets = roomsToDraw.map(room => ({
        roomId: room.roomId as string,
        roomName: roomTypeName(room.roomType),
        room,
        sources: [] as typeof sources
      }))
      for (const source of sources) {
        const bucket = buckets.find(b => b.roomName === source.spaceTag) ?? buckets[0]
        bucket.sources.push(source)
      }
      placementGroups.value = buckets.map(b => ({
        roomId: b.roomId,
        roomName: b.roomName,
        room: b.room,
        items: layoutPlacements(
          b.sources,
          b.room.widthMm as number,
          b.room.depthMm as number,
          sofaWall.value
        )
      }))
    } catch (e) {
      if (axios.isCancel(e)) return
      // 摆放示意是辅助展示，失败不阻断主流程
      placementGroups.value = []
    } finally {
      placementLoading.value = false
    }
  }

  return { placementGroups, placementLoading, canShowPlacement, loadPlacement }
}
