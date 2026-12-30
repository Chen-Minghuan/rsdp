import type { Ref } from 'vue'
import { useMessage } from 'naive-ui'
import { ref, computed } from 'vue'
import { updateProduct } from '@/api/product'
import { listDicts, createDict } from '@/api/dict'
import { sixDimValues } from '@/utils/sixDimLabels'
import { materialChoices as toMaterialChoices, productMaterials } from '@/utils/productMaterials'
import { invalidateSixDimCatalog, SIX_DIM_KEYS } from '@/composables/useSixDimCatalog'
import type { ProductDetail, ProductUpdateRequest } from '@/types/product'
import type { DictItem } from '@/types/dict'

interface Options {
  detail: Ref<ProductDetail | null>
  rspuId: Ref<string>
  currentGrade: Ref<DictItem | undefined>
  originalStyles: Ref<string[]>
  isPlatformStaff: Ref<boolean>
  materialOptions: Ref<DictItem[]>
  fabricOptions: Ref<DictItem[]>
  sceneOptions: Ref<DictItem[]>
  successMessage: Ref<string>
  errorMessage: Ref<string>
  loadDetail: () => Promise<void>
}

export function useProductEdit({
  detail, rspuId, currentGrade, originalStyles, isPlatformStaff, materialOptions, fabricOptions,
  sceneOptions, successMessage, errorMessage, loadDetail
}: Options) {
  const message = useMessage()

  interface ProductEditForm extends ProductUpdateRequest {
    /** 六维标签编辑态（维度键 → 字典码或自由文本，null 表示未设置） */
    sixDimTagsEdit: Record<string, string[]>
    keySpecsJson?: string
  }

  const showEditModal = ref(false)
  const submittingEdit = ref(false)
  const editForm = ref<ProductEditForm>({ sixDimTagsEdit: {} })
  const initial = ref<ProductEditForm>({ sixDimTagsEdit: {} })
  const materialChoices = computed(() => toMaterialChoices(materialOptions.value))

  const showDictCreateModal = ref(false)
  const submittingDictCreate = ref(false)
  const dictCreateType = ref<'material' | 'fabric' | 'scene'>('material')
  const dictCreateForm = ref({
    dictCode: '',
    dictName: '',
    dictNameEn: ''
  })

  /** 新增字典弹窗标题。 */
  const dictCreateModalTitle = computed(() => {
    const label = dictCreateType.value === 'material' ? '材质' : dictCreateType.value === 'fabric' ? '面料' : '场景'
    return `新增${label}标签`
  })
  function openDictCreateModal(type: 'material' | 'fabric' | 'scene') {
    dictCreateType.value = type
    dictCreateForm.value = { dictCode: '', dictName: '', dictNameEn: '' }
    showDictCreateModal.value = true
  }

  async function handleCreateDict() {
    const code = dictCreateForm.value.dictCode.trim()
    const name = dictCreateForm.value.dictName.trim()
    if (!code) {
      message.error('请输入字典编码')
      return
    }
    if (!name) {
      message.error('请输入字典名称')
      return
    }

    submittingDictCreate.value = true
    errorMessage.value = ''
    successMessage.value = ''

    try {
      const created = await createDict({
        dictType: dictCreateType.value,
        dictCode: code,
        dictName: name,
        dictNameEn: dictCreateForm.value.dictNameEn?.trim() || undefined
      })

      if (dictCreateType.value === 'material') {
        materialOptions.value = await listDicts('material')
        const { codes } = productMaterials(editForm.value.materialTags, materialChoices.value)
        editForm.value.materialTags = [...new Set([...codes, created.dictCode])]
      } else if (dictCreateType.value === 'fabric') {
        fabricOptions.value = await listDicts('fabric')
        if (!editForm.value.fabricTags?.includes(created.dictCode)) {
          editForm.value.fabricTags = [...(editForm.value.fabricTags || []), created.dictCode]
        }
      } else {
        sceneOptions.value = await listDicts('scene')
        if (!editForm.value.sceneTags?.includes(created.dictCode)) {
          editForm.value.sceneTags = [...(editForm.value.sceneTags || []), created.dictCode]
        }
      }

      if (dictCreateType.value !== 'scene') invalidateSixDimCatalog()
      const dictTypeLabel = dictCreateType.value === 'material' ? '材质' : dictCreateType.value === 'fabric' ? '面料' : '场景'
      successMessage.value = `已新增${dictTypeLabel}标签：${name}`
      showDictCreateModal.value = false
    } catch (e) {
      successMessage.value = ''
      message.error(e instanceof Error ? e.message : '创建标签失败')
    } finally {
      submittingDictCreate.value = false
    }
  }

  function openEditModal() {
    if (!detail.value) return
    const r = detail.value.rspu
    editForm.value = {
      expectedUpdatedAt: r.updatedAt,
      productName: r.productName,
      description: r.description,
      positioningLabel: r.positioningLabel,
      styleCodes: [...originalStyles.value],
      colorPrimaryName: r.colorPrimaryName,
      colorPrimaryHsv: Array.isArray(r.colorPrimaryHsv) ? [...r.colorPrimaryHsv] : [],
      materialTags: Array.isArray(r.materialTags) ? [...r.materialTags] : [],
      fabricTags: Array.isArray(r.fabricTags) ? [...r.fabricTags] : [],
      sceneTags: Array.isArray(r.sceneTags) ? [...r.sceneTags] : [],
      referencePriceBand: r.referencePriceBand,
      retailPrice: r.derivedPricing ? undefined : r.retailPrice,
      productLevel: r.productLevel,
      warrantyYears: r.warrantyYears,
      productTypeCode: r.productTypeCode ?? "",
      sixDimTagsEdit: Object.fromEntries(SIX_DIM_KEYS.map(key => [key, [...sixDimValues(r.sixDimTags?.[key])]])),
      keySpecsJson: r.keySpecs ? JSON.stringify(r.keySpecs, null, 2) : '{}'
    }
    initial.value = JSON.parse(JSON.stringify(editForm.value))
    showEditModal.value = true
  }

  async function handleUpdateProduct() {
    const form = editForm.value
    const before = initial.value
    const changed = (key: keyof ProductEditForm) => JSON.stringify(form[key]) !== JSON.stringify(before[key])
    const styles = form.styleCodes ?? []
    if (!styles.length && changed('styleCodes') && !currentGrade.value) {
      message.error('请选择风格/定位标签')
      return
    }
    // 后端会为显式字段写入人工保护标记。改名时不回传未修改的旧标签、原表说明和职级。
    const keys = ['productName', 'description', 'colorPrimaryName', 'colorPrimaryHsv', 'materialTags', 'fabricTags',
      'sceneTags', 'referencePriceBand', 'productLevel', 'warrantyYears', 'productTypeCode'] as const
    const request: ProductUpdateRequest = Object.fromEntries(keys
      .filter(key => changed(key) && form[key] != null).map(key => [key, form[key]]))
    if (styles.length && changed('styleCodes')) {
      request.styleCodes = styles
      request.positioningLabel = styles[0]
    }
    if (changed('retailPrice') && form.retailPrice != null && isPlatformStaff.value && !detail.value?.rspu.derivedPricing) {
      request.retailPrice = form.retailPrice
    }
    const sixDimTagChanges = Object.fromEntries(SIX_DIM_KEYS
      .map(key => [key, sixDimValues(form.sixDimTagsEdit[key])] as const)
      .filter(([key, values]) => JSON.stringify(values) !== JSON.stringify(before.sixDimTagsEdit[key])))
    if (Object.keys(sixDimTagChanges).length) request.sixDimTagChanges = sixDimTagChanges
    if (changed('keySpecsJson') && form.keySpecsJson?.trim()) {
      try {
        request.keySpecs = JSON.parse(form.keySpecsJson.trim())
      } catch {
        message.error('关键规格 JSON 格式不正确')
        return
      }
    }
    if (!Object.keys(request).length) {
      showEditModal.value = false
      return
    }
    request.expectedUpdatedAt = before.expectedUpdatedAt

    submittingEdit.value = true
    errorMessage.value = ''
    successMessage.value = ''

    try {
      const warning = await updateProduct(rspuId.value, request)
      if (warning) message.warning(warning, { duration: 9000 })
      else successMessage.value = '产品元数据已更新'
      showEditModal.value = false
      await loadDetail()
    } catch (e) {
      successMessage.value = ''
      message.error(e instanceof Error ? e.message : '更新失败')
    } finally {
      submittingEdit.value = false
    }
  }

  return {
    showEditModal, submittingEdit, editForm, showDictCreateModal, submittingDictCreate,
    dictCreateForm, dictCreateModalTitle, openDictCreateModal, handleCreateDict, openEditModal,
    handleUpdateProduct, initial, materialChoices
  }
}
