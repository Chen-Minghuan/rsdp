import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import type { PreviewDataRow } from '@/types/product'
import type { EntrySpec } from '@/types/entryTask'
import { mappedRowHeader } from '@/utils/excelFields'
import { canAcceptPrice } from '@/utils/entryPrices'

/** 清单和清洗共用原表覆盖项。已有值被清空后仍指向原列，避免焦点跳到同名的另一列。 */
export function useEntryRowEdit() {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  function supportsEditing(n: number) {
    return !!entry.task && !entry.task.active && n > 0 && !entry.locked.has(n) &&
      !excel.skippedRows.has(n) && !entry.references[n]
  }
  function editable(n: number) {
    return !entry.busy && supportsEditing(n)
  }
  function headerFor(row: PreviewDataRow, field: string) {
    return mappedRowHeader(excel.confirmedMapping, row, field)
  }
  function spec(n: number): EntrySpec {
    return entry.specs[n] ??= { imageRole: 'variant', primary: false, shareWith: [] }
  }
  function write(row: PreviewDataRow, header: string, value?: string) {
    const n = row.rowIndex
    if (!editable(n) || !header) return
    const price = excel.priceColumnRoles[header] === 'factory'
    // 报价的显式原值是用户已经核价的证据，不能按普通文本去重。
    if (value === undefined || (!price && value === row.rawValues[header])) excel.restorePreviewCell(n, header)
    else excel.updatePreviewEdit(n, header, value)
  }
  function unit(n: number, value: string) {
    if (!editable(n) || (entry.specs[n]?.unit || '') === value) return
    spec(n).unit = value || undefined
  }
  function share(n: number, checked: boolean) {
    if (editable(n)) spec(n).sharedPrice = checked
  }
  function confirmFormula(row: PreviewDataRow, h: string) {
    const n = row.rowIndex
    const raw = row.rawValues[h]
    if (editable(n) && excel.priceColumnRoles[h] === 'factory' && row.formulaStatus?.[h] === '待核算'
        && raw && canAcceptPrice(raw) && excel.getPreviewCellValue(row, h) === raw) {
      excel.updatePreviewEdit(n, h, raw, true)
    }
  }
  return { supportsEditing, editable, headerFor, write, unit, share, confirmFormula }
}
