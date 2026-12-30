import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { saveEntry, previewEntry, confirmEntry } from '@/api/entryTask'
import type { EntryDraft, EntryTask } from '@/types/entryTask'
import { reviewGroups } from '@/utils/entryResolution'
import { useEntryResolution } from './useEntryResolution'

vi.mock('@/api/entryTask', () => ({ saveEntry: vi.fn(), previewEntry: vi.fn(), confirmEntry: vi.fn() }))
vi.mock('@/api/product', () => ({}))

function blocked(rows: number[], note: string): EntryDraft {
  return { id: 'd' + rows[0], rows, note, state: 'blocked', attempts: 0 }
}
const same = (rows: string) => '同一厂号分属多组，原表行 [' + rows + ']，请比对图片、尺寸和材质，核实厂号'
const spec = { imageRole: 'style', primary: true, shareWith: [] }
function task(drafts: EntryDraft[]): EntryTask {
  return { id: 'batch', fileName: '样表.xlsx', prices: [], revision: 3, drafts,
    form: { settings: { batchId: 'batch', mapping: {} }, specifications: {}, revision: 2 } }
}

beforeEach(() => {
  vi.resetAllMocks()
  setActivePinia(createPinia())
})

describe('同一厂号分组复核', () => {
  it('按服务端指出的同号组对照，交错的两组床互不影响，排除已完成和跳过行', () => {
    const drafts = [blocked([8, 10, 11], same('8, 12')), blocked([9], same('9, 13')),
      blocked([12], same('8, 12')), blocked([13], same('9, 13'))]
    const groups = reviewGroups(task([...drafts, { ...drafts[0], state: 'done' }, { ...drafts[3], state: 'excluded' }]), new Set([10]))
    expect(groups.map(g => g.rows)).toEqual([[8, 11, 12], [9, 13]])
    expect(groups.map(g => g.action)).toEqual(['separate', 'separate'])
    expect(groups[0].drafts.map(d => d.id)).toEqual(['d8', 'd12'])
  })

  it('历史冲突、复合警告、无关行号和未知说明均不套用同号快捷方案', () => {
    const d = blocked([5], same('5, 81'))
    const t = task([d, blocked([81], same('5, 81') + '、第 81 行「价格」含公式报价，请单独核价'),
      blocked([3], same('5, 81')), blocked([6], '其他原因')])
    t.conflicts = [{ draft: d.id, row: 5, kind: 'model', state: 'unavailable', restore: false }]
    expect(reviewGroups(t, new Set()).map(g => g.action)).toEqual(['history', 'clean', 'clean', 'clean'])
  })

  it('第 5、81 行只发一次保存请求，保留人工选图和已选商品，只勾选服务端复核通过项', async () => {
    const excel = useExcelImportStore()
    const entry = useEntryTask()
    const drafts = [blocked([5], same('5, 81')), blocked([81], same('5, 81'))]
    const existing = { ...blocked([4], ''), state: 'ready' as const }
    excel.mappingResponse = { entryTask: true, batchId: 'batch', suggestedMapping: {}, priceColumns: [], headers: [], previewRows: [] }
    entry.task = task([...drafts, existing])
    entry.specs[5] = { ...spec, name: '保留品名', finish: '胡桃木' }
    entry.selected = [existing.id]
    await nextTick()
    entry.dirty = false
    const review = useEntryResolution()
    const group = review.groups.value[0]
    expect(entry.specs[81]).toBeUndefined()
    vi.mocked(saveEntry).mockResolvedValue({ ...task([{ ...drafts[0], state: 'ready' }, drafts[1], existing]), revision: 4 })
    const result = await review.resolve(group)
    expect(result).toEqual({ passed: 1, remaining: 1 })
    expect(entry.selected).toEqual(['d4', 'd5'])
    expect(entry.specs[5]).toMatchObject({ ...spec, name: '保留品名', finish: '胡桃木', pendingModel: true })
    expect(entry.specs[81].pendingModel).toBe(true)
    expect(entry.specs[4]).toBeUndefined()
    await review.resolve(group)
    expect(saveEntry).toHaveBeenCalledTimes(1)
    expect(previewEntry).not.toHaveBeenCalled()
    expect(confirmEntry).not.toHaveBeenCalled()
  })

  it('入库前撤销整组，恢复原规格和待复核状态，丢弃失效选择，保留其他勾选', async () => {
    const entry = useEntryTask()
    const excel = useExcelImportStore()
    excel.mappingResponse = { entryTask: true, batchId: 'batch', suggestedMapping: {}, priceColumns: [], headers: [], previewRows: [] }
    const other: EntryDraft = { id: 'other', state: 'ready', rows: [7], attempts: 0 }
    const pair = [blocked([8], same('8, 12')), blocked([12], same('8, 12'))]
    entry.task = task([...pair, other])
    entry.specs[8] = { ...spec, finish: '木' }
    entry.selected = [other.id]
    await nextTick()
    entry.dirty = false
    vi.mocked(saveEntry)
      .mockResolvedValueOnce({ ...task([...pair.map(d => ({ ...d, state: 'ready' as const })), other]), revision: 4 })
      .mockResolvedValueOnce({ ...task([...pair, other]), revision: 5 })
    const review = useEntryResolution()
    await review.resolve(review.groups.value[0])
    expect(entry.selected).toEqual(['other', 'd8', 'd12'])
    expect(review.reversible.value?.rows).toEqual([8, 12])
    entry.summary = { token: 'preview', products: 3, rows: 3, factory: 'T001' }
    await review.undo()
    expect(saveEntry).toHaveBeenCalledTimes(1)
    entry.summary = undefined
    await review.undo()
    expect(entry.specs).toEqual({ 8: { ...spec, finish: '木' } })
    expect(entry.selected).toEqual(['other'])
    expect(review.groups.value[0].rows).toEqual([8, 12])
    expect(review.reversible.value).toBeUndefined()
    expect(confirmEntry).not.toHaveBeenCalled()
  })
})

describe('按核实原因给出可执行的下一步', () => {
  it.each([
    ['第 5 行未提供厂家型号，请确认独立建档或补充型号', 'missing'],
    ['第 5 行请确认并入上一款、独立建档或跳过、第 5 行未提供厂家型号，请确认独立建档或补充型号', 'independent'],
    ['第 5 行存在多种可选尺寸，请确认共价或拆分规格', 'shared'],
    ['第 5 行所选出厂价列均为空，请补价或明确勾选不采用本行报价', 'omit'],
    ['第 5 行按表头厘米换算后尺寸异常，建议核实本段是否为毫米', 'mm'],
    ['第 5 行「单价」含公式报价，请单独核价', 'price'],
    ['第 5 行待确认品类', 'category'],
    ['第 5 行缺产品等级', 'settings'],
    ['请核实画册归属与字段冲突', 'book'],
    ['第 5 行跨表引用未核实，请先补充独立来源并确认复用', 'relations'],
    ['第 5 行本厂型号已存在，请核对已有商品', 'history']
  ])('%s', (note, action) => {
    expect(reviewGroups(task([blocked([5], note)]), new Set())[0].action).toBe(action)
  })

  it('行级问题仅标出对应的行，同款品类冲突标出全部参与录入的行', () => {
    const drafts = [blocked([4, 5], '第 5 行「单价」含公式报价，请单独核价'),
      blocked([6, 7], '第 7 行待确认品类'), blocked([8, 9, 10], '同款品类冲突')]
    expect(reviewGroups(task(drafts), new Set([9])).map(g => g.rows)).toEqual([[5], [7], [8, 10]])
  })

  it('缺规格不伪造，补充后保存失败保留输入，不勾选、不提交', async () => {
    const excel = useExcelImportStore()
    const entry = useEntryTask()
    excel.mappingResponse = { entryTask: true, batchId: 'batch', suggestedMapping: {}, priceColumns: [], headers: [], previewRows: [] }
    entry.task = task([blocked([5], '第 5 行缺少独立规格，请补规格名、结构或已核实的尺寸')])
    await nextTick()
    entry.dirty = false
    const review = useEntryResolution()
    const group = review.groups.value[0]
    expect(group.action).toBe('structure')
    expect(review.canApply(group)).toBe(true)
    await review.resolve(group, { 5: ' ' })
    expect(saveEntry).not.toHaveBeenCalled()
    vi.mocked(saveEntry).mockRejectedValue(new Error('草稿已更新'))
    await review.resolve(group, { 5: ' 三人位 ' })
    expect(entry.specs[5].structure).toBe('三人位')
    expect(excel.errorMessage).toBe('草稿已更新')
    expect(entry.dirty).toBe(true)
    expect(entry.selected).toEqual([])
    expect(confirmEntry).not.toHaveBeenCalled()
  })

  it('不覆盖已有单位和引用，不改正在提交的任务', async () => {
    const entry = useEntryTask()
    entry.task = task([blocked([5], '第 5 行按表头厘米换算后尺寸异常，建议核实本段是否为毫米')])
    const review = useEntryResolution()
    const group = review.groups.value[0]
    entry.specs[5] = { ...spec, unit: 'm' }
    expect(review.canApply(group)).toBe(false)
    delete entry.specs[5]
    entry.references[5] = { row: 0, supply: 's', quantity: 1, version: 'v' }
    expect(review.canApply(group)).toBe(false)
    delete entry.references[5]
    entry.task.active = { token: 'original', requestId: 'request' }
    await review.resolve(group)
    expect(entry.specs[5]).toBeUndefined()
    expect(saveEntry).not.toHaveBeenCalled()
  })
})
