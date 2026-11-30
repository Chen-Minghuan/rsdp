import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { applyExcelAiCategoryRevision, confirmExcelAiImport } from '@/api/product'
import { ApiError } from '@/api/client'
import type { ExcelAiCategoryRevisionResponse } from '@/types/product'
import { useExcelImportStore } from './excelImport'

vi.mock('@/api/product', () => ({
  applyExcelAiCategoryRevision: vi.fn(),
  confirmExcelAiImport: vi.fn()
}))

describe('Excel 导入确认版本', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.resetAllMocks()
    vi.stubGlobal('localStorage', { setItem: vi.fn(), removeItem: vi.fn() })
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  function previewWithUnsavedCategory() {
    const store = useExcelImportStore()
    store.currentStep = 3
    store.mappingResponse = {
      batchId: 'BATCH-TEST', headers: [], suggestedMapping: {}, previewRows: [], priceColumns: []
    }
    store.categoryMode = 'SINGLE'
    store.categoryHint = 'OF'
    store.currentRevision = 2
    store.categoryRevisionDirty = true
    return store
  }

  it('共享正在保存的品类版本，确认只提交一次且使用后端返回的新版本', async () => {
    const store = previewWithUnsavedCategory()
    let finishSave!: (response: ExcelAiCategoryRevisionResponse) => void
    vi.mocked(applyExcelAiCategoryRevision).mockReturnValue(new Promise(resolve => { finishSave = resolve }))
    vi.mocked(confirmExcelAiImport).mockResolvedValue({ batchId: 'BATCH-TEST', taskId: 'TASK-TEST', status: 'importing' })

    const firstNext = store.handleGoToConfirmStep()
    const secondNext = store.handleGoToConfirmStep()
    const submit = store.handleImport()
    await store.handleImport()
    expect(applyExcelAiCategoryRevision).toHaveBeenCalledTimes(1)
    expect(applyExcelAiCategoryRevision).toHaveBeenCalledWith('BATCH-TEST', expect.objectContaining({
      expectedRevision: 2
    }))
    expect(confirmExcelAiImport).not.toHaveBeenCalled()

    finishSave({ batchId: 'BATCH-TEST', previewRevision: 3, rows: [{ rowIndex: 4, finalCategoryCode: 'OF' }] })
    await expect(firstNext).resolves.toBe(true)
    await expect(secondNext).resolves.toBe(true)
    await submit

    expect(store.errorMessage).toBe('')
    expect(store.currentRevision).toBe(3)
    expect(confirmExcelAiImport).toHaveBeenCalledTimes(1)
    expect(confirmExcelAiImport).toHaveBeenCalledWith(expect.objectContaining({
      batchId: 'BATCH-TEST', expectedRevision: 3, rowCategorySelections: { 4: 'OF' }
    }), expect.any(AbortSignal))
    store.clearAll()
  })

  it('其他会话已修改版本时保留冲突提示并阻止确认', async () => {
    const store = previewWithUnsavedCategory()
    vi.mocked(applyExcelAiCategoryRevision).mockRejectedValue(new ApiError(409, 'preview_revision_conflict'))

    await store.handleImport()

    expect(confirmExcelAiImport).not.toHaveBeenCalled()
    expect(store.errorMessage).toContain('Revision 冲突')
    expect(store.currentRevision).toBe(2)
    expect(store.categoryRevisionDirty).toBe(true)
    expect(store.uploading).toBe(false)
  })
})
