import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { HttpError, ApiError } from '@/api/client'
import { confirmExcelAiImport, getDocumentImportBatch, getExcelAiImportStatus } from '@/api/product'
import { getTaskStatuses } from '@/api/task'
import { useUserStore } from './user'
import { useSavedImport } from './useSavedImport'
import { useExcelImportStore } from './excelImport'
import { useDocumentImportStore } from './documentImport'

vi.mock('@/api/product', () => ({
  confirmExcelAiImport: vi.fn(),
  getDocumentImportBatch: vi.fn(),
  getExcelAiImportStatus: vi.fn()
}))
vi.mock('@/api/task', () => ({ getTaskStatuses: vi.fn() }))

describe('导入批次续办', () => {
  const data = new Map<string, string>()
  const key = 'rsdp:excel-import:batch:anonymous'
  const pdfKey = 'rsdp:document-import:batch:anonymous'
  const saved = (batchId: string, days = 0) => JSON.stringify({ batchId, savedAt: Date.now() - days * 86400000 })

  beforeEach(() => {
    setActivePinia(createPinia())
    vi.useFakeTimers()
    vi.resetAllMocks()
    data.clear()
    vi.stubGlobal('localStorage', {
      getItem: (k: string) => data.get(k) ?? null,
      setItem: (k: string, value: string) => data.set(k, value),
      removeItem: (k: string) => data.delete(k)
    })
    data.set(key, saved('B1', 1))
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('Excel 跨日恢复时网络中断，状态重试后接续原批次，完成才清除', async () => {
    const store = useExcelImportStore()
    const status = { batchId: 'B1', fileName: 'x.xlsx', createdAt: '', updatedAt: '', totalRows: 2, successCount: 2, failedCount: 0, skippedCount: 0, tasks: [], failures: [] }
    vi.mocked(getExcelAiImportStatus).mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ ...status, status: 'importing' })
      .mockResolvedValueOnce({ ...status, status: 'done' })
    await store.restoreFromStorage()
    expect(data.has(key)).toBe(true)
    await vi.advanceTimersByTimeAsync(1000)
    expect(store.batchRecovering).toBe(true)
    await vi.advanceTimersByTimeAsync(3000)
    expect(store.importResult?.batchId).toBe('B1')
    expect(data.has(key)).toBe(false)
    expect(getExcelAiImportStatus).toHaveBeenCalledTimes(3)
  })

  it('确认导入和首次查状态同时超时，也只提交一次并保存原批次', async () => {
    const store = useExcelImportStore()
    store.mappingResponse = { batchId: 'B2', headers: [], suggestedMapping: {}, previewRows: [], priceColumns: [] }
    store.categoryHint = 'OF'
    vi.mocked(confirmExcelAiImport).mockRejectedValue(new Error('timeout'))
    vi.mocked(getExcelAiImportStatus).mockRejectedValue(new Error('offline'))
    await store.handleImport()
    await store.handleImport()
    expect(store.batchRecovering).toBe(true)
    expect(data.get(key)).toContain('B2')
    expect(confirmExcelAiImport).toHaveBeenCalledTimes(1)
    // 退出时保留原账号的续办记录，停止在新账号请求旧批次。
    useUserStore().$patch({ userInfo: { username: 'new-account' } })
    await vi.advanceTimersByTimeAsync(3000)
    expect(store.batchRecovering).toBe(false)
    expect(data.get(key)).toContain('B2')
    expect(getExcelAiImportStatus).toHaveBeenCalledTimes(1)
  })

  it('没有旧 PDF 批次时不发起查询，画册页不再提供直接建档', async () => {
    const store = useDocumentImportStore()
    await store.restoreFromStorage()
    expect(getDocumentImportBatch).not.toHaveBeenCalled()
    expect(getTaskStatuses).not.toHaveBeenCalled()
    expect(store).not.toHaveProperty('handleStartImport')
  })

  it('旧 PDF 批次恢复到商品识别结束才清除，只查询一次每轮状态', async () => {
    const store = useDocumentImportStore()
    data.set(pdfKey, saved('P1', 1))
    const batch = {
      batchId: 'P1', totalPages: 2, processedPages: 1, productPages: 1, totalProducts: 1,
      successCount: 1, failedCount: 0, skippedCount: 0, taskIds: ['T1'], rspuIds: ['RSPU-1'], failures: []
    }
    vi.mocked(getDocumentImportBatch)
      .mockResolvedValueOnce({ ...batch, status: 'processing' })
      .mockResolvedValueOnce({ ...batch, status: 'done', processedPages: 2 })
    const task = { taskId: 'T1', taskType: 'product_entry', result: {}, errorMessage: '', createdAt: '' }
    vi.mocked(getTaskStatuses)
      .mockResolvedValueOnce({ tasks: [{ ...task, status: 'processing', progress: 50 }], skippedIds: [] })
      .mockResolvedValueOnce({ tasks: [{ ...task, status: 'done', progress: 100 }], skippedIds: [] })
    await store.restoreFromStorage()
    await vi.advanceTimersByTimeAsync(0)
    expect(store.batchProgressPercent).toBe(50)
    expect(getDocumentImportBatch).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(3000)
    expect(store.taskList[0]).toMatchObject({ rspuId: 'RSPU-1', status: 'processing' })
    expect(data.has(pdfKey)).toBe(true)
    await vi.advanceTimersByTimeAsync(1500)
    expect(store.taskList[0].status).toBe('done')
    expect(data.has(pdfKey)).toBe(false)
    expect(getDocumentImportBatch).toHaveBeenCalledTimes(2)
    expect(getTaskStatuses).toHaveBeenCalledTimes(2)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('清空页面后忽略迟到的 PDF 批次查询', async () => {
    const store = useDocumentImportStore()
    data.set(pdfKey, saved('P1'))
    let fail!: () => void
    vi.mocked(getDocumentImportBatch).mockImplementationOnce(() =>
      new Promise((_, reject) => { fail = () => reject(new HttpError(503, 'busy')) }))
    const pending = store.restoreFromStorage()
    store.clearAll()
    fail()
    await pending
    await vi.runAllTimersAsync()
    expect(getDocumentImportBatch).toHaveBeenCalledTimes(1)
    expect(store.batchId).toBe('')
    expect(data.has(pdfKey)).toBe(false)
  })

  it('PDF 服务器持续忙碌时停止自动查询，保留原批次并提示', async () => {
    data.set(pdfKey, saved('P1'))
    const store = useDocumentImportStore()
    vi.mocked(getDocumentImportBatch).mockRejectedValue(new HttpError(503, 'busy'))
    await store.restoreFromStorage()
    await vi.runAllTimersAsync()
    expect(getDocumentImportBatch).toHaveBeenCalledTimes(4)
    expect(store.errorMessage).toContain('请勿重复提交')
    expect(data.has(pdfKey)).toBe(true)
    expect(data.has(key)).toBe(true)
  })

  it.each([new HttpError(404, 'not found'), new ApiError(400, '导入批次不存在: B1')])(
    '服务端确认记录不存在时清除且不重试', async error => {
      vi.mocked(getExcelAiImportStatus).mockRejectedValue(error)
      await useExcelImportStore().restoreFromStorage()
      expect(data.has(key)).toBe(false)
      expect(vi.getTimerCount()).toBe(0)
    }
  )

  it('过期或格式错误的本地记录不会发起请求', async () => {
    for (const raw of [saved('old', 8), '{', '{}']) {
      data.set(key, raw)
      await useExcelImportStore().restoreFromStorage()
      expect(data.has(key)).toBe(false)
    }
    expect(getExcelAiImportStatus).not.toHaveBeenCalled()
  })

  it.each(['reset', 'other-tab', 'account'])('忽略过期响应 %s', async action => {
    const state = useSavedImport('excel')
    let finish!: (result: string) => void
    const query = new Promise<string>(resolve => { finish = resolve })
    const apply = vi.fn()
    const pending = state.restore({ idle: () => true, query: () => query, apply, warn: vi.fn() })
    if (action === 'reset') state.clearPersistedBatch()
    if (action === 'other-tab') data.set(key, saved('B2'))
    if (action === 'account') useUserStore().$patch({ userInfo: { username: 'different' } })
    finish('done')
    await pending
    expect(apply).not.toHaveBeenCalled()
    if (action === 'other-tab') expect(data.get(key)).toContain('B2')
  })
})
