import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick } from 'vue'
import { useEntryTask } from './entryTask'
import { useExcelImportStore } from './excelImport'
import { useUserStore } from './user'
import { openEntry, saveEntry, previewEntry, confirmEntry } from '@/api/entryTask'
import { getExcelAiPreviewData, previewWorkbookSection, previewExcelAiImport } from '@/api/product'
import type { EntryTask } from '@/types/entryTask'

vi.mock('@/api/entryTask', () => ({
  openEntry: vi.fn(), saveEntry: vi.fn(), previewEntry: vi.fn(), confirmEntry: vi.fn(), listEntries: vi.fn()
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
