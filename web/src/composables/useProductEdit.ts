import type { Ref } from 'vue'
import { useMessage } from 'naive-ui'
import { ref, computed } from 'vue'
import { updateProduct } from '@/api/product'
import { listDicts, createDict } from '@/api/dict'
import { sixDimValues } from '@/utils/sixDimLabels'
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
        if (!editForm.value.materialTags?.includes(created.dictCode)) {
          editForm.value.materialTags = [...(editForm.value.materialTags || []), created.dictCode]
        }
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
      sixDimTagsEdit: Object.fromEntries(SIX_DIM_KEYS.map(key => [key, sixDimValues(r.sixDimTags?.[key])])),
      keySpecsJson: r.keySpecs ? JSON.stringify(r.keySpecs, null, 2) : '{}'
    }
    showEditModal.value = true
  }

  async function handleUpdateProduct() {
    const styles = editForm.value.styleCodes ?? []
    const preserveGrade = currentGrade.value && JSON.stringify(styles) === JSON.stringify(originalStyles.value)
    if (!styles.length && !preserveGrade) {
      message.error('请选择风格/定位标签')
      return
    }

    const originalSixDim = detail.value?.rspu.sixDimTags ?? {}
    const sixDimTagChanges = Object.fromEntries(SIX_DIM_KEYS
      .map(key => [key, sixDimValues(editForm.value.sixDimTagsEdit[key])] as const)
      .filter(([key, values]) => JSON.stringify(values) !== JSON.stringify(sixDimValues(originalSixDim[key]))))
    let keySpecs: Record<string, string> | undefined

    try {
      if (editForm.value.keySpecsJson?.trim()) {
        keySpecs = JSON.parse(editForm.value.keySpecsJson.trim())
      }
    } catch {
      message.error('关键规格 JSON 格式不正确')
      return
    }

    // 职级只保存在主档。编辑其他字段时不把原职级发到风格关联表。
    const request: ProductUpdateRequest = {
      productName: editForm.value.productName,
      description: editForm.value.description,
      positioningLabel: preserveGrade ? undefined : styles[0],
      styleCodes: preserveGrade ? undefined : styles,
      colorPrimaryName: editForm.value.colorPrimaryName,
      colorPrimaryHsv: editForm.value.colorPrimaryHsv,
      materialTags: editForm.value.materialTags,
      fabricTags: editForm.value.fabricTags,
      sceneTags: editForm.value.sceneTags,
      referencePriceBand: editForm.value.referencePriceBand,
      retailPrice: isPlatformStaff.value && !detail.value?.rspu.derivedPricing ? editForm.value.retailPrice ?? undefined : undefined,
      productLevel: editForm.value.productLevel,
      warrantyYears: editForm.value.warrantyYears,
      keySpecs,
      productTypeCode: editForm.value.productTypeCode !== (detail.value?.rspu.productTypeCode ?? "")
        ? editForm.value.productTypeCode : undefined,
      sixDimTagChanges: Object.keys(sixDimTagChanges).length ? sixDimTagChanges : undefined
    }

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
    handleUpdateProduct
  }
}
