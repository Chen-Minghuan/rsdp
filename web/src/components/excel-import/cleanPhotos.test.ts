import { expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { createSSRApp } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { useExcelImportStore } from '@/stores/excelImport'
import type { PreviewDataGroup } from '@/types/product'
import ExcelRowInspector from './ExcelRowInspector.vue'
import { cleanPhotos, splitRowPhotos } from './cleanPhotos'
import EntryReviewEvidence from './EntryReviewEvidence.vue'
import { useEntryTask } from '@/stores/entryTask'

vi.mock('@/api/product', () => ({
  getExcelAiPreviewImageUrl: (batch: string, key: string) => batch + '/' + key,
}))

function cabinet(row = 19): PreviewDataGroup {
  return {
    externalCode: 'B13010' + (row - 18),
    representativeRowIndex: row,
    imageRowIndex: row,
    images: [{
      imageKey: '0,' + (row - 1) + ',1,0', columnHeader: '产品图片', contentHash: 'cabinet',
      primaryCandidate: true, sharedFromRow: row === 20 ? undefined : 20,
    }],
    variants: [{ rowIndex: row, rawValues: {}, mappedFieldByHeader: {}, images: [] }],
    productRawValues: {}, productMappedFieldByHeader: {},
  }
}

async function render(group: PreviewDataGroup, overrides: string[] = [], imageReviewHint?: string, swatchCode?: string) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const excel = useExcelImportStore()
  excel.previewData = [{ ...group.variants[0], images: [...group.images, ...group.variants[0].images], imageReviewHint, swatchCode }]
  const thumbnails = vi.fn(() => [])
  const app = createSSRApp(ExcelRowInspector, {
    group, thumbnails,
    rowImageOverrides: { [group.representativeRowIndex]: overrides },
    previewEdits: {}, rowCategorySelections: {}, rowCategorySourceTags: {},
    categoryMode: null, categorySelectOptions: [], skippedRows: new Set<number>(),
    productHeaders: [], variantHeaders: [], standardFieldOptions: [], copiedImageRowIndex: null,
    mappingResponse: { entryTask: true, batchId: 'batch', priceColumns: [], suggestedMapping: {}, headers: [], previewRows: [] },
  })
  app.provide('@css-render/vue3-ssr', { styles: [], ids: new Set<string>() })
  return { html: await renderToString(app.use(pinia)), thumbnails }
}

it('共用原表第 20 行图片时，按第 19 行读取缩略图与原图', async () => {
  const { html, thumbnails } = await render(cabinet())
  expect(html).toContain('共用原表第 20 行图片')
  expect(html).toContain('batch/0,18,1,0')
  expect(thumbnails).toHaveBeenCalledWith(19)
  expect(thumbnails).not.toHaveBeenCalledWith(20)
})

it('覆盖图替代当前型号的共用原图，隐藏原始来源与待核对提示', async () => {
  const { html } = await render(cabinet(), ['replacement'], '请核对合并区域')
  expect(html).toContain('batch/replacement')
  expect(html).not.toContain('batch/0,18,1,0')
  expect(html).not.toContain('共用原表')
  expect(html).not.toContain('请核对合并区域')
})

it('普通商品换图后只显示生效的覆盖图', async () => {
  const { html } = await render(cabinet(20), ['replacement'])
  expect(html).toContain('batch/replacement')
  expect(html).not.toContain('batch/0,19,1,0')
})

it('组合木色显示两张可预览的细节图和原色号，规格图仍沿用商品图', async () => {
  const group = cabinet()
  group.variants[0].images = ['dark', 'light'].map((hash, i) => ({
    contentHash: hash, columnHeader: '木色', imageKey: '0,18,7,' + i, primaryCandidate: false, swatch: true,
  }))
  const { html } = await render(group, [], undefined, 'CL08+CL09')
  expect(html).toContain('细节图')
  expect(html).toContain('CL08+CL09')
  expect(html).toContain('batch/0,18,7,0')
  expect(html).toContain('batch/0,18,7,1')
  expect(html).toContain('沿用款图')
  expect(html).toContain('batch/0,18,1,0')
  const replaced = await render(group, ['replacement'], undefined, 'CL08+CL09')
  expect(replaced.html).not.toContain('batch/0,18,7,')
  expect(replaced.html).not.toContain('细节图')
})

it('无法确定图片归属时显示核对原因，不再提示沿用款图', async () => {
  const { html } = await render({ ...cabinet(), images: [] }, [], '合并区域有多张商品图，请核对。')
  expect(html).toContain('合并区域有多张商品图，请核对。')
  expect(html).toContain('添加图片')
  expect(html).not.toContain('沿用款图')
})

it('入库核对只有木色时保留色板细节与色号，不冒充商品图', async () => {
  const pinia = createPinia()
  setActivePinia(pinia)
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  entry.task = {
    id: 'batch', fileName: '木制产品.xlsx', revision: 1, drafts: [], prices: [],
    form: { revision: 1, settings: { batchId: 'batch', mapping: {} }, specifications: {} },
  }
  excel.previewData = [{
    rowIndex: 19, mappedFieldByHeader: {}, rawValues: {}, swatchCode: 'CL08',
    images: [{ imageKey: '0,18,7,1', columnHeader: '木色', primaryCandidate: false, swatch: true }],
  }]
  const app = createSSRApp(EntryReviewEvidence, {
    draft: { id: 'd', state: 'ready', attempts: 0, rows: [19] }, categories: [],
  })
  app.provide('@css-render/vue3-ssr', { styles: [], ids: new Set<string>() })
  const html = await renderToString(app.use(pinia))
  expect(html).toContain('暂无商品图')
  expect(html).toContain('细节图')
  expect(html).toContain('CL08')
  expect(html).toContain('batch/0,18,7,1')
})

it('同一规格重复的木色图只展示一次，逐图排除和改用途优先', () => {
  const swatch = { contentHash: 'wood', imageKey: '0,18,7,0', columnHeader: '木色', swatch: true, primaryCandidate: false }
  const choice = { role: 'detail', primary: false, targets: [19] }
  const specs = { 19: { imageRole: 'variant', primary: false, shareWith: [], pictures: { wood: choice } } }
  const show = () => splitRowPhotos([swatch], specs, [19], 19)
  expect(splitRowPhotos([swatch, swatch], specs, [19], 19).swatches).toEqual([swatch])
  choice.role = 'variant'
  expect(show()).toEqual({ images: [swatch], swatches: [] })
  choice.targets = []
  expect(show()).toEqual({ images: [], swatches: [] })
})

it('排除共用图只影响当前型号，其余型号即使图片哈希相同也继续显示', () => {
  const specs = {
    19: { primary: false, shareWith: [], imageRole: 'variant',
      pictures: { cabinet: { role: 'variant', primary: false, targets: [] } } },
  }
  expect(cleanPhotos(cabinet(), {}, specs).hasPhoto).toBe(false)
  expect(cleanPhotos(cabinet(20), {}, specs).hasPhoto).toBe(true)
  expect(cleanPhotos(cabinet(21), {}, specs).sharedFromRow).toBe(20)
  expect(cleanPhotos(cabinet(), { 19: ['custom'] }, specs).hasPhoto).toBe(true)
})
