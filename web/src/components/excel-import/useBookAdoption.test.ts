import { beforeEach, afterEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { ref, effectScope, nextTick, type EffectScope } from 'vue'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import { pdf } from '@/api/pdfEntry'
import { candidate } from '@/utils/pdfEntry'
import type { Draft, Frame, Hint, Page, Task, Workspace } from '@/types/pdfEntry'
import { useBookQueue } from './useBookQueue'
import { useBookAdoption } from './useBookAdoption'

vi.mock('@/api/entryTask', () => ({}))
vi.mock('@/api/product', () => ({}))
vi.mock('@/api/pdfEntry', () => ({
  pdf: {
    crop: vi.fn(async (_: Task, f: Frame) => ({ id: 'pic-' + f.source, hash: 'out-' + f.source })),
    save: vi.fn(async (t: Task, drafts: Draft[], workspace: Workspace) => ({
      ...t, revision: t.revision + 1, drafts, book: { ...t.book, workspace },
    })),
  },
}))
let scope: EffectScope
beforeEach(() => {
  vi.clearAllMocks()
  setActivePinia(createPinia())
  scope = effectScope()
})
afterEach(() => scope.stop())

function setup(compact = false) {
  const excel = useExcelImportStore(),
    entry = useEntryTask()
  const current = ref(3),
    choice = ref('B1101'),
    active = ref(false)
  const codes = ['B1101', 'B1102', 'B110401', 'B110402']
  excel.confirmedMapping = { 型号: 'externalCode', 品名: 'productName' }
  excel.previewData = codes.map((code, i) => ({
    rowIndex: i + 3,
    rawValues: { 型号: code, 品名: '咖啡桌' },
    images: [],
    mappedFieldByHeader: excel.confirmedMapping,
  }))
  excel.previewGroups = excel.previewData.map((r) => ({
    representativeRowIndex: r.rowIndex,
    variants: [r],
    productRawValues: {},
    productMappedFieldByHeader: {},
    imageRowIndex: r.rowIndex,
    images: [],
    externalCode: r.rawValues.型号,
  }))
  const pages: Page[] = ['B1101', 'B1102', 'B1104'].map((model, i) => {
    const image = {
      id: 'image' + i,
      hash: 'hash' + i,
      width: 1200,
      height: 800,
      matrix: [600, 0, 0, 400, 0, 0, 1200, 800, 0.5, 0.5],
    }
    const preview = { ...image, id: 'page' + i, hash: 'preview' + i }
    return {
      number: i + 1,
      bounds: [0, 0, 960, 540],
      rotation: 0,
      correction: 0,
      preview,
      thumbnail: preview,
      images: [image],
      sampled: [],
      failure: null,
      text: '',
      hints: [{ model, name: '咖啡桌', image: null } as Hint],
    }
  })
  const drafts = pages.map((p) => {
    const draft = candidate([], p.number, p.hints[0])
    draft.id = draft.item.model!
    draft.item.key = p.number
    return draft
  })
  const task = ref<Task>({
    task: 'ab',
    revision: 1,
    running: null,
    drafts,
    book: { name: '爱博', count: 3, pages, workspace: null },
  })
  entry.book = { task: 'ab', revision: 1, rows: {} }
  const plans = scope.run(() =>
    useBookAdoption(task, active, current, choice, useBookQueue(task, current), 'batch', compact),
  )!
  const open = async () => {
    active.value = true
    await nextTick()
    await vi.waitFor(() => expect(plans.scanning.value).toBe(false))
  }
  return { task, plans, entry, excel, current, choice, open }
}
it('整表预选唯一命中行，系列尾号不自动关联；改用途、取消和清除预选互不覆盖', async () => {
  const { plans, current, choice, open, entry } = setup()
  await open()
  expect([...plans.adopted.value.entries()]).toEqual([
    [3, 1],
    [4, 1],
  ])
  plans.setPhoto({ ...plans.selected.value[0], role: 'detail' }, true)
  current.value = 4
  choice.value = 'B1102'
  expect(plans.selected.value[0].role).toBe('style')
  plans.clearDefaults()
  expect(plans.selected.value).toEqual([])
  current.value = 3
  choice.value = 'B1101'
  expect(plans.selected.value[0].role).toBe('detail')
  plans.setPhoto(plans.selected.value[0], false)
  expect(plans.adopted.value.size).toBe(0)
  expect(entry.book?.rows).toEqual({})
})
it('两款推荐图内容相同时都改为人工核对', async () => {
  const { task, plans, open } = setup()
  task.value.book.pages[1].images[0].hash = 'hash0'
  await open()
  expect(plans.adopted.value.size).toBe(0)
})
it('已确认、已替换原图、已忽略的行和核对清单快捷入口均不自动加图', async () => {
  const { plans, entry, excel, open } = setup()
  entry.book!.rows[3] = { candidate: 'B1101', sourceRow: 3, checked: true, pictures: {} }
  excel.rowImageOverrides[4] = ['replacement']
  await open()
  expect(plans.adopted.value.size).toBe(0)
  const other = setup(true)
  await other.open()
  expect(other.plans.adopted.value.size).toBe(0)
  expect(other.plans.canStage.value).toBe(false)
})
it('恢复画册时尊重之前的撤销，临时排除或改变图片用途的行不再自动保存', async () => {
  const { task, plans, excel, entry, open } = setup()
  task.value = {
    ...task.value,
    task: 'saved',
    book: {
      ...task.value.book,
      workspace: { page: 1, handled: [1, 2, 3], skipped: [], frames: [], declinedPhotos: { batch: { 3: 'B1101' } } },
    },
  }
  entry.book!.task = 'saved'
  await open()
  expect([...plans.adopted.value.keys()]).toEqual([4])
  excel.skippedRows.add(4)
  expect(plans.adopted.value.size).toBe(0)
  excel.skippedRows.delete(4)
  entry.specs[4] = {
    imageRole: 'variant',
    primary: false,
    shareWith: [],
    pictures: { x: { role: 'scene', primary: false, targets: [4] } },
  }
  expect(plans.adopted.value.size).toBe(0)
})

it('记录深度前只应用当前行手选图，保留用途和后续记录，其余行仍可整批保存', async () => {
  const { plans, open, entry } = setup()
  await open()
  plans.setPhoto({ ...plans.selected.value[0], role: 'detail' }, true)
  const match = await plans.linkCurrent()
  expect(match).toEqual({
    candidate: 'B1101', sourceRow: 3, checked: false,
    pictures: { 'pic-image0': { role: 'detail', targets: [3], primary: false } },
  })
  expect(entry.book!.rows[4]).toBeUndefined()
  match.depthMm = 680
  expect((await plans.linkCurrent()).depthMm).toBe(680)
  expect(pdf.crop).toHaveBeenCalledTimes(1)
  await vi.waitFor(() => expect(plans.scanning.value).toBe(false))
  await plans.apply(vi.fn())
  expect(entry.book!.rows[4].checked).toBe(true)
  expect(entry.book!.rows[3].checked).toBe(false)
  expect(pdf.crop).toHaveBeenCalledTimes(2)
})

it('手动关联保存失败时保持原选图，重试成功前不写入空匹配', async () => {
  const { plans, open, entry } = setup()
  await open()
  vi.mocked(pdf.save).mockRejectedValueOnce(new Error('保存失败'))
  await expect(plans.linkCurrent()).rejects.toThrow('保存失败')
  expect(entry.book!.rows).toEqual({})
  expect(plans.selected.value).toHaveLength(1)
  expect((await plans.linkCurrent()).pictures['pic-image0'].role).toBe('style')
})

it('规格变动后自动预选退出，手动选图仍可确认且不会在整批保存时被忽略', async () => {
  const { plans, open, task, excel } = setup()
  excel.confirmedMapping['尺寸(cm)'] = 'dimensions'
  for (const draft of task.value.drafts) {
    Object.assign(draft.item.form.variants[0], { size: '1300×680×370', unit: 'mm' })
  }
  await open()
  plans.setPhoto({ ...plans.selected.value[0], role: 'scene' }, true)
  for (const n of [3, 4]) excel.updatePreviewEdit(n, '尺寸(cm)', '1300×680×370')
  expect(plans.adopted.value.size).toBe(0)
  expect(plans.needsReview.value).toBe(true)
  expect(plans.selected.value[0].role).toBe('scene')
  await expect(plans.apply(vi.fn())).rejects.toThrow('第 3 行')
  expect(pdf.save).not.toHaveBeenCalled()
  const match = await plans.linkCurrent()
  expect(match.pictures['pic-image0'].role).toBe('scene')
  expect(match.checked).toBe(false)
})

it('清单单行解除也写入本表取消记录，随后从清洗页打开不会重新自动采纳', async () => {
  const { plans, open, task, entry } = setup(true)
  entry.book!.rows[3] = { candidate: 'B1101', checked: true, pictures: {}, sourceRow: 3 }
  await open()
  plans.decline(3, entry.book!.rows[3].candidate)
  delete entry.book!.rows[3]
  expect(plans.edited.value).toBe(true)
  await plans.apply(vi.fn())
  expect(pdf.crop).not.toHaveBeenCalled()
  expect(task.value.book.workspace?.declinedPhotos).toEqual({ batch: { 3: 'B1101' } })
  expect(plans.edited.value).toBe(false)
  const full = setup()
  full.task.value = { ...task.value, task: 'restored' }
  full.entry.book = { task: 'restored', rows: {}, revision: task.value.revision }
  await full.open()
  expect([...full.plans.adopted.value.keys()]).toEqual([4])
})
