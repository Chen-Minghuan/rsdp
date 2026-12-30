import { beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick } from 'vue'
import { saveEntry, confirmEntry } from '@/api/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import { useEntryResolution } from './useEntryResolution'
import { useEntryRowEdit } from './useEntryRowEdit'

vi.mock('@/api/entryTask', () => ({ saveEntry: vi.fn(), confirmEntry: vi.fn() }))
vi.mock('@/api/product', () => ({}))
const header = '尺寸（MM)'
const mapping = { 型号: 'externalCode', [header]: 'dimensions' }
const raw = '大：D900*H31   小：D500*H470'
const blocked = {
  id: 'tea', state: 'blocked' as const, rows: [46, 47], attempts: 0,
  note: '第 46 行原文包含未能解析的三维，请核实尺寸、单位或拆分说明'
}
beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
})
async function setup() {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  excel.mappingResponse = { entryTask: true, batchId: 'batch', suggestedMapping: {}, headers: [], priceColumns: [], previewRows: [] }
  excel.currentStep = 4
  excel.confirmedMapping = mapping
  excel.priceColumnRoles = { 单价: 'factory' }
  excel.previewData = [raw, '1500*750*740'].map((size, i) => ({
    rowIndex: 46 + i, rawValues: { [header]: size, 单价: i ? '1580' : '大：2580' }, mappedFieldByHeader: mapping, images: []
  }))
  entry.task = { id: 'batch', fileName: '茶几.xlsx', revision: 1, prices: [],
    drafts: [{ ...blocked }, { id: 'other', rows: [4], attempts: 0, state: 'ready' }],
    form: { settings: { batchId: 'batch', mapping }, specifications: {}, revision: 1 } }
  entry.selected = ['other']
  entry.specs[46] = { primary: true, imageRole: 'style', name: '茶几', shareWith: [], sharedPrice: true }
  entry.specs[47] = { primary: false, imageRole: 'variant', shareWith: [], unit: 'mm' }
  await nextTick()
  entry.dirty = false
  return { excel, entry, review: useEntryResolution(), edit: useEntryRowEdit(), row: excel.previewData[0] }
}

it('入库清单只改问题行，保留其他行、原表和已选商品，重新核实画册，后端通过才勾选', async () => {
  const { entry, excel, review, edit, row } = await setup()
  const group = review.groups.value[0]
  expect(group).toMatchObject({ action: 'dimensions', rows: [46] })
  expect(review.canApply(group)).toBe(false)
  expect(edit.headerFor(row, 'dimensions')).toBe(header)
  entry.book = { task: 'pdf', revision: 2, rows: { 46: { checked: true, sourceRow: 46, candidate: 'x', pictures: {} } } }
  await nextTick()
  edit.write(row, header, 'Φ900×315')
  edit.unit(46, 'mm')
  await nextTick()
  expect(entry.book.rows[46].checked).toBe(false)
  expect(entry.dirty).toBe(true)
  expect(entry.selected).toEqual(['other'])
  vi.mocked(saveEntry).mockResolvedValue({ ...entry.task!, revision: 2, drafts: entry.task!.drafts.map(d => ({ ...d, state: 'ready' })) })
  expect(await review.resolve(group, {}, true)).toEqual({ passed: 1, remaining: 0 })
  const saved = vi.mocked(saveEntry).mock.calls[0][0]
  expect(saved.settings.previewEdits).toEqual([{ rowIndex: 46, header, value: 'Φ900×315' }])
  expect(saved.specifications[46]).toMatchObject({ name: '茶几', primary: true, unit: 'mm', sharedPrice: false })
  expect(saved.specifications[47]).toEqual({ primary: false, imageRole: 'variant', shareWith: [], unit: 'mm' })
  expect(row.rawValues[header]).toBe(raw)
  expect(excel.currentStep).toBe(4)
  expect(entry.selected).toEqual(['other', 'tea'])
  expect(confirmEntry).not.toHaveBeenCalled()
})

it('支持恢复原文，锁定、复用、跳过、执行中和已入库行不可写入', async () => {
  const { excel, entry, edit, row } = await setup()
  edit.write(row, header, '')
  expect(excel.getPreviewCellValue(row, header)).toBe('')
  expect(edit.headerFor(row, 'dimensions')).toBe(header)
  edit.write(row, header)
  expect(excel.getPreviewCellValue(row, header)).toBe(raw)
  const attempt = () => {
    edit.write(row, header, '不得修改')
    edit.unit(46, 'cm')
    edit.share(46, true)
    expect(excel.previewEdits).toEqual({})
    expect(entry.specs[46].unit).toBeUndefined()
    expect(entry.specs[46].sharedPrice).toBe(false)
  }
  entry.busy = true
  expect(edit.supportsEditing(46)).toBe(true)
  attempt()
  entry.busy = false
  excel.skippedRows.add(46)
  attempt()
  excel.skippedRows.clear()
  entry.references[46] = { row: 0, supply: 's', version: 'v', quantity: 1 }
  attempt()
  delete entry.references[46]
  entry.task!.active = { token: 't', requestId: 'r' }
  attempt()
  delete entry.task!.active
  entry.task!.drafts[0].state = 'done'
  attempt()
})

it('服务端仍有阻塞时保留编辑，不自动勾选，按新的行号展示问题', async () => {
  const { entry, excel, row, edit, review } = await setup()
  edit.write(row, header, 'D900*H31')
  await nextTick()
  vi.mocked(saveEntry).mockResolvedValue({ ...entry.task!, revision: 2,
    drafts: [{ ...blocked, note: '第 46 行尺寸中的 D 可能指直径或深度、第 47 行选择的单位与规格原文冲突，请核对尺寸' }, entry.task!.drafts[1]] })
  expect(await review.resolve(review.groups.value[0], {}, true)).toEqual({ passed: 0, remaining: 1 })
  expect(review.groups.value[0].rows).toEqual([46, 47])
  expect(excel.getPreviewCellValue(row, header)).toBe('D900*H31')
  expect(entry.selected).toEqual(['other'])
  expect(confirmEntry).not.toHaveBeenCalled()
})

it('清洗、画册、清单修改和恢复尺寸、单位或价格都会撤销本行共价', async () => {
  const { excel, entry, edit, row } = await setup()
  excel.updatePreviewEdit(47, header, '1800*800*740')
  excel.updatePreviewEdit(46, '型号', 'B5302')
  expect(entry.specs[46].sharedPrice).toBe(true)
  for (const change of [
    () => excel.updatePreviewEdit(46, header, '900*500*400；800*400*350'),
    () => excel.restorePreviewCell(46, header),
    () => { entry.specs[46].unit = 'cm' },
    () => { entry.specs[46] = { ...entry.specs[46], unit: 'mm' } },
    () => excel.updatePreviewEdit(46, '单价', '888'),
    () => { excel.priceColumnRoles.单价 = 'none' },
  ]) {
    edit.share(row.rowIndex, true)
    await nextTick()
    change()
    expect(entry.specs[46].sharedPrice).toBe(false)
  }
})

it('只有未核算的正数公式原值可逐格确认，修订和恢复不沿用确认', async () => {
  const { excel, edit } = await setup()
  const row = excel.previewData[1]
  row.formulaStatus = { 单价: '待核算' }
  edit.confirmFormula(row, '单价')
  expect(excel.previewEdits['47:单价']).toMatchObject({ value: '1580', confirmedPrice: true })
  edit.write(row, '单价', '1581')
  edit.confirmFormula(row, '单价')
  expect(excel.previewEdits['47:单价'].confirmedPrice).toBeUndefined()
  edit.write(row, '单价')
  row.formulaStatus.单价 = '合计'
  edit.confirmFormula(row, '单价')
  expect(excel.previewEdits).toEqual({})
})

it('尺寸单位跟随本行实际填写的列', async () => {
  const { excel, row, edit } = await setup()
  excel.confirmedMapping = { '尺寸(mm)': 'dimensions', '成品尺寸(cm)': 'description,dimensions' }
  row.rawValues = { '尺寸(mm)': '', '成品尺寸(cm)': '90×50×40' }
  expect(edit.headerFor(row, 'dimensions')).toBe('成品尺寸(cm)')
})
