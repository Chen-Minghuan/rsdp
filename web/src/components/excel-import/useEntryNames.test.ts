import { beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick, ref } from 'vue'
import { saveEntry } from '@/api/entryTask'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { entrySearchText } from '@/utils/entryIdentity'
import { useEntryNames } from './useEntryNames'

vi.mock('@/api/entryTask', () => ({ saveEntry: vi.fn() }))
vi.mock('@/api/product', () => ({}))

beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
})

function setup(model = 'C015', original = '', suggestedName?: string) {
  const excel = useExcelImportStore()
  const entry = useEntryTask()
  excel.mappingResponse = { entryTask: true, batchId: 'batch', suggestedMapping: {}, priceColumns: [], headers: [], previewRows: [] }
  excel.categoryMode = 'SINGLE'
  excel.categoryHint = 'TB'
  excel.currentStep = 3
  const mapping = { 型号: 'externalCode', 品名: 'productName' }
  excel.confirmedMapping = mapping
  const rows = [4, 5].map(rowIndex => ({
    rowIndex, rawValues: { 型号: model, 品名: original }, images: [], mappedFieldByHeader: mapping, suggestedName
  }))
  const group = {
    representativeRowIndex: 4, externalCode: model, productName: original, imageRowIndex: 4,
    productRawValues: rows[0].rawValues, productMappedFieldByHeader: mapping, images: [], variants: rows
  }
  excel.previewData = rows
  const options = ref([{ label: '茶几', value: 'TB' }, { label: '沙发', value: 'SF' }])
  const mount = (groups = [group]) => useEntryNames(ref(groups), options)
  return { entry, excel, group, rows, mount }
}

function sameProductNames(original = '咖啡桌', otherCode = 'B1102') {
  const setupData = setup('B1101', original)
  const { excel, group, rows, mount } = setupData
  excel.categoryMode = 'MIXED'
  const row = { ...rows[0], rowIndex: 6, rawValues: { 型号: otherCode, 品名: original } }
  excel.previewData = [...rows, row]
  const other = { ...group, representativeRowIndex: 6, externalCode: otherCode, productRawValues: row.rawValues, variants: [row] }
  return { ...setupData, other, mount: () => mount([group, other]) }
}

it.each(['咖啡桌', '角几', '沙发', '书桌', '装饰桌'])('不同型号共用通用品名 %s 时，商品名加型号，原表和画册比对字段保留', async original => {
  const { entry, excel, group, other, mount } = sameProductNames(original)
  const names = mount()
  expect(names.productTitle(group)).toBe(original + ' B1101')
  expect(names.nameHint(4)).toContain('同名款已加型号')
  expect(names.productTitle(other)).toBe(original + ' B1102')
  expect(entry.specs[5].name).toBe(original + ' B1101')
  expect(excel.previewData.map(r => r.rawValues.品名)).toEqual([original, original, original])
  expect(excel.previewEdits).toEqual({})
  excel.updatePreviewEdit(4, '型号', 'B1103')
  await nextTick()
  expect(names.productTitle(group)).toBe(original + ' B1103')
  expect(entry.specs[5].name).toBe(original + ' B1101')
  names.setProductName(group, '定制款')
  excel.updatePreviewEdit(4, '型号', 'B1104')
  await nextTick()
  expect(names.productTitle(group)).toBe('定制款')
  expect(names.nameHint(4)).toBe('')
  expect(names.productTitle(other)).toBe(original + ' B1102')
})

it('已入库的同名款在清洗列表隐藏，余下商品仍用型号区分', () => {
  const { excel, group, other } = sameProductNames()
  excel.previewGroups = [group, other]
  const names = useEntryNames(ref([group]), ref([]))
  expect(names.productTitle(group)).toBe('咖啡桌 B1101')
})

it('复核替换规格对象后，单行改型号和跳过首行仍按有效行命名', async () => {
  const { entry, excel, group, mount } = setup('B1101')
  const names = mount()
  entry.specs[5] = { ...entry.specs[5], unit: 'mm' }
  excel.currentStep = 4
  excel.updatePreviewEdit(5, '型号', 'B1102')
  await nextTick()
  expect(entry.specs[4].name).toBe('茶几 B1101')
  expect(entry.specs[5].name).toBe('茶几 B1102')
  excel.toggleSkipRow(4)
  excel.setGroupCategory([4, 5], 'SF')
  await nextTick()
  expect(names.productTitle(group)).toBe('沙发 B1102')
  expect(names.model(group)).toBe('B1102')
  expect(entry.specs[4].name).toBe('茶几 B1101')
  entry.specs = { 5: { ...entry.specs[5] } }
  excel.updatePreviewEdit(5, '型号', 'B1103')
  await nextTick()
  expect(names.isAutomatic(5)).toBe(false)
  expect(entry.specs[5].name).toBe('沙发 B1102')
})

it.each([['咖啡桌', 'B1101'], ['咖啡桌', ''], ['折韵·咖啡桌', 'B1102']])(
  '同型号、缺少型号或有具体品名时保留 %s（另一款型号 %s）', (original, code) => {
    const { mount, entry, group } = sameProductNames(original, code)
    expect(mount().productTitle(group)).toBe(original)
    expect(entry.specs).toEqual({})
  })

it('重复品名仍保护手工草稿、规格自有品名和用户采纳的画册名', async () => {
  const { entry, excel, mount, group, other } = sameProductNames()
  entry.specs[6] = { name: '手工名称', imageRole: 'style', primary: true, shareWith: [] }
  excel.previewData[1].rawValues.品名 = '配套角几'
  const names = mount()
  expect(names.productTitle(other)).toBe('手工名称')
  expect(entry.specs[5]).toBeUndefined()
  excel.updatePreviewEdit(4, '品名', '折韵·咖啡桌')
  await nextTick()
  expect(names.productTitle(group)).toBe('折韵·咖啡桌')
  expect(entry.specs[4]?.name).toBeUndefined()
})

it('缺少品名时为同款规格预填品类和型号，搜索、草稿和清单使用相同名称', async () => {
  const { entry, excel, mount, group, rows } = setup()
  entry.specs[5] = { imageRole: 'style', primary: true, shareWith: [], unit: 'cm' }
  const names = mount()
  expect(names.isAutomatic(4)).toBe(true)
  expect(names.productTitle(group)).toBe('茶几 C015')
  expect(entrySearchText(excel, rows[0], entry.specs[4])).toContain('茶几 c015')
  expect(entry.specs[5]).toMatchObject({ name: '茶几 C015', primary: true, imageRole: 'style', unit: 'cm' })
  vi.mocked(saveEntry).mockImplementation(async form => ({
    id: 'batch', revision: 1, fileName: '茶几.xlsx', prices: [], drafts: [], form
  }))
  await entry.save()
  expect(saveEntry).toHaveBeenCalledWith(expect.objectContaining({
    specifications: { 4: expect.objectContaining({ name: '茶几 C015' }), 5: expect.objectContaining({ name: '茶几 C015' }) }
  }))
  expect(excel.previewEdits).toEqual({})
  expect(entry.dirty).toBe(false)
})

it('自动名称跟随品类和型号修改，人工改名和清空后停止联动', async () => {
  const { entry, excel, group, mount } = setup('C015', '', 'C015')
  const names = mount()
  excel.setGroupCategory([4, 5], 'SF')
  await nextTick()
  expect(names.productTitle(group)).toBe('沙发 C015')
  excel.currentStep = 4
  excel.updatePreviewEdit(4, '型号', 'C016')
  await nextTick()
  expect(names.productTitle(group)).toBe('沙发 C016')
  excel.currentStep = 3
  names.setProductName(group, '定制沙发')
  excel.setGroupCategory([4, 5], 'TB')
  await nextTick()
  expect(names.isAutomatic(4)).toBe(false)
  expect(entry.specs[5].name).toBe('定制沙发')
  names.setProductName(group, '')
  excel.updatePreviewEdit(4, '型号', 'C017')
  await nextTick()
  expect(names.productTitle(group)).toBe('')
})

it('打开旧清单不自动修改，进入清洗才补齐未命名行，保留同组其他行的真实品名', async () => {
  const { entry, excel, mount } = setup()
  excel.currentStep = 4
  excel.previewData[1].rawValues.品名 = '配套角几'
  mount()
  expect(entry.specs).toEqual({})
  excel.currentStep = 3
  await nextTick()
  expect(entry.specs[4].name).toBe('茶几 C015')
  expect(entry.specs[5]).toBeUndefined()
})

it('型号与品类相同只填一次，已保存的草稿不被覆盖', () => {
  const { mount, group, entry } = setup('茶几', '', '茶几')
  entry.specs[5] = { imageRole: 'style', primary: true, shareWith: [], name: '人工名称' }
  expect(mount().productTitle(group)).toBe('茶几')
  expect(entry.specs[5].name).toBe('人工名称')
})

it('保留原表里的真实品名，不用建议替换', () => {
  const mapped = setup('C015', '胡桃木小几', '另一个建议')
  expect(mapped.mount().productTitle(mapped.group)).toBe('胡桃木小几')
  expect(mapped.entry.specs[4]).toBeUndefined()
})

it('优先使用原表提取的有效建议，已入库行不改', () => {
  const { mount, entry, group } = setup('C015', '', '圆几')
  entry.task = {
    id: 'batch', revision: 1, fileName: '茶几.xlsx', prices: [],
    drafts: [{ id: 'd5', state: 'done', attempts: 1, rows: [5] }],
    form: { settings: { batchId: 'batch', mapping: {} }, specifications: {}, revision: 0 }
  }
  expect(mount().productTitle(group)).toBe('圆几')
  expect(entry.specs[5]).toBeUndefined()
})
