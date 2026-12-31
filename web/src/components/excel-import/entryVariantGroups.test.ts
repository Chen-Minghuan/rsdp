import { computed, createSSRApp, nextTick, ref } from 'vue'
import { createPinia, setActivePinia } from 'pinia'
import { renderToString } from 'vue/server-renderer'
import { expect, it, vi } from 'vitest'
import { saveEntry } from '@/api/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import { reviewNameRows } from '@/utils/entryVariantGroups'
import { useEntryNames } from './useEntryNames'
import ExcelRowInspector from './ExcelRowInspector.vue'
import EntryReviewEvidence from './EntryReviewEvidence.vue'
import { bookThumbnails } from './bookThumbnails'

vi.mock('@/api/entryTask', () => ({ saveEntry: vi.fn() }))
vi.mock('@/api/product', () => ({ getExcelAiPreviewImageUrl: (id: string, key: string) => id + '/' + key }))

function setup() {
  const pinia = createPinia()
  setActivePinia(pinia)
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  excel.mappingResponse = { batchId: 'sheet', entryTask: true, headers: [], previewRows: [], suggestedMapping: {}, priceColumns: [] }
  excel.currentStep = 3
  const mapping = { 型号: 'externalCode', 品名: 'productName' }
  excel.confirmedMapping = mapping
  excel.previewData = [11, 12, 13].map((rowIndex, i) => ({
    rowIndex, rawValues: { 型号: 'B53040' + (i + 1), 品名: '装饰柜' }, mappedFieldByHeader: mapping,
    images: [{ imageKey: 'cabinet-' + rowIndex, columnHeader: '商品图', primaryCandidate: true }],
  }))
  const first = excel.previewData[0]
  excel.previewGroups = [{
    variantModelPrefix: 'B5304', externalCode: first.rawValues.型号, productName: '装饰柜',
    representativeRowIndex: 11, imageRowIndex: 11, images: first.images,
    productMappedFieldByHeader: mapping, productRawValues: first.rawValues,
    variants: excel.previewData.map(({ rowIndex }) => ({ rowIndex, images: [], rawValues: {}, mappedFieldByHeader: {} })),
  }]
  const names = useEntryNames(computed(() => entry.previewGroups), ref([]))
  return { excel, entry, names, pinia }
}

it('使用主型号命名，独立建档与撤回只改变当前分组，保留真实厂号和手工名称', async () => {
  const { excel, entry, names } = setup()
  expect(names.model(entry.previewGroups[0])).toBe('B5304')
  expect(Object.values(entry.specs).map(s => s.name)).toEqual(Array(3).fill('装饰柜 B5304'))
  entry.specs[11].rowAction = 'independent'
  await nextTick()
  expect(entry.previewGroups.map(g => g.representativeRowIndex)).toEqual([11, 12])
  expect(entry.groupsByRow.get(12)?.externalCode).toBe('B530402')
  expect(entry.groupsByRow.get(12)?.images[0].imageKey).toBe('cabinet-12')
  expect(entry.specs[11].name).toBe('装饰柜 B530401')
  expect(entry.specs[12].name).toBe('装饰柜 B5304')
  names.setProductName(entry.previewGroups[1], '手工名称')
  vi.mocked(saveEntry).mockImplementation(async form => ({
    id: 'sheet', fileName: '木制产品.xlsx', revision: 1, form, prices: [], drafts: [],
  }))
  await entry.save()
  expect(saveEntry).toHaveBeenCalledWith(expect.objectContaining({
    specifications: expect.objectContaining({ 11: expect.objectContaining({ rowAction: 'independent' }) }),
    settings: expect.objectContaining({ previewEdits: [] }),
  }))
  delete entry.specs[11].rowAction
  await nextTick()
  expect(entry.previewGroups).toHaveLength(1)
  expect(entry.specs[11].name).toBe('装饰柜 B5304')
  expect(entry.specs[12].name).toBe('手工名称')
  expect(excel.previewData.map(r => r.rawValues.型号)).toEqual(['B530401', 'B530402', 'B530403'])
})

it('确认清单改名同步同款在选规格，跳过已拆出的商品和普通模块', () => {
  const { entry } = setup()
  expect(reviewNameRows([11, 12, 13], entry.groupsByRow)).toEqual([11, 12, 13])
  entry.specs[12].rowAction = 'independent'
  expect(reviewNameRows([11, 12, 13], entry.groupsByRow)).toEqual([11, 13])
  expect(reviewNameRows([11, 12], entry.groupsByRow)).toEqual([11])
  expect(reviewNameRows([11, 12], new Map())).toEqual([11])
})

it('修正复合型号列的品名后，不再套用原来的主型号', () => {
  const { entry, excel } = setup()
  excel.confirmedMapping = { 型号: 'externalCode,productName' }
  for (const row of excel.previewData) row.rawValues.型号 += ' 装饰柜'
  expect(entry.previewGroups).toHaveLength(1)
  excel.updatePreviewEdit(12, '型号', 'B530402 装饰桌')
  expect(entry.previewGroups).toHaveLength(3)
  excel.restorePreviewCell(12, '型号')
  expect(entry.previewGroups).toHaveLength(1)
})

it('已入库的代表行与待处理行分开，剩余一行使用完整型号', async () => {
  const { entry } = setup()
  entry.task = {
    id: 'sheet', fileName: '木制产品.xlsx', revision: 1, prices: [],
    form: { revision: 1, settings: { batchId: 'sheet', mapping: {} }, specifications: entry.specs },
    drafts: [{ id: 'saved', state: 'done', attempts: 1, rows: [11, 12] }],
  }
  await nextTick()
  expect(entry.groupsByRow.get(13)?.representativeRowIndex).toBe(13)
  expect(entry.specs[13].name).toBe('装饰柜 B530403')
  expect(entry.specs[11].name).toBe('装饰柜 B5304')
})

it('旧任务失败单行继续独立重试，改厂号后不沿用过时的主型号', async () => {
  const { entry, excel } = setup()
  entry.task = {
    id: 'sheet', fileName: '木制产品.xlsx', revision: 1, prices: [],
    form: { revision: 1, settings: { batchId: 'sheet', mapping: {} }, specifications: entry.specs },
    drafts: [{ id: 'failed', state: 'failed', attempts: 1, rows: [11] }],
  }
  await nextTick()
  expect(entry.previewGroups.map(g => g.variants.length)).toEqual([1, 2])
  excel.updatePreviewEdit(13, '型号', 'B5305')
  await nextTick()
  expect(entry.previewGroups.map(g => g.variants.length)).toEqual([1, 1, 1])
  expect(entry.specs[12].name).toBe('装饰柜 B530402')
  expect(entry.specs[13].name).toBe('装饰柜 B5305')
  excel.restorePreviewCell(13, '型号')
  await nextTick()
  expect(entry.specs[12].name).toBe('装饰柜 B5304')
  expect(entry.specs[11].name).toBe('装饰柜 B530401')
})

it('清洗、画册选图和确认页按厂号逐行展示规格图，首行换图不影响另两行', async () => {
  const { entry, excel, pinia } = setup()
  excel.rowImageOverrides = { 11: ['new-11'] }
  excel.previewData[2].images = []
  const thumbs = bookThumbnails('sheet', excel.previewData, entry.groupsByRow, excel.rowImageOverrides, entry.specs)
  expect(thumbs.get(11)).toEqual({ src: 'sheet/new-11' })
  expect(thumbs.get(12)).toEqual({ batch: 'sheet', row: 12, key: 'cabinet-12' })
  expect(thumbs.has(13)).toBe(false)
  const app = createSSRApp(ExcelRowInspector, {
    group: entry.previewGroups[0], thumbnails: () => [], rowImageOverrides: excel.rowImageOverrides,
    previewEdits: {}, rowCategorySelections: {}, rowCategorySourceTags: {},
    categoryMode: null, categorySelectOptions: [], skippedRows: new Set<number>(),
    productHeaders: ['型号', '品名'], variantHeaders: [], standardFieldOptions: [], copiedImageRowIndex: null,
    mappingResponse: excel.mappingResponse,
  })
  app.provide('@css-render/vue3-ssr', { styles: [], ids: new Set<string>() })
  const html = await renderToString(app.use(pinia))
  expect(html).toContain('规格厂号')
  expect(html).toContain('独立建档')
  expect(html).not.toContain('沿用款图')
  for (const row of excel.previewData) expect(html).toContain(row.rawValues.型号)
  entry.task = {
    id: 'sheet', fileName: '木制产品.xlsx', revision: 1, prices: [], drafts: [],
    form: { revision: 1, settings: { batchId: 'sheet', mapping: {} }, specifications: entry.specs },
  }
  const review = createSSRApp(EntryReviewEvidence, {
    draft: { id: 'group', rows: [11, 12, 13], state: 'ready', attempts: 0 }, categories: [],
  })
  review.provide('@css-render/vue3-ssr', { styles: [], ids: new Set<string>() })
  const comparison = await renderToString(review.use(pinia))
  expect(comparison).toContain('暂无规格图')
  for (const text of [html, comparison]) {
    expect(text).toContain('sheet/new-11')
    expect(text).toContain('sheet/cabinet-12')
    expect(text).not.toContain('sheet/cabinet-11')
  }
})
