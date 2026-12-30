import { ref } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
import { updateProduct } from '@/api/product'
import { createDict, listDicts } from '@/api/dict'
import type { ProductDetail } from '@/types/product'
import { productMaterials, selectMaterialCodes } from '@/utils/productMaterials'
import { useProductEdit } from './useProductEdit'

vi.mock('naive-ui', () => ({ useMessage: () => ({ error: vi.fn(), warning: vi.fn() }) }))
vi.mock('@/api/product', () => ({ updateProduct: vi.fn() }))
vi.mock('@/api/dict', () => ({ createDict: vi.fn(), listDicts: vi.fn() }))

const source = '烟熏欧橡木皮+碳素钢脚架'
const updatedAt = '2026-12-29T16:27:27.123456'
const material = { dictCode: 'MT', dictName: '金属' }
function editor(values = [source]) {
  const detail = ref<ProductDetail>({ images: [], recognitions: [], styleMatches: [], rspu: {
    rspuId: 'tea', categoryCode: 'TB', categoryPath: '家具 / 茶几', colorPrimaryName: '焦糖棕', colorPrimaryHsv: [],
    referencePriceBand: 'mid', warrantyYears: 1, status: 'active', aestheticsConfidence: '', createdAt: updatedAt,
    productName: '茶几 茶几', updatedAt, description: '材质 · ' + source, materialTags: values,
    fabricTags: ['原表面料'], sceneTags: ['旧场景'], sixDimTags: { E: ['material:VEN'] },
    positioningLabel: '待识别', derivedPricing: true, retailPrice: 3950, keySpecs: { dimensions: 'Φ900×31' }
  } })
  const edit = useProductEdit({
    detail, rspuId: ref('tea'), currentGrade: ref(), originalStyles: ref(['待识别']), isPlatformStaff: ref(true),
    materialOptions: ref([material]), fabricOptions: ref([]), sceneOptions: ref([]),
    successMessage: ref(''), errorMessage: ref(''), loadDetail: vi.fn()
  })
  edit.openEditModal()
  return edit
}

beforeEach(() => vi.resetAllMocks())

it('旧商品改名只提交名称和打开时的版本，不触碰工厂原文、六维及其它未修改字段', async () => {
  const edit = editor()
  edit.editForm.value.productName = '大小组合茶几'
  await edit.handleUpdateProduct()
  expect(updateProduct).toHaveBeenCalledWith('tea', { productName: '大小组合茶几', expectedUpdatedAt: updatedAt })
  expect(edit.showEditModal.value).toBe(false)
})

it('标准标签与材质原文分开展示，字典未加载时保留原值，原文不重复', () => {
  const options = editor().materialChoices.value
  expect(productMaterials(['mt', source], options, '材质 · ' + source)).toEqual({ codes: ['MT'], source })
  expect(productMaterials([], options, '说明 · 配套茶几\n材质原文 · ' + source)).toEqual({ codes: [], source })
  expect(productMaterials([source], [])).toEqual({ codes: [], source })
  expect(productMaterials([source], options)).toEqual({ codes: [], source })
})

it('选择标准标签后撤回，恢复统一编辑的原快照，元数据保存不发空请求', async () => {
  const edit = editor()
  const opts = edit.materialChoices.value
  expect(selectMaterialCodes([source], ['MT'], opts)).toEqual(['MT'])
  edit.editForm.value.materialTags = selectMaterialCodes([source], [], opts)
  expect(edit.editForm.value.materialTags).toEqual([source])
  await edit.handleUpdateProduct()
  expect(updateProduct).not.toHaveBeenCalled()
})

it('明确清空标准标签及可见材质时，保留两项各自的清空语义', async () => {
  const edit = editor([source, 'MT'])
  edit.editForm.value.materialTags = selectMaterialCodes([source, 'MT'], [], edit.materialChoices.value)
  edit.editForm.value.sixDimTagsEdit.E = []
  await edit.handleUpdateProduct()
  expect(updateProduct).toHaveBeenCalledWith('tea', { materialTags: [], sixDimTagChanges: { E: [] }, expectedUpdatedAt: updatedAt })
})

it('授权新增材质后只提交有效编码，不把历史说明一同回传', async () => {
  const edit = editor([source, 'MT'])
  const item = { dictCode: 'VEN', dictName: '天然木皮' }
  vi.mocked(createDict).mockResolvedValue(item)
  vi.mocked(listDicts).mockResolvedValue([material, item])
  edit.openDictCreateModal('material')
  edit.dictCreateForm.value = { ...item, dictNameEn: '' }
  await edit.handleCreateDict()
  await edit.handleUpdateProduct()
  expect(updateProduct).toHaveBeenCalledWith('tea', { materialTags: ['MT', 'VEN'], expectedUpdatedAt: updatedAt })
})

it('并发校验失败保留表单和输入', async () => {
  const edit = editor()
  vi.mocked(updateProduct).mockRejectedValue(new Error('商品已被修改'))
  edit.editForm.value.productName = '大小组合茶几'
  await edit.handleUpdateProduct()
  expect(edit.showEditModal.value).toBe(true)
  expect(edit.editForm.value.productName).toBe('大小组合茶几')
})
