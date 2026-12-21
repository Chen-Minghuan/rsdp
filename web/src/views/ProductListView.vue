<script setup lang="ts">
import { ref, h, onMounted, watch, computed } from 'vue'
import { storeToRefs } from 'pinia'
import { useRoute, useRouter } from 'vue-router'
import {
  NAlert,
  NButton,
  NCard,
  NDataTable,
  NDatePicker,
  NForm,
  NFormItemGi,
  NGrid,
  NInput,
  NInputGroup,
  NInputNumber,
  NModal,
  NPagination,
  NRadioGroup,
  NRadioButton,
  NSelect,
  NSpace,
  NSwitch,
  NTag,
  NText,
  useDialog,
  useMessage,
  type DataTableColumns
} from 'naive-ui'
import {
  listProducts,
  startProductImageSearch,
  getProductStatusCounts,
  updateProductStatus,
  deleteProduct,
  restoreProduct,
  permanentDeleteProduct,
  batchDeleteProducts
} from '@/api/product'
import { addFavorite, checkFavorites, listFavoriteFolders } from '@/api/favorite'
import { updateMyPreferences } from '@/api/auth'
import { listDicts } from '@/api/dict'
import { getSixDimSchema } from '@/utils/sixDimLabels'
import { matchSixDimOption } from '@/utils/sixDimDictionary'
import { SIX_DIM_KEYS, useSixDimCatalog } from '@/composables/useSixDimCatalog'
import { useUserStore } from '@/stores/user'
import { useSelectionStore, describeAddManyResult, MAX_SELECTION_ITEMS } from '@/stores/selection'
import { useProductListQueryStore } from '@/stores/productListQuery'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import HoverZoomImage from '@/components/HoverZoomImage.vue'
import BatchSalePriceModal from '@/components/product/BatchSalePriceModal.vue'
import { useRequestAbort } from '@/composables/useRequestAbort'
import type { ProductSort, ProductSummary, SpuStatusCounts, SpuStatusTab } from '@/types/product'
import { entryActorLabel, hasVerifiedFactoryOwner, sourceLabel, sourceOptions } from '@/utils/catalogSource'
import dayjs from 'dayjs'

import ProductAiReview from '@/components/product/ProductAiReview.vue'
import { aiFilters } from '@/utils/productAi'

const aiIds = ref<string[]>([])
const router = useRouter()
const route = useRoute()
const dialog = useDialog()
const message = useMessage()
const userStore = useUserStore()
const selectionStore = useSelectionStore()
const signal = useRequestAbort()

// 查询条件与分页提升为 Pinia store（应用级单例）：
// 跳转详情页后列表组件卸载，返回时从 store 原样恢复，不再重置为默认 10 条/页
const listQueryStore = useProductListQueryStore()
const {
  page, size, aiStatus, entryBatch,
  keyword, imageSearchId, supplierCode, rspuCode,
  categoryCode, productLevel, styleCode, sceneCode, materialTag,
  createdRange, priceMin, priceMax, hasPrimaryImage, pendingClassification, sort,
  dimA, dimB, dimC, dimD, dimE, dimF, sixDimMatch, productTypeCode,
  statusTab, filtersExpanded
} = storeToRefs(listQueryStore)

const canDeleteProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_DELETE))
const canUpdateProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_UPDATE))
const canImportProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_IMPORT))
const canCreateProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_CREATE)
  && userStore.hasAnyRole([ROLES.ADMIN, ROLES.EDITOR, ROLES.FACTORY_ADMIN]))
const imageInput = ref<HTMLInputElement | null>(null)
const uploadingSearchImage = ref(false)
const canGenerateQuote = computed(() => userStore.hasPermission(PERMISSIONS.QUOTE_GENERATE))
const isFactoryAdmin = computed(() => userStore.hasRole(ROLES.FACTORY_ADMIN))
const isPlatformStaff = computed(() => userStore.isPlatformStaff)
const factoryCodes = computed(() => userStore.userInfo?.factoryCodes || [])

// ---------- 搜索条件 ----------
// （keyword/supplierCode/rspuCode/高级筛选/六维/分页等已提升到 listQueryStore，见上方 storeToRefs）
const sortOptions: { label: string; value: ProductSort }[] = [
  { label: '最新', value: 'newest' },
  { label: '价格升序', value: 'price_asc' },
  { label: '价格降序', value: 'price_desc' }
]
// 图片资产筛选选项（'true'=仅有 / 'false'=仅无 / null=不限）
const imageAssetOptions = [
  { label: '有', value: 'true' },
  { label: '无', value: 'false' }
]

/** 三态字符串转布尔（null 不过滤）。 */
function toTriBool(value: string | null): boolean | undefined {
  return value === 'true' ? true : value === 'false' ? false : undefined
}

// ---------- 六维形态特征筛选（A/B/C/D/F，E 维不枚举不参与筛选） ----------
const sixDimFilterKeys = SIX_DIM_KEYS
const sixDimRefs = { A: dimA, B: dimB, C: dimC, D: dimD, E: dimE, F: dimF }
const { options: sixDimOptions, types: secondaryTypes, loading: sixDimLoading, error: sixDimError } = useSixDimCatalog(categoryCode)
const sixDimSchema = computed(() => getSixDimSchema(categoryCode.value ?? undefined))
const sixDimDisabled = computed(() => !categoryCode.value || sixDimLoading.value || !!sixDimError.value)

/** 切换品类后，原有六维筛选值属于旧品类枚举，全部清空。 */
watch(categoryCode, () => {
  productTypeCode.value = null
  sixDimFilterKeys.forEach(k => {
    sixDimRefs[k].value = []
  })
})

const categoryOptions = ref<{ label: string; value: string }[]>([])
const levelOptions = ref<{ label: string; value: string }[]>([])
const styleOptions = ref<{ label: string; value: string }[]>([])
const sceneOptions = ref<{ label: string; value: string }[]>([])
const materialOptions = ref<{ label: string; value: string }[]>([])

/** 已生效的高级筛选数量，用于折叠状态下提示。 */
const activeAdvancedCount = computed(
  () =>
    [
      categoryCode.value,
      productLevel.value,
      styleCode.value,
      sceneCode.value,
      materialTag.value,
      createdRange.value,
      hasPrimaryImage.value,
      priceMin.value,
      priceMax.value,
      dimA.value.length || undefined,
      dimB.value.length || undefined,
      dimC.value.length || undefined,
      dimD.value.length || undefined,
      productTypeCode.value,
      dimE.value.length || undefined,
      dimF.value.length || undefined
    ].filter(v => v != null && v !== '').length
)

// ---------- 状态页签 ----------
const counts = ref<SpuStatusCounts>({ onSale: 0, inWarehouse: 0, soldOut: 0, recycled: 0 })

const tabs: { key: SpuStatusTab; label: string; countKey: keyof SpuStatusCounts }[] = [
  { key: 'onSale', label: '出售中', countKey: 'onSale' },
  { key: 'warehouse', label: '仓库中', countKey: 'inWarehouse' },
  { key: 'soldOut', label: '已售罄', countKey: 'soldOut' },
  { key: 'recycled', label: '回收站', countKey: 'recycled' }
]

const isRecycledTab = computed(() => statusTab.value === 'recycled')

// ---------- 列表数据 ----------
const loading = ref(false)
const errorMessage = ref('')
const products = ref<ProductSummary[]>([])
const sourceChannel = ref<string | null>(null)
const total = ref(0)
const selectedRowKeys = ref<string[]>([])
const hasSelection = computed(() => selectedRowKeys.value.length > 0)

// ---------- 工厂管理员视图模式 ----------
const viewFullCatalog = computed(() => userStore.userInfo?.viewFullCatalog || false)
const viewMode = ref<'own' | 'full'>(
  isPlatformStaff.value || !isFactoryAdmin.value || viewFullCatalog.value ? 'full' : 'own'
)
const factoryCode = ref<string | null>(null)
const savingPreference = ref(false)
const factoryOptions = computed(() => [
  { label: '我的全部工厂', value: '' },
  ...factoryCodes.value.map(code => ({ label: code, value: code }))
])
/** 全库视图对工厂管理员只读；平台运营人员（ADMIN/EDITOR）在全库视图下仍可编辑 */
const isReadOnlyFullCatalog = computed(() => viewMode.value === 'full' && !isPlatformStaff.value && isFactoryAdmin.value)

const batchDeleting = ref(false)
const batchRestoring = ref(false)
const batchPurging = ref(false)
const batchPriceVisible = ref(false)
const batchPriceIds = ref<string[]>([])

async function toggleFullCatalog(value: boolean) {
  if (savingPreference.value) return
  savingPreference.value = true
  try {
    await updateMyPreferences({ viewFullCatalog: value })
    await userStore.fetchUserInfo(true)
    viewMode.value = value ? 'full' : 'own'
    page.value = 1
    refreshAll()
    message.success('视图偏好已保存')
  } catch (err: unknown) {
    message.error(err instanceof Error ? err.message : '保存失败')
  } finally {
    savingPreference.value = false
  }
}

// ---------- 收藏 ----------
const favoritedIds = ref<Set<string>>(new Set())
const favoriteToggling = ref<string | null>(null)
const favoriteFolders = ref<{ folderId: string; folderName: string }[]>([])
const showFavoriteFolderModal = ref(false)
const selectedFavoriteFolderId = ref<string | null>(null)
const pendingFavoriteRow = ref<ProductSummary | null>(null)

async function refreshFavoritedStatus() {
  if (products.value.length === 0 || isRecycledTab.value) {
    favoritedIds.value = new Set()
    return
  }
  try {
    const ids = await checkFavorites(products.value.map(p => p.rspuId))
    favoritedIds.value = new Set(ids)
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

async function toggleFavorite(row: ProductSummary) {
  if (favoriteToggling.value) return

  if (favoritedIds.value.has(row.rspuId)) {
    message.warning('该产品已在收藏中')
    return
  }

  favoriteToggling.value = row.rspuId
  try {
    await loadFavoriteFolders()
    if (favoriteFolders.value.length > 0) {
      pendingFavoriteRow.value = row
      selectedFavoriteFolderId.value = null
      showFavoriteFolderModal.value = true
      return
    }

    const result = await addFavorite({ rspuId: row.rspuId })
    favoritedIds.value.add(row.rspuId)
    favoritedIds.value = new Set(favoritedIds.value)
    message.success(`已收藏（${result.favoriteId}）`)
  } catch (e) {
    message.error(e instanceof Error ? e.message : '收藏操作失败')
  } finally {
    favoriteToggling.value = null
  }
}

async function confirmAddFavorite() {
  const row = pendingFavoriteRow.value
  if (!row) return
  favoriteToggling.value = row.rspuId
  try {
    const result = await addFavorite({
      rspuId: row.rspuId,
      folderId: selectedFavoriteFolderId.value || undefined
    })
    favoritedIds.value.add(row.rspuId)
    favoritedIds.value = new Set(favoritedIds.value)
    showFavoriteFolderModal.value = false
    pendingFavoriteRow.value = null
    message.success(`已收藏（${result.favoriteId}）`)
  } catch (e) {
    message.error(e instanceof Error ? e.message : '收藏操作失败')
  } finally {
    favoriteToggling.value = null
  }
}

// ---------- 批量修改状态 ----------
const batchStatusVisible = ref(false)
const batchStatusValue = ref<'active' | 'inactive'>('active')
const batchStatusSaving = ref(false)

// ---------- 数据加载 ----------
function buildParams(includeTab: boolean): import('@/types/product').ProductListParams {
  const params: import('@/types/product').ProductListParams = {
    aiStatus: canUpdateProduct.value ? aiStatus.value || undefined : undefined,
    entryBatch: entryBatch.value,
    page: page.value,
    size: size.value,
    keyword: imageSearchId.value ? undefined : keyword.value.trim() || undefined,
    semantic: !imageSearchId.value && Boolean(keyword.value.trim()) ? true : undefined,
    imageSearchId: imageSearchId.value,
    supplierCode: supplierCode.value.trim() || undefined,
    sourceChannel: sourceChannel.value || undefined,
    rspuCode: rspuCode.value.trim() || undefined,
    categoryCode: categoryCode.value || undefined,
    productLevel: productLevel.value || undefined,
    positioningLabel: styleCode.value || undefined,
    sceneCode: sceneCode.value || undefined,
    materialTag: materialTag.value || undefined,
    createdFrom: createdRange.value ? dayjs(createdRange.value[0]).format('YYYY-MM-DD') : undefined,
    createdTo: createdRange.value ? dayjs(createdRange.value[1]).format('YYYY-MM-DD') : undefined,
    priceMin: priceMin.value ?? undefined,
    priceMax: priceMax.value ?? undefined,
    sort: sort.value === 'newest' ? undefined : sort.value,
    dimA: dimA.value.join(",") || undefined,
    dimB: dimB.value.join(",") || undefined,
    dimC: dimC.value.join(",") || undefined,
    dimD: dimD.value.join(",") || undefined,
    productTypeCode: productTypeCode.value || undefined,
    dimE: dimE.value.join(",") || undefined,
    dimF: dimF.value.join(",") || undefined,
    sixDimMatch: sixDimMatch.value,
    hasPrimaryImage: toTriBool(hasPrimaryImage.value),
    pendingClassification: pendingClassification.value || undefined,
    statusTab: includeTab ? statusTab.value : undefined
  }
  if (isPlatformStaff.value) {
    // 平台运营人员默认全库视图，可编辑所有产品
    params.viewMode = 'full'
  } else if (isFactoryAdmin.value) {
    params.viewMode = viewMode.value
    if (viewMode.value === 'own' && factoryCode.value) {
      params.factoryCode = factoryCode.value
    }
  } else {
    // 普通用户、浏览者、设计师等只能看到已复核通过的产品
    params.viewMode = 'full'
  }
  return params
}

let listRequest = 0

async function loadProducts() {
  const request = ++listRequest
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listProducts(buildParams(true), { signal })
    if (request !== listRequest) return
    products.value = result.rows
    total.value = result.total
    refreshFavoritedStatus()
  } catch (e) {
    if (request !== listRequest) return
    errorMessage.value = e instanceof Error ? e.message : '加载产品列表失败'
  } finally {
    if (request === listRequest) loading.value = false
  }
}

let countsRequest = 0

async function loadCounts() {
  const request = ++countsRequest
  try {
    const result = await getProductStatusCounts(buildParams(false), { signal })
    if (request === countsRequest) counts.value = result
  } catch (e) {
    console.error('加载状态统计失败', e)
  }
}

function refreshAll() {
  if (keyword.value.trim()) {
    // 商品列表先生成语义候选，页签统计复用这次召回。
    const load = loadProducts()
    const request = listRequest
    countsRequest++
    void load.then(() => {
      if (request === listRequest && !signal.aborted) void loadCounts()
    })
  } else {
    void loadProducts()
    void loadCounts()
  }
}

function handleSearch() {
  if (uploadingSearchImage.value) return
  if (keyword.value.trim()) imageSearchId.value = undefined
  page.value = 1
  refreshAll()
}

async function handleImageSearch(event: Event) {
  const input = event.target as HTMLInputElement
  const image = input.files?.[0]
  input.value = ''
  if (!image || uploadingSearchImage.value) return
  uploadingSearchImage.value = true
  try {
    const id = await startProductImageSearch(image, { signal })
    if (signal.aborted) return
    imageSearchId.value = id
    keyword.value = ''
    if (isRecycledTab.value || statusTab.value === 'soldOut') statusTab.value = 'onSale'
    page.value = 1
    refreshAll()
  } catch (e) {
    if (!signal.aborted) message.error(e instanceof Error ? e.message : '图片搜索失败')
  } finally {
    uploadingSearchImage.value = false
  }
}

function clearImageSearch() {
  imageSearchId.value = undefined
  page.value = 1
  refreshAll()
}

function handleReset() {
  listQueryStore.reset()
  refreshAll()
}

function handleTabChange(tab: SpuStatusTab) {
  if (statusTab.value === tab) return
  statusTab.value = tab
  page.value = 1
  selectedRowKeys.value = []
  loadProducts()
}

// ---------- 表格渲染 ----------
const rowKey = (row: ProductSummary) => row.rspuId

/** categoryPath 为 JSON 数组字符串，展示为「一级 / 二级」。 */
function formatCategoryPath(raw: string): string {
  if (!raw) return '-'
  try {
    const arr = JSON.parse(raw)
    if (Array.isArray(arr)) return arr.join(' / ')
  } catch {
    /* 非 JSON 时原样展示 */
  }
  return raw
}

function formatPrice(price?: number): string {
  return price != null ? `¥ ${Number(price).toFixed(2)}` : '-'
}

function resolveDictName(options: { label: string; value: string }[], code?: string): string {
  if (!code) return '-'
  return options.find(o => o.value === code)?.label || code
}

function levelTagType(code?: string): 'success' | 'info' | 'warning' | 'error' | 'default' {
  switch ((code || '').toUpperCase()) {
    case 'A': return 'success'
    case 'B': return 'info'
    case 'C': return 'warning'
    case 'S': return 'error'
    default: return 'default'
  }
}

function renderExpand(row: ProductSummary) {
  const item = (label: string, value: string, tagType: 'default' | 'success' | 'info' = 'default') =>
    h('div', { style: { display: 'flex', alignItems: 'center', gap: '6px' } }, [
      h('span', { style: { fontWeight: 600, color: '#303133' } }, `${label}:`),
      h(NTag, { size: 'small', type: tagType, bordered: false }, { default: () => value })
    ])
  return h(
    'div',
    {
      style: {
        background: '#fafafa',
        padding: '12px 32px',
        display: 'flex',
        gap: '48px',
        flexWrap: 'wrap',
        fontSize: '13px'
      }
    },
    [
      item('风格', resolveDictName(styleOptions.value, row.positioningLabel), 'info'),
      item('产品等级', resolveDictName(levelOptions.value, row.productLevel)),
      h('div', { style: { display: 'flex', alignItems: 'center', gap: '6px' } }, [
        h('span', { style: { fontWeight: 600, color: '#303133' } }, '更新时间:'),
        h('span', { style: { color: '#606266' } }, row.updatedAt || '-')
      ])
    ]
  )
}

function canDeleteRow(row: ProductSummary): boolean {
  if (!canDeleteProduct.value || isReadOnlyFullCatalog.value) return false
  if (isPlatformStaff.value) return true
  const codes = row.factoryCodes || []
  return factoryCodes.value.some(c => codes.includes(c))
}

function canManageRow(row: ProductSummary): boolean {
  return canUpdateProduct.value
    && (isPlatformStaff.value || (isFactoryAdmin.value && hasVerifiedFactoryOwner(row, factoryCodes.value)))
}

/** 已勾选且当前用户有权删除的行（无权限的行由后端逐条返回失败明细，前端只提交可删行） */
const deletableSelectedKeys = computed(() => {
  if (!hasSelection.value) return [] as string[]
  const selected = new Set(selectedRowKeys.value)
  return products.value
    .filter((row) => selected.has(row.rspuId) && canDeleteRow(row))
    .map((row) => row.rspuId)
})

/** 回收站中已勾选且有权恢复的行（恢复权限与回收一致：product:delete + 数据归属） */
const restorableSelectedKeys = computed(() => {
  if (!isRecycledTab.value) return [] as string[]
  return deletableSelectedKeys.value
})

/** 回收站中已勾选且可彻底删除的行（仅 ADMIN，物理删除不做行级归属过滤） */
const purgeableSelectedKeys = computed(() => {
  if (!isRecycledTab.value || !userStore.isAdmin) return [] as string[]
  return selectedRowKeys.value
})

const baseColumns: DataTableColumns<ProductSummary> = [
  {
    type: 'selection'
  },
  {
    type: 'expand',
    renderExpand
  },
  {
    title: '商品信息',
    key: 'productInfo',
    width: 220,
    render(row) {
      // objectFit=contain：完整展示产品图（沙发等宽幅图 cover 会切掉两侧）
      const image = h(HoverZoomImage, { src: row.primaryImageUrl, width: 50, height: 50, objectFit: 'contain' })
      return h('div', { style: { display: 'flex', alignItems: 'center', gap: '10px' } }, [
        image,
        h(
          'span',
          {
            style: {
              color: '#303133',
              overflow: 'hidden',
              textOverflow: 'ellipsis',
              whiteSpace: 'nowrap'
            }
          },
          row.productName || formatCategoryPath(row.categoryPath)
        )
      ])
    }
  },
  {
    title: '录入人 / 来源',
    key: 'sourceChannel',
    width: 175,
    ellipsis: { tooltip: true },
    render(row) {
      const actor = entryActorLabel(row.entryActorName, row.entryActorUsername, row.entryActorKind)
      const source = sourceLabel(row.sourceChannel, row.sourceFactoryName || row.ownerFactoryName || row.ownerFactoryCode,
        Boolean(row.sourceFactoryName) || row.ownerVerified)
      if (!actor) return source
      return h('div', [
        h('div', actor),
        h('div', { style: { fontSize: '12px', color: '#626975' } }, source),
      ])
    }
  },
  {
    title: '商品分类',
    key: 'categoryPath',
    width: 140,
    ellipsis: { tooltip: true },
    render(row) {
      return formatCategoryPath(row.categoryPath)
    }
  },
  {
    title: '出厂价',
    key: 'minFactoryPrice',
    width: 110,
    align: 'center',
    render(row) {
      return h(
        'span',
        {
          style: {
            fontWeight: 700,
            color: 'var(--rsdp-price)',
            fontFamily: 'var(--rsdp-font-mono)'
          }
        },
        formatPrice(row.minFactoryPrice)
      )
    }
  },
  {
    title: '销售价',
    key: 'retailPrice',
    width: 110,
    align: 'center',
    render(row) {
      return h(
        'span',
        {
          style: {
            fontWeight: 700,
            color: 'var(--rsdp-text)',
            fontFamily: 'var(--rsdp-font-mono)'
          }
        },
        formatPrice(row.retailPrice)
      )
    }
  },
  {
    title: 'SPU编码',
    key: 'rspuCode',
    width: 140,
    render(row) {
      return h(
        NButton,
        {
          text: true,
          type: 'primary',
          size: 'small',
          style: { fontFamily: 'var(--rsdp-font-mono)' },
          onClick: () => router.push(`/products/${row.rspuId}`)
        },
        { default: () => row.rspuCode || '-' }
      )
    }
  },
  {
    title: '供应商编码',
    key: 'factoryCodes',
    width: 120,
    render(row) {
      const codes = row.factoryCodes || []
      return codes.length === 0 ? h('span', { style: { color: '#999' } }, '-') : codes.join(', ')
    }
  },
  {
    title: '产品等级',
    key: 'productLevel',
    width: 90,
    align: 'center',
    render(row) {
      if (!row.productLevel) return h('span', { style: { color: '#999' } }, '-')
      return h(
        NTag,
        { size: 'small', type: levelTagType(row.productLevel), bordered: false },
        { default: () => resolveDictName(levelOptions.value, row.productLevel) }
      )
    }
  },
  {
    title: '销售状态',
    key: 'status',
    width: 90,
    align: 'center',
    render(row) {
      if (isRecycledTab.value) {
        return h(NTag, { size: 'small', type: 'default' }, { default: () => '已回收' })
      }
      return h(NSwitch, {
        value: row.status === 'active',
        size: 'small',
        disabled: !canManageRow(row),
        onUpdateValue: (value: boolean) => handleToggleStatus(row, value)
      })
    }
  },
  { title: '创建时间', key: 'createdAt', width: 160 },
  {
    title: '收藏',
    key: 'favorite',
    width: 70,
    render(row) {
      if (isRecycledTab.value) return h('span', { style: { color: '#999' } }, '-')
      const favorited = favoritedIds.value.has(row.rspuId)
      return h(
        NButton,
        {
          size: 'small',
          quaternary: true,
          type: favorited ? 'error' : 'default',
          loading: favoriteToggling.value === row.rspuId,
          onClick: () => toggleFavorite(row)
        },
        { default: () => (favorited ? '♥' : '♡') }
      )
    }
  },
  {
    title: '操作',
    key: 'actions',
    width: 150,
    fixed: 'right',
    render(row) {
      const buttons = [
        h(
          NButton,
          { text: true, type: 'primary', size: 'small', onClick: () => router.push(`/products/${row.rspuId}`) },
          { default: () => '详情' }
        )
      ]
      if (!isRecycledTab.value) {
        // 选品篮：已入篮的项按钮置灰为「已入篮」
        const inBasket = selectionStore.has(row.rspuId)
        buttons.push(
          h(
            NButton,
            {
              text: true,
              type: inBasket ? 'default' : 'primary',
              size: 'small',
              disabled: inBasket,
              onClick: () => handleAddToBasket(row)
            },
            { default: () => (inBasket ? '已入篮' : '入篮') }
          )
        )
        if (canManageRow(row)) {
          buttons.push(
            h(
              NButton,
              { text: true, type: 'primary', size: 'small', onClick: () => router.push(`/products/${row.rspuId}`) },
              { default: () => '修改' }
            )
          )
        }
        if (canDeleteRow(row)) {
          buttons.push(
            h(
              NButton,
              { text: true, type: 'error', size: 'small', onClick: () => handleRecycle(row) },
              { default: () => '回收' }
            )
          )
        }
      } else {
        // 回收站：恢复（product:delete 权限）+ 彻底删除（仅 ADMIN）
        if (canDeleteProduct.value) {
          buttons.push(
            h(
              NButton,
              { text: true, type: 'primary', size: 'small', onClick: () => handleRestore(row) },
              { default: () => '恢复' }
            )
          )
        }
        if (userStore.isAdmin) {
          buttons.push(
            h(
              NButton,
              { text: true, type: 'error', size: 'small', onClick: () => handlePermanentDelete(row) },
              { default: () => '彻底删除' }
            )
          )
        }
      }
      return h(NSpace, { size: 4 }, { default: () => buttons })
    }
  }
]

// 「出厂价」列仅平台运营（ADMIN/EDITOR）可见：后端已将 minFactoryPrice 掩码为 null（兜底层），
// 前端隐藏列为体验层，两层并存。
const columns = computed<DataTableColumns<ProductSummary>>(() =>
  isPlatformStaff.value
    ? baseColumns
    : baseColumns.filter((c) => (c as { key?: string }).key !== 'minFactoryPrice')
)

// ---------- 交互动作 ----------
function handleToggleStatus(row: ProductSummary, target: boolean) {
  const action = target ? '上架' : '下架'
  dialog.warning({
    title: `确认${action}`,
    content: `确定要${action}商品「${formatCategoryPath(row.categoryPath)}」吗？`,
    positiveText: `确认${action}`,
    negativeText: '取消',
    onPositiveClick: async () => {
      try {
        await updateProductStatus(row.rspuId, target ? 'active' : 'inactive')
        message.success(`已${action}`)
        refreshAll()
      } catch (e) {
        message.error(e instanceof Error ? e.message : `${action}失败`)
      }
    }
  })
}

function handleRecycle(row: ProductSummary) {
  dialog.warning({
    title: '确认回收',
    content: `确定要回收商品「${formatCategoryPath(row.categoryPath)}」吗？回收后可在「回收站」页签查看，删除后可在数据库中恢复。`,
    positiveText: '确认回收',
    negativeText: '取消',
    onPositiveClick: async () => {
      try {
        await deleteProduct(row.rspuId)
        message.success('已回收')
        refreshAll()
      } catch (e) {
        message.error(e instanceof Error ? e.message : '回收失败')
      }
    }
  })
}

function handleRestore(row: ProductSummary) {
  dialog.info({
    title: '确认恢复',
    content: `确定要恢复商品「${row.productName || formatCategoryPath(row.categoryPath)}」吗？变体/报价/图片/搭配关系将一并恢复（风格、场景关联删除时已清除，需重新识别或补充）。`,
    positiveText: '确认恢复',
    negativeText: '取消',
    onPositiveClick: async () => {
      try {
        await restoreProduct(row.rspuId)
        message.success('已恢复')
        refreshAll()
      } catch (e) {
        message.error(e instanceof Error ? e.message : '恢复失败')
      }
    }
  })
}

function handlePermanentDelete(row: ProductSummary) {
  dialog.error({
    title: '确认彻底删除',
    content: `彻底删除商品「${row.productName || formatCategoryPath(row.categoryPath)}」将物理删除全部数据与图片文件，不可恢复！确定继续吗？`,
    positiveText: '彻底删除',
    negativeText: '取消',
    onPositiveClick: async () => {
      try {
        await permanentDeleteProduct(row.rspuId)
        message.success('已彻底删除')
        refreshAll()
      } catch (e) {
        message.error(e instanceof Error ? e.message : '彻底删除失败')
      }
    }
  })
}

function handleBatchStatus() {
  if (selectedRowKeys.value.length === 0) {
    message.warning('请先选择商品')
    return
  }
  batchStatusValue.value = 'active'
  batchStatusVisible.value = true
}

async function confirmBatchStatus() {
  batchStatusSaving.value = true
  try {
    const results = await Promise.allSettled(
      selectedRowKeys.value.map(id => updateProductStatus(id, batchStatusValue.value))
    )
    const failed = results.filter(r => r.status === 'rejected').length
    const succeeded = results.length - failed
    if (failed === 0) {
      message.success(`已批量${batchStatusValue.value === 'active' ? '上架' : '下架'} ${succeeded} 个商品`)
    } else {
      message.warning(`成功 ${succeeded} 个，失败 ${failed} 个`)
    }
    batchStatusVisible.value = false
    selectedRowKeys.value = []
    refreshAll()
  } finally {
    batchStatusSaving.value = false
  }
}

function handleBatchPrice() {
  if (selectedRowKeys.value.length === 0) {
    message.warning('请先选择商品')
    return
  }
  if (selectedRowKeys.value.length > 500) {
    message.warning('单次最多为 500 个商品设置售价')
    return
  }
  batchPriceIds.value = [...selectedRowKeys.value]
  batchPriceVisible.value = true
}

function handleBatchPriceSaved() {
  selectedRowKeys.value = []
  refreshAll()
}

function handleBuildQuote() {
  if (selectedRowKeys.value.length === 0) return
  router.push(`/quotes/build?rspuIds=${selectedRowKeys.value.join(',')}`)
}

// ---------- 选品篮 ----------
function toSelectionItem(row: ProductSummary) {
  return {
    rspuId: row.rspuId,
    productName: row.productName || formatCategoryPath(row.categoryPath),
    rspuCode: row.rspuCode,
    primaryImageUrl: row.primaryImageUrl,
    retailPrice: row.retailPrice,
    minFactoryPrice: row.minFactoryPrice
  }
}

function handleAddToBasket(row: ProductSummary) {
  const result = selectionStore.add(toSelectionItem(row))
  if (result === 'added') {
    message.success('已加入选品篮')
  } else if (result === 'full') {
    message.warning(`选品篮最多暂存 ${MAX_SELECTION_ITEMS} 个产品`)
  }
}

function handleBatchAddToBasket() {
  if (selectedRowKeys.value.length === 0) {
    message.warning('请先选择商品')
    return
  }
  const selected = new Set(selectedRowKeys.value.map(String))
  const rows = products.value.filter(r => selected.has(r.rspuId))
  const result = selectionStore.addMany(rows.map(toSelectionItem))
  if (result.added > 0) {
    message.success(describeAddManyResult(result))
  } else {
    message.warning(describeAddManyResult(result))
  }
}

// ---------- 字典 ----------
async function loadDicts() {
  try {
    const [categoryDicts, levelDicts, styleDicts, sceneDicts, materialDicts] =
      await Promise.all([
        listDicts('category', { signal }),
        listDicts('factory_level', { signal }),
        listDicts('style', { signal }),
        listDicts('scene', { signal }),
        listDicts('material', { signal })
      ])
    categoryOptions.value = categoryDicts.map(d => ({ label: d.dictName, value: d.dictCode }))
    levelOptions.value = levelDicts.map(d => ({ label: d.dictName, value: d.dictCode }))
    styleOptions.value = styleDicts.map(d => ({ label: d.dictName, value: d.dictCode }))
    sceneOptions.value = sceneDicts.map(d => ({ label: d.dictName, value: d.dictCode }))
    materialOptions.value = materialDicts.map(d => ({ label: d.dictName, value: d.dictCode }))
  } catch (e) {
    console.error('加载字典失败', e)
  }
}

function handleBatchDelete() {
  const ids = deletableSelectedKeys.value
  if (ids.length === 0 || batchDeleting.value) return
  const skippedCount = selectedRowKeys.value.length - ids.length
  dialog.warning({
    title: '批量删除确认',
    content: skippedCount > 0
      ? `确定要删除选中的 ${ids.length} 个产品吗？（另有 ${skippedCount} 个无权限删除，将被跳过）删除后可在数据库中恢复，前端列表将不再展示。`
      : `确定要删除选中的 ${ids.length} 个产品吗？删除后可在数据库中恢复，前端列表将不再展示。`,
    positiveText: '确认删除',
    negativeText: '取消',
    onPositiveClick: async () => {
      batchDeleting.value = true
      try {
        const result = await batchDeleteProducts(ids)
        if (result.failedCount === 0) {
          message.success(`已删除 ${result.deletedCount} 个产品`)
          selectedRowKeys.value = []
        } else {
          // 部分失败：保留失败项勾选，便于用户核对后重试
          const failedIds = result.failures.map((f) => f.rspuId)
          selectedRowKeys.value = failedIds
          dialog.warning({
            title: `删除完成：成功 ${result.deletedCount} 个，失败 ${result.failedCount} 个`,
            content: result.failures.map((f) => `${f.rspuId}：${f.reason}`).join('\n'),
            positiveText: '确定'
          })
        }
        // 与恢复/彻底删除同口径：回第一页并同时刷新列表与页签计数——
        // 大批量删除后当前页可能超出范围（空页看似"没刷新"），计数也需同步更新
        page.value = 1
        refreshAll()
      } catch (e: unknown) {
        errorMessage.value = e instanceof Error ? e.message : '批量删除产品失败'
      } finally {
        batchDeleting.value = false
      }
    }
  })
}

function handleBatchRestore() {
  const ids = restorableSelectedKeys.value
  if (ids.length === 0 || batchRestoring.value) return
  const skippedCount = selectedRowKeys.value.length - ids.length
  dialog.info({
    title: '批量恢复确认',
    content: skippedCount > 0
      ? `确定要恢复选中的 ${ids.length} 个产品吗？（另有 ${skippedCount} 个无权限恢复，将被跳过）变体/报价/图片/搭配关系将一并恢复。`
      : `确定要恢复选中的 ${ids.length} 个产品吗？变体/报价/图片/搭配关系将一并恢复（风格、场景关联删除时已清除，需重新识别或补充）。`,
    positiveText: '确认恢复',
    negativeText: '取消',
    onPositiveClick: async () => {
      batchRestoring.value = true
      try {
        const results = await Promise.allSettled(ids.map(id => restoreProduct(id)))
        const failedIds = ids.filter((_, i) => results[i].status === 'rejected')
        if (failedIds.length === 0) {
          message.success(`已恢复 ${ids.length} 个产品`)
          selectedRowKeys.value = []
        } else {
          // 部分失败：保留失败项勾选，便于核对后重试
          selectedRowKeys.value = failedIds
          message.warning(`恢复完成：成功 ${ids.length - failedIds.length} 个，失败 ${failedIds.length} 个`)
        }
        refreshAll()
      } finally {
        batchRestoring.value = false
      }
    }
  })
}

function handleBatchPurge() {
  const ids = purgeableSelectedKeys.value
  if (ids.length === 0 || batchPurging.value) return
  dialog.error({
    title: '批量彻底删除确认',
    content: `彻底删除选中的 ${ids.length} 个产品将物理删除全部数据与图片文件，不可恢复！确定继续吗？`,
    positiveText: '彻底删除',
    negativeText: '取消',
    onPositiveClick: async () => {
      batchPurging.value = true
      try {
        const results = await Promise.allSettled(ids.map(id => permanentDeleteProduct(id)))
        const failedIds = ids.filter((_, i) => results[i].status === 'rejected')
        if (failedIds.length === 0) {
          message.success(`已彻底删除 ${ids.length} 个产品`)
          selectedRowKeys.value = []
        } else {
          selectedRowKeys.value = failedIds
          message.warning(`彻底删除完成：成功 ${ids.length - failedIds.length} 个，失败 ${failedIds.length} 个`)
        }
        refreshAll()
      } finally {
        batchPurging.value = false
      }
    }
  })
}

onMounted(async () => {
  if (!userStore.userInfo) {
    await userStore.fetchUserInfo()
  }
  selectedRowKeys.value = []
  viewMode.value = isPlatformStaff.value || !isFactoryAdmin.value || viewFullCatalog.value ? 'full' : 'own'
  // 支持从首页分级导航等入口带筛选参数进入
  const query = route.query
  const fromEntry = typeof query.entryBatch === 'string' && canImportProduct.value
  const changedBatch = fromEntry && entryBatch.value !== query.entryBatch
  if (fromEntry) {
    listQueryStore.reset()
    sourceChannel.value = null
    statusTab.value = 'onSale'
    entryBatch.value = String(query.entryBatch)
    router.replace({ query: { ...query, entryBatch: undefined } })
  }
  if (typeof query.keyword === 'string') {
    keyword.value = query.keyword
    imageSearchId.value = undefined
  }
  if (typeof query.positioningLabel === 'string') styleCode.value = query.positioningLabel
  if (typeof query.sceneCode === 'string') sceneCode.value = query.sceneCode
  if (typeof query.materialTag === 'string') materialTag.value = query.materialTag
  loadDicts()
  loadFavoriteFolders()
  if (!changedBatch) refreshAll()
})

// 下拉类筛选变化即刷新（文本输入与日期范围由「搜索」按钮触发）
watch([aiStatus, entryBatch, sourceChannel, categoryCode, productTypeCode, productLevel, styleCode, sceneCode, materialTag, hasPrimaryImage, pendingClassification, dimA, dimB, dimC, dimD, dimE, dimF, sixDimMatch, factoryCode, sort], () => {
  page.value = 1
  refreshAll()
})
</script>

<template>
  <div class="product-list-page">
    <n-modal :show="aiIds.length > 0" preset="card" title="批量 AI 复核" style="width:min(900px,95vw)" @update:show="v => { if (!v) aiIds = [] }">
      <ProductAiReview v-if="aiIds.length" :ids="aiIds" @saved="refreshAll" />
    </n-modal>
    <n-card title="产品库 · 商品列表" :bordered="false">
      <!-- 搜索行 -->
      <n-form label-placement="left" label-width="80" :show-feedback="false">
        <n-grid :cols="4" :x-gap="24" :y-gap="12">
          <n-form-item-gi label="搜商品">
            <n-input-group>
              <n-input v-model:value="keyword" placeholder="商品名或描述，如中古风沙发" :maxlength="300" clearable @keydown.enter="handleSearch" />
              <n-button :loading="uploadingSearchImage" @click="imageInput?.click()">搜图</n-button>
            </n-input-group>
            <input ref="imageInput" type="file" accept="image/jpeg,image/png,image/webp,image/gif,image/bmp" hidden @change="handleImageSearch">
          </n-form-item-gi>
          <n-form-item-gi label="供应商编码">
            <n-input v-model:value="supplierCode" placeholder="请输入供应商编码" clearable @keydown.enter="handleSearch" />
          </n-form-item-gi>
          <n-form-item-gi label="SPU 编码">
            <n-input v-model:value="rspuCode" placeholder="请输入SPU 编码" clearable @keydown.enter="handleSearch" />
          </n-form-item-gi>
          <n-form-item-gi>
            <n-space align="center">
              <n-button type="primary" @click="handleSearch">搜索</n-button>
              <n-tag v-if="imageSearchId" closable @close="clearImageSearch">参考图搜索</n-tag>
              <n-button @click="handleReset">重置</n-button>
              <n-button v-if="canCreateProduct" type="primary" ghost @click="router.push({ name: 'SingleEntry' })">新增</n-button>
              <n-button v-if="canImportProduct" @click="router.push('/products/excel-ai-import')">批量导入</n-button>
              <n-button text type="primary" class="expand-toggle" @click="filtersExpanded = !filtersExpanded">
                {{ filtersExpanded ? '收起筛选' : '展开筛选' }}
                <span v-if="!filtersExpanded && activeAdvancedCount > 0">({{ activeAdvancedCount }})</span>
                <span class="expand-arrow">{{ filtersExpanded ? '▲' : '▼' }}</span>
              </n-button>
            </n-space>
          </n-form-item-gi>
        </n-grid>
        <!-- 高级筛选区（默认折叠） -->
        <n-grid v-show="filtersExpanded" :cols="4" :x-gap="24" :y-gap="12" style="margin-top: 12px;">
          <n-form-item-gi label="商品分类">
            <n-select v-model:value="categoryCode" :options="categoryOptions" placeholder="请选择商品分类" clearable />
          </n-form-item-gi>
          <n-form-item-gi label="产品等级">
            <n-select v-model:value="productLevel" :options="levelOptions" placeholder="请选择" clearable />
          </n-form-item-gi>
          <n-form-item-gi label="风格">
            <n-select v-model:value="styleCode" :options="styleOptions" placeholder="请选择" clearable />
          </n-form-item-gi>
          <n-form-item-gi label="场景">
            <n-select v-model:value="sceneCode" :options="sceneOptions" placeholder="请选择" clearable />
          </n-form-item-gi>
          <n-form-item-gi label="材质">
            <n-select v-model:value="materialTag" :options="materialOptions" placeholder="请选择" clearable />
          </n-form-item-gi>
          <!-- 图片资产筛选：补齐 AI 搭配数据（主图有无） -->
          <n-form-item-gi label="主图">
            <n-select v-model:value="hasPrimaryImage" :options="imageAssetOptions" placeholder="不限" clearable />
          </n-form-item-gi>
          <n-form-item-gi label="待归类">
            <n-checkbox v-model:checked="pendingClassification">仅看未发码/有疑似同款</n-checkbox>
          </n-form-item-gi>
          <!-- 六维形态特征筛选：维度名与枚举项跟随已选品类（A/B/C/D/F） -->
          <n-form-item-gi
            v-for="dimKey in sixDimFilterKeys"
            :key="dimKey"
            :label="sixDimSchema.dims[dimKey]?.label || `维度 ${dimKey}`"
          >
            <n-select
              :value="sixDimRefs[dimKey].value"
              :options="sixDimOptions(dimKey)"
              :filter="matchSixDimOption"
              :loading="sixDimLoading"
              :placeholder="!categoryCode ? '请先选择商品分类' : sixDimError || '请选择'"
              :disabled="sixDimDisabled"
              clearable
              filterable
              multiple
              @update:value="(v: string[]) => (sixDimRefs[dimKey].value = v)"
            />
          </n-form-item-gi>
          <n-form-item-gi v-if="secondaryTypes.length" label="二级产品类型">
            <n-select
              v-model:value="productTypeCode"
              :options="secondaryTypes.map(type => ({ label: type.name, value: type.code, aliases: type.aliases }))"
              :filter="matchSixDimOption"
              filterable
              clearable
            />
          </n-form-item-gi>
          <n-form-item-gi v-if="categoryCode" label="六维匹配">
            <n-select
              v-model:value="sixDimMatch"
              :options="[{ label: '同维全部满足', value: 'all' }, { label: '同维任一满足', value: 'any' }]"
            />
          </n-form-item-gi>
          <!-- 价格区间筛选（平台员工按最低出厂价、其他角色按零售参考价，后端自动区分），由「搜索」按钮触发 -->
          <n-form-item-gi label="价格区间">
            <n-space align="center" :wrap="false">
              <n-input-number v-model:value="priceMin" :min="0" placeholder="最低价" clearable style="width: 100%;" @keydown.enter="handleSearch" />
              <span>-</span>
              <n-input-number v-model:value="priceMax" :min="0" placeholder="最高价" clearable style="width: 100%;" @keydown.enter="handleSearch" />
            </n-space>
          </n-form-item-gi>
          <!-- 排序（默认最新，变化即刷新） -->
          <n-form-item-gi label="录入来源">
            <n-select v-model:value="sourceChannel" clearable :options="sourceOptions" placeholder="全部来源" />
          </n-form-item-gi>
          <n-form-item-gi label="排序">
            <n-select v-model:value="sort" :options="sortOptions" />
          </n-form-item-gi>
          <n-form-item-gi label="创建时间" :span="2">
            <n-date-picker v-model:value="createdRange" type="daterange" clearable style="width: 100%;" />
          </n-form-item-gi>
        </n-grid>
      </n-form>

      <!-- 工厂管理员视图切换 -->
      <n-space v-if="isFactoryAdmin" align="center" style="margin-top: 12px;">
        <n-select
          v-model:value="factoryCode"
          :options="factoryOptions"
          clearable
          style="width: 180px;"
          placeholder="选择工厂"
          :disabled="viewMode === 'full'"
        />
        <n-switch
          v-if="isPlatformStaff || viewFullCatalog"
          :value="viewFullCatalog"
          :loading="savingPreference"
          @update:value="toggleFullCatalog"
        >
          <template #checked>全库去重视图</template>
          <template #unchecked>仅自己的产品</template>
        </n-switch>
        <n-text v-else depth="3" style="font-size: 12px;">
          仅自己的产品（全库视图需平台开启）
        </n-text>
      </n-space>

      <n-alert v-if="errorMessage" type="error" :show-icon="true" style="margin-top: 12px;">
        {{ errorMessage }}
      </n-alert>

      <n-alert v-if="isReadOnlyFullCatalog" type="info" :show-icon="true" style="margin-top: 12px;">
        当前展示授权公共库。已核验归属本厂的商品可编辑和上下架，其他工厂的商品仅供查看。
      </n-alert>

      <!-- 列表区 -->
      <div style="margin-top: 16px;">
        <n-space v-if="!isRecycledTab" style="margin-bottom: 4px;">
          <n-tag v-if="entryBatch" closable @close="entryBatch = undefined">本次录入 · {{ entryBatch.slice(-8) }}</n-tag>
          <n-select v-if="canUpdateProduct" v-model:value="aiStatus" clearable :options="aiFilters" placeholder="AI 识别状态" style="width: 160px" @update:value="selectedRowKeys = []" />
          <n-button v-if="canUpdateProduct" :disabled="!hasSelection || selectedRowKeys.length > 500" @click="aiIds = [...selectedRowKeys]">批量 AI 复核</n-button>
          <n-button v-if="canUpdateProduct" type="primary" @click="handleBatchStatus">修改产品状态</n-button>
          <n-button v-if="canUpdateProduct && isPlatformStaff" @click="handleBatchPrice">按系数设置售价</n-button>
          <n-button
            v-if="deletableSelectedKeys.length > 0"
            type="error"
            :loading="batchDeleting"
            @click="handleBatchDelete"
          >
            批量删除（{{ deletableSelectedKeys.length }}）
          </n-button>
          <template v-if="hasSelection">
            <span>已选择 {{ selectedRowKeys.length }} 个产品</span>
            <n-button secondary @click="handleBatchAddToBasket">批量入篮</n-button>
            <n-button v-if="canGenerateQuote" type="primary" secondary @click="handleBuildQuote">生成报价单</n-button>
          </template>
        </n-space>
        <n-space v-else style="margin-bottom: 4px;">
          <n-button
            v-if="restorableSelectedKeys.length > 0"
            type="primary"
            :loading="batchRestoring"
            @click="handleBatchRestore"
          >
            批量恢复（{{ restorableSelectedKeys.length }}）
          </n-button>
          <n-button
            v-if="purgeableSelectedKeys.length > 0"
            type="error"
            :loading="batchPurging"
            @click="handleBatchPurge"
          >
            批量彻底删除（{{ purgeableSelectedKeys.length }}）
          </n-button>
        </n-space>

        <!-- 状态页签 -->
        <div class="status-tabs">
          <div
            v-for="tab in tabs"
            :key="tab.key"
            class="status-tab"
            :class="{ active: statusTab === tab.key }"
            @click="handleTabChange(tab.key)"
          >
            {{ tab.label }}({{ counts[tab.countKey] }})
          </div>
        </div>

        <n-data-table
          v-model:checked-row-keys="selectedRowKeys"
          :row-key="rowKey"
          :columns="columns"
          :data="products"
          :loading="loading"
          :bordered="false"
          :single-line="false"
          :scroll-x="1490"
          striped
        />

        <n-space justify="end" style="margin-top: 16px;">
          <n-pagination
            v-model:page="page"
            v-model:page-size="size"
            :item-count="total"
            :page-sizes="[10, 20, 50, 100, 200]"
            show-size-picker
            show-quick-jumper
            @update:page="loadProducts"
            @update:page-size="(s: number) => { size = s; page = 1; loadProducts() }"
          >
            <template #prefix>
              共 {{ total }} 条
            </template>
          </n-pagination>
        </n-space>
      </div>
    </n-card>

    <BatchSalePriceModal
      v-if="batchPriceVisible"
      v-model:show="batchPriceVisible"
      :rspu-ids="batchPriceIds"
      @saved="handleBatchPriceSaved"
    />

    <!-- 批量修改产品状态弹窗 -->
    <n-modal
      v-model:show="batchStatusVisible"
      preset="dialog"
      title="修改产品状态"
      positive-text="确认"
      negative-text="取消"
      :positive-button-props="{ loading: batchStatusSaving }"
      @positive-click="confirmBatchStatus"
    >
      <n-space vertical style="margin-top: 8px;">
        <span>已选择 {{ selectedRowKeys.length }} 个商品，请选择目标状态：</span>
        <n-radio-group v-model:value="batchStatusValue">
          <n-radio-button value="active">上架（出售中）</n-radio-button>
          <n-radio-button value="inactive">下架（仓库中）</n-radio-button>
        </n-radio-group>
      </n-space>
    </n-modal>

    <!-- 收藏文件夹选择弹窗 -->
    <n-modal
      v-model:show="showFavoriteFolderModal"
      preset="card"
      title="选择收藏文件夹"
      style="width: 420px;"
      @update:show="(show: boolean) => { if (!show) { pendingFavoriteRow = null; favoriteToggling = null } }"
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
          <n-button @click="showFavoriteFolderModal = false; pendingFavoriteRow = null; favoriteToggling = null">取消</n-button>
          <n-button type="primary" :loading="!!favoriteToggling" @click="confirmAddFavorite">确认收藏</n-button>
        </n-space>
      </template>
    </n-modal>
  </div>
</template>

<style scoped>
.product-list-page {
  padding: 15px;
  background: #f0f2f5;
  min-height: calc(100vh - 60px);
}

.expand-toggle {
  font-size: 13px;
}

.expand-arrow {
  margin-left: 2px;
  font-size: 10px;
}

.status-tabs {
  display: flex;
  gap: 24px;
  border-bottom: 1px solid var(--rsdp-border, #efeff5);
  margin-bottom: 12px;
}

.status-tab {
  padding: 8px 2px;
  font-size: 14px;
  color: #606266;
  cursor: pointer;
  border-bottom: 2px solid transparent;
  transition: color 0.15s;
}

.status-tab:hover {
  color: var(--rsdp-primary, #1a1a1a);
}

.status-tab.active {
  color: var(--rsdp-primary, #1a1a1a);
  font-weight: 600;
  border-bottom-color: var(--rsdp-primary, #1a1a1a);
}
</style>
