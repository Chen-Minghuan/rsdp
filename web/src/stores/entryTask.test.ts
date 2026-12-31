import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick } from 'vue'
import { useEntryTask, suggestEntryKind } from './entryTask'
import { useExcelImportStore } from './excelImport'
import { entryIdentity, entrySearchText } from '@/utils/entryIdentity'
import { useUserStore } from './user'
import { deleteEntry, openEntry, saveEntry, previewEntry, confirmEntry, joinEntries, reopenMapping } from '@/api/entryTask'
import { getExcelAiPreviewData, previewWorkbookSection, previewExcelAiImport } from '@/api/product'
import type { EntryTask } from '@/types/entryTask'

vi.mock('@/api/entryTask', () => ({
  deleteEntry: vi.fn(), openEntry: vi.fn(), saveEntry: vi.fn(), previewEntry: vi.fn(), confirmEntry: vi.fn(), listEntries: vi.fn(),
  joinEntries: vi.fn(), reopenMapping: vi.fn()
}))
vi.mock('@/api/product', () => ({ getExcelAiPreviewData: vi.fn(), previewWorkbookSection: vi.fn(), previewExcelAiImport: vi.fn() }))

const saved: EntryTask = {
  id: 'batch', fileName: '报价.xlsx', revision: 2, prices: [],
  form: { revision: 1, specifications: {}, settings: {
    batchId: 'batch', mapping: { 型号: 'externalCode' }, defaultFactoryCode: 'T001',
    rowCategorySelections: { 3: 'FS' }, previewEdits: [{ header: '型号', rowIndex: 3, value: 'A3' }]
  } },
  drafts: [
    { id: 'd1', rows: [2], attempts: 1, target: 'R1', state: 'done' },
    { id: 'd2', rows: [3], attempts: 1, state: 'failed' },
    { id: 'd3', rows: [4], attempts: 0, state: 'blocked' }
  ]
}

afterEach(() => { vi.unstubAllGlobals() })

beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
  vi.stubGlobal('localStorage', { removeItem: vi.fn() })
  vi.mocked(openEntry).mockResolvedValue(saved)
  vi.mocked(getExcelAiPreviewData).mockResolvedValue({
    batchId: 'batch', headers: ['型号'], productHeaders: [], variantHeaders: [], groups: [], rows: [], totalRows: 3, previewRevision: 3
  })
})

const record = {
  id: 'batch', revision: 2, active: false, name: '报价.xlsx', sheet: 0, first_row: 2,
  factory: 'T001', total: 42, done: 39, remaining: 3
}

it('删除仅移除已确认的记录，不影响同一文件的其他工作表', async () => {
  const entry = useEntryTask()
  entry.records = [record, { ...record, id: 'other', sheet: 1 }]
  vi.mocked(deleteEntry).mockResolvedValue(true)
  expect(await entry.removeRecord(entry.records[0])).toBe(true)
  expect(deleteEntry).toHaveBeenCalledWith('batch', 2)
  expect(entry.records.map(r => r.id)).toEqual(['other'])
})

it('执行中和已替换的记录不能删除，服务端拒绝后保留原记录', async () => {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  entry.records = [{ ...record, active: true }]
  expect(await entry.removeRecord(entry.records[0])).toBe(false)
  const old = entry.records[0]
  entry.records = [record]
  expect(await entry.removeRecord(old)).toBe(false)
  expect(deleteEntry).not.toHaveBeenCalled()
  vi.mocked(deleteEntry).mockRejectedValue(new Error('草稿已更新'))
  expect(await entry.removeRecord(entry.records[0])).toBe(false)
  expect(excel.errorMessage).toBe('草稿已更新')
  expect(entry.records).toHaveLength(1)
  expect(entry.busy).toBe(false)
})

it('工作表和区段切换沿用服务端原件，每次使用新的预览批次', async () => {
  const excel = useExcelImportStore()
  const initial = { entryTask: true, reusableWorkbook: true, batchId: 'first', suggestedMapping: {},
    priceColumns: [], previewRows: [], headers: [], sheetIndex: 0, sectionIndex: 0 }
  excel.mappingResponse = initial
  vi.mocked(previewWorkbookSection)
    .mockResolvedValueOnce({ ...initial, batchId: 'second', sheetIndex: 1 })
    .mockResolvedValueOnce({ ...initial, batchId: 'third', sheetIndex: 1, sectionIndex: 2 })
  await excel.handleSwitchSheet(1)
  await excel.switchSection(2)
  expect(previewWorkbookSection).toHaveBeenNthCalledWith(1, 'first', 1, 0, expect.anything())
  expect(previewWorkbookSection).toHaveBeenNthCalledWith(2, 'second', 1, 2, expect.anything())
  expect(previewExcelAiImport).not.toHaveBeenCalled()
  expect(excel.mappingResponse?.batchId).toBe('third')
})

it('厂号按映射和人工编辑更新，续办保留报价选择和确认，换列后摘要失效', async () => {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  const prices = [{ header: '冬款', materialName: '冬款', suggestedField: '__PRICE__:冬款', manualOnly: true, role: 'none' as const }]
  const settings = { ...saved.form.settings,
    priceColumnSelections: [{ header: '冬款', role: 'factory' as const }],
    previewEdits: [...saved.form.settings.previewEdits!, { header: '冬款', rowIndex: 3, value: '108.85' }]
  }
  vi.mocked(openEntry).mockResolvedValueOnce({ ...saved, prices, form: { ...saved.form, settings } })
  await entry.resume('batch')
  const row = { rowIndex: 3, rawValues: { 编号: '1', 型号: 'PC-4201' }, images: [], mappedFieldByHeader: {} }
  expect(entryIdentity(excel, row).externalCode).toEqual('A3')
  expect(excel.priceColumnRoles['冬款']).toBe('factory')
  expect(excel.previewEdits['3:冬款'].value).toBe('108.85')
  entry.summary = { token: 't', products: 1, rows: 1, factory: 'T001' }
  excel.priceColumnRoles['冬款'] = 'none'
  await nextTick()
  expect(entry.summary).toBeUndefined()
  excel.confirmedMapping = { 编号: 'externalCode' }
  expect(entryIdentity(excel, row).externalCode).toEqual('1')
})

it('型号标签优先于空格和斜杠，空型号不能借用下一行品名', () => {
  const excel = useExcelImportStore()
  excel.confirmedMapping = { 型号品名: 'externalCode,productName' }
  const row = { rowIndex: 3, rawValues: { 型号品名: '型号： SA793/2\n品名： 四人沙发' }, images: [], mappedFieldByHeader: {} }
  expect(entryIdentity(excel, row)).toEqual({ externalCode: 'SA793/2', productName: '四人沙发' })
  row.rawValues.型号品名 = '型号：\n品名： 文件柜'
  expect(entryIdentity(excel, row)).toEqual({ externalCode: null, productName: '文件柜' })
})

it('清空单元格和恢复原值分别传递空值和移除编辑项', () => {
  const excel = useExcelImportStore()
  const row = { rowIndex: 3, rawValues: { 出厂价: '380' }, images: [], mappedFieldByHeader: {} }
  excel.updatePreviewEdit(3, '出厂价', null)
  expect(excel.getPreviewCellValue(row, '出厂价')).toBeNull()
  expect(excel.previewEdits['3:出厂价'].value).toBeNull()
  excel.categoryRevisionDirty = false
  excel.restorePreviewCell(3, '出厂价')
  expect(excel.getPreviewCellValue(row, '出厂价')).toBe('380')
  expect(excel.previewEdits['3:出厂价']).toBeUndefined()
  expect(excel.categoryRevisionDirty).toBe(true)
})

it('清单保留原型号、原名和修改后的规格及名称', () => {
  const excel = useExcelImportStore()
  excel.confirmedMapping = { 型号品名: 'externalCode,productName', 尺寸: 'dimensions' }
  const row = { rowIndex: 139, rawValues: { 型号品名: 'MJ-S69 月牙沙发', 尺寸: '3300×1800×670' }, images: [], mappedFieldByHeader: {} }
  excel.updatePreviewEdit(139, '型号品名', 'MJ-S70 弧形沙发')
  const text = entrySearchText(excel, row, { name: '新名称', structure: '左贵妃', imageRole: 'style', primary: false, shareWith: [] })
  for (const value of ['mj-s69', 'mj-s70', '月牙', '弧形', '新名称', '左贵妃', '139', '1800']) expect(text).toContain(value)
})

it('复合型号只取型号行，图布和备注留在原表', () => {
  const excel = useExcelImportStore()
  excel.confirmedMapping = { 型号图: 'externalCode' }
  const rawValues = { 型号图: '型号：SA793\n图布：KA17202-11' }
  const row = { rowIndex: 4, rawValues, images: [], mappedFieldByHeader: {} }
  expect(entryIdentity(excel, row).externalCode).toBe('SA793')
  expect(row.rawValues.型号图).toContain('图布')
})

it('更换有值的报价列仅撤销相关原行，图片和其他商品的核实保留', async () => {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  await entry.resume('batch')
  excel.priceColumnRoles = { 布: 'factory', 皮: 'none' }
  excel.previewData = [3, 4].map(rowIndex => ({
    rowIndex, images: [], mappedFieldByHeader: {}, rawValues: { 布: '222', 皮: rowIndex === 3 ? '300' : '' }
  }))
  const match = (sourceRow: number) => ({ sourceRow, checked: true, candidate: 'id-' + sourceRow,
    pictures: { image: { primary: true, role: 'style', targets: [] } } })
  entry.book = { task: 'pdf', revision: 1, rows: { 3: match(3), 4: match(4) } }
  await nextTick()
  excel.priceColumnRoles.皮 = 'factory'
  await nextTick()
  expect(entry.book.rows[3].checked).toBe(false)
  expect(entry.bookWarnings[3]).toContain('报价')
  expect(entry.book.rows[3].pictures.image.primary).toBe(true)
  expect(entry.book.rows[4].checked).toBe(true)
  expect(entry.bookWarnings[4]).toBeUndefined()
  entry.specs[4] = { imageRole: 'variant', shareWith: [], primary: false }
  await nextTick()
  expect(entry.book.rows[4].checked).toBe(true)
  entry.specs[4].primary = true
  await nextTick()
  expect(entry.book.rows[4].checked).toBe(false)
  expect(entry.bookWarnings[4]).toContain('图片')
})

it('新建默认智能采纳，旧草稿不自动改成智能采纳', async () => {
  const entry = useEntryTask()
  expect(entry.reviewMode).toBe('smart')
  await entry.resume('batch')
  expect(entry.reviewMode).toBe('manual')
  entry.reset()
  expect(entry.reviewMode).toBe('smart')
  vi.mocked(openEntry).mockResolvedValue({ ...saved, form: { ...saved.form, reviewMode: 'smart' } })
  await entry.resume('batch')
  expect(entry.reviewMode).toBe('smart')
})

it('跨会话重开恢复工厂与人工修改，只选择未完成商品', async () => {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  await entry.resume('batch')
  expect(excel.defaultFactoryCode).toBe('T001')
  expect(excel.previewEdits['3:型号'].value).toBe('A3')
  expect(entry.eligible.map(d => d.id)).toEqual(['d2'])
  expect(entry.locked.has(2)).toBe(true)
  expect(entry.selected).toEqual([])
  entry.selected = ['d2']
  vi.mocked(previewEntry).mockResolvedValue({ token: 'token', products: 1, rows: 1, factory: 'T001' })
  await entry.preview()
  expect(previewEntry).toHaveBeenCalledWith('batch', 2, ['d2'])
  expect(entry.summary?.products).toBe(1)
  expect(confirmEntry).not.toHaveBeenCalled()
  excel.defaultMoq = 5
  await nextTick()
  expect(entry.summary).toBeUndefined()
  await entry.confirm()
  expect(confirmEntry).not.toHaveBeenCalled()
})

it('保存和账号切换都不触发确认', async () => {
  const entry = useEntryTask()
  await entry.resume('batch')
  vi.mocked(saveEntry).mockResolvedValue({ ...saved, revision: 3 })
  await entry.save()
  expect(saveEntry).toHaveBeenCalledWith(expect.objectContaining({ revision: 2 }))
  useUserStore().userInfo = { userId: 'other', username: 'staff', nickname: 'staff', roles: [], permissions: [] }
  expect(entry.task).toBeUndefined()
  expect(useExcelImportStore().mappingResponse).toBeNull()
  expect(confirmEntry).not.toHaveBeenCalled()
})

it('摘要返回前草稿变化，丢弃原确认凭据并要求重新保存', async () => {
  const entry = useEntryTask()
  await entry.resume('batch')
  entry.selected = ['d2']
  vi.mocked(previewEntry).mockImplementationOnce(async () => {
    entry.vectorize = !entry.vectorize
    await nextTick()
    return { token: 'stale', products: 1, rows: 1, factory: 'T001' }
  })
  await entry.preview()
  expect(entry.summary).toBeUndefined()
  expect(entry.dirty).toBe(true)
  expect(useExcelImportStore().errorMessage).toContain('草稿已变化')
  await entry.confirm()
  expect(confirmEntry).not.toHaveBeenCalled()
})

it('整套不能引用其他组模块，换清单会使原凭据失效', async () => {
  const entry = useEntryTask()
  vi.mocked(openEntry).mockResolvedValue({
    ...saved,
    form: { ...saved.form, specifications: {
      3: { kind: 'bundle', structure: '直排', components: [{ row: 4, quantity: 1 }], imageRole: 'bundle', shareWith: [], primary: false },
      4: { kind: 'module', structure: '扶手', imageRole: 'module', shareWith: [], primary: false }
    } }
  })
  await entry.resume('batch')
  entry.selected = ['d2']
  await entry.preview()
  expect(previewEntry).not.toHaveBeenCalled()
  expect(useExcelImportStore().errorMessage).toContain('本款同厂')
  expect(entry.scope).toMatchObject({ modules: 0, bundles: 1 })
  entry.specs[3].components = []
  await nextTick()
  vi.mocked(saveEntry).mockResolvedValue({ ...saved, revision: 3 })
  vi.mocked(previewEntry).mockResolvedValue({ token: 'token', products: 1, rows: 1, factory: 'T001' })
  await entry.preview()
  expect(entry.summary?.token).toBe('token')
  entry.selected = []
  await entry.confirm()
  expect(confirmEntry).not.toHaveBeenCalled()
})

it.each(['T001', 'T002'])('联合预览核对每份文件的工厂，再恢复首份映射 %s', async factory => {
  const excel = useExcelImportStore()
  excel.fileList = ['桌.xlsx', '椅.xlsx'].map(name => ({
    name, file: { name, size: 120 }
  })) as unknown as typeof excel.fileList
  const first = { entryTask: true, reusableWorkbook: true, batchId: 'first', suggestedMapping: {},
    priceColumns: [], previewRows: [], headers: [], suggestedFactoryCode: 'T001' }
  vi.mocked(previewExcelAiImport).mockResolvedValueOnce(first)
    .mockResolvedValueOnce({ ...first, batchId: 'second', suggestedFactoryCode: factory })
  vi.mocked(reopenMapping).mockResolvedValue(first)
  await excel.handlePreview()
  if (factory === 'T001') {
    expect(joinEntries).toHaveBeenCalledWith(factory, ['first', 'second'])
    expect(reopenMapping).toHaveBeenCalledWith('first')
    expect(excel.mappingResponse?.batchId).toBe('first')
  } else {
    expect(excel.errorMessage).toContain('椅.xlsx')
    expect(joinEntries).not.toHaveBeenCalled()
    expect(reopenMapping).not.toHaveBeenCalled()
  }
  expect(confirmEntry).not.toHaveBeenCalled()
})

it('恢复旧任务明确选择的出厂价，未选的售价保持排除', async () => {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  vi.mocked(openEntry).mockResolvedValue({
    ...saved, prices: ['出厂价', '零售价'].map(header => ({ header, materialName: '', suggestedField: '' })),
    form: { ...saved.form, settings: { ...saved.form.settings, selectedPriceColumns: ['出厂价'] } }
  })
  await entry.resume('batch')
  expect(excel.priceColumnRoles).toEqual({ 出厂价: 'factory', 零售价: 'none' })
  expect(excel.unconfirmedPriceColumns).toEqual([])
})

it('经典模块组合与原子模块分开建议，普通行不自动推断', () => {
  expect(suggestEntryKind('single', '经典模块组合')).toBe('bundle')
  expect(suggestEntryKind('single', '模块01/SX')).toBe('module')
  expect(suggestEntryKind('bundle', '一桌四椅')).toBe('bundle')
  expect(suggestEntryKind('single', '通用中几')).toBeUndefined()
})

it('批量采用只修改未完成行且保留明细版本，未自动选择或提交', async () => {
  const entry = useEntryTask()
  await entry.resume('batch')
  const part = { task: 'src', file: '椅子.xlsx', row: 9, quantity: 1, supply: 'q1', version: 'v1' }
  const hint = { name: '主椅', row: 3, kind: 'reference' as const, parts: [part] }
  const suite = { name: '一桌四椅', row: 4, kind: 'bundle' as const,
    parts: [part, { ...part, supply: 'q2', quantity: 3 }] }
  expect(entry.adopt([{ ...hint, row: 2 }, { ...hint, issue: '厂号不同' }], false)).toBe(0)
  expect(entry.adopt([hint, suite], false)).toBe(2)
  expect(entry.references[3]).toMatchObject({ supply: 'q1', version: 'v1' })
  expect(entry.specs[4].omitQuote).toBe(true)
  expect(entry.specs[4].components?.[1].quantity).toBe(3)
  expect(entry.adopt([suite], true)).toBe(0)
  expect(entry.selected).toEqual([])
  expect(confirmEntry).not.toHaveBeenCalled()
  await nextTick()
  expect(entry.dirty).toBe(true)
})

it('首次打开录入中心默认选中两项，允许单独取消', () => {
  const entry = useEntryTask()
  expect(entry.recognize && entry.vectorize).toBe(true)
  entry.recognize = false
  expect(entry.vectorize).toBe(true)
})

it('新批次首次关联画册后，保存的清单仍会识别主图、生成向量并自动打标', async () => {
  const entry = useEntryTask()
  useExcelImportStore().mappingResponse = {
    entryTask: true, batchId: 'batch', suggestedMapping: {}, priceColumns: [], previewRows: [], headers: []
  }
  entry.connectBook('pdf', 1)
  vi.mocked(saveEntry).mockImplementationOnce(async form => ({ ...saved, form }))
  await entry.save()
  expect(saveEntry).toHaveBeenCalledWith(expect.objectContaining({
    book: { task: 'pdf', revision: 1, rows: {} }, recognize: true, vectorize: true, reviewMode: 'smart'
  }))
  expect(confirmEntry).not.toHaveBeenCalled()
})

it('补读画册只撤销有变化的未入库匹配，保留手选的主图处理方式', async () => {
  const entry = useEntryTask()
  await entry.resume('batch')
  entry.recognize = true
  entry.connectBook('pdf', 1)
  for (const row of [2, 3, 4]) {
    entry.book!.rows[row] = { sourceRow: row, candidate: 'item-' + row, checked: true, pictures: {} }
  }
  entry.connectBook('pdf', 2, new Set(['item-4']))
  expect(entry).toMatchObject({ recognize: true, vectorize: false, reviewMode: 'manual' })
  expect([2, 3, 4].map(row => entry.book!.rows[row].checked)).toEqual([true, false, true])
})

it('新任务默认识别并生成向量，旧任务保持原选择，缺少开关的历史草稿不自动发送', async () => {
  const entry = useEntryTask()
  await entry.resume('batch')
  expect(entry.recognize).toBe(false)
  expect(entry.vectorize).toBe(false)
  entry.recognize = true
  await nextTick()
  expect(entry.dirty).toBe(true)
  const next = { ...saved, revision: 3, form: { ...saved.form, recognize: true, vectorize: false } }
  vi.mocked(saveEntry).mockResolvedValue(next)
  await entry.save()
  expect(saveEntry).toHaveBeenCalledWith(expect.objectContaining({ recognize: true, vectorize: false }))
  entry.reset()
  expect(entry.recognize).toBe(true)
  expect(entry.vectorize).toBe(true)
  vi.mocked(openEntry).mockResolvedValue(next)
  await entry.resume('batch')
  expect(entry.recognize).toBe(true)
  expect(entry.vectorize).toBe(false)
})


it('联合来源与待确认图随任务恢复，换工作表不会带入上一份画册', async () => {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  const book = { task: 'pdf-id', revision: 3, rows: { 3: {
    candidate: 'item', checked: true, sourceRow: 3,
    pictures: { img: { role: 'variant', primary: false, targets: [3] } }
  } } }
  vi.mocked(openEntry).mockResolvedValueOnce({ ...saved, form: { ...saved.form, book } })
  await entry.resume('batch')
  entry.selected = ['d2']
  expect(entry.scope.bookPictures).toBe(1)
  expect(entry.book).toEqual(book)
  entry.book!.rows[3].checked = false
  await nextTick()
  expect(entry.dirty).toBe(true)
  excel.clearAll()
  expect(entry.book).toBeUndefined()
})


it('清洗改色、换图和改价只撤销相应来源行的核实，拆款报价需要重新确认', async () => {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  await entry.resume('batch')
  const match = (sourceRow: number) => ({ sourceRow, checked: true, pictures: {}, candidate: 'x' })
  excel.priceColumnRoles = { 出厂价: 'factory' }
  entry.book = { task: 'pdf', revision: 2, rows: {
    3: match(3), 4: match(4), '-5': { ...match(3), originalQuoteVerified: true }
  } }
  await nextTick()
  const rows = entry.book.rows
  excel.updatePreviewEdit(3, '颜色', '米白')
  await nextTick()
  expect(rows[3].checked).toBe(false)
  expect(rows[4].checked).toBe(true)
  expect(rows[-5].originalQuoteVerified).toBe(true)
  rows[3].checked = true
  excel.rowImageOverrides[3] = ['new-image']
  await nextTick()
  expect(rows[3].checked).toBe(false)
  excel.updatePreviewEdit(3, '出厂价', null)
  await nextTick()
  expect(rows[-5].originalQuoteVerified).toBe(false)
  rows[-5].originalQuoteVerified = true
  excel.updatePreviewEdit(3, '出厂价', '310')
  await nextTick()
  expect(rows[-5].originalQuoteVerified).toBe(false)
  expect(rows[4].checked).toBe(true)
  excel.confirmedMapping = { 产品型号: 'externalCode' }
  await nextTick()
  expect(rows[4].checked).toBe(false)
})
