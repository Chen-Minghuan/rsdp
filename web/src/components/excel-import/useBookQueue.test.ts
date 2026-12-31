import { beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { ref } from 'vue'
import { useExcelImportStore } from '@/stores/excelImport'
import { useEntryTask } from '@/stores/entryTask'
import { candidate } from '@/utils/pdfEntry'
import type { Task } from '@/types/pdfEntry'
import { nextBookRow, useBookQueue } from './useBookQueue'

vi.mock('@/api/entryTask', () => ({}))
vi.mock('@/api/product', () => ({}))
beforeEach(() => setActivePinia(createPinia()))

function setup() {
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  excel.confirmedMapping = { 厂号: 'externalCode', 品名: 'productName' }
  excel.previewData = ['B1101', 'B1102', 'B1103', 'B1104'].map((code, i) => ({
    rowIndex: i + 3, rawValues: { 厂号: code, 品名: '咖啡桌' }, mappedFieldByHeader: excel.confirmedMapping, images: [],
  }))
  const task = ref<Task>({
    task: 'book', revision: 1, running: null, book: { name: 'book', count: 29, pages: [], workspace: null },
    drafts: ['B1101', 'B1102', 'B1103'].map(model => {
      const draft = candidate([], 25)
      draft.id = model
      draft.item.model = model
      draft.item.form.productName = '咖啡桌'
      return draft
    }),
  })
  entry.book = { task: 'book', rows: {}, revision: 1 }
  return { excel, entry, task, ...useBookQueue(task, ref(4)) }
}

it('按首图排序优先展示相似图片，保留型号冲突提示', () => {
  const { candidates, scores } = setup()
  scores.value = { B1101: 95, B1102: 74 }
  expect(candidates.value[0].value).toBe('B1101')
  expect(candidates.value[0].conflicts).toContain('externalCode')
})

it('从任意一行继续，先向后走再回看，不要求核对未出现的型号或暂放的行', () => {
  const { todo } = setup()
  expect(todo.value.map(r => r.value)).toEqual([3, 4, 5])
  expect(nextBookRow(todo.value, 4, new Set())?.value).toBe(5)
  expect(nextBookRow(todo.value, 5, new Set())?.value).toBe(3)
  expect(nextBookRow(todo.value, 3, new Set([4]))?.value).toBe(5)
  expect(nextBookRow(todo.value, 5, new Set([3, 4]))).toBeUndefined()
})

it('列表展示清洗后的名称，自动补全的型号不重复，原始匹配依据不变', () => {
  const { entry, queue, sheet } = setup()
  entry.specs[4] = { name: '咖啡桌 B1102', imageRole: 'variant', shareWith: [], primary: false }
  const label = () => queue.value.find(r => r.value === 4)?.label
  expect(label()).toBe('咖啡桌 B1102')
  entry.specs[4].name = '深色长茶几'
  expect(label()).toBe('B1102 深色长茶几')
  expect(sheet.value.productName).toBe('咖啡桌')
})

it('已确认和排除行退出待核对，改单元格、撤销确认后按实际选择重新核对', () => {
  const { excel, entry, todo, recommendation } = setup()
  expect(recommendation.value?.suggestion).toBe('B1102')
  entry.book!.rows[4] = { candidate: 'B1102', checked: true, sourceRow: 4, pictures: {} }
  excel.skippedRows.add(3)
  expect(todo.value.map(r => r.value)).toEqual([5])
  excel.updatePreviewEdit(4, '厂号', 'B2000')
  entry.book!.rows[4].checked = false
  expect(recommendation.value?.suggestion).toBeUndefined()
  expect(todo.value.map(r => r.value)).toEqual([5, 4])
  delete entry.book!.rows[4]
  expect(todo.value.map(r => r.value)).toEqual([5])
})

it('规格按各行有值的列取表头，行选单位覆盖表头；清洗、恢复和候选排序共用同一判断', () => {
  const { excel, entry, task, sheet, header, recommendation, candidates, results } = setup()
  excel.confirmedMapping['尺寸(mm)'] = 'dimensions'
  excel.confirmedMapping['尺寸(厘米)'] = 'dimensions'
  excel.previewData[0].rawValues['尺寸(mm)'] = '130×68×37'
  excel.previewData[1].rawValues['尺寸(厘米)'] = '130×68×37'
  for (const draft of task.value.drafts) {
    Object.assign(draft.item.form.variants[0], { size: '130*68*37', unit: 'mm' })
  }
  expect(results.value.get(3)?.kind).toBe('exact')
  expect(header('dimensions')).toBe('尺寸(厘米)')
  expect(sheet.value.dimensions).toBe('130×68×37')
  expect(recommendation.value?.kind).toBe('review')
  expect(candidates.value[0].conflicts).toEqual(['dimensions'])
  entry.specs[4] = { unit: 'mm', imageRole: 'variant', shareWith: [], primary: false }
  expect(recommendation.value?.kind).toBe('exact')
  expect(candidates.value[0].same).toContain('dimensions')
  excel.updatePreviewEdit(4, header('dimensions')!, '13×6.8×3.7cm')
  expect(recommendation.value?.kind).toBe('review')
  expect(candidates.value[0].conflicts).toEqual(['dimensions'])
  excel.restorePreviewCell(4, header('dimensions')!)
  expect(recommendation.value?.kind).toBe('exact')
})
