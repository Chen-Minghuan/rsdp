import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { applyExcelAiCategoryRevision, classifyExcelAiRowCategories, getExcelAiPreviewData, previewExcelAiImport } from '@/api/product'
import { useExcelMappingColumns } from '@/composables/useExcelMappingColumns'
import { useExcelImportStore } from './excelImport'

vi.mock('@/api/product', () => ({
  previewExcelAiImport: vi.fn(), getExcelAiPreviewData: vi.fn(),
  applyExcelAiCategoryRevision: vi.fn(), classifyExcelAiRowCategories: vi.fn()
}))

beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
})

async function preview(entryTask?: boolean) {
  const excel = useExcelImportStore()
  const { mappingHint } = useExcelMappingColumns({ categoryOptions: ref([]) })
  const file = new File([], '报价.xlsx')
  excel.fileList = [{ id: '1', name: file.name, status: 'pending', file }]
  excel.defaultFactoryCode = 'A040'
  const batchId = 'batch'
  const headers = ['品名']
  const suggestedMapping = { 品名: 'productName' }
  vi.mocked(previewExcelAiImport).mockResolvedValue({
    entryTask, batchId, headers, suggestedMapping, priceColumns: [], previewRows: [], previewRevision: 1
  })
  vi.mocked(getExcelAiPreviewData).mockResolvedValue({
    batchId, headers, totalRows: 1, productHeaders: headers, variantHeaders: [], groups: [],
    rows: [{ rowIndex: 3, rawValues: { 品名: '书桌' }, mappedFieldByHeader: suggestedMapping, images: [] }]
  })
  vi.mocked(applyExcelAiCategoryRevision).mockResolvedValue({ batchId, previewRevision: 2, rows: [] })
  vi.mocked(classifyExcelAiRowCategories).mockResolvedValue({ suggestions: [] })
  await excel.handlePreview()
  expect(excel.currentStep).toBe(2)
  return { excel, mappingHint }
}

it('新任务默认混合品类，未选优先品类时按钮可用，并按当前映射保存快照进入清洗', async () => {
  const { excel, mappingHint } = await preview(true)
  expect(excel.categoryMode).toBe('MIXED')
  expect(excel.candidateCategoryCodes).toEqual([])
  expect(mappingHint.value).toBe('')
  await excel.handleGoToCleanStep()
  expect(excel.errorMessage).toBe('')
  expect(excel.currentStep).toBe(3)
  expect(applyExcelAiCategoryRevision).toHaveBeenCalledWith('batch', expect.objectContaining({
    expectedRevision: 1, categoryMode: 'MIXED', mapping: { 品名: 'productName' }
  }))
  expect(classifyExcelAiRowCategories).toHaveBeenCalledWith('batch', expect.objectContaining({ mode: 'MIXED' }))
})

it('新任务手动切换单一品类时仍需指定默认品类', async () => {
  const { excel, mappingHint } = await preview(true)
  excel.categoryMode = 'SINGLE'
  expect(mappingHint.value).toContain('默认商品品类')
  await excel.handleGoToCleanStep()
  expect(excel.currentStep).toBe(2)
  expect(applyExcelAiCategoryRevision).not.toHaveBeenCalled()
  excel.categoryHint = 'DK'
  expect(mappingHint.value).toBe('')
  await excel.handleGoToCleanStep()
  expect(excel.currentStep).toBe(3)
  expect(applyExcelAiCategoryRevision).toHaveBeenCalledWith('batch', expect.objectContaining({
    categoryMode: 'SINGLE', categoryHint: 'DK'
  }))
})

it('旧版批次仍需先选方式，混合品类不满两项时按钮和提交都拦截', async () => {
  const { excel, mappingHint } = await preview()
  expect(excel.categoryMode).toBeNull()
  expect(mappingHint.value).toContain('导入方式')
  excel.categoryMode = 'MIXED'
  excel.candidateCategoryCodes = ['DK']
  expect(mappingHint.value).toContain('至少两个')
  await excel.handleGoToCleanStep()
  expect(excel.currentStep).toBe(2)
  expect(classifyExcelAiRowCategories).not.toHaveBeenCalled()
  excel.candidateCategoryCodes.push('TB')
  expect(mappingHint.value).toBe('')
  await excel.handleGoToCleanStep()
  expect(excel.currentStep).toBe(3)
  expect(classifyExcelAiRowCategories).toHaveBeenCalledWith('batch', expect.objectContaining({
    mode: 'MIXED', candidateCategoryCodes: ['DK', 'TB']
  }))
})
