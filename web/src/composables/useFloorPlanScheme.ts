import axios from 'axios'
import type { Ref } from 'vue'
import { useMessage } from 'naive-ui'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { generateFloorPlanScheme } from '@/api/floorPlan'
import { getSchemeDetail } from '@/api/scheme'
import { useSelectionStore, describeAddManyResult } from '@/stores/selection'
import type { SofaWallDirection } from '@/types/floorPlan'

interface Options {
  analysisId: Ref<string>
  currentStep: Ref<number>
  errorMessage: Ref<string>
  schemeId: Ref<string>
  targetRoomIds: Ref<string[]>
  stylePreference: Ref<string | null>
  budgetLimit: Ref<number | null>
  sofaWall: Ref<SofaWallDirection>
  loadPlacement: () => void
  signal: AbortSignal
}

export function useFloorPlanScheme({
  analysisId, currentStep, errorMessage, schemeId, targetRoomIds, stylePreference, budgetLimit,
  sofaWall, loadPlacement, signal
}: Options) {
  const router = useRouter()
  const message = useMessage()

  const selectionStore = useSelectionStore()
  const generating = ref(false)
  async function handleGenerateScheme() {
    if (targetRoomIds.value.length === 0) {
      errorMessage.value = '请选择目标空间'
      return
    }
    generating.value = true
    errorMessage.value = ''
    try {
      // 单空间提交 roomId（行为不变）；多空间提交 roomIds（后端逐空间搭配合并落一个 scheme）
      const target = targetRoomIds.value.length === 1
        ? { roomId: targetRoomIds.value[0] }
        : { roomIds: [...targetRoomIds.value] }
      const result = await generateFloorPlanScheme(analysisId.value, {
        ...target,
        stylePreference: stylePreference.value || undefined,
        budgetLimit: budgetLimit.value ?? undefined,
        sofaWall: sofaWall.value
      }, { signal })
      schemeId.value = result.schemeId
      currentStep.value = 4
      loadPlacement()
    } catch (e) {
      if (axios.isCancel(e)) return
      errorMessage.value = e instanceof Error ? e.message : '生成搭配方案失败，请重试'
    } finally {
      generating.value = false
    }
  }

  function goSchemeDetail() {
    if (schemeId.value) {
      router.push(`/schemes/${schemeId.value}`)
    }
  }

  // ---------- 选品篮 ----------
  const addingToBasket = ref(false)

  /** 步骤 4：把已生成方案的全部产品加入选品篮（沿用方案的数量与空间分区标签）。 */
  async function handleAddSchemeToBasket() {
    if (!schemeId.value || addingToBasket.value) return
    addingToBasket.value = true
    try {
      const scheme = await getSchemeDetail(schemeId.value, { signal })
      const result = selectionStore.addMany(
        (scheme.items ?? []).map(item => ({
          rspuId: item.rspuId,
          productName: item.rspuName,
          primaryImageUrl: item.primaryImageUrl,
          retailPrice: item.salePrice ?? undefined,
          minFactoryPrice: item.factoryPrice ?? undefined,
          quantity: item.quantity ?? 1,
          spaceTag: item.spaceTag ?? null
        }))
      )
      if (result.added > 0) {
        message.success(describeAddManyResult(result))
      } else {
        message.warning(describeAddManyResult(result))
      }
    } catch (e) {
      if (axios.isCancel(e)) return
      message.error(e instanceof Error ? e.message : '加入选品篮失败')
    } finally {
      addingToBasket.value = false
    }
  }

  return {
    generating, handleGenerateScheme, goSchemeDetail, addingToBasket, handleAddSchemeToBasket
  }
}
