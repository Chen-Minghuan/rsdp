import { beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { computed, ref } from 'vue'
import { saveEntry } from '@/api/entryTask'
import { applyExcelAiCategoryRevision, classifyExcelAiRowCategories, getExcelAiPreviewData } from '@/api/product'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import type { DictItem } from '@/types/dict'
import { excelNameCategoryMatcher } from '@/utils/excelNameCategories'
import { useExcelNameCategories } from './useExcelNameCategories'

vi.mock('@/api/entryTask', () => ({ saveEntry: vi.fn() }))
vi.mock('@/api/product', () => ({
  getExcelAiPreviewData: vi.fn(), applyExcelAiCategoryRevision: vi.fn(), classifyExcelAiRowCategories: vi.fn()
}))

beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
})

const categories: DictItem[] = [
  { dictCode: 'TB', dictName: '茶几' }, { dictCode: 'FC', dictName: '柜类' },
  { dictCode: 'DT', dictName: '餐桌' }, { dictCode: 'FS', dictName: '座椅', aliases: ['餐椅'] },
  { dictCode: 'DK', dictName: '书桌/写字台', aliases: ['书桌', '写字台'] }
]

function setup(names: string[]) {
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  const mapping = { 产品名称: 'productName', 型号: 'externalCode', 类别: 'categoryCode' }
  const headers = Object.keys(mapping)
  const rows = names.map((name, i) => ({
    rowIndex: i + 3, rawValues: { 产品名称: name, 型号: 'B' + (1101 + i), 类别: '' }, images: [], mappedFieldByHeader: mapping
  }))
  const groups = rows.map(row => ({
    representativeRowIndex: row.rowIndex, externalCode: row.rawValues.型号, productName: row.rawValues.产品名称,
    imageRowIndex: row.rowIndex, productRawValues: row.rawValues, productMappedFieldByHeader: mapping,
    images: [], variants: [row]
  }))
  const data = { batchId: 'batch', headers, totalRows: rows.length, productHeaders: headers, variantHeaders: [], rows, groups }
  excel.mappingResponse = { entryTask: true, batchId: 'batch', suggestedMapping: mapping, priceColumns: [], headers, previewRows: [] }
  excel.confirmedMapping = mapping
  excel.categoryMode = 'MIXED'
  excel.candidateCategoryCodes = ['TB', 'DT', 'FC']
  excel.currentStep = 2
  excel.currentRevision = 2
  excel.setPreviewLayout(data)
  vi.mocked(getExcelAiPreviewData).mockResolvedValue(data)
  vi.mocked(classifyExcelAiRowCategories).mockResolvedValue({ suggestions: rows.map(({ rowIndex }) => ({
    rowIndex, filtered: false, source: 'none', suggestedCategoryCode: null
  })) })
  const actions = useExcelNameCategories(computed(() => excel.previewGroups), ref(categories))
  return { excel, entry, rows, groups, ...actions }
}

it('按整词补全全量品类，未列为优先的书桌、餐椅也会提交到快照', async () => {
  const names = ['咖啡桌', '角几', '电视柜', '方餐桌', '长餐桌', '床头柜', '斗柜', '书桌', '装饰柜', '装饰桌', '餐椅', '组合']
  const { excel, enterCleanStep } = setup(names)
  await enterCleanStep()
  const expected = { 3: 'TB', 4: 'TB', 5: 'FC', 6: 'DT', 7: 'DT', 8: 'FC', 9: 'FC', 10: 'DK', 11: 'FC', 12: 'TB', 13: 'FS' }
  expect(excel.rowCategorySelections).toEqual(expected)
  expect(excel.rowCategorySourceTags[3]).toBe('name')
  expect(excel.undeterminedCategoryRowIndexes).toEqual([14])
  expect(excel.userEditedCategoryRows.size).toBe(0)
  vi.mocked(applyExcelAiCategoryRevision).mockResolvedValue({
    batchId: 'batch', previewRevision: 3,
    rows: Object.entries(expected).map(([n, code]) => ({ rowIndex: +n, finalCategoryCode: code }))
  })
  await excel.handleGoToConfirmStep()
  expect(applyExcelAiCategoryRevision).toHaveBeenCalledWith('batch', expect.objectContaining({ rowCategorySelections: expected }))
})

it.each([0, 1])('只选 %i 个优先品类时，进入清洗仍自动识别书桌和装饰桌', async count => {
  const { excel, enterCleanStep } = setup(['书桌', '写字台', '装饰桌', '玄关桌', '玄关台', '靠墙窄桌', '装饰柜'])
  excel.candidateCategoryCodes = ['FC'].slice(0, count)
  await enterCleanStep()
  expect(excel.currentStep).toBe(3)
  expect(excel.rowCategorySelections).toEqual({ 3: 'DK', 4: 'DK', 5: 'TB', 6: 'TB', 7: 'TB', 8: 'TB', 9: 'FC' })
})

it('人工选择、人工清空、跳过和未能归一的原表品类均不按品名补写', async () => {
  const { excel, enterCleanStep, rows } = setup(Array(5).fill('咖啡桌'))
  excel.setRowCategory(3, 'FC')
  excel.setRowCategory(4, null)
  excel.skippedRows.add(5)
  rows[3].rawValues.类别 = '其他'
  vi.mocked(applyExcelAiCategoryRevision).mockResolvedValue({
    batchId: 'batch', previewRevision: 3, rows: [{ rowIndex: 3, finalCategoryCode: 'FC' }]
  })
  await enterCleanStep()
  expect(excel.currentStep).toBe(3)
  expect(excel.rowCategorySelections).toEqual({ 3: 'FC', 7: 'TB' })
  expect(excel.rowCategorySourceTags[3]).toBe('manual')
})

it('恢复清洗草稿只提示补全，用户确认后保留已有分类与过滤行', async () => {
  const { excel, entry, enterCleanStep, categoryPreview, fillCategoriesByName } = setup(['书桌', '装饰桌', '角几'])
  entry.task = {
    id: 'batch', revision: 5, fileName: '报价.xlsx', prices: [], drafts: [],
    form: { revision: 4, settings: { batchId: 'batch', mapping: {} }, specifications: {} }
  }
  vi.mocked(classifyExcelAiRowCategories).mockResolvedValue({ suggestions: [
    { rowIndex: 3, filtered: false, source: 'none', suggestedCategoryCode: null },
    { rowIndex: 4, filtered: false, source: 'dict', suggestedCategoryCode: 'FC' },
    { rowIndex: 5, filtered: true, source: 'none', suggestedCategoryCode: null }
  ] })
  await enterCleanStep()
  expect(categoryPreview.value).toBe('书桌/写字台 1 行')
  expect(excel.rowCategorySelections).toEqual({ 4: 'FC' })
  await fillCategoriesByName()
  expect(excel.rowCategorySelections).toEqual({ 3: 'DK', 4: 'FC' })
  expect(saveEntry).not.toHaveBeenCalled()
})

it('组内空值与明确品名合用，有冲突的组保留待确认', async () => {
  const { excel, enterCleanStep, groups, rows } = setup(['咖啡桌', '', '角几', '电视柜'])
  groups[0].variants.push(rows[1])
  groups[2].variants.push(rows[3])
  groups.splice(3, 1)
  groups.splice(1, 1)
  await enterCleanStep()
  expect(excel.rowCategorySelections).toEqual({ 3: 'TB', 4: 'TB' })
  expect(excel.undeterminedCategoryRowIndexes).toEqual([5, 6])
})

it('已有草稿可确认补全优先项以外的品类，保留已入库行和已保存的选择', async () => {
  const { excel, entry, pendingCategoryCount, categoryPreview, fillCategoriesByName } = setup(['角几', '角几', '书桌', '角几'])
  excel.currentStep = 4
  excel.rowCategorySelections = { 4: 'DT' }
  entry.task = {
    id: 'batch', revision: 5, fileName: '报价.xlsx', prices: [],
    drafts: [{ id: 'done', rows: [3], state: 'done', attempts: 1 }, { id: 'ready', rows: [4], state: 'ready', attempts: 0 },
      { id: 'pending', rows: [5], state: 'blocked', attempts: 0 },
      { id: 'skipped', rows: [6], state: 'excluded', attempts: 0 }],
    form: { revision: 4, settings: { batchId: 'batch', mapping: {} }, specifications: {} }
  }
  vi.mocked(saveEntry).mockImplementation(async form => ({ ...entry.task!, revision: 6, form }))
  expect(pendingCategoryCount.value).toBe(1)
  expect(categoryPreview.value).toBe('书桌/写字台 1 行')
  expect(excel.rowCategorySelections).toEqual({ 4: 'DT' })
  await fillCategoriesByName()
  expect(excel.rowCategorySelections).toEqual({ 4: 'DT', 5: 'DK' })
  expect(excel.userEditedCategoryRows.has(5)).toBe(true)
  expect(saveEntry).toHaveBeenCalledTimes(1)
  expect(pendingCategoryCount.value).toBe(0)
})

it('精确品类名优先于字典别名，字典别名优先于通用整词，仅匹配启用项', () => {
  const match = excelNameCategoryMatcher([...categories,
    { dictCode: 'OTHER', dictName: '角几', aliases: ['装饰桌'] }, { dictCode: 'X', dictName: '餐椅' },
    { dictCode: 'FS', dictName: '旧名称', status: 'disabled' }
  ], ['TB', 'FS'])
  expect(match('角几')).toBe('OTHER')
  expect(match(' 餐椅 ')).toBe('X')
  expect(match('装饰桌')).toBe('OTHER')
  expect(match('茶几柜')).toBeUndefined()
  expect(match('旧名称')).toBeUndefined()
})

it('重名或相同别名仅在唯一优先项时采用，不按字典顺序猜测', () => {
  const items = [...categories, { dictCode: 'X', dictName: '座椅', aliases: ['餐椅', '餐椅'] }]
  for (const name of ['座椅', '餐椅']) {
    expect(excelNameCategoryMatcher(items, [])(name)).toBeUndefined()
    expect(excelNameCategoryMatcher(items, ['TB'])(name)).toBeUndefined()
    expect(excelNameCategoryMatcher(items, ['X', 'FS'])(name)).toBeUndefined()
    expect(excelNameCategoryMatcher(items, ['X', 'DT'])(name)).toBe('X')
    expect(excelNameCategoryMatcher(items, ['FS'])(name)).toBe('FS')
  }
})

it('不为单一品类或旧版导入预填', async () => {
  const { excel, pendingCategoryCount, fillCategoriesByName } = setup(['咖啡桌'])
  excel.categoryMode = 'SINGLE'
  expect(pendingCategoryCount.value).toBe(0)
  excel.categoryMode = 'MIXED'
  excel.mappingResponse!.entryTask = false
  await fillCategoriesByName()
  expect(excel.rowCategorySelections).toEqual({})
})
