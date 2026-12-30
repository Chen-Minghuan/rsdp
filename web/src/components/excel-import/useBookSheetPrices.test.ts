import { beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick, reactive } from 'vue'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import { useBookSheetPrices } from './useBookSheetPrices'

vi.mock('@/api/entryTask', () => ({}))
vi.mock('@/api/product', () => ({}))

beforeEach(() => setActivePinia(createPinia()))

function setup() {
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  const priceColumns = ['木制面', '石材面', '零售价'].map(header => ({
    header, materialName: header, suggestedField: '__PRICE__:' + header,
    manualOnly: header !== '零售价', role: 'none' as const,
  }))
  excel.mappingResponse = {
    entryTask: true, batchId: 'test', headers: [], previewRows: [], suggestedMapping: {}, priceColumns,
  }
  excel.priceColumnRoles = { 木制面: 'none', 石材面: 'none', 零售价: 'none' }
  excel.previewData = ['¥3,150', '4000', '3750', '', '5000'].map((price, i) => ({
    rowIndex: i + 4, rawValues: { 木制面: price, 石材面: '', 零售价: '' }, mappedFieldByHeader: {}, images: [],
  }))
  entry.book = { task: 'pdf', revision: 3, rows: {
    4: { candidate: 'a', checked: true, sourceRow: 4, pictures: {} },
    7: { candidate: 'b', checked: true, sourceRow: 7, pictures: {} },
  } }
  const props = reactive({ row: excel.previewData[0], disabled: false })
  return { excel, entry, props, ...useBookSheetPrices(props) }
}

it('仅显示有值或已改动的金额，清空保持空值，原价可在明细中复核', () => {
  const { excel, prices, summary } = setup()
  expect(prices.value).toHaveLength(3)
  expect(summary.value).toMatchObject([{ current: '¥3,150', state: '不导入', canChoose: true }])
  excel.updatePreviewEdit(4, '木制面', null)
  expect(summary.value).toMatchObject([{ current: '—', original: '¥3,150', changed: true, canChoose: false }])
  excel.updatePreviewEdit(4, '木制面', '3150/套')
  expect(summary.value[0]).toMatchObject({ review: true, canChoose: false })
})

it('整列确认后只改变用途，不改金额，保留无关行核对和其他列，撤回受影响行的共价', async () => {
  const { excel, entry, pending, impact, apply, summary } = setup()
  excel.skippedRows.add(6)
  entry.specs[8] = { omitQuote: true, imageRole: 'style', primary: false, shareWith: [] }
  entry.specs[4] = { sharedPrice: true, imageRole: 'style', primary: false, shareWith: [] }
  excel.updatePreviewEdit(5, '木制面', '4050')
  pending.value = '木制面'
  await nextTick()
  expect(impact.value?.rows.map(r => r.rowIndex)).toEqual([4, 5])
  expect(excel.priceColumnRoles.木制面).toBe('none')
  apply()
  await nextTick()
  expect(excel.priceColumnRoles).toEqual({ 木制面: 'factory', 石材面: 'none', 零售价: 'none' })
  expect(summary.value[0]).toMatchObject({ current: '¥3,150', state: '含税出厂价', canChoose: false })
  expect(excel.previewEdits['5:木制面'].value).toBe('4050')
  expect(entry.specs[8].omitQuote).toBe(true)
  expect(entry.specs[4].sharedPrice).toBe(false)
  expect(entry.book?.rows[4].checked).toBe(false)
  expect(entry.book?.rows[7].checked).toBe(true)
})

it('已映射列、受保护列、已有报价或切换行时禁止套用旧选择', () => {
  const { props, excel, prices, summary, pending, apply } = setup()
  excel.updatePreviewEdit(4, '零售价', '5800')
  expect(prices.value[2].canChoose).toBe(false)
  excel.confirmedMapping.木制面 = 'materialTags'
  expect(summary.value.map(p => p.header)).toEqual(['零售价'])
  expect(prices.value[0].canChoose).toBe(false)
  excel.confirmedMapping.木制面 = ''
  pending.value = '木制面'
  excel.priceColumnRoles.石材面 = 'factory'
  apply()
  expect(excel.priceColumnRoles.木制面).toBe('none')
  excel.priceColumnRoles.石材面 = 'none'
  pending.value = '木制面'
  props.row = excel.previewData[1]
  expect(pending.value).toBe('')
  apply()
  props.disabled = true
  expect(summary.value[0].canChoose).toBe(false)
  expect(excel.priceColumnRoles.木制面).toBe('none')
})

it('拆款不得从同列其他行间接启用原行报价', () => {
  const { entry, excel, props, pending, impact, summary, apply } = setup()
  entry.book!.rows[-1] = { candidate: 'c', checked: true, sourceRow: 5, pictures: {} }
  pending.value = '木制面'
  expect(impact.value?.split).toBe(5)
  apply()
  expect(excel.priceColumnRoles.木制面).toBe('none')
  props.row = excel.previewData[1]
  expect(summary.value[0].canChoose).toBe(false)
})
