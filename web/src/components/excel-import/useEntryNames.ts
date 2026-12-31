import { computed, reactive, watch, type Ref } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { entryIdentity } from '@/utils/entryIdentity'
import { excelCategoryAliases } from '@/utils/excelNameCategories'
import type { PreviewDataGroup } from '@/types/product'

// 同名不同型号才需要区分。按原表统计，改名、筛选和同款多行规格都不会让其他商品改名。
function repeatedCategoryNames(groups: PreviewDataGroup[], labels: string[]) {
  const generic = new Set([...labels, ...Object.keys(excelCategoryAliases), ...Object.values(excelCategoryAliases).flat()])
  const firstModels = new Map<string, string>()
  const repeated = new Set<string>()
  for (const group of groups) {
    const name = group.productName?.trim()
    const model = group.externalCode?.normalize('NFKC').trim().toUpperCase()
    if (!name || !generic.has(name) || !model || model === name) continue
    const first = firstModels.get(name)
    if (!first) firstModels.set(name, model)
    else if (first !== model) repeated.add(name)
  }
  return repeated
}

export function useEntryNames(groups: Ref<PreviewDataGroup[]>, categories: Ref<{ label: string; value: string }[]>) {
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  // 只跟随本次清洗的自动值。切换到入库清单后继续联动，重新打开的已保存名称按人工值保护。
  const automatic = reactive(new Map<number, string>())
  // 复核会替换单行规格对象，整张规格表只在重置或载入草稿时更换。
  watch([() => excel.mappingResponse?.batchId, () => entry.specs], () => automatic.clear(), { flush: 'sync' })
  // 分批入库会从清洗列表隐藏已入库款，仍使用完整工作表判断是否重名。
  const repeated = computed(() => repeatedCategoryNames(
    excel.previewGroups.length ? excel.previewGroups : groups.value, categories.value.map(o => o.label)
  ))
  const names = computed(() => {
    const rows = new Map(excel.previewData.map(r => [r.rowIndex, r]))
    const labels = new Map(categories.value.map(o => [o.value, o.label]))
    const fallback = excel.categoryMode === 'SINGLE' ? excel.categoryHint : null
    const result = new Map<number, { name?: string; original?: string; model?: string; addModel: boolean }>()
    for (const group of groups.value) {
      const owner = activeRow(group)
      for (const { rowIndex: n } of group.variants) {
        const row = rows.get(n)
        const identity = entryIdentity(excel, row)
        // 后端先下填原表，再覆盖逐行编辑，随后按最新型号重新分款。
        const fullModel = identity.externalCode ?? group.externalCode?.trim() ?? undefined
        const prefix = group.variantModelPrefix
        const model = prefix && group.variants.length > 1 && fullModel?.startsWith(prefix) ? prefix : fullModel
        const original = identity.productName ?? group.productName?.trim()
        const category = labels.get(excel.rowCategorySelections[n] || excel.rowCategorySelections[owner] || fallback || '')
        const suggestion = row?.suggestedName?.trim()
        const hasName = original && original !== model && original !== group.externalCode
        const addModel = !!(hasName && model && original === group.productName?.trim()
          && (prefix || repeated.value.has(original)) && !original.endsWith(' ' + model))
        const auto = suggestion && suggestion !== group.externalCode && suggestion !== model
          ? suggestion : [...new Set([category, model].filter(Boolean))].join(' ')
        const name = !hasName ? auto : addModel ? original + ' ' + model : undefined
        result.set(n, { name, original, model, addModel })
      }
    }
    return result
  })

  watch([names, () => excel.currentStep], ([items, step]) => {
    if (!excel.mappingResponse?.entryTask || entry.task?.active || step < 3) return
    for (const [row, { name }] of items) {
      if (entry.locked.has(row) || excel.skippedRows.has(row)) continue
      const spec = entry.specs[row]
      if (!isAutomatic(row) && (step !== 3 || spec?.name != null)) continue
      if (!name || name.length > 96) {
        if (spec && automatic.delete(row)) delete spec.name
        continue
      }
      entry.specs[row] ??= { imageRole: 'variant', shareWith: [], primary: false }
      entry.specs[row].name = name
      automatic.set(row, name)
    }
  }, { immediate: true })

  function setProductName(group: PreviewDataGroup, name: string) {
    for (const { rowIndex: row } of group.variants) {
      if (entry.locked.has(row)) continue
      entry.specs[row] ??= { imageRole: 'variant', shareWith: [], primary: false }
      automatic.delete(row)
      entry.specs[row].name = name
    }
  }

  function isAutomatic(row: number) {
    const spec = entry.specs[row]
    return spec?.name != null && automatic.get(row) === spec.name
  }

  function nameHint(row: number) {
    if (!isAutomatic(row)) return ''
    const group = groups.value.find(g => g.representativeRowIndex === row)
    if (group?.variantModelPrefix && group.variants.length > 1) return '已加主型号，可修改'
    return names.value.get(row)?.addModel ? '同名款已加型号，可修改' : '已自动填写，可修改'
  }

  function activeRow(group: PreviewDataGroup) {
    return group.variants.find(v => !excel.skippedRows.has(v.rowIndex) && !entry.locked.has(v.rowIndex))
      ?.rowIndex ?? group.representativeRowIndex
  }

  function productTitle(group: PreviewDataGroup) {
    if (!excel.mappingResponse?.entryTask) return group.productName
    const n = activeRow(group)
    return entry.specs[n]?.name ?? names.value.get(n)?.original ?? ''
  }

  function model(group: PreviewDataGroup) {
    return names.value.get(activeRow(group))?.model ?? group.externalCode
  }

  return { isAutomatic, nameHint, productTitle, model, setProductName }
}
