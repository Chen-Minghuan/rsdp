import { ref, type Ref } from 'vue'
import { classifyExcelAiRowCategories, applyExcelAiCategoryRevision } from '@/api/product'
import { ApiError } from '@/api/client'
import type { ExcelAiMappingResponse, ExcelCategoryMode, PreviewDataGroup, PreviewEdit } from '@/types/product'

interface Options {
  skippedRows: Ref<Set<number>>
  mappingResponse: Ref<ExcelAiMappingResponse | null>
  categoryMode: Ref<ExcelCategoryMode | null>
  confirmedMapping: Ref<Record<string, string | null>>
  confirmedCategoryMapping: Ref<Record<string, string | null>>
  categoryHint: Ref<string | null>
  candidateCategoryCodes: Ref<string[]>
  previewEdits: Ref<Record<string, PreviewEdit>>
  errorMessage: Ref<string>
  currentSheetName: Ref<string>
}

export function useExcelCategoryReview({
  skippedRows,
  mappingResponse,
  categoryMode,
  confirmedMapping,
  confirmedCategoryMapping,
  categoryHint,
  candidateCategoryCodes,
  previewEdits,
  errorMessage,
  currentSheetName
}: Options) {
  /** 清洗页行级最终品类：Excel 物理行号（1-based）→ 品类字典码（确认导入时唯一行级载体，同 previewEdits 模式） */
  const rowCategorySelections = ref<Record<number, string>>({})
  /** 系统/AI 建议品类（仅渲染「AI 建议」等标记用，不提交后端） */
  const suggestedCategoryCodes = ref<Record<number, string | null>>({})
  /** 行级品类建议来源标记（dict/name/ai/default/none），仅展示用 */
  const rowCategorySourceTags = ref<Record<number, string>>({})
  /** 后端判定的系统过滤行（说明行/重复表头行/组合汇总价行），不计入「未确定」统计 */
  const systemFilteredRows = ref<Set<number>>(new Set())
  /** 用户在清洗页手动改过品类的行（重新预分类时不覆盖这些行） */
  const userEditedCategoryRows = ref<Set<number>>(new Set())
  /** 行级品类预分类进行中 */
  const classifyingCategories = ref(false)

  /** 批次当前 Preview Revision（P0-B2）：预览生成首版（=1），每次品类编辑命令物化后推进 */
  const currentRevision = ref<number | null>(null)
  /** 品类策略/行级选择自上次物化后是否有变更（脏标记）：进 Step 3 / Step 4 前物化为新 Revision */
  const categoryRevisionDirty = ref(false)
  let pendingCategoryRevision: { batchId: string; completion: Promise<boolean> } | null = null

  /**
   * 设置某行的最终商品品类（清洗页人工选择/批量设置），标记为人工修改行，
   * 后续重新预分类不覆盖。
   *
   * @param rowIndex     Excel 物理行号（1-based）
   * @param categoryCode 品类字典码；null/空表示清除选择
   */
  function setRowCategory(rowIndex: number, categoryCode: string | null) {
    const next = { ...rowCategorySelections.value }
    if (categoryCode) {
      next[rowIndex] = categoryCode
    } else {
      delete next[rowIndex]
    }
    rowCategorySelections.value = next
    const edited = new Set(userEditedCategoryRows.value)
    edited.add(rowIndex)
    userEditedCategoryRows.value = edited
    // 人工修改后来源标记同步为「人工修改」，避免行上仍挂着「AI 建议」误导；
    // 清除选择时移除标记，恢复「未识别」展示
    const tags = { ...rowCategorySourceTags.value }
    if (categoryCode) {
      tags[rowIndex] = 'manual'
    } else {
      delete tags[rowIndex]
    }
    rowCategorySourceTags.value = tags
    categoryRevisionDirty.value = true
  }

  /**
   * 组级品类设置（P0-1 根治）：消灭「只写代表行」特例——
   * 对组内全部非跳过行一次性写入最终品类，随下一次编辑命令物化进 Snapshot。
   *
   * @param rowIndexes   组内全部变体行号
   * @param categoryCode 品类字典码；null/空表示清除选择
   */
  function setGroupCategory(rowIndexes: number[], categoryCode: string | null) {
    const targets = rowIndexes.filter(idx => !skippedRows.value.has(idx))
    if (targets.length === 0) return
    const next = { ...rowCategorySelections.value }
    const edited = new Set(userEditedCategoryRows.value)
    const tags = { ...rowCategorySourceTags.value }
    for (const idx of targets) {
      if (categoryCode) {
        next[idx] = categoryCode
        tags[idx] = 'manual'
      } else {
        delete next[idx]
        delete tags[idx]
      }
      edited.add(idx)
    }
    rowCategorySelections.value = next
    userEditedCategoryRows.value = edited
    rowCategorySourceTags.value = tags
    categoryRevisionDirty.value = true
  }

  /**
   * 批量设置品类（P0-2/§13 回归）：勾选多个商品组后一次性设置，
   * 展开为行级集合（组内全部非跳过行），随下一次编辑命令物化进 Snapshot。
   */
  function setGroupsCategory(groups: PreviewDataGroup[], categoryCode: string | null) {
    const rowIndexes = groups.flatMap(g => g.variants.map(v => v.rowIndex))
    setGroupCategory(rowIndexes, categoryCode)
  }

  /**
   * 品类 Preview Edit 命令物化（P0-B2，v3.3 §46/§47）：
   * 把当前导入方式/默认品类/候选品类/行级最终品类提交后端生成新 immutable Revision，
   * 并以响应的逐行最终品类同步本地状态（后端按收敛兜底链计算，为权威值）。
   *
   * @return true 物化成功；false 失败（errorMessage 已设置，409 提示刷新）
   */
  async function materializeCategoryRevision(): Promise<boolean> {
    const currentMapping = mappingResponse.value
    const mode = categoryMode.value
    if (!currentMapping?.batchId || !mode) {
      return true
    }
    const { batchId, headers } = currentMapping
    if (pendingCategoryRevision?.batchId === batchId) {
      return pendingCategoryRevision.completion
    }
    const completion = saveCategoryRevision(batchId, headers, mode)
    pendingCategoryRevision = { batchId, completion }
    try {
      return await completion
    } finally {
      if (pendingCategoryRevision?.completion === completion) {
        pendingCategoryRevision = null
      }
    }
  }

  async function saveCategoryRevision(batchId: string, headers: string[], mode: ExcelCategoryMode): Promise<boolean> {
    const mapping: Record<string, string> = {}
    for (const header of headers) {
      const value = confirmedMapping.value[header]
      if (value) {
        mapping[header] = value
      }
    }
    const categoryMapping: Record<string, string> = {}
    for (const [rawValue, dictCode] of Object.entries(confirmedCategoryMapping.value)) {
      if (dictCode) {
        categoryMapping[rawValue] = dictCode
      }
    }
    const selections: Record<number, string> = {}
    for (const [rowIndexKey, code] of Object.entries(rowCategorySelections.value)) {
      if (code) {
        selections[Number(rowIndexKey)] = code
      }
    }
    const rowsToSkip = Array.from(skippedRows.value)
    try {
      const response = await applyExcelAiCategoryRevision(batchId, {
        expectedRevision: currentRevision.value,
        categoryMode: mode,
        categoryHint: mode === 'SINGLE' ? (categoryHint.value ?? undefined) : undefined,
        candidateCategoryCodes: mode === 'MIXED' ? [...candidateCategoryCodes.value] : undefined,
        mapping,
        categoryMapping: Object.keys(categoryMapping).length > 0 ? categoryMapping : undefined,
        rowCategorySelections: selections,
        previewEdits: Object.values(previewEdits.value),
        skipRows: rowsToSkip
      })
      if (mappingResponse.value?.batchId !== batchId) return false
      currentRevision.value = response.previewRevision
      // 后端按 §26.1 收敛兜底链计算的最终品类为权威值：null 表示仍未确定
      const next: Record<number, string> = {}
      // 快照省略跳过行；保留其选择，返回清洗页恢复商品时可继续使用。
      for (const rowIndex of rowsToSkip) {
        if (selections[rowIndex]) next[rowIndex] = selections[rowIndex]
      }
      for (const row of response.rows) {
        if (row.finalCategoryCode) {
          next[row.rowIndex] = row.finalCategoryCode
        }
      }
      rowCategorySelections.value = next
      categoryRevisionDirty.value = false
      return true
    } catch (e) {
      if (mappingResponse.value?.batchId !== batchId) return false
      if (e instanceof ApiError && e.code === 409) {
        errorMessage.value = '数据清洗内容已被并发修改（Revision 冲突），请刷新页面后重新开始本次导入'
      } else if (e instanceof Error && /timeout/i.test(e.message)) {
        errorMessage.value = '等待品类保存超时，后台仍可能完成保存。保留当前修改后重试即可继续。'
      } else {
        errorMessage.value = e instanceof Error ? `品类修改保存失败：${e.message}` : '品类修改保存失败'
      }
      return false
    }
  }

  /**
   * 重置行级品类状态（切换 sheet / 重新预览 / 变更导入方式时调用）。
   */
  function resetRowCategoryState() {
    rowCategorySelections.value = {}
    suggestedCategoryCodes.value = {}
    rowCategorySourceTags.value = {}
    systemFilteredRows.value = new Set()
    userEditedCategoryRows.value = new Set()
  }

  /**
   * 行级品类预分类：进入数据清洗页时触发（接口幂等，可重复调用）。
   *
   * SINGLE 只做确定性归一 + 默认品类兜底；MIXED 录入草稿不调 AI，预分类后再按品名补空。
   * 失败仅提示不阻断——用户仍可在清洗页全人工选择品类；
   * 人工已修改的行不被返回结果覆盖。
   */
  async function classifyRowCategories() {
    const currentMapping = mappingResponse.value
    if (!currentMapping?.batchId || !categoryMode.value) {
      return
    }
    const batchId = currentMapping.batchId
    // 与 handleImport 同口径的用户确认映射
    const mapping: Record<string, string> = {}
    for (const header of currentMapping.headers) {
      const value = confirmedMapping.value[header]
      if (value) {
        mapping[header] = value
      }
    }
    const categoryMapping: Record<string, string> = {}
    for (const [rawValue, dictCode] of Object.entries(confirmedCategoryMapping.value)) {
      if (dictCode) {
        categoryMapping[rawValue] = dictCode
      }
    }
    classifyingCategories.value = true
    try {
      const response = await classifyExcelAiRowCategories(batchId, {
        mode: categoryMode.value,
        categoryHint: categoryHint.value ?? undefined,
        candidateCategoryCodes: categoryMode.value === 'MIXED' ? [...candidateCategoryCodes.value] : undefined,
        sheetName: currentSheetName.value || undefined,
        mapping,
        categoryMapping: Object.keys(categoryMapping).length > 0 ? categoryMapping : undefined
      })
      if (mappingResponse.value?.batchId !== batchId) return
      const filtered = new Set<number>()
      const selections = { ...rowCategorySelections.value }
      const suggested: Record<number, string | null> = {}
      const sources: Record<number, string> = {}
      for (const item of response.suggestions) {
        if (item.filtered) {
          filtered.add(item.rowIndex)
          continue
        }
        suggested[item.rowIndex] = item.suggestedCategoryCode
        if (userEditedCategoryRows.value.has(item.rowIndex)) {
          if (selections[item.rowIndex]) sources[item.rowIndex] = rowCategorySourceTags.value[item.rowIndex] || 'saved'
          continue
        }
        sources[item.rowIndex] = item.source
        if (item.suggestedCategoryCode) {
          selections[item.rowIndex] = item.suggestedCategoryCode
        } else {
          delete selections[item.rowIndex]
        }
      }
      systemFilteredRows.value = filtered
      suggestedCategoryCodes.value = suggested
      rowCategorySourceTags.value = sources
      rowCategorySelections.value = selections
      // AI/确定性预填改变了行级最终品类，需在下一次步骤切换时物化为新 Revision
      categoryRevisionDirty.value = true
    } catch (e) {
      errorMessage.value = e instanceof Error
        ? `商品品类预分类失败：${e.message}，可在数据清洗页手工选择品类`
        : '商品品类预分类失败，可在数据清洗页手工选择品类'
    } finally {
      classifyingCategories.value = false
    }
  }

  return {
    rowCategorySelections,
    suggestedCategoryCodes,
    rowCategorySourceTags,
    systemFilteredRows,
    userEditedCategoryRows,
    classifyingCategories,
    currentRevision,
    categoryRevisionDirty,
    setRowCategory,
    setGroupCategory,
    setGroupsCategory,
    materializeCategoryRevision,
    resetRowCategoryState,
    classifyRowCategories
  }
}
