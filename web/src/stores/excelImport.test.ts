import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { applyExcelAiCategoryRevision } from '@/api/product'
import { useExcelImportStore } from './excelImport'

vi.mock('@/api/product', () => ({
  applyExcelAiCategoryRevision: vi.fn()
}))

it('成功行的复核提示不进入失败重试，保留同一行的真实问题及旧格式记录', () => {
  setActivePinia(createPinia())
  const store = useExcelImportStore()
  const note = { rowIndex: 2, reason: '请核对屏片', reviewOnly: true }
  const material = { rowIndex: 2, reason: '价格列无材质名，已使用默认材质 MT', reviewOnly: true }
  const failure = { rowIndex: 3, reason: '未识别品类' }
  store.importResult = {
    batchId: 'b1', totalRows: 2, successCount: 1, failedCount: 1,
    taskIds: [], rspuIds: ['p1'], failures: [note, material, failure]
  }
  expect(store.importReviewNotes).toEqual([note, material])
  expect(store.importFailures).toEqual([failure])
  const issue = { rowIndex: 2, reason: '图片过大' }
  store.importResult.failures.push(issue)
  expect(store.importFailures).toEqual([failure, issue])
})

describe('Excel 商品取消导入', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.resetAllMocks()
  })

  it('只统计仍将导入且没有产品等级的行', () => {
    const store = useExcelImportStore()
    store.confirmedMapping = { 产品定位: 'productLevel' }
    store.previewData = [
      { rowIndex: 3, rawValues: { 产品定位: 'B' }, mappedFieldByHeader: {}, images: [] },
      { rowIndex: 4, rawValues: {}, mappedFieldByHeader: {}, images: [] },
      { rowIndex: 5, rawValues: {}, mappedFieldByHeader: {}, images: [] },
      { rowIndex: 6, systemExcluded: true, rawValues: {}, mappedFieldByHeader: {}, images: [] }
    ]
    store.setRowsSkipped([5], true)
    expect(store.missingProductLevelRowCount).toBe(1)
    store.updatePreviewEdit(4, '产品定位', 'C')
    expect(store.missingProductLevelRowCount).toBe(0)
  })

  it('取消整件商品时跳过全部变体，恢复时保留原品类', async () => {
    const store = useExcelImportStore()
    store.currentStep = 3
    store.categoryMode = 'SINGLE'
    store.categoryHint = 'OF'
    store.mappingResponse = {
      batchId: 'EAI-1', headers: [], suggestedMapping: {}, previewRows: [], priceColumns: []
    }
    store.previewData = [3, 4, 7].map(rowIndex => ({ rowIndex, rawValues: {}, mappedFieldByHeader: {}, images: [] }))
    store.rowCategorySelections = { 3: 'OF', 4: 'OF', 7: 'OF' }
    store.toggleSkipRow(3)
    store.setRowsSkipped([3, 4], true)
    vi.mocked(applyExcelAiCategoryRevision).mockResolvedValue({
      batchId: 'EAI-1', previewRevision: 2, rows: [{ rowIndex: 7, finalCategoryCode: 'OF' }]
    })

    expect(await store.handleGoToConfirmStep()).toBe(true)
    expect(applyExcelAiCategoryRevision).toHaveBeenCalledWith('EAI-1', expect.objectContaining({ skipRows: [3, 4] }))
    expect(store.skippedRows).toEqual(new Set([3, 4]))
    store.setRowsSkipped([3, 4], false)
    expect(store.skippedRows.size).toBe(0)
    expect(store.rowCategorySelections).toEqual({ 3: 'OF', 4: 'OF', 7: 'OF' })
    expect(store.categoryRevisionDirty).toBe(true)
  })

  it('没有剩余可导入的商品时停留在清洗页', async () => {
    const store = useExcelImportStore()
    store.currentStep = 3
    store.previewData = [
      { rowIndex: 3, rawValues: {}, mappedFieldByHeader: {}, images: [] },
      { rowIndex: 4, systemExcluded: true, rawValues: {}, mappedFieldByHeader: {}, images: [] }
    ]
    store.setRowsSkipped([3], true)

    expect(await store.handleGoToConfirmStep()).toBe(false)
    expect(store.currentStep).toBe(3)
    expect(store.errorMessage).toContain('没有可导入的商品')
    expect(applyExcelAiCategoryRevision).not.toHaveBeenCalled()
  })
})
