import type { EntrySpec } from '@/types/entryTask'
import { bookIdentity, labelledIdentity } from './entryBook'
import type { useExcelImportStore } from '@/stores/excelImport'
import type { PreviewDataRow } from '@/types/product'

/** 与草稿的唯一来源一致。复合列需先分出厂号和品名。 */
export function entryIdentity(excel: ReturnType<typeof useExcelImportStore>, row?: PreviewDataRow) {
  const fields = Object.entries(excel.confirmedMapping)
  const source = (field: string) => fields.find(([, v]) => v?.split(',').some(f => f.trim() === field))?.[0]
  const code = source('externalCode')
  const name = source('productName')
  const read = (h?: string) => row && h ? excel.getPreviewCellValue(row, h)?.trim() : undefined
  const raw = read(code)
  if (code && code === name) return bookIdentity(raw)
  const labelled = labelledIdentity(raw)
  return { externalCode: labelled ? labelled.externalCode : raw, productName: read(name) }
}

const searchable = new Set(['externalCode', 'productName', 'dimensions', 'variantDisplayName', 'sizeCode', 'colorCode', 'materialCode'])

/** 原件与当前内容同时索引，避免改名后丢失型号，覆盖同款的所有规格行。 */
export function entrySearchText(excel: ReturnType<typeof useExcelImportStore>, row: PreviewDataRow, spec?: EntrySpec) {
  const identity = entryIdentity(excel, row)
  const tokens = [String(row.rowIndex), identity.externalCode, identity.productName, row.suggestedName,
    row.suggestedStructure, row.suggestedFinish, spec?.name, spec?.structure, spec?.direction, spec?.finish]
  for (const [h, mapped] of Object.entries(excel.confirmedMapping)) {
    if (!mapped?.split(',').some(k => searchable.has(k.trim()))) continue
    tokens.push(row.rawValues[h], excel.getPreviewCellValue(row, h))
  }
  return tokens.filter(Boolean).join(' ').normalize('NFKC').toLowerCase()
}
