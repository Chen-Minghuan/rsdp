<script setup lang="ts">
import {
  NAlert, NButton, NDropdown, NForm, NFormItem, NInput, NInputNumber, NModal, NSelect, NSpace, NSpin,
  NTabPane, NTabs, type DropdownOption, useDialog, useMessage
} from 'naive-ui'
import { ref, onMounted, onBeforeUnmount, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { categoryPathText, displayTime, priceText } from '@/utils/productDetail'
import { getProductDetail, deleteProduct, reRecognizeProduct } from '@/api/product'
import { listRskuByRspu, createRsku, deleteRsku } from '@/api/rsku'
import { listVariantsByRspu, createVariant } from '@/api/variant'
import { mergeVariants } from '@/api/product'
import { listFactories } from '@/api/factory'
import { listDicts } from '@/api/dict'
import { createRelation, deleteRelation } from '@/api/relation'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import type { ProductDetail, ProductSummary } from '@/types/product'
import { entryActorLabel, hasVerifiedFactoryOwner, sourceLabel } from '@/utils/catalogSource'
import type { DictItem } from '@/types/dict'
import type { Rsku, RskuCreateRequest } from '@/types/rsku'
import type { Factory } from '@/types/factory'
import type { RspuVariant, RspuVariantCreateRequest } from '@/types/variant'
import type { RspuRelationCreateRequest } from '@/types/relation'
import { useRequestAbort } from '@/composables/useRequestAbort'
import { useProductFavorite } from '@/composables/useProductFavorite'
import { useBatchRsku } from '@/composables/useBatchRsku'
import { useProductEdit } from '@/composables/useProductEdit'
import VariantCreateDialog from '@/components/product/VariantCreateDialog.vue'
import BatchRskuDialog from '@/components/product/BatchRskuDialog.vue'
import RskuCreateDialog from '@/components/product/RskuCreateDialog.vue'
import ProductDescription from '@/components/product/ProductDescription.vue'
import '@/styles/productDialogs.css'
import PageContainer from '@/components/PageContainer.vue'
import HoverZoomImage from '@/components/HoverZoomImage.vue'
import ProductPicker from '@/components/ProductPicker.vue'
import StatusPill from '@/components/StatusPill.vue'
import ProductSidePanel from '@/components/product/ProductSidePanel.vue'
import BasicInfoTab from '@/components/product/BasicInfoTab.vue'
import VariantRskuTab from '@/components/product/VariantRskuTab.vue'
import RelationTab from '@/components/product/RelationTab.vue'
import AiInsightTab from '@/components/product/AiInsightTab.vue'
import ProductAiReview from '@/components/product/ProductAiReview.vue'
import SixDimFields from '@/components/product/SixDimFields.vue'
import MergeProductDialog from '@/components/MergeProductDialog.vue'

const route = useRoute()
const signal = useRequestAbort()
const router = useRouter()
const dialog = useDialog()
let confirmation: ReturnType<typeof dialog.warning> | undefined
const message = useMessage()
const userStore = useUserStore()
const rspuId = ref(route.params.rspuId as string)

const canDeleteProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_DELETE))
const canUpdateProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_UPDATE))
const canCreateRsku = computed(() => userStore.hasPermission(PERMISSIONS.RSKU_CREATE))
const canDeleteRsku = computed(() => userStore.hasPermission(PERMISSIONS.RSKU_DELETE))
const canCreateDict = computed(() => userStore.hasPermission(PERMISSIONS.DICT_CREATE))
const isFactoryAdmin = computed(() => userStore.hasRole(ROLES.FACTORY_ADMIN))
const isPlatformStaff = computed(() => userStore.isPlatformStaff)
const factoryCodes = computed(() => userStore.userInfo?.factoryCodes || [])

// 平台运营人员（ADMIN/EDITOR）即使开启全库视图也不应只读
const hasOwnProduct = computed(() =>
  isFactoryAdmin.value && hasVerifiedFactoryOwner(detail.value?.rspu, factoryCodes.value)
)
const isReadOnly = computed(() =>
  userStore.userInfo?.viewFullCatalog === true && !isPlatformStaff.value && !hasOwnProduct.value
)

// 综合数据范围后的可维护判定（用于 RSPU 级写操作）
const canManageProduct = computed(() =>
  isPlatformStaff.value || hasOwnProduct.value
)

// 新增报价按钮：工厂管理员只要有本厂关联即可为本 RSPU 录入首条报价
const canCreateRskuForProduct = computed(() =>
  canCreateRsku.value && !isReadOnly.value && (isPlatformStaff.value || isFactoryAdmin.value)
)

function canManageRsku(row: Rsku): boolean {
  if (isReadOnly.value) return false
  if (isPlatformStaff.value) return true
  return factoryCodes.value.includes(row.factoryCode)
}

/** 行级报价删除权限判定（权限 + 数据范围）。 */
function canDeleteRskuRow(row: Rsku): boolean {
  return canDeleteRsku.value && canManageRsku(row)
}

// 工厂管理员新增报价时，只能选择自己关联的工厂
const selectableFactories = computed(() => {
  if (isFactoryAdmin.value && factoryCodes.value.length > 0) {
    return factories.value.filter(f => factoryCodes.value.includes(f.factoryCode))
  }
  return factories.value
})

const loading = ref(false)
const errorMessage = ref('')
const successMessage = ref('')
const detail = ref<ProductDetail | null>(null)

const {
  isFavorited,
  favoriteLoading,
  favoriteFolders,
  showFavoriteFolderModal,
  selectedFavoriteFolderId,
  refreshFavoriteStatus,
  toggleFavorite,
  confirmAddFavorite
} = useProductFavorite({ rspuId, errorMessage, successMessage, message })

const rskuList = ref<Rsku[]>([])
const rskuLoading = ref(false)
const showRskuModal = ref(false)
const factories = ref<Factory[]>([])
const submittingRsku = ref(false)

const rskuForm = ref<RskuCreateRequest>({
  factoryCode: '',
  variantId: '',
  factorySku: '',
  factoryPrice: 0,
  materialCode: '',
  materialDescription: '',
  leadTimeDays: undefined,
  moq: undefined,
  warrantyYears: undefined,
  shippingFrom: '',
  diffNotes: '',
  quoteConfidence: '',
  productLevel: undefined,
  autoExtendCapability: false
})

const quoteConfidenceOptions = ref<DictItem[]>([])

const variantList = ref<RspuVariant[]>([])

const batch = useBatchRsku({
  variantList,
  detail,
  factories,
  successMessage,
  message,
  errorMessage,
  rspuId,
  loadRskuList
})
const variantOptions = computed(() => {
  const counts = new Map<string, number>()
  for (const v of variantList.value) counts.set(v.displayName, (counts.get(v.displayName) || 0) + 1)
  return variantList.value.map(v => ({
    value: v.variantId,
    label: counts.get(v.displayName) === 1 && v.displayName ? v.displayName : [v.displayName, v.variantId].filter(Boolean).join(' · ')
  }))
})
const variantLoading = ref(false)
const showVariantModal = ref(false)
const submittingVariant = ref(false)

const selectedVariant = computed(() =>
  variantList.value.find(v => v.variantId === rskuForm.value.variantId)
)

const rskuProductLevel = computed(() => {
  return rskuForm.value.productLevel || selectedVariant.value?.productLevel || detail.value?.rspu.productLevel
})

const selectedFactory = computed(() =>
  factories.value.find(f => f.factoryCode === rskuForm.value.factoryCode)
)

const isFactoryCapable = computed(() => {
  const level = rskuProductLevel.value
  if (!level) return true
  const capableLevels = selectedFactory.value?.capableLevels || []
  return capableLevels.includes(level)
})

const variantForm = ref<RspuVariantCreateRequest>({
  displayName: '',
  variantCode: '',
  sizeCode: '',
  dimensions: '',
  colorCode: '',
  materialCode: '',
  materialMix: [],
  referencePriceBand: '',
  productLevel: undefined
})

const sizeOptions = ref<DictItem[]>([])
const colorOptions = ref<DictItem[]>([])
const materialOptions = ref<DictItem[]>([])
const fabricOptions = ref<DictItem[]>([])
const styleOptions = ref<DictItem[]>([])
const gradeOptions = ref<DictItem[]>([])
const currentGrade = computed(() => {
  const rspu = detail.value?.rspu
  return rspu?.categoryCode === 'OF'
    ? gradeOptions.value.find(item => item.dictCode === rspu.positioningLabel)
    : undefined
})
const positioningOptions = computed(() => currentGrade.value
  ? [currentGrade.value, ...styleOptions.value]
  : styleOptions.value)
// 详情接口在没有风格关联时会用主档定位兜底，此时职级不应成为多选风格。
const originalStyles = computed(() => {
  const codes = detail.value?.styleCodes
  const label = detail.value?.rspu.positioningLabel
  const values = codes?.length ? codes : (label ? [label] : [])
  return values.filter(code => code !== currentGrade.value?.dictCode)
})
const sceneOptions = ref<DictItem[]>([])

const productLevelOptions = ref<DictItem[]>([])
const priceBandOptions = ref<DictItem[]>([
  { dictCode: 'low', dictName: '低', sortOrder: 1 },
  { dictCode: 'mid', dictName: '中', sortOrder: 2 },
  { dictCode: 'high', dictName: '高', sortOrder: 3 }
])

const showRelationModal = ref(false)
const submittingRelation = ref(false)
/** 关联产品选品弹窗（ProductPicker 单选） */
const showRelationPicker = ref(false)
/** ProductPicker 选中的关联产品（用于表单回显） */
const relationPickedProduct = ref<ProductSummary | null>(null)
const relationForm = ref<RspuRelationCreateRequest>({
  relatedRspuId: '',
  relationType: 'official',
  reason: '',
  sortOrder: 0
})
const relationTypeOptions = ref<{ label: string; value: string }[]>([
  { label: '官方搭配', value: 'official' },
  { label: 'AI 确认', value: 'ai_verified' },
  { label: '互斥排除', value: 'exclude' }
])

const {
  showEditModal, submittingEdit, editForm, showDictCreateModal, submittingDictCreate, dictCreateForm,
  dictCreateModalTitle, openDictCreateModal, handleCreateDict, openEditModal, handleUpdateProduct
} = useProductEdit({
  detail, rspuId, currentGrade, originalStyles, isPlatformStaff, materialOptions, fabricOptions,
  sceneOptions, successMessage, errorMessage, loadDetail
})

/** 页面标题：商品名称 → 业务编码 → RSPU ID。 */
const pageTitle = computed(() => {
  const r = detail.value?.rspu
  return r?.productName || r?.rspuCode || rspuId.value
})

const sourceName = computed(() => {
  const d = detail.value
  return d && sourceLabel(d.rspu.sourceChannel, d.sourceFactoryName || d.ownerFactoryName || d.rspu.ownerFactoryCode,
    Boolean(d.sourceFactoryName) || d.rspu.ownerVerified)
})

const sourceRows = computed(() => {
  if (!detail.value) return []
  const { rspu: r, entrySource: entry } = detail.value
  const actor = entry && entryActorLabel(entry.actorName, entry.actorUsername, entry.actorKind)
  return [
    { label: '业务编码', value: r.rspuCode, copy: true },
    { label: 'RSPU ID', value: r.rspuId, copy: true },
    { label: '历史外部编码', value: r.externalCode, copy: true },
    { label: '一级品类编码', value: r.categoryCode },
    { label: '二级品类编码', value: r.productTypeCode },
    { label: '主色 HSV', value: r.colorPrimaryHsv?.join(', ') },
    { label: '录入渠道', value: sourceName.value },
    { label: '录入人', value: entry?.actorKind === 'SERVICE_ACCOUNT' ? (actor || '服务账号') + ' · 个人录入人未记录' : entry && (actor || '待核验') },
    { label: '录入时间', value: displayTime(entry?.recordedAt) },
    { label: '导入批次', value: entry?.batchId, copy: true },
    { label: '来源模型', value: r.sourceAgentVersion },
    { label: '创建时间', value: displayTime(r.createdAt) },
    { label: '更新时间', value: displayTime(r.updatedAt) }
  ].filter(row => row.value)
})

async function copyText(value: string) {
  try {
    await navigator.clipboard.writeText(value)
    message.success('已复制')
  } catch {
    message.error('复制失败')
  }
}

/** 全部 RSKU 中的最低出厂价。 */
const minFactoryPrice = computed(() => {
  const prices = rskuList.value
    .map(r => r.factoryPrice)
    .filter((p): p is number => p != null)
  return prices.length ? Math.min(...prices) : undefined
})

function statusText(status: string): string {
  if (status === 'active') return '上架中'
  if (status === 'inactive') return '已下架'
  if (status === 'processing') return '识别中'
  return status || '-'
}

const confidenceTextMap: Record<string, string> = {
  high: '置信度 高',
  mid: '置信度 中',
  low: '置信度 低'
}

function confidenceText(confidence: string): string {
  return confidenceTextMap[confidence] || (confidence ? `置信度 ${confidence}` : '置信度 -')
}

/** 头部「更多操作」下拉：低频/高危操作收敛，主按钮区只留收藏与编辑。 */
const moreActionOptions = computed<DropdownOption[]>(() => {
  const options: DropdownOption[] = []
  if (canUpdateProduct.value && canManageProduct.value && canReRecognize.value && detail.value?.rspu.status === 'processing') {
    options.push({ label: reRecognizeLabel.value, key: 'reRecognize' })
  }
  if (isPlatformStaff.value) {
    options.push({ label: '合并到同款产品', key: 'merge' })
  }
  if (canDeleteProduct.value && canManageProduct.value) {
    options.push({ label: '删除产品', key: 'delete' })
  }
  return options
})

function handleMoreAction(key: string | number) {
  if (key === 'reRecognize') handleReRecognize()
  else if (key === 'merge') showMergeDialog.value = true
  else if (key === 'delete') handleDeleteProduct()
}

function validateRspuId(): boolean {
  if (!rspuId.value?.trim()) {
    errorMessage.value = '缺少产品 ID'
    return false
  }
  return true
}

async function loadDetail() {
  if (!validateRspuId()) return
  loading.value = true
  errorMessage.value = ''
  const id = rspuId.value
  try {
    const result = await getProductDetail(id, { signal })
    if (id === rspuId.value) detail.value = result
  } catch (e) {
    if (id === rspuId.value) errorMessage.value = e instanceof Error ? e.message : '加载产品详情失败'
  } finally {
    if (id === rspuId.value) loading.value = false
  }
}

async function loadRskuList() {
  if (!validateRspuId()) return
  rskuLoading.value = true
  const id = rspuId.value
  try {
    const result = await listRskuByRspu(id, { signal })
    if (id === rspuId.value) rskuList.value = result
  } catch (e) {
    if (id === rspuId.value) errorMessage.value = e instanceof Error ? e.message : '加载报价失败'
  } finally {
    if (id === rspuId.value) rskuLoading.value = false
  }
}

// ---- 变体归并（归类工作台配套） ----
const showVariantMergeModal = ref(false)
const variantMergeLoading = ref(false)
const variantMergeSource = ref<RspuVariant | null>(null)
const variantMergeTargetId = ref<string | null>(null)
const variantMergeTargetOptions = computed(() =>
  variantList.value
    .filter(v => v.variantId !== variantMergeSource.value?.variantId && v.status === 'active')
    .map(v => ({ label: v.displayName || v.variantId, value: v.variantId }))
)

function openVariantMergeModal(row: RspuVariant) {
  variantMergeSource.value = row
  variantMergeTargetId.value = null
  showVariantMergeModal.value = true
}

async function confirmVariantMerge() {
  if (!variantMergeSource.value || !variantMergeTargetId.value) {
    message.warning('请选择目标变体')
    return
  }
  variantMergeLoading.value = true
  try {
    const result = await mergeVariants(rspuId.value, {
      sourceVariantId: variantMergeSource.value.variantId,
      targetVariantId: variantMergeTargetId.value
    })
    message.success(`变体归并完成：迁移报价 ${result.migratedRskuCount} 条、图片 ${result.movedImageCount} 张`)
    showVariantMergeModal.value = false
    await loadVariants()
    await loadRskuList()
    await loadDetail()
  } catch (e) {
    // 同厂同配置报价冲突等由后端阻断并返回明细，原样展示给用户
    message.error(e instanceof Error ? e.message : '变体归并失败')
  } finally {
    variantMergeLoading.value = false
  }
}

async function loadVariants() {
  if (!validateRspuId()) return
  variantLoading.value = true
  const id = rspuId.value
  try {
    const result = await listVariantsByRspu(id, { signal })
    if (id === rspuId.value) variantList.value = result
  } catch (e) {
    if (id === rspuId.value) errorMessage.value = e instanceof Error ? e.message : '加载变体失败'
  } finally {
    if (id === rspuId.value) variantLoading.value = false
  }
}

async function loadFactories() {
  try {
    factories.value = await listFactories({ signal })
  } catch (e) {
    console.error('加载工厂列表失败', e)
  }
}

async function loadDicts() {
  try {
    const [quoteConfidence, sizes, colors, materials, fabrics, styles, grades, scenes, levels] =
      await Promise.all([
        listDicts('quote_confidence', { signal }),
        listDicts('size', { signal }),
        listDicts('color', { signal }),
        listDicts('material', { signal }),
        listDicts('fabric', { signal }),
        listDicts('style', { signal }),
        listDicts('grade', { signal }),
        listDicts('scene', { signal }),
        listDicts('factory_level', { signal })
      ])
    quoteConfidenceOptions.value = quoteConfidence
    sizeOptions.value = sizes
    colorOptions.value = colors
    materialOptions.value = materials
    fabricOptions.value = fabrics
    styleOptions.value = styles
    gradeOptions.value = grades
    sceneOptions.value = scenes
    productLevelOptions.value = levels
  } catch (e) {
    console.error('加载字典失败', e)
  }
}

/** 支持用主图发起识别或重试，任务状态独立于商品销售状态。 */
const canReRecognize = computed(() => {
  const rspu = detail.value?.rspu
  if (!rspu) return false
  const hasPrimaryImage = (detail.value?.images ?? []).some(img => img.primary)
  return ['processing', 'active', 'inactive'].includes(rspu.status) && hasPrimaryImage
})
/** 按钮文案：从未识别的产品显示「AI 识别」，其余为「重新识别」。 */
const reRecognizeLabel = computed(() => {
  const rspu = detail.value?.rspu
  return rspu && rspu.status !== 'processing' && !rspu.sourceAgentVersion
    ? 'AI 识别'
    : '重新识别'
})
const reRecognizing = ref(false)

async function handleReRecognize() {
  reRecognizing.value = true
  errorMessage.value = ''
  successMessage.value = ''
  try {
    const result = await reRecognizeProduct(rspuId.value)
    successMessage.value = result.message || '重新识别任务已创建，正在后台识别中'
    await loadDetail()
  } catch (e) {
    successMessage.value = ''
    errorMessage.value = e instanceof Error ? e.message : '重新识别失败'
  } finally {
    reRecognizing.value = false
  }
}

/** 同款合并向导（M4）：合并成功后副本已软删，跳转到目标产品详情。 */
const showMergeDialog = ref(false)

function handleMerged(targetRspuId: string) {
  router.replace({ name: 'ProductDetail', params: { rspuId: targetRspuId } })
}

function openRskuModal(variantId?: string) {
  const factories = selectableFactories.value
  rskuForm.value = {
    factoryCode: factories.length === 1 ? factories[0].factoryCode : '',
    variantId: variantId || '',
    factorySku: '',
    factoryPrice: 0,
    materialCode: '',
    materialDescription: '',
    leadTimeDays: undefined,
    moq: undefined,
    warrantyYears: undefined,
    shippingFrom: '',
    diffNotes: '',
    quoteConfidence: '',
    productLevel: undefined,
    autoExtendCapability: false
  }
  showRskuModal.value = true
}

async function handleCreateRsku() {
  if (!rskuForm.value.factoryCode || !rskuForm.value.variantId || !rskuForm.value.factoryPrice || rskuForm.value.factoryPrice <= 0) {
    successMessage.value = ''
    message.error('请选择工厂、变体并填写有效的出厂价')
    return
  }

  const level = rskuProductLevel.value
  if (!level) {
    successMessage.value = ''
    message.error('请先为产品或变体设置产品等级')
    return
  }

  if (rskuForm.value.factorySku && rskuForm.value.factorySku.length > 64) {
    successMessage.value = ''
    message.error('工厂SKU 长度不能超过 64 个字符')
    return
  }

  submittingRsku.value = true
  errorMessage.value = ''
  successMessage.value = ''

  try {
    await createRsku(rspuId.value, rskuForm.value)
    successMessage.value = '报价添加成功'
    showRskuModal.value = false
    await loadRskuList()
  } catch (e) {
    successMessage.value = ''
    message.error(e instanceof Error ? e.message : '添加报价失败')
  } finally {
    submittingRsku.value = false
  }
}

function openVariantModal() {
  variantForm.value = {
    displayName: '',
    variantCode: '',
    sizeCode: '',
    dimensions: '',
    colorCode: '',
    materialCode: '',
    materialMix: [],
    referencePriceBand: '',
    productLevel: undefined
  }
  showVariantModal.value = true
}

async function handleCreateVariant() {
  if (!variantForm.value.displayName.trim() || !variantForm.value.materialCode) {
    successMessage.value = ''
    message.error('请填写变体显示名称并选择主材质')
    return
  }

  submittingVariant.value = true
  errorMessage.value = ''
  successMessage.value = ''

  try {
    await createVariant(rspuId.value, variantForm.value)
    successMessage.value = '变体添加成功'
    showVariantModal.value = false
    await loadVariants()
  } catch (e) {
    successMessage.value = ''
    message.error(e instanceof Error ? e.message : '添加变体失败')
  } finally {
    submittingVariant.value = false
  }
}

function openRelationModal() {
  relationForm.value = {
    relatedRspuId: '',
    relationType: 'official',
    reason: '',
    sortOrder: 0
  }
  relationPickedProduct.value = null
  showRelationModal.value = true
}

/** ProductPicker 单选确认：回填关联产品 ID 并回显。 */
function handleRelationPicked(products: ProductSummary[]) {
  const picked = products[0]
  if (picked) {
    relationForm.value.relatedRspuId = picked.rspuId
    relationPickedProduct.value = picked
  }
  showRelationPicker.value = false
}

async function handleCreateRelation() {
  if (!relationForm.value.relatedRspuId) {
    message.error('请选择要关联的产品')
    return
  }

  submittingRelation.value = true
  errorMessage.value = ''
  successMessage.value = ''

  try {
    await createRelation(rspuId.value, relationForm.value)
    successMessage.value = '搭配关系添加成功'
    showRelationModal.value = false
    await loadDetail()
  } catch (e) {
    successMessage.value = ''
    message.error(e instanceof Error ? e.message : '添加搭配关系失败')
  } finally {
    submittingRelation.value = false
  }
}

function handleDeleteRelation(relationId: string) {
  const target = detail.value?.officialMatches?.find(item => item.relationId === relationId)
  confirmation = dialog.warning({
    class: 'product-confirm',
    positiveButtonProps: { type: 'error' },
    title: '确认删除搭配关系',
    content: `确定解除「${pageTitle.value}」与「${target?.targetDisplayName || target?.targetRspuId || '所选商品'}」的搭配关系吗？`,
    positiveText: '确认删除',
    negativeText: '取消',
    onPositiveClick: () => {
      errorMessage.value = ''
      successMessage.value = ''
      return deleteRelation(rspuId.value, relationId)
        .then(() => {
          successMessage.value = '搭配关系已删除'
          return loadDetail()
        })
        .catch((e) => {
          errorMessage.value = e instanceof Error ? e.message : '删除搭配关系失败'
        })
    }
  })
}

function handleDeleteProduct() {
  confirmation = dialog.warning({
    class: 'product-confirm',
    positiveButtonProps: { type: 'error' },
    title: '确认删除产品',
    content: `确定要删除产品「${pageTitle.value}」吗？删除后可在数据库中恢复。`,
    positiveText: '确认删除',
    negativeText: '取消',
    onPositiveClick: () => {
      return deleteProduct(rspuId.value)
        .then(() => {
          message.success('产品已删除')
          if (!signal.aborted) router.push('/products')
        })
        .catch((e) => {
          errorMessage.value = e instanceof Error ? e.message : '删除产品失败'
        })
    }
  })
}

function handleDeleteRsku(row: Rsku) {
  confirmation = dialog.warning({
    class: 'product-confirm',
    positiveButtonProps: { type: 'error' },
    title: '确认删除报价',
    content: `确定要删除「${row.factoryName || row.factoryCode}」的报价 ${row.rskuCode || row.rskuId} 吗？删除后可在数据库中恢复。`,
    positiveText: '确认删除',
    negativeText: '取消',
    onPositiveClick: () => {
      return deleteRsku(row.rskuId)
        .then(() => {
          successMessage.value = '报价已删除'
          return loadRskuList()
        })
        .catch((e) => {
          errorMessage.value = e instanceof Error ? e.message : '删除报价失败'
        })
    }
  })
}

onMounted(() => {
  loadDetail()
  loadRskuList()
  loadVariants()
  loadFactories()
  loadDicts()
  refreshFavoriteStatus()
})

// 确认框由全局 DialogProvider 托管，需要随当前商品一起关闭。
onBeforeUnmount(() => confirmation?.destroy())
</script>

<template>
  <PageContainer class="product-detail">
    <header class="toolbar">
      <nav>
        <n-button text @click="router.push('/products')">← 返回列表</n-button>
        <span v-if="detail">{{ categoryPathText(detail.rspu.categoryPath) || detail.rspu.categoryCode }}</span>
      </nav>
      <n-space v-if="detail">
        <n-button :type="isFavorited ? 'error' : 'default'" :loading="favoriteLoading" @click="toggleFavorite">
          {{ isFavorited ? '♥ 已收藏' : '♡ 收藏' }}
        </n-button>
        <n-button v-if="canUpdateProduct && canManageProduct" @click="router.push({ name: 'SingleEntry', query: { target: rspuId, factory: isFactoryAdmin ? detail.rspu.ownerFactoryCode : undefined } })">
          统一编辑
        </n-button>
        <n-button v-if="canUpdateProduct && canManageProduct" type="primary" @click="openEditModal">
          编辑元数据
        </n-button>
        <n-dropdown v-if="moreActionOptions.length" trigger="click" :options="moreActionOptions" @select="handleMoreAction">
          <n-button :loading="reRecognizing">更多操作 ▾</n-button>
        </n-dropdown>
      </n-space>
    </header>
    <n-alert v-if="errorMessage" type="error">{{ errorMessage }}</n-alert>
    <n-alert v-if="successMessage" type="success">{{ successMessage }}</n-alert>
    <n-alert v-if="isReadOnly" type="info">当前为全库只读视图，仅支持查看商品详情。</n-alert>
    <n-spin :show="loading">
      <template v-if="detail">
        <article class="profile">
          <div class="hero">
            <ProductSidePanel :detail="detail" :variants="variantList" />
            <section class="summary">
              <div class="name-row">
                <h1>{{ pageTitle }}</h1>
                <StatusPill :value="statusText(detail.rspu.status)" />
                <span v-if="detail.rspu.productLevel" class="level">
                  {{ detail.rspu.productLevel }} 级
                </span>
              </div>
              <div class="subtitle">
                <button v-if="detail.rspu.rspuCode" type="button" title="复制业务编码" @click="copyText(detail.rspu.rspuCode)">
                  {{ detail.rspu.rspuCode }}
                  <svg width="14" height="14" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true">
                    <rect x="6" y="6" width="11" height="11" rx="2" /><path d="M3 13V4q0-2 2-2h8" />
                  </svg>
                </button>
                <span v-else>业务编码未发放</span>
                <span>{{ sourceName }}</span>
                <span v-if="detail.rspu.aestheticsConfidence">{{ confidenceText(detail.rspu.aestheticsConfidence) }}</span>
              </div>
              <div class="metrics">
                <div><span>销售价</span><strong>{{ priceText(detail.rspu.retailPrice) }}</strong></div>
                <div><span>最低出厂价</span><strong>{{ priceText(minFactoryPrice) }}</strong></div>
                <div><span>变体</span><strong>{{ variantLoading ? '—' : variantList.length }}</strong></div>
                <div><span>工厂报价</span><strong>{{ rskuLoading ? '—' : rskuList.length }}</strong></div>
              </div>
              <BasicInfoTab
                :key="rspuId" :detail="detail"
                :can-edit="canUpdateProduct && canManageProduct && detail.rspu.status !== 'processing'" @saved="loadDetail"
                :style-options="positioningOptions" :material-options="materialOptions"
                :fabric-options="fabricOptions" :scene-options="sceneOptions"
                :color-options="colorOptions" :price-band-options="priceBandOptions"
              />
              <ProductAiReview
                v-if="canUpdateProduct && canManageProduct && detail.rspu.status !== 'processing'"
                :key="rspuId" :ids="[rspuId]" compact :updated="detail.rspu.updatedAt" @saved="loadDetail"
              />
            </section>
          </div>
          <ProductDescription :detail="detail" :variants="variantList" />
        </article>
        <n-tabs :key="rspuId" class="workspace" type="line" animated>
          <n-tab-pane name="supply" tab="变体与报价" display-directive="show:lazy">
            <VariantRskuTab
              :bindings="detail.imageBindings"
              :bundle-parts="detail.bundleParts"
              :size-options="sizeOptions" :material-options="materialOptions" :color-options="colorOptions"
              :confidence-options="quoteConfidenceOptions"
              :variant-list="variantList"
              :product-sale-price="detail.rspu.derivedPricing ? null : detail.rspu.retailPrice"
              :variant-loading="variantLoading"
              :rsku-list="rskuList"
              :rsku-loading="rskuLoading"
              :can-create-variant="canUpdateProduct && canManageProduct"
              :can-create-rsku="canCreateRskuForProduct"
              :can-delete-rsku-row="canDeleteRskuRow"
              @create-variant="openVariantModal"
              @create-rsku="openRskuModal"
              @batch-create-rsku="batch.openBatchRskuModal"
              @delete-rsku="handleDeleteRsku"
              @open-rsku="(row: Rsku) => router.push(`/products/${rspuId}/rsku/${row.rskuId}`)"
              @merge-variant="openVariantMergeModal"
            />
          </n-tab-pane>
          <n-tab-pane name="relations" tab="搭配关系">
            <RelationTab
              :official-matches="detail.officialMatches || []"
              :matched-by="detail.matchedBy || []"
              :can-add-relation="canUpdateProduct && canManageProduct"
              :can-delete-relation="canUpdateProduct && canManageProduct"
              @add-relation="openRelationModal"
              @delete-relation="handleDeleteRelation"
              @open-product="(id: string) => router.push(`/products/${id}`)"
            />
          </n-tab-pane>
          <n-tab-pane v-if="isPlatformStaff" name="ai" tab="AI 识别">
            <AiInsightTab :style-matches="detail.styleMatches || []" :recognitions="detail.recognitions || []" />
          </n-tab-pane>
          <n-tab-pane name="origin" tab="编码与来源">
            <dl class="origin">
              <div v-for="item in sourceRows" :key="item.label">
                <dt>{{ item.label }}</dt>
                <dd>
                  {{ item.value }}
                  <n-button v-if="item.copy && item.value" text size="tiny" @click="copyText(item.value)">复制</n-button>
                </dd>
              </div>
            </dl>
          </n-tab-pane>
        </n-tabs>
      </template>
    </n-spin>

    <RskuCreateDialog
      v-model:show-rsku-modal="showRskuModal"
      v-model:rsku-form="rskuForm"
      :selectable-factories="selectableFactories"
      :variant-options="variantOptions"
      :product-level-options="productLevelOptions"
      :material-options="materialOptions"
      :quote-confidence-options="quoteConfidenceOptions"
      :submitting-rsku="submittingRsku"
      :rsku-product-level="rskuProductLevel"
      :is-factory-capable="isFactoryCapable"
      :selected-factory="selectedFactory"
      :handle-create-rsku="handleCreateRsku"
    />

    <BatchRskuDialog
      :selectable-factories="selectableFactories"
      :variant-options="variantOptions"
      :product-level-options="productLevelOptions"
      :material-options="materialOptions"
      :quote-confidence-options="quoteConfidenceOptions"
      :variant-list="variantList"
      :batch="batch"
    />

    <VariantCreateDialog
      v-model:show-variant-modal="showVariantModal"
      v-model:variant-form="variantForm"
      :submitting-variant="submittingVariant"
      :handle-create-variant="handleCreateVariant"
      :size-options="sizeOptions"
      :color-options="colorOptions"
      :material-options="materialOptions"
      :price-band-options="priceBandOptions"
      :product-level-options="productLevelOptions"
    />

    <n-modal
      v-model:show="showEditModal"
      title="编辑产品元数据"
      preset="card"
      class="product-dialog product-dialog--wide"
    >
      <n-form label-placement="top" class="product-form">
        <n-form-item label="商品名称">
          <n-input v-model:value="editForm.productName" placeholder="如：兰卡三人位沙发" maxlength="256" />
        </n-form-item>
        <n-form-item label="风格/定位" :required="!currentGrade">
          <n-select
            v-model:value="editForm.styleCodes"
            :options="styleOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            :placeholder="currentGrade ? '保留职级 · ' + currentGrade.dictName : '选择风格（可多选，第一个为主风格）'"
            multiple
          />
          <template v-if="currentGrade" #feedback>变更风格会以首选风格替换当前职级（{{ currentGrade.dictName }}），已发编码保留。</template>
        </n-form-item>
        <h3 class="form-heading">品类与六维特征</h3>
        <p class="span-all category-context">所属品类 · {{ categoryPathText(detail?.rspu.categoryPath) || detail?.rspu.categoryCode }}</p>
        <div class="span-all">
          <SixDimFields
            :category-code="detail?.rspu.categoryCode"
            v-model:product-type-code="editForm.productTypeCode"
            v-model="editForm.sixDimTagsEdit"
            :disabled="submittingEdit"
            with-product-type
          />
        </div>
        <h3 class="form-heading">外观与应用</h3>
        <n-form-item label="主色名">
          <n-input v-model:value="editForm.colorPrimaryName" placeholder="如：原木色" />
        </n-form-item>
        <n-form-item label="材质标签">
          <div class="dict-select">
            <n-select
              v-model:value="editForm.materialTags"
              :options="materialOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
              placeholder="选择材质"
              multiple
              filterable
            />
            <n-button v-if="canCreateDict && !isReadOnly" text size="small" @click="openDictCreateModal('material')">
              + 新增材质
            </n-button>
          </div>
        </n-form-item>
        <n-form-item label="面料标签">
          <div class="dict-select">
            <n-select
              v-model:value="editForm.fabricTags"
              :options="fabricOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
              placeholder="选择面料"
              multiple
              filterable
            />
            <n-button v-if="canCreateDict && !isReadOnly" text size="small" @click="openDictCreateModal('fabric')">
              + 新增面料
            </n-button>
          </div>
        </n-form-item>
        <n-form-item label="场景标签">
          <div class="dict-select">
            <n-select
              v-model:value="editForm.sceneTags"
              :options="sceneOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
              placeholder="选择场景"
              multiple
              filterable
            />
            <n-button v-if="canCreateDict && !isReadOnly" text size="small" @click="openDictCreateModal('scene')">
              + 新增场景
            </n-button>
          </div>
        </n-form-item>
        <h3 class="form-heading">价格与质保</h3>
        <n-form-item label="参考价格带">
          <n-select
            v-model:value="editForm.referencePriceBand"
            :options="priceBandOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择价格带"
            clearable
          />
        </n-form-item>
        <n-form-item v-if="isPlatformStaff" label="销售价">
          <span v-if="detail?.rspu.derivedPricing">按含税出厂价和系统倍率计算</span>
          <n-input-number
            v-else
            v-model:value="editForm.retailPrice"
            :min="0.01"
            :precision="2"
            placeholder="零售参考价（官网对外展示）"
            style="width: 100%;"
            clearable
          />
        </n-form-item>
        <n-form-item label="产品等级">
          <n-select
            v-model:value="editForm.productLevel"
            :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择产品等级"
            clearable
          />
        </n-form-item>
        <n-form-item label="保修年限">
          <n-input-number v-model:value="editForm.warrantyYears" :min="0" placeholder="保修年限" />
        </n-form-item>
        <h3 class="form-heading">产品说明与规格</h3>
        <n-form-item class="span-all" label="产品描述">
          <n-input
            v-model:value="editForm.description"
            type="textarea"
            placeholder="如材质解析、配置说明等，支持多行文本"
            :autosize="{ minRows: 3, maxRows: 8 }"
          />
        </n-form-item>
        <n-form-item class="span-all" label="关键规格（JSON）">
          <n-input
            v-model:value="editForm.keySpecsJson"
            type="textarea"
            placeholder="{&quot;width&quot;:&quot;80cm&quot;,&quot;depth&quot;:&quot;80cm&quot;}"
          />
        </n-form-item>
      </n-form>

      <template #footer>
        <n-space justify="end">
          <n-button @click="showEditModal = false">取消</n-button>
          <n-button type="primary" :loading="submittingEdit" @click="handleUpdateProduct">
            保存
          </n-button>
        </n-space>
      </template>
    </n-modal>

    <n-modal
      v-model:show="showDictCreateModal"
      :title="dictCreateModalTitle"
      preset="card"
      class="product-dialog product-dialog--small"
    >
      <n-form label-placement="top" class="product-form">
        <n-form-item label="编码" required>
          <n-input
            v-model:value="dictCreateForm.dictCode"
            placeholder="如 VELVET，仅支持字母和数字"
            :disabled="submittingDictCreate"
          />
        </n-form-item>
        <n-form-item label="名称" required>
          <n-input
            v-model:value="dictCreateForm.dictName"
            placeholder="如 天鹅绒"
            :disabled="submittingDictCreate"
          />
        </n-form-item>
        <n-form-item label="英文名称">
          <n-input
            v-model:value="dictCreateForm.dictNameEn"
            placeholder="如 Velvet"
            :disabled="submittingDictCreate"
          />
        </n-form-item>
      </n-form>

      <template #footer>
        <n-space justify="end">
          <n-button @click="showDictCreateModal = false">取消</n-button>
          <n-button type="primary" :loading="submittingDictCreate" @click="handleCreateDict">
            创建
          </n-button>
        </n-space>
      </template>
    </n-modal>

    <n-modal
      v-model:show="showRelationModal"
      title="添加搭配关系"
      preset="card"
      class="product-dialog product-dialog--small"
    >
      <n-form label-placement="top" class="product-form">
        <n-form-item label="关联产品" required>
          <div class="relation-choice">
            <template v-if="relationPickedProduct">
              <HoverZoomImage
                :src="relationPickedProduct.primaryImageUrl"
                :width="40"
                :height="40"
                object-fit="contain"
              />
              <span>{{ relationPickedProduct.productName || categoryPathText(relationPickedProduct.categoryPath) }}（{{ relationPickedProduct.rspuId }}）</span>
            </template>
            <span v-else style="color: #999;">未选择</span>
            <n-button size="small" @click="showRelationPicker = true">
              {{ relationPickedProduct ? '重新选择' : '选择产品' }}
            </n-button>
          </div>
        </n-form-item>

        <n-form-item label="关系类型">
          <n-select
            v-model:value="relationForm.relationType"
            :options="relationTypeOptions"
          />
        </n-form-item>

        <n-form-item label="搭配说明">
          <n-input
            v-model:value="relationForm.reason"
            type="textarea"
            placeholder="如：同厂配套床垫，木色一致"
          />
        </n-form-item>

        <n-form-item label="排序">
          <n-input-number v-model:value="relationForm.sortOrder" :min="0" placeholder="越小越靠前" />
        </n-form-item>
      </n-form>

      <template #footer>
        <n-space justify="end">
          <n-button @click="showRelationModal = false">取消</n-button>
          <n-button type="primary" :loading="submittingRelation" @click="handleCreateRelation">
            添加
          </n-button>
        </n-space>
      </template>
    </n-modal>

    <!-- 关联产品选品弹窗（ProductPicker 单选，排除当前产品自身） -->
    <n-modal
      v-model:show="showRelationPicker"
      title="选择关联产品"
      preset="card"
      class="product-dialog product-dialog--picker"
    >
      <ProductPicker
        v-if="showRelationPicker"
        initial-view="card"
        :multiple="false"
        :disabled-ids="[rspuId]"
        @confirm="handleRelationPicked"
        @cancel="showRelationPicker = false"
      />
    </n-modal>

    <!-- 收藏文件夹选择弹窗 -->
    <n-modal
      v-model:show="showFavoriteFolderModal"
      preset="card"
      title="选择收藏文件夹"
      class="product-dialog product-dialog--small"
    >
      <p style="margin-bottom: 12px; color: var(--rsdp-text-secondary);">
        选择要放入的文件夹，不选则归入「未归类」。
      </p>
      <n-select
        v-model:value="selectedFavoriteFolderId"
        :options="favoriteFolders.map(f => ({ label: f.folderName, value: f.folderId }))"
        clearable
        placeholder="选择文件夹（可选）"
      />
      <template #footer>
        <n-space justify="end">
          <n-button @click="showFavoriteFolderModal = false">取消</n-button>
          <n-button type="primary" :loading="favoriteLoading" @click="confirmAddFavorite">确认收藏</n-button>
        </n-space>
      </template>
    </n-modal>

    <!-- 变体归并弹窗（归类工作台配套：同产品下语义重复变体收口） -->
    <n-modal
      v-model:show="showVariantMergeModal"
      preset="card"
      title="归并变体"
      class="product-dialog product-dialog--small"
    >
      <p style="margin-bottom: 12px; color: var(--rsdp-text-secondary);">
        将「{{ variantMergeSource?.displayName || variantMergeSource?.variantId }}」的报价与图片并入目标变体，
        源变体随后进入回收站。如果同厂同配置的报价冲突，系统会阻止归并并列出冲突。
      </p>
      <n-select
        v-model:value="variantMergeTargetId"
        :options="variantMergeTargetOptions"
        placeholder="选择目标变体（保留方）"
      />
      <template #footer>
        <n-space justify="end">
          <n-button @click="showVariantMergeModal = false">取消</n-button>
          <n-button type="primary" :loading="variantMergeLoading" @click="confirmVariantMerge">确认归并</n-button>
        </n-space>
      </template>
    </n-modal>

    <!-- 同款合并向导（M4，仅平台员工可见入口） -->
    <MergeProductDialog
      v-model:show="showMergeDialog"
      :source-rspu-id="rspuId"
      :source-label="detail?.rspu.productName || detail?.rspu.rspuCode || rspuId"
      @merged="handleMerged"
    />
  </PageContainer>
</template>

<style scoped src="../styles/views/ProductDetailView.css"></style>
