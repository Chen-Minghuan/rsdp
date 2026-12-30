import { computed, nextTick, type Ref } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import type { DictItem } from '@/types/dict'
import type { PreviewDataGroup } from '@/types/product'
import { entryIdentity } from '@/utils/entryIdentity'
import { excelNameCategoryMatcher } from '@/utils/excelNameCategories'

/** 原表品名只补混合品类中的空缺。打开已保存任务时提供预览，由用户决定是否应用。 */
export function useExcelNameCategories(groups: Ref<PreviewDataGroup[]>, categories: Ref<DictItem[]>) {
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  const matches = computed(() => {
    const result = new Map<number, string>()
    if (!excel.mappingResponse?.entryTask || excel.categoryMode !== 'MIXED' || entry.task?.active || excel.classifyingCategories) return result
    const match = excelNameCategoryMatcher(categories.value, excel.candidateCategoryCodes)
    const rows = new Map(excel.previewData.map(row => [row.rowIndex, row]))
    const pending = excel.currentStep === 4 ? new Set(entry.missing.flatMap(d => d.rows)) : null
    const categoryHeaders = Object.keys(excel.confirmedMapping).filter(h =>
      excel.confirmedMapping[h]?.split(',').some(f => f.trim() === 'categoryCode'))
    for (const group of groups.value) {
      const members = group.variants.map(v => v.rowIndex).filter(n => !excel.skippedRows.has(n))
      let code: string | undefined
      // 组内允许合并单元格留下的空品名。任何既有归类、未能解释的值或冲突都交给人工。
      const consistent = members.every(n => {
        const row = rows.get(n)
        if (!row || n <= 0 || (pending && !pending.has(n)) || row.systemExcluded || excel.systemFilteredRows.has(n) || entry.locked.has(n)
          || entry.references[n] || excel.userEditedCategoryRows.has(n) || excel.rowCategorySelections[n]
          || categoryHeaders.some(h => excel.getPreviewCellValue(row, h)?.trim())) return false
        const name = entryIdentity(excel, row).productName
        if (!name) return true
        const current = match(name)
        if (!current || (code && code !== current)) return false
        code = current
        return true
      })
      if (consistent && code) for (const n of members) result.set(n, code)
    }
    return result
  })

  const pendingCategoryCount = computed(() => matches.value.size)
  const categoryPreview = computed(() => {
    const counts = new Map<string, number>()
    for (const code of matches.value.values()) counts.set(code, (counts.get(code) ?? 0) + 1)
    return categories.value.filter(d => counts.has(d.dictCode)).map(d =>
      d.dictName + ' ' + counts.get(d.dictCode) + ' 行').join('、')
  })

  async function fillCategoriesByName() {
    if (entry.busy || excel.uploading || !matches.value.size) return
    const task = entry.task
    const selected = matches.value
    const codes = Object.fromEntries(selected)
    excel.rowCategorySelections = { ...excel.rowCategorySelections, ...codes }
    excel.suggestedCategoryCodes = { ...excel.suggestedCategoryCodes, ...codes }
    const tags = { ...excel.rowCategorySourceTags }
    for (const n of selected.keys()) tags[n] = 'name'
    excel.rowCategorySourceTags = tags
    // 已有草稿由用户点击确认，重新进入映射后同样保留这次选择。
    if (task) excel.userEditedCategoryRows = new Set([...excel.userEditedCategoryRows, ...selected.keys()])
    excel.categoryRevisionDirty = true
    if (excel.currentStep === 4 && task) {
      await nextTick()
      if (task === entry.task && !entry.busy) await entry.save()
    }
  }

  async function enterCleanStep() {
    const batchId = excel.mappingResponse?.batchId
    await excel.handleGoToCleanStep()
    if (excel.currentStep === 3 && batchId === excel.mappingResponse?.batchId && !entry.task && !excel.errorMessage) {
      await fillCategoriesByName()
    }
  }

  return { enterCleanStep, pendingCategoryCount, categoryPreview, fillCategoriesByName }
}
