import { ref, computed, watch, type Ref } from 'vue'
import { useMessage } from 'naive-ui'
import { reorderSchemeItems } from '@/api/scheme'
import { listDicts } from '@/api/dict'
import type { DictItem } from '@/types/dict'
import type { Scheme, SchemeItem } from '@/types/scheme'

interface Options {
  scheme: Ref<Scheme | null>
  schemeId: Ref<string>
  message: ReturnType<typeof useMessage>
  loadDetail: () => Promise<void>
  signal: AbortSignal
}

export function useSchemeZones({ scheme, schemeId, message, loadDetail, signal }: Options) {
  /** 画布有序明细（与 scheme.items 同步，拖拽时先本地重排再落库） */
  const orderedItems = ref<SchemeItem[]>([])
  const draggingId = ref<number | null>(null)
  const reordering = ref(false)

  /** 分区视图模型：code=空间字典码（「未分区」为 null），name=显示名。 */
  interface ZoneView {
    code: string | null
    name: string
    items: SchemeItem[]
  }

  /** 前端暂存的空分区（无明细不落库；拖入卡片后随 reorder 生效，刷新后无人分区自然消失） */
  const extraZones = ref<{ code: string; name: string }[]>([])

  watch(scheme, (value) => {
    orderedItems.value = value ? [...value.items] : []
  }, { immediate: true })

  /** 分区键（显示维度）：无空间标签归入「未分区」。 */
  function zoneKey(item: SchemeItem): string {
    return item.spaceTagName || '未分区'
  }

  /** 空间分区（按画布顺序分组 + 前端空分区，保持组内顺序与全局顺序一致）。 */
  const zones = computed<ZoneView[]>(() => {
    const map = new Map<string, SchemeItem[]>()
    for (const item of orderedItems.value) {
      const key = zoneKey(item)
      if (!map.has(key)) map.set(key, [])
      map.get(key)!.push(item)
    }
    const grouped = [...map.entries()].map(([name, items]) => ({
      name,
      code: items[0].spaceTag ?? null,
      items
    }))
    // 合并未有明细的空分区
    const existingCodes = new Set(grouped.map(z => z.code))
    const empties: ZoneView[] = extraZones.value
      .filter(z => !existingCodes.has(z.code))
      .map(z => ({ code: z.code, name: z.name, items: [] }))
    return [...grouped, ...empties]
  })

  function markOverridden(item: SchemeItem, code: string | null) {
    // 乐观更新覆盖标记（持久值以服务端 spaceTagOverridden 为准）
    item.spaceTagOverridden = code != null
  }

  function onDragStart(itemId: number) {
    draggingId.value = itemId
  }

  function onDragEnd() {
    draggingId.value = null
  }

  /** 拖拽落点为分区卡片：同区=重排；跨区=移动并设置空间覆盖为目标分区码。 */
  function onDropOnItem(target: SchemeItem) {
    const draggedId = draggingId.value
    draggingId.value = null
    if (draggedId == null || draggedId === target.schemeItemId) return
    const list = [...orderedItems.value]
    const from = list.findIndex(i => i.schemeItemId === draggedId)
    const to = list.findIndex(i => i.schemeItemId === target.schemeItemId)
    if (from < 0 || to < 0) return
    const fromZone = zoneKey(list[from])
    const toZone = zoneKey(list[to])
    const [moved] = list.splice(from, 1)
    list.splice(to, 0, moved)
    let spaceTags: Record<number, string | null> | undefined
    if (fromZone !== toZone) {
      // 跨区移动：目标分区码作为覆盖码（目标「未分区」则提交 null 清除覆盖）
      const targetCode = target.spaceTag ?? null
      moved.spaceTag = targetCode
      moved.spaceTagName = targetCode ? (target.spaceTagName ?? targetCode) : null
      spaceTags = { [moved.schemeItemId]: targetCode }
      markOverridden(moved, targetCode)
    }
    orderedItems.value = list
    saveOrder(spaceTags)
  }

  /** 拖拽落点为空分区/分区空白区：移动到该分区末尾并设置空间覆盖（空分区同样生效）。 */
  function onDropOnZone(zone: ZoneView) {
    const draggedId = draggingId.value
    draggingId.value = null
    if (draggedId == null) return
    const list = [...orderedItems.value]
    const from = list.findIndex(i => i.schemeItemId === draggedId)
    if (from < 0) return
    // 同分区空白处放下：保持原状不提交
    if (zoneKey(list[from]) === zone.name) return
    const [moved] = list.splice(from, 1)
    moved.spaceTag = zone.code
    moved.spaceTagName = zone.code ? zone.name : null
    // 插入目标分区末尾；空分区追加到全局末尾
    let insertAt = list.length
    if (zone.items.length > 0) {
      const lastId = zone.items[zone.items.length - 1].schemeItemId
      const idx = list.findIndex(i => i.schemeItemId === lastId)
      if (idx >= 0) insertAt = idx + 1
    }
    list.splice(insertAt, 0, moved)
    orderedItems.value = list
    markOverridden(moved, zone.code)
    saveOrder({ [moved.schemeItemId]: zone.code })
  }

  async function saveOrder(spaceTags?: Record<number, string | null>) {
    reordering.value = true
    try {
      scheme.value = await reorderSchemeItems(
        schemeId.value,
        orderedItems.value.map(i => i.schemeItemId),
        spaceTags
      )
      message.success('排序已保存')
    } catch (e) {
      message.error(e instanceof Error ? e.message : '保存排序失败')
      // 落库失败：重新加载详情回滚本地乐观状态
      loadDetail()
    } finally {
      reordering.value = false
    }
  }

  // ---------- 「+ 添加空间」（前端空分区） ----------
  const showAddZoneModal = ref(false)
  const sceneDicts = ref<DictItem[]>([])
  let sceneDictsLoaded = false
  const addZoneCode = ref<string | null>(null)

  /** 已存在的分区码（有明细的分区 + 前端空分区），弹窗中置灰禁选。 */
  const existingZoneCodes = computed(() => {
    const codes = new Set<string>()
    for (const zone of zones.value) {
      if (zone.code) codes.add(zone.code)
    }
    return codes
  })

  const addZoneOptions = computed(() =>
    sceneDicts.value.map(d => ({
      label: `${d.dictName}（${d.dictCode}）`,
      value: d.dictCode,
      disabled: existingZoneCodes.value.has(d.dictCode)
    }))
  )

  async function openAddZoneModal() {
    addZoneCode.value = null
    showAddZoneModal.value = true
    if (sceneDictsLoaded) return
    try {
      sceneDicts.value = await listDicts('scene', { signal })
      sceneDictsLoaded = true
    } catch (e) {
      message.error(e instanceof Error ? e.message : '加载场景字典失败')
    }
  }

  function handleAddZone() {
    const dict = sceneDicts.value.find(d => d.dictCode === addZoneCode.value)
    if (!dict) {
      message.warning('请选择要添加的空间')
      return
    }
    extraZones.value.push({ code: dict.dictCode, name: dict.dictName })
    showAddZoneModal.value = false
    message.success(`已添加空间「${dict.dictName}」，拖拽产品卡片进入后生效`)
  }

  return {
    orderedItems,
    draggingId,
    reordering,
    extraZones,
    zones,
    onDragStart,
    onDragEnd,
    onDropOnItem,
    onDropOnZone,
    showAddZoneModal,
    addZoneCode,
    addZoneOptions,
    openAddZoneModal,
    handleAddZone
  }
}
