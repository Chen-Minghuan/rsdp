<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { useRoute, useRouter, onBeforeRouteUpdate } from 'vue-router'
import {
  NAlert,
  NButton,
  NCard,
  NCheckbox,
  NDivider,
  NDropdown,
  NForm,
  NFormItem,
  NInput,
  NInputNumber,
  NModal,
  NSelect,
  NSpace,
  NSpin,
  NTag,
  useDialog,
  useMessage,
  type DropdownOption
} from 'naive-ui'
import PageContainer from '@/components/PageContainer.vue'
import HoverZoomImage from '@/components/HoverZoomImage.vue'
import ProductPicker from '@/components/ProductPicker.vue'
import DimsEditor from '@/components/DimsEditor.vue'
import StatusPill from '@/components/StatusPill.vue'
import ProductSidePanel from '@/components/product/ProductSidePanel.vue'
import BasicInfoTab from '@/components/product/BasicInfoTab.vue'
import VariantRskuTab from '@/components/product/VariantRskuTab.vue'
import OfficeDisplayPrices from '@/components/product/OfficeDisplayPrices.vue'
import RelationTab from '@/components/product/RelationTab.vue'
import AiInsightTab from '@/components/product/AiInsightTab.vue'
import { getProductDetail, updateProduct, patchProductSixDimTag, deleteProduct, reRecognizeProduct } from '@/api/product'
import { addFavorite, checkFavorites, listFavoriteFolders } from '@/api/favorite'
import { listRskuByRspu, createRsku, deleteRsku, batchCreateRskus } from '@/api/rsku'
import { listVariantsByRspu, createVariant } from '@/api/variant'
import { mergeVariants } from '@/api/product'
import { listFactories } from '@/api/factory'
import { listDicts, createDict } from '@/api/dict'
import { createRelation, deleteRelation } from '@/api/relation'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import { getSixDimSchema } from '@/utils/sixDimLabels'
import type { ProductDetail, ProductSummary, ProductUpdateRequest } from '@/types/product'
import { entryActorLabel, hasVerifiedFactoryOwner, sourceLabel } from '@/utils/catalogSource'
import type { DictItem } from '@/types/dict'
import type { Rsku, RskuBatchCreateRequest, RskuBatchCreateResult, RskuBatchFactoryQuote, RskuCreateRequest } from '@/types/rsku'
import type { Factory } from '@/types/factory'
import type { RspuVariant, RspuVariantCreateRequest } from '@/types/variant'
import type { RspuRelationCreateRequest } from '@/types/relation'
import type { FavoriteFolder } from '@/types/favorite'
import { useRequestAbort } from '@/composables/useRequestAbort'
import MergeProductDialog from '@/components/MergeProductDialog.vue'

const route = useRoute()
const signal = useRequestAbort()
const router = useRouter()
const dialog = useDialog()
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

/** 当前产品的收藏状态。 */
const isFavorited = ref(false)
const favoriteLoading = ref(false)
const favoriteFolders = ref<FavoriteFolder[]>([])
const showFavoriteFolderModal = ref(false)
const selectedFavoriteFolderId = ref<string | null>(null)

async function refreshFavoriteStatus() {
  try {
    const ids = await checkFavorites([rspuId.value])
    isFavorited.value = ids.includes(rspuId.value)
  } catch (e) {
    console.error('加载收藏状态失败', e)
  }
}

async function loadFavoriteFolders() {
  try {
    favoriteFolders.value = await listFavoriteFolders()
  } catch (e) {
    console.error('加载收藏文件夹失败', e)
  }
}

async function toggleFavorite() {
  if (favoriteLoading.value) return
  errorMessage.value = ''
  successMessage.value = ''

  if (isFavorited.value) {
    message.warning('该产品已在收藏中')
    return
  }

  await loadFavoriteFolders()
  if (favoriteFolders.value.length > 0) {
    selectedFavoriteFolderId.value = null
    showFavoriteFolderModal.value = true
    return
  }

  favoriteLoading.value = true
  try {
    const result = await addFavorite({ rspuId: rspuId.value })
    isFavorited.value = true
    message.success(`已收藏（${result.favoriteId}）`)
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '收藏操作失败'
  } finally {
    favoriteLoading.value = false
  }
}

async function confirmAddFavorite() {
  favoriteLoading.value = true
  try {
    const result = await addFavorite({
      rspuId: rspuId.value,
      folderId: selectedFavoriteFolderId.value || undefined
    })
    isFavorited.value = true
    showFavoriteFolderModal.value = false
    message.success(`已收藏（${result.favoriteId}）`)
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '收藏操作失败'
  } finally {
    favoriteLoading.value = false
  }
}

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

const showBatchRskuModal = ref(false)
const submittingBatchRsku = ref(false)
const batchRskuForm = ref<RskuBatchCreateRequest>({
  variantIds: [],
  factoryQuotes: [],
  productLevel: undefined,
  autoExtendCapability: false
})
const batchRskuResult = ref<RskuBatchCreateResult | null>(null)

const BATCH_RSKU_LIMIT = 20

const batchUniformQuote = ref<RskuBatchFactoryQuote>({
  factoryCode: '',
  factorySku: '',
  factoryPrice: 0,
  materialCode: '',
  materialDescription: '',
  leadTimeDays: undefined,
  moq: undefined,
  warrantyYears: undefined,
  shippingFrom: '',
  diffNotes: '',
  quoteConfidence: ''
})

const selectedBatchVariants = computed(() =>
  variantList.value.filter(v => batchRskuForm.value.variantIds.includes(v.variantId))
)

function createQuoteFromUniform(factoryCode: string): RskuBatchFactoryQuote {
  return {
    factoryCode,
    factorySku: batchUniformQuote.value.factorySku,
    factoryPrice: batchUniformQuote.value.factoryPrice,
    materialCode: batchUniformQuote.value.materialCode,
    materialDescription: batchUniformQuote.value.materialDescription,
    leadTimeDays: batchUniformQuote.value.leadTimeDays,
    moq: batchUniformQuote.value.moq,
    warrantyYears: batchUniformQuote.value.warrantyYears,
    shippingFrom: batchUniformQuote.value.shippingFrom,
    diffNotes: batchUniformQuote.value.diffNotes,
    quoteConfidence: batchUniformQuote.value.quoteConfidence
  }
}

const batchFactoryCodes = computed<string[]>({
  get: () => batchRskuForm.value.factoryQuotes.map(q => q.factoryCode),
  set: (codes) => {
    const existing = new Map(batchRskuForm.value.factoryQuotes.map(q => [q.factoryCode, q]))
    batchRskuForm.value.factoryQuotes = codes.map(code =>
      existing.get(code) ?? createQuoteFromUniform(code)
    )
  }
})

function applyUniformToAllFactories() {
  for (const quote of batchRskuForm.value.factoryQuotes) {
    quote.factoryPrice = batchUniformQuote.value.factoryPrice
    quote.materialCode = batchUniformQuote.value.materialCode
    quote.materialDescription = batchUniformQuote.value.materialDescription
    quote.leadTimeDays = batchUniformQuote.value.leadTimeDays
    quote.moq = batchUniformQuote.value.moq
    quote.warrantyYears = batchUniformQuote.value.warrantyYears
    quote.shippingFrom = batchUniformQuote.value.shippingFrom
    quote.diffNotes = batchUniformQuote.value.diffNotes
    quote.quoteConfidence = batchUniformQuote.value.quoteConfidence
    // factorySku 保留各家已填的值，不统一覆盖
  }
}

const batchRskuTotalCount = computed(() =>
  batchRskuForm.value.variantIds.length * batchRskuForm.value.factoryQuotes.length
)

const batchRskuProductLevel = computed(() => {
  if (batchRskuForm.value.productLevel) return batchRskuForm.value.productLevel
  const variants = selectedBatchVariants.value
  const levels = new Set(variants.map(v => v.productLevel).filter(Boolean))
  if (levels.size === 1) return [...levels][0]
  return detail.value?.rspu.productLevel
})

const quoteConfidenceOptions = ref<DictItem[]>([])

const variantList = ref<RspuVariant[]>([])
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
const sceneOptions = ref<DictItem[]>([])

// ---------- 六维标签结构化编辑 ----------
/** 六维维度键（E 维表面材质与材质标签同源，在状态中保留以便保存时不丢失，但不在编辑区展示）。 */
const sixDimEditKeys = ['A', 'B', 'C', 'D', 'E', 'F'] as const
/** 编辑区展示的维度（不含 E，E 由材质标签字段维护）。 */
const sixDimEditDisplayKeys = sixDimEditKeys.filter(k => k !== 'E')
/** 六维字典（一次拉全，按当前产品品类的 parentCode 过滤）。 */
const sixDimDicts = ref<Record<string, DictItem[]>>({ A: [], B: [], C: [], D: [], F: [] })
const editSixDimSchema = computed(() => getSixDimSchema(detail.value?.rspu.categoryCode))

/** 某维度的下拉选项：字典枚举按品类过滤，label 展示中文名、value 为带前缀字典码。 */
function sixDimEditOptions(dimKey: string): { label: string; value: string }[] {
  const category = detail.value?.rspu.categoryCode?.toUpperCase()
  if (!category) return []
  return (sixDimDicts.value[dimKey] || [])
    .filter(d => d.parentCode?.toUpperCase() === category)
    .map(d => ({ label: d.dictName, value: d.dictCode }))
}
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

interface ProductEditForm extends ProductUpdateRequest {
  /** 六维标签编辑态（维度键 → 字典码或自由文本，null 表示未设置） */
  sixDimTagsEdit?: Record<string, string | null>
  keySpecsJson?: string
}

const showEditModal = ref(false)
const submittingEdit = ref(false)
const editForm = ref<ProductEditForm>({})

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

/** 页面标题：商品名称 → 业务编码 → RSPU ID。 */
const pageTitle = computed(() => {
  const r = detail.value?.rspu
  return r?.productName || r?.rspuCode || rspuId.value
})

function resolveStyleName(code: string) {
  return styleOptions.value.find(s => s.dictCode === code)?.dictName || code
}

/** 副标题：品类路径 · 主风格 · 创建时间。 */
const pageSubtitle = computed(() => {
  const r = detail.value?.rspu
  if (!r) return ''
  const parts = [r.categoryPath, resolveStyleName(r.positioningLabel), `创建于 ${r.createdAt || '-'}`]
  return parts.filter(Boolean).join(' · ')
})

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
  if (canUpdateProduct.value && canManageProduct.value && canReRecognize.value) {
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
  try {
    detail.value = await getProductDetail(rspuId.value, { signal })
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载产品详情失败'
  } finally {
    loading.value = false
  }
}

async function loadRskuList() {
  if (!validateRspuId()) return
  rskuLoading.value = true
  try {
    rskuList.value = await listRskuByRspu(rspuId.value, { signal })
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载报价失败'
  } finally {
    rskuLoading.value = false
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
  try {
    variantList.value = await listVariantsByRspu(rspuId.value, { signal })
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载变体失败'
  } finally {
    variantLoading.value = false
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
    const [quoteConfidence, sizes, colors, materials, fabrics, styles, scenes, levels, dimA, dimB, dimC, dimD, dimF] =
      await Promise.all([
        listDicts('quote_confidence', { signal }),
        listDicts('size', { signal }),
        listDicts('color', { signal }),
        listDicts('material', { signal }),
        listDicts('fabric', { signal }),
        listDicts('style', { signal }),
        listDicts('scene', { signal }),
        listDicts('factory_level', { signal }),
        listDicts('six_dim_A', { signal }),
        listDicts('six_dim_B', { signal }),
        listDicts('six_dim_C', { signal }),
        listDicts('six_dim_D', { signal }),
        listDicts('six_dim_F', { signal })
      ])
    quoteConfidenceOptions.value = quoteConfidence
    sizeOptions.value = sizes
    colorOptions.value = colors
    materialOptions.value = materials
    fabricOptions.value = fabrics
    styleOptions.value = styles
    sceneOptions.value = scenes
    productLevelOptions.value = levels
    sixDimDicts.value = { A: dimA, B: dimB, C: dimC, D: dimD, F: dimF }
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

function openDictCreateModal(type: 'material' | 'fabric' | 'scene') {
  dictCreateType.value = type
  dictCreateForm.value = { dictCode: '', dictName: '', dictNameEn: '' }
  showDictCreateModal.value = true
}

async function handleCreateDict() {
  const code = dictCreateForm.value.dictCode.trim()
  const name = dictCreateForm.value.dictName.trim()
  if (!code) {
    errorMessage.value = '请输入字典编码'
    return
  }
  if (!name) {
    errorMessage.value = '请输入字典名称'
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

    const dictTypeLabel = dictCreateType.value === 'material' ? '材质' : dictCreateType.value === 'fabric' ? '面料' : '场景'
    successMessage.value = `已新增${dictTypeLabel}标签：${name}`
    showDictCreateModal.value = false
  } catch (e) {
    successMessage.value = ''
    errorMessage.value = e instanceof Error ? e.message : '创建标签失败'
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
    styleCodes: detail.value.styleCodes?.length
      ? [...detail.value.styleCodes]
      : (r.positioningLabel ? [r.positioningLabel] : []),
    colorPrimaryName: r.colorPrimaryName,
    colorPrimaryHsv: Array.isArray(r.colorPrimaryHsv) ? [...r.colorPrimaryHsv] : [],
    materialTags: Array.isArray(r.materialTags) ? [...r.materialTags] : [],
    fabricTags: Array.isArray(r.fabricTags) ? [...r.fabricTags] : [],
    sceneTags: Array.isArray(r.sceneTags) ? [...r.sceneTags] : [],
    referencePriceBand: r.referencePriceBand,
    retailPrice: r.retailPrice,
    productLevel: r.productLevel,
    warrantyYears: r.warrantyYears,
    sixDimTagsEdit: Object.fromEntries(sixDimEditKeys.map(k => [k, r.sixDimTags?.[k] ?? null])),
    keySpecsJson: r.keySpecs ? JSON.stringify(r.keySpecs, null, 2) : '{}'
  }
  showEditModal.value = true
}

async function handleUpdateProduct() {
  if (!editForm.value.styleCodes || editForm.value.styleCodes.length === 0) {
    errorMessage.value = '请选择风格/定位标签'
    return
  }

  // 六维标签不再随整对象 PUT 读-改-写：逐维度 diff，变更的维度走单字段 PATCH（串行提交）
  const originalSixDim = detail.value?.rspu.sixDimTags ?? {}
  const sixDimPatches: { dimKey: string; value: string | null }[] = []
  sixDimEditKeys.forEach(k => {
    const raw = editForm.value.sixDimTagsEdit?.[k]
    const next = raw && raw.trim() ? raw.trim() : null
    const prev = originalSixDim[k] ?? null
    if (next !== prev) {
      sixDimPatches.push({ dimKey: k, value: next })
    }
  })
  let keySpecs: Record<string, string> | undefined

  try {
    if (editForm.value.keySpecsJson?.trim()) {
      keySpecs = JSON.parse(editForm.value.keySpecsJson.trim())
    }
  } catch {
    errorMessage.value = '关键规格 JSON 格式不正确'
    return
  }

  const request: ProductUpdateRequest = {
    productName: editForm.value.productName,
    description: editForm.value.description,
    positioningLabel: editForm.value.styleCodes[0],
    styleCodes: editForm.value.styleCodes,
    colorPrimaryName: editForm.value.colorPrimaryName,
    colorPrimaryHsv: editForm.value.colorPrimaryHsv,
    materialTags: editForm.value.materialTags,
    fabricTags: editForm.value.fabricTags,
    sceneTags: editForm.value.sceneTags,
    referencePriceBand: editForm.value.referencePriceBand,
    retailPrice: editForm.value.retailPrice ?? undefined,
    productLevel: editForm.value.productLevel,
    warrantyYears: editForm.value.warrantyYears,
    keySpecs
  }

  submittingEdit.value = true
  errorMessage.value = ''
  successMessage.value = ''

  try {
    await updateProduct(rspuId.value, request)
    // 六维变更串行 PATCH（避免并发写同一 JSONB 列）
    for (const patch of sixDimPatches) {
      await patchProductSixDimTag(rspuId.value, patch.dimKey, patch.value)
    }
    successMessage.value = '产品元数据已更新'
    showEditModal.value = false
    await loadDetail()
  } catch (e) {
    successMessage.value = ''
    errorMessage.value = e instanceof Error ? e.message : '更新失败'
  } finally {
    submittingEdit.value = false
  }
}

function openRskuModal() {
  const factories = selectableFactories.value
  rskuForm.value = {
    factoryCode: factories.length === 1 ? factories[0].factoryCode : '',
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
  }
  showRskuModal.value = true
}

async function handleCreateRsku() {
  if (!rskuForm.value.factoryCode || !rskuForm.value.variantId || !rskuForm.value.factoryPrice || rskuForm.value.factoryPrice <= 0) {
    successMessage.value = ''
    errorMessage.value = '请选择工厂、变体并填写有效的出厂价'
    return
  }

  const level = rskuProductLevel.value
  if (!level) {
    successMessage.value = ''
    errorMessage.value = '请先为产品或变体设置产品等级'
    return
  }

  if (rskuForm.value.factorySku && rskuForm.value.factorySku.length > 64) {
    successMessage.value = ''
    errorMessage.value = '工厂SKU 长度不能超过 64 个字符'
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
    errorMessage.value = e instanceof Error ? e.message : '添加报价失败'
  } finally {
    submittingRsku.value = false
  }
}

function openBatchRskuModal() {
  batchRskuResult.value = null
  batchRskuForm.value = {
    variantIds: variantList.value.length > 0 ? [variantList.value[0].variantId] : [],
    factoryQuotes: [],
    productLevel: undefined,
    autoExtendCapability: false
  }
  batchUniformQuote.value = {
    factoryCode: '',
    factorySku: '',
    factoryPrice: 0,
    materialCode: '',
    materialDescription: '',
    leadTimeDays: undefined,
    moq: undefined,
    warrantyYears: undefined,
    shippingFrom: '',
    diffNotes: '',
    quoteConfidence: ''
  }
  showBatchRskuModal.value = true
}

function getBatchFactoryName(code: string): string {
  const factory = factories.value.find(f => f.factoryCode === code)
  return factory ? `${factory.factoryName} (${code})` : code
}

function getBatchVariantLabel(variantId?: string): string {
  const variant = variantList.value.find(v => v.variantId === variantId)
  return variant ? `${variant.displayName} (${variant.variantId})` : (variantId || '')
}

async function handleBatchCreateRsku() {
  if (batchRskuForm.value.variantIds.length === 0) {
    successMessage.value = ''
    errorMessage.value = '请至少选择一个变体'
    return
  }
  if (batchRskuForm.value.factoryQuotes.length === 0) {
    successMessage.value = ''
    errorMessage.value = '请至少选择一个工厂'
    return
  }
  for (const quote of batchRskuForm.value.factoryQuotes) {
    if (!quote.factoryPrice || quote.factoryPrice <= 0) {
      successMessage.value = ''
      errorMessage.value = `请为 ${getBatchFactoryName(quote.factoryCode)} 填写有效的出厂价`
      return
    }
  }

  const level = batchRskuProductLevel.value
  if (!level) {
    successMessage.value = ''
    errorMessage.value = '请先为产品或变体设置产品等级，或在下方选择产品等级'
    return
  }
  if (batchRskuTotalCount.value > BATCH_RSKU_LIMIT) {
    successMessage.value = ''
    errorMessage.value = `单次最多创建 ${BATCH_RSKU_LIMIT} 条报价，当前组合为 ${batchRskuTotalCount.value} 条，请减少变体或工厂数量`
    return
  }

  submittingBatchRsku.value = true
  errorMessage.value = ''
  successMessage.value = ''
  batchRskuResult.value = null

  try {
    const result = await batchCreateRskus(rspuId.value, batchRskuForm.value)
    batchRskuResult.value = result
    if (result.failedCount === 0) {
      successMessage.value = `成功创建 ${result.successCount} 条报价`
      showBatchRskuModal.value = false
    } else if (result.successCount === 0) {
      errorMessage.value = '所有报价创建失败，请查看失败明细'
    } else {
      successMessage.value = `成功 ${result.successCount} 条，失败 ${result.failedCount} 条`
    }
    await loadRskuList()
  } catch (e) {
    successMessage.value = ''
    errorMessage.value = e instanceof Error ? e.message : '批量添加报价失败'
  } finally {
    submittingBatchRsku.value = false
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
    errorMessage.value = '请填写变体显示名称并选择主材质'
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
    errorMessage.value = e instanceof Error ? e.message : '添加变体失败'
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
    errorMessage.value = '请选择要关联的产品'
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
    errorMessage.value = e instanceof Error ? e.message : '添加搭配关系失败'
  } finally {
    submittingRelation.value = false
  }
}

function handleDeleteRelation(relationId: string) {
  dialog.warning({
    title: '确认删除搭配关系',
    content: '确定要删除该搭配关系吗？删除后可在数据库中恢复。',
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
  dialog.warning({
    title: '确认删除产品',
    content: `确定要删除产品「${detail.value?.rspu.positioningLabel || rspuId.value}」吗？删除后可在数据库中恢复。`,
    positiveText: '确认删除',
    negativeText: '取消',
    onPositiveClick: () => {
      return deleteProduct(rspuId.value)
        .then(() => {
          dialog.success({ title: '删除成功', content: '产品已删除', positiveText: '确定' })
          router.push('/products')
        })
        .catch((e) => {
          errorMessage.value = e instanceof Error ? e.message : '删除产品失败'
        })
    }
  })
}

function handleDeleteRsku(rskuId: string) {
  dialog.warning({
    title: '确认删除报价',
    content: '确定要删除该工厂报价吗？删除后可在数据库中恢复。',
    positiveText: '确认删除',
    negativeText: '取消',
    onPositiveClick: () => {
      return deleteRsku(rskuId)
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

onBeforeRouteUpdate((to, from) => {
  const nextId = (to.params.rspuId as string)?.trim()
  if (!nextId) {
    errorMessage.value = '缺少产品 ID'
    return
  }
  if (nextId !== from.params.rspuId) {
    rspuId.value = nextId
    loadDetail()
    loadRskuList()
    loadVariants()
    loadFactories()
    loadDicts()
    refreshFavoriteStatus()
  }
})
</script>

<template>
  <PageContainer :title="pageTitle" :subtitle="pageSubtitle">
    <template #actions>
      <n-space>
        <n-button size="small" @click="router.push('/products')">返回列表</n-button>
        <n-button
          size="small"
          :type="isFavorited ? 'error' : 'default'"
          :loading="favoriteLoading"
          @click="toggleFavorite"
        >
          {{ isFavorited ? '♥ 已收藏' : '♡ 收藏' }}
        </n-button>
        <template v-if="detail">
          <n-button
            v-if="canUpdateProduct && canManageProduct"
            size="small"
            type="primary"
            @click="openEditModal"
          >
            编辑元数据
          </n-button>
          <n-dropdown
            v-if="moreActionOptions.length"
            trigger="click"
            :options="moreActionOptions"
            @select="handleMoreAction"
          >
            <n-button size="small" :loading="reRecognizing">更多操作 ▾</n-button>
          </n-dropdown>
        </template>
      </n-space>
    </template>

    <n-space vertical :size="16">
      <n-alert v-if="errorMessage" type="error" :show-icon="true">
        {{ errorMessage }}
      </n-alert>

      <n-alert v-if="successMessage" type="success" :show-icon="true">
        {{ successMessage }}
      </n-alert>

      <n-alert v-if="isReadOnly" type="info" :show-icon="true">
        当前为全库只读视图，此产品仅支持查看详情，不能进行编辑、复核、删除等操作。
      </n-alert>

      <n-spin :show="loading">
        <template v-if="detail">
          <div class="detail-layout">
            <aside class="detail-side">
              <ProductSidePanel
                :detail="detail"
                :style-options="styleOptions"
                :material-options="materialOptions"
                :fabric-options="fabricOptions"
                :scene-options="sceneOptions"
              />
            </aside>

            <div class="detail-main">
              <div class="status-row">
                <StatusPill :value="statusText(detail.rspu.status)" />
                <n-tag size="small" :bordered="false">
                  {{ sourceLabel(detail.rspu.sourceChannel, detail.sourceFactoryName || detail.ownerFactoryName || detail.rspu.ownerFactoryCode, Boolean(detail.sourceFactoryName) || detail.rspu.ownerVerified) }}
                </n-tag>
                <span v-if="detail.entrySource">
                  {{ detail.entrySource.actorKind === 'SERVICE_ACCOUNT' ? '' : '录入人 ' }}{{ entryActorLabel(detail.entrySource.actorName, detail.entrySource.actorUsername, detail.entrySource.actorKind) || '待核验' }} · {{ detail.entrySource.recordedAt }}
                  <template v-if="detail.entrySource.actorKind === 'SERVICE_ACCOUNT'"> · 个人录入人未记录</template>
                  <template v-if="detail.entrySource.batchId"> · 批次 {{ detail.entrySource.batchId }}</template>
                </span>
                <StatusPill
                  :value="detail.rspu.aestheticsConfidence"
                  :label="confidenceText(detail.rspu.aestheticsConfidence)"
                />
                <n-tag v-if="detail.rspu.productLevel" type="info" size="small">
                  {{ detail.rspu.productLevel }} 级
                </n-tag>
              </div>

              <div class="metric-strip">
                <div class="metric">
                  <span class="metric-label">最低出厂价</span>
                  <span class="metric-value metric-price">
                    {{ minFactoryPrice != null ? `¥${Number(minFactoryPrice).toFixed(2)}` : '-' }}
                  </span>
                </div>
                <div class="metric">
                  <span class="metric-label">销售价</span>
                  <span class="metric-value">
                    {{ detail.rspu.retailPrice != null ? `¥${Number(detail.rspu.retailPrice).toFixed(2)}` : '-' }}
                  </span>
                </div>
                <div class="metric">
                  <span class="metric-label">工厂报价</span>
                  <span class="metric-value">{{ rskuList.length }} 条</span>
                </div>
                <div class="metric">
                  <span class="metric-label">变体</span>
                  <span class="metric-value">{{ variantList.length }} 个</span>
                </div>
              </div>

              <section class="detail-section">
                <h2 class="section-title">概览</h2>
                <BasicInfoTab :detail="detail" />
              </section>

              <section class="detail-section">
                <h2 class="section-title">变体与报价</h2>
                <VariantRskuTab
                  :variant-list="variantList"
                  :variant-loading="variantLoading"
                  :rsku-list="rskuList"
                  :rsku-loading="rskuLoading"
                  :can-create-variant="canUpdateProduct && canManageProduct"
                  :can-create-rsku="canCreateRskuForProduct"
                  :can-delete-rsku-row="canDeleteRskuRow"
                  @create-variant="openVariantModal"
                  @create-rsku="openRskuModal"
                  @batch-create-rsku="openBatchRskuModal"
                  @delete-rsku="(row: Rsku) => handleDeleteRsku(row.rskuId)"
                  @open-rsku="(row: Rsku) => router.push(`/products/${rspuId}/rsku/${row.rskuId}`)"
                  @merge-variant="openVariantMergeModal"
                />
              </section>

              <section class="detail-section">
                <h2 class="section-title">搭配关系</h2>
                <RelationTab
                  :official-matches="detail.officialMatches || []"
                  :matched-by="detail.matchedBy || []"
                  :can-add-relation="canUpdateProduct && canManageProduct"
                  :can-delete-relation="canUpdateProduct && canManageProduct"
                  @add-relation="openRelationModal"
                  @delete-relation="handleDeleteRelation"
                  @open-product="(id: string) => router.push(`/products/${id}`)"
                />
              </section>

              <section v-if="userStore.hasRole(ROLES.ADMIN) && canUpdateProduct" class="detail-section">
                <h2 class="section-title">Office 展示价</h2>
                <OfficeDisplayPrices :key="rspuId" :rspu-id="rspuId" :variants="variantList" />
              </section>

              <section v-if="isPlatformStaff" class="detail-section">
                <h2 class="section-title">AI 识别</h2>
                <AiInsightTab
                  :style-matches="detail.styleMatches || []"
                  :recognitions="detail.recognitions || []"
                />
              </section>
            </div>
          </div>
        </template>
      </n-spin>
    </n-space>

    <n-modal
      v-model:show="showRskuModal"
      title="新增工厂报价"
      preset="card"
      style="width: 600px;"
    >
      <n-form label-placement="left" label-width="100">
        <n-form-item label="工厂" required>
          <n-select
            v-model:value="rskuForm.factoryCode"
            :options="selectableFactories.map(f => ({ label: `${f.factoryName} (${f.factoryCode})`, value: f.factoryCode }))"
            placeholder="选择工厂"
          />
        </n-form-item>
        <n-form-item label="变体" required>
          <n-select
            v-model:value="rskuForm.variantId"
            :options="variantList.map(v => ({ label: `${v.displayName} (${v.variantId})`, value: v.variantId }))"
            placeholder="选择变体"
          />
        </n-form-item>
        <n-form-item label="产品等级">
          <n-input v-if="rskuProductLevel" :value="rskuProductLevel" disabled />
          <n-select
            v-else
            v-model:value="rskuForm.productLevel"
            :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="请选择产品等级"
          />
        </n-form-item>
        <n-alert
          v-if="rskuForm.factoryCode && rskuProductLevel && !isFactoryCapable"
          type="error"
          :show-icon="true"
        >
          工厂 {{ selectedFactory?.factoryName }} 未声明 {{ rskuProductLevel }} 级能力，无法录入该等级报价。
        </n-alert>
        <n-form-item v-if="rskuForm.factoryCode && rskuProductLevel && !isFactoryCapable">
          <n-checkbox v-model:checked="rskuForm.autoExtendCapability">
            同时将 {{ rskuProductLevel }} 级加入该工厂能力等级
          </n-checkbox>
        </n-form-item>
        <n-form-item label="工厂SKU">
          <n-input
            v-model:value="rskuForm.factorySku"
            placeholder="如 A001-CH-2024-07（工厂内部型号）"
          />
        </n-form-item>
        <n-form-item label="出厂价" required>
          <!-- 金额以 JS number 提交：JSON.stringify 输出可精确往返的十进制文本，后端 Jackson 反序列化为 BigDecimal；
               ≤ 999,999,999.99（两位小数以内）全链路精确，超限需改字符串传输 -->
          <n-input-number v-model:value="rskuForm.factoryPrice" :min="0" placeholder="出厂价" />
        </n-form-item>
        <n-form-item label="材质编码">
          <n-select
            v-model:value="rskuForm.materialCode"
            :options="materialOptions.map(d => ({ label: `${d.dictName}（${d.dictCode}）`, value: d.dictCode }))"
            placeholder="选择材质编码"
            clearable
            filterable
          />
        </n-form-item>
        <n-form-item label="材质说明">
          <n-input v-model:value="rskuForm.materialDescription" placeholder="材质说明" />
        </n-form-item>
        <n-form-item label="交期(天)">
          <n-input-number v-model:value="rskuForm.leadTimeDays" :min="0" placeholder="交期天数" />
        </n-form-item>
        <n-form-item label="MOQ">
          <n-input-number v-model:value="rskuForm.moq" :min="1" placeholder="最小起订量" />
        </n-form-item>
        <n-form-item label="质保(年)">
          <n-input-number v-model:value="rskuForm.warrantyYears" :min="0" placeholder="质保年限" />
        </n-form-item>
        <n-form-item label="发货地">
          <n-input v-model:value="rskuForm.shippingFrom" placeholder="发货地" />
        </n-form-item>
        <n-form-item label="差异备注">
          <n-input v-model:value="rskuForm.diffNotes" type="textarea" placeholder="差异备注" />
        </n-form-item>
        <n-form-item label="报价置信度">
          <n-select
            v-model:value="rskuForm.quoteConfidence"
            :options="quoteConfidenceOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="报价置信度"
            clearable
          />
        </n-form-item>
      </n-form>

      <n-space justify="end">
        <n-button @click="showRskuModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingRsku" @click="handleCreateRsku">
          提交报价
        </n-button>
      </n-space>
    </n-modal>

    <n-modal
      v-model:show="showBatchRskuModal"
      title="批量新增工厂报价"
      preset="card"
      style="width: 650px;"
    >
      <n-alert v-if="variantList.length === 0" type="warning" :show-icon="true" style="margin-bottom: 16px;">
        当前产品暂无变体，请先添加变体，或等待 AI 识别完成后自动创建默认变体。
      </n-alert>

      <n-form label-placement="left" label-width="100">
        <n-form-item label="变体" required>
          <n-select
            v-model:value="batchRskuForm.variantIds"
            multiple
            :options="variantList.map(v => ({ label: `${v.displayName} (${v.variantId})`, value: v.variantId }))"
            placeholder="选择要录入报价的变体（可多选）"
          />
        </n-form-item>
        <n-form-item label="产品等级">
          <n-input v-if="batchRskuProductLevel" :value="batchRskuProductLevel" disabled />
          <n-select
            v-else
            v-model:value="batchRskuForm.productLevel"
            :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="请选择产品等级"
          />
        </n-form-item>
        <n-form-item label="工厂" required>
          <n-select
            v-model:value="batchFactoryCodes"
            multiple
            :options="selectableFactories.map(f => ({ label: `${f.factoryName} (${f.factoryCode})`, value: f.factoryCode }))"
            placeholder="选择要录入报价的工厂（可多选）"
          />
        </n-form-item>
      </n-form>

      <n-divider style="margin: 16px 0;" />

      <n-alert type="info" :show-icon="true" style="margin-bottom: 12px;">
        先统一填写下方报价模板，选择工厂时会自动带入；也可在下方点击「应用到所有已选工厂」覆盖已选工厂的报价。
      </n-alert>

      <n-form label-placement="left" label-width="100">
        <n-form-item label="统一出厂价">
          <n-input-number v-model:value="batchUniformQuote.factoryPrice" :min="0" placeholder="统一出厂价" style="width: 100%;" />
        </n-form-item>
        <n-form-item label="工厂SKU模板">
          <n-input v-model:value="batchUniformQuote.factorySku" placeholder="各家工厂默认型号（可选）" />
        </n-form-item>
        <n-form-item label="材质编码">
          <n-select
            v-model:value="batchUniformQuote.materialCode"
            :options="materialOptions.map(d => ({ label: `${d.dictName}（${d.dictCode}）`, value: d.dictCode }))"
            placeholder="选择材质编码"
            clearable
            filterable
          />
        </n-form-item>
        <n-form-item label="材质说明">
          <n-input v-model:value="batchUniformQuote.materialDescription" placeholder="材质说明" />
        </n-form-item>
        <n-form-item label="交期(天)">
          <n-input-number v-model:value="batchUniformQuote.leadTimeDays" :min="0" placeholder="交期天数" style="width: 100%;" />
        </n-form-item>
        <n-form-item label="MOQ">
          <n-input-number v-model:value="batchUniformQuote.moq" :min="1" placeholder="最小起订量" style="width: 100%;" />
        </n-form-item>
        <n-form-item label="质保(年)">
          <n-input-number v-model:value="batchUniformQuote.warrantyYears" :min="0" placeholder="质保年限" style="width: 100%;" />
        </n-form-item>
        <n-form-item label="发货地">
          <n-input v-model:value="batchUniformQuote.shippingFrom" placeholder="发货地" />
        </n-form-item>
        <n-form-item label="差异备注">
          <n-input v-model:value="batchUniformQuote.diffNotes" type="textarea" placeholder="差异备注" />
        </n-form-item>
        <n-form-item label="报价置信度">
          <n-select
            v-model:value="batchUniformQuote.quoteConfidence"
            :options="quoteConfidenceOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="报价置信度"
            clearable
          />
        </n-form-item>
        <n-form-item>
          <n-button type="primary" secondary :disabled="batchRskuForm.factoryQuotes.length === 0" @click="applyUniformToAllFactories">
            应用到所有已选工厂
          </n-button>
        </n-form-item>
      </n-form>

      <n-alert
        type="info"
        :show-icon="true"
        style="margin: 16px 0;"
      >
        将创建 {{ batchRskuTotalCount }} 条 RSKU（{{ batchRskuForm.variantIds.length }} 个变体 × {{ batchRskuForm.factoryQuotes.length }} 家工厂）
      </n-alert>
      <n-alert
        v-if="batchRskuTotalCount > BATCH_RSKU_LIMIT"
        type="warning"
        :show-icon="true"
        style="margin-bottom: 16px;"
      >
        单次最多创建 {{ BATCH_RSKU_LIMIT }} 条报价，当前 {{ batchRskuTotalCount }} 条，请减少变体或工厂数量
      </n-alert>

      <n-card
        v-for="quote in batchRskuForm.factoryQuotes"
        :key="quote.factoryCode"
        :title="getBatchFactoryName(quote.factoryCode)"
        size="small"
        style="margin-bottom: 12px;"
      >
        <n-form label-placement="left" label-width="90">
          <n-form-item label="工厂SKU">
            <n-input v-model:value="quote.factorySku" placeholder="工厂内部型号" />
          </n-form-item>
          <n-form-item label="出厂价" required>
            <n-input-number v-model:value="quote.factoryPrice" :min="0" placeholder="出厂价" style="width: 100%;" />
          </n-form-item>
          <n-form-item label="材质编码">
            <n-select
              v-model:value="quote.materialCode"
              :options="materialOptions.map(d => ({ label: `${d.dictName}（${d.dictCode}）`, value: d.dictCode }))"
              placeholder="选择材质编码"
              clearable
              filterable
            />
          </n-form-item>
          <n-form-item label="材质说明">
            <n-input v-model:value="quote.materialDescription" placeholder="材质说明" />
          </n-form-item>
          <n-form-item label="交期(天)">
            <n-input-number v-model:value="quote.leadTimeDays" :min="0" placeholder="交期天数" style="width: 100%;" />
          </n-form-item>
          <n-form-item label="MOQ">
            <n-input-number v-model:value="quote.moq" :min="1" placeholder="最小起订量" style="width: 100%;" />
          </n-form-item>
          <n-form-item label="质保(年)">
            <n-input-number v-model:value="quote.warrantyYears" :min="0" placeholder="质保年限" style="width: 100%;" />
          </n-form-item>
          <n-form-item label="发货地">
            <n-input v-model:value="quote.shippingFrom" placeholder="发货地" />
          </n-form-item>
          <n-form-item label="差异备注">
            <n-input v-model:value="quote.diffNotes" type="textarea" placeholder="差异备注" />
          </n-form-item>
          <n-form-item label="报价置信度">
            <n-select
              v-model:value="quote.quoteConfidence"
              :options="quoteConfidenceOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
              placeholder="报价置信度"
              clearable
            />
          </n-form-item>
        </n-form>
      </n-card>

      <n-alert
        v-if="batchRskuResult && batchRskuResult.failedCount > 0"
        type="warning"
        :show-icon="true"
        style="margin-bottom: 16px;"
      >
        <div>成功 {{ batchRskuResult.successCount }} 条，失败 {{ batchRskuResult.failedCount }} 条</div>
        <ul style="margin: 8px 0 0 0; padding-left: 16px;">
          <li v-for="f in batchRskuResult.failures" :key="`${f.factoryCode}-${f.variantId}`">
            {{ getBatchFactoryName(f.factoryCode) }} / {{ getBatchVariantLabel(f.variantId) }}：{{ f.reason }}
          </li>
        </ul>
      </n-alert>

      <n-space justify="end">
        <n-button @click="showBatchRskuModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingBatchRsku" @click="handleBatchCreateRsku">
          批量提交
        </n-button>
      </n-space>
    </n-modal>

    <n-modal
      v-model:show="showVariantModal"
      title="新增变体"
      preset="card"
      style="width: 600px;"
    >
      <n-form label-placement="left" label-width="100">
        <n-form-item label="显示名称" required>
          <n-input
            v-model:value="variantForm.displayName"
            placeholder="如：兰卡沙发 2450mm 布艺版"
          />
        </n-form-item>
        <n-form-item label="变体编码">
          <n-input v-model:value="variantForm.variantCode" placeholder="如：单人位 / S / M / L" />
        </n-form-item>
        <n-form-item label="尺寸码">
          <n-select
            v-model:value="variantForm.sizeCode"
            :options="sizeOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择尺寸码"
            clearable
          />
        </n-form-item>
        <n-form-item label="具体尺寸">
          <DimsEditor v-model="variantForm.dimensions" />
        </n-form-item>
        <n-form-item label="颜色码">
          <n-select
            v-model:value="variantForm.colorCode"
            :options="colorOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择颜色码"
            clearable
          />
        </n-form-item>
        <n-form-item label="主材质" required>
          <n-select
            v-model:value="variantForm.materialCode"
            :options="materialOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择主材质"
          />
        </n-form-item>
        <n-form-item label="参考价格带">
          <n-select
            v-model:value="variantForm.referencePriceBand"
            :options="priceBandOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择参考价格带"
            clearable
          />
        </n-form-item>
        <n-form-item label="产品等级">
          <n-select
            v-model:value="variantForm.productLevel"
            :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择产品等级（覆盖 RSPU 默认等级）"
            clearable
          />
        </n-form-item>
      </n-form>

      <n-space justify="end">
        <n-button @click="showVariantModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingVariant" @click="handleCreateVariant">
          提交变体
        </n-button>
      </n-space>
    </n-modal>

    <n-modal
      v-model:show="showEditModal"
      title="编辑产品元数据"
      preset="card"
      style="width: 640px;"
    >
      <n-form label-placement="left" label-width="100">
        <n-form-item label="商品名称">
          <n-input v-model:value="editForm.productName" placeholder="如：兰卡三人位沙发" maxlength="256" />
        </n-form-item>
        <n-form-item label="产品描述">
          <n-input
            v-model:value="editForm.description"
            type="textarea"
            placeholder="如材质解析、配置说明等，支持多行文本"
            :autosize="{ minRows: 3, maxRows: 8 }"
          />
        </n-form-item>
        <n-form-item label="风格/定位" required>
          <n-select
            v-model:value="editForm.styleCodes"
            :options="styleOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择风格（可多选，第一个为主风格）"
            multiple
          />
        </n-form-item>
        <n-form-item label="主色名">
          <n-input v-model:value="editForm.colorPrimaryName" placeholder="如：原木色" />
        </n-form-item>
        <n-form-item label="材质标签">
          <n-space align="center" style="width: 100%;">
            <n-select
              v-model:value="editForm.materialTags"
              :options="materialOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
              placeholder="选择材质"
              multiple
              filterable
              style="width: 420px;"
            />
            <n-button v-if="canCreateDict && !isReadOnly" type="primary" ghost size="small" @click="openDictCreateModal('material')">
              + 新增材质
            </n-button>
          </n-space>
        </n-form-item>
        <n-form-item label="面料标签">
          <n-space align="center" style="width: 100%;">
            <n-select
              v-model:value="editForm.fabricTags"
              :options="fabricOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
              placeholder="选择面料"
              multiple
              filterable
              style="width: 420px;"
            />
            <n-button v-if="canCreateDict && !isReadOnly" type="primary" ghost size="small" @click="openDictCreateModal('fabric')">
              + 新增面料
            </n-button>
          </n-space>
        </n-form-item>
        <n-form-item label="场景标签">
          <n-space align="center" style="width: 100%;">
            <n-select
              v-model:value="editForm.sceneTags"
              :options="sceneOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
              placeholder="选择场景"
              multiple
              filterable
              style="width: 420px;"
            />
            <n-button v-if="canCreateDict && !isReadOnly" type="primary" ghost size="small" @click="openDictCreateModal('scene')">
              + 新增场景
            </n-button>
          </n-space>
        </n-form-item>
        <n-form-item label="参考价格带">
          <n-select
            v-model:value="editForm.referencePriceBand"
            :options="priceBandOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择价格带"
            clearable
          />
        </n-form-item>
        <n-form-item label="销售价">
          <n-input-number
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
        <n-form-item label="六维标签">
          <div class="six-dim-edit-grid">
            <div v-for="dimKey in sixDimEditDisplayKeys" :key="dimKey" class="six-dim-edit-item">
              <span class="six-dim-edit-label">{{ editSixDimSchema.dims[dimKey]?.label ?? `维度 ${dimKey}` }}</span>
              <n-select
                :value="editForm.sixDimTagsEdit?.[dimKey] ?? null"
                :options="sixDimEditOptions(dimKey)"
                placeholder="请选择"
                clearable
                filterable
                @update:value="(v: string | null) => { if (editForm.sixDimTagsEdit) editForm.sixDimTagsEdit[dimKey] = v }"
              />
            </div>
          </div>
        </n-form-item>
        <n-form-item label="关键规格">
          <n-input
            v-model:value="editForm.keySpecsJson"
            type="textarea"
            placeholder="{&quot;width&quot;:&quot;80cm&quot;,&quot;depth&quot;:&quot;80cm&quot;}"
          />
        </n-form-item>
      </n-form>

      <n-space justify="end">
        <n-button @click="showEditModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingEdit" @click="handleUpdateProduct">
          保存
        </n-button>
      </n-space>
    </n-modal>

    <n-modal
      v-model:show="showDictCreateModal"
      :title="dictCreateModalTitle"
      preset="card"
      style="width: 480px;"
    >
      <n-form label-placement="left" label-width="100">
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

      <n-space justify="end">
        <n-button @click="showDictCreateModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingDictCreate" @click="handleCreateDict">
          创建
        </n-button>
      </n-space>
    </n-modal>

    <n-modal
      v-model:show="showRelationModal"
      title="添加搭配关系"
      preset="card"
      style="width: 600px;"
    >
      <n-form label-placement="left" label-width="100">
        <n-form-item label="关联产品" required>
          <n-space align="center">
            <template v-if="relationPickedProduct">
              <HoverZoomImage
                :src="relationPickedProduct.primaryImageUrl"
                :width="40"
                :height="40"
                object-fit="contain"
              />
              <span>{{ relationPickedProduct.productName || relationPickedProduct.categoryPath }}（{{ relationPickedProduct.rspuId }}）</span>
            </template>
            <span v-else style="color: #999;">未选择</span>
            <n-button size="small" @click="showRelationPicker = true">
              {{ relationPickedProduct ? '重新选择' : '选择产品' }}
            </n-button>
          </n-space>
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

      <n-space justify="end">
        <n-button @click="showRelationModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingRelation" @click="handleCreateRelation">
          添加
        </n-button>
      </n-space>
    </n-modal>

    <!-- 关联产品选品弹窗（ProductPicker 单选，排除当前产品自身） -->
    <n-modal
      v-model:show="showRelationPicker"
      title="选择关联产品"
      preset="card"
      style="width: 960px; max-width: 95vw;"
    >
      <ProductPicker
        v-if="showRelationPicker"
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
      style="width: 420px;"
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
      style="width: 480px;"
    >
      <p style="margin-bottom: 12px; color: var(--rsdp-text-secondary);">
        将「{{ variantMergeSource?.displayName || variantMergeSource?.variantId }}」的报价与图片并入目标变体，
        源变体随后进入回收站；同工厂同配置的报价冲突需在合并后逐条处理时会阻断并提示。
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

<style scoped>
/* 左图右文双栏：左栏回答"这是什么产品"，右栏承载业务数据与操作 */
.detail-layout {
  display: grid;
  grid-template-columns: 340px minmax(0, 1fr);
  gap: 24px;
  align-items: start;
}

.detail-side {
  position: sticky;
  top: 16px;
}

.detail-main {
  min-width: 0;
}

.status-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.metric-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 1px;
  margin-bottom: 16px;
  background: var(--rsdp-border);
  border: 1px solid var(--rsdp-border);
  border-radius: var(--rsdp-radius);
  overflow: hidden;
}

.metric {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px 16px;
  background: var(--rsdp-card-bg);
}

.metric-label {
  font-size: 12px;
  color: var(--rsdp-text-secondary);
}

.metric-value {
  font-size: 16px;
  font-weight: 600;
  color: var(--rsdp-text);
}

.metric-price {
  color: var(--rsdp-price);
  font-family: var(--rsdp-font-mono);
  font-weight: 700;
}

.detail-section {
  padding: 16px 0;
  border-top: 1px solid var(--rsdp-border);
}

.detail-section:first-of-type {
  padding-top: 0;
  border-top: none;
}

.section-title {
  margin: 0 0 12px;
  font-size: 15px;
  font-weight: 600;
  color: var(--rsdp-text);
}

@media (max-width: 900px) {
  .detail-layout {
    grid-template-columns: 1fr;
  }

  .detail-side {
    position: static;
  }
}

.six-dim-edit-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 8px 16px;
  width: 100%;
}

.six-dim-edit-item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.six-dim-edit-label {
  flex-shrink: 0;
  min-width: 96px;
  font-size: 13px;
  color: #606266;
}
</style>
