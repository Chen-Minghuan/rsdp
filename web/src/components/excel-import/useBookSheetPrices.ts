import { computed, ref, watch } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import type { PreviewDataRow } from '@/types/product'
import { bookPrices } from '@/utils/entryBook'
import { canAcceptPrice } from '@/utils/entryPrices'

/** 联合核对只改列用途，不猜测价格或修改单元格。 */
export function useBookSheetPrices(props: { row: PreviewDataRow; disabled: boolean }) {
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  const pending = ref('')
  const omitted = computed(() => !!entry.specs[props.row.rowIndex]?.omitQuote)
  const hasFactory = computed(() => Object.values(excel.priceColumnRoles).includes('factory'))
  const splits = computed(() => new Set(Object.entries(entry.book?.rows ?? {})
    .filter(([key]) => +key < 0).map(([, match]) => match.sourceRow)))

  function active(row: PreviewDataRow) {
    const n = row.rowIndex
    return !entry.locked.has(n) && !excel.skippedRows.has(n) && !entry.references[n] &&
      (!row.systemExcluded || entry.specs[n]?.rowAction === 'restore') && !entry.specs[n]?.omitQuote
  }

  const prices = computed(() => {
    const row = props.row
    const columns = new Map(excel.mappingResponse?.priceColumns.map(c => [c.header, c]))
    const read = (header: string) => excel.getPreviewCellValue(row, header)
    return bookPrices(excel.priceColumnRoles, row.rawValues, read, omitted.value).map(p => {
      const h = p.header
      const column = columns.get(h)
      const role = excel.priceColumnRoles[h]
      const amount = read(h)?.trim()
      const numeric = amount?.match(/^[¥￥]?[^\S\r\n]*(\d+|\d{1,3}(?:,\d{3})+)(\.\d{1,2})?[^\S\r\n]*元?$/)
      const valid = !!numeric && canAcceptPrice(numeric[1].replaceAll(',', '') + (numeric[2] ?? ''))
      const formula = row.formulaStatus?.[h]
      const needsReview = !excel.previewEdits[row.rowIndex + ':' + h] &&
        (row.priceDisplays?.[h] != null || (!!formula && formula !== '已核算'))
      const selectable = !!column && (column.role !== 'none' || !!column.manualOnly) && column.role !== 'sales'
      const canChoose = selectable && (role === 'none' || role === 'review') && !hasFactory.value &&
        !excel.confirmedMapping[h]?.trim() && !props.disabled && !entry.busy && !entry.task?.active &&
        active(row) && !splits.value.has(row.rowIndex) && valid
      return { ...p, canChoose, changed: p.current !== p.original.trim(), filled: !!amount,
        ordinaryField: !!excel.confirmedMapping[h]?.trim() && !!column?.manualOnly,
        factory: role === 'factory' && !omitted.value && !!amount,
        review: needsReview || (!!amount && !valid) }
    })
  })
  const summary = computed(() => prices.value.filter(p => !p.ordinaryField && (p.filled || p.changed)))

  watch([() => props.row.rowIndex, () => excel.mappingResponse?.batchId, () => props.disabled],
    () => { pending.value = '' }, { flush: 'sync' })

  // 列用途作用于整张工作表。原行已拆款且仍在用价时，先核实归属，不从另一行改价。
  const impact = computed(() => {
    const h = pending.value
    if (!h || !prices.value.some(p => p.header === h && p.canChoose)) return
    const rows = excel.previewData.filter(r => active(r) && excel.getPreviewCellValue(r, h)?.trim())
    if (!rows.some(r => r.rowIndex === props.row.rowIndex)) return
    return { header: h, rows, split: rows.find(r => splits.value.has(r.rowIndex))?.rowIndex }
  })

  function apply() {
    const change = impact.value
    if (!change || change.split) return
    excel.priceColumnRoles[change.header] = 'factory'
    pending.value = ''
  }
  return { prices, summary, omitted, pending, impact, apply }
}
