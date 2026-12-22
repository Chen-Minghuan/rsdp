<script setup lang="ts">
import {
  NAlert, NButton, NCard, NCheckbox, NDataTable, NDatePicker, NForm, NFormItemGi, NGrid, NInput,
  NInputGroup, NInputNumber, NModal, NPagination, NRadioButton, NRadioGroup, NSelect, NSpace, NSwitch,
  NTag, NText, useMessage
} from 'naive-ui'
import { ref, onMounted, watch, computed } from 'vue'
import { storeToRefs } from 'pinia'
import { useRoute, useRouter } from 'vue-router'
import { listProducts, startProductImageSearch, getProductStatusCounts } from '@/api/product'
import { updateMyPreferences } from '@/api/auth'
import { listDicts } from '@/api/dict'
import { getSixDimSchema } from '@/utils/sixDimLabels'
import { matchSixDimOption } from '@/utils/sixDimDictionary'
import { SIX_DIM_KEYS, useSixDimCatalog } from '@/composables/useSixDimCatalog'
import { useUserStore } from '@/stores/user'
import { useSelectionStore, describeAddManyResult, MAX_SELECTION_ITEMS } from '@/stores/selection'
import { useProductListQueryStore } from '@/stores/productListQuery'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import { useRequestAbort } from '@/composables/useRequestAbort'
import type { ProductSort, ProductSummary, SpuStatusCounts, SpuStatusTab } from '@/types/product'
import { sourceOptions } from '@/utils/catalogSource'
import { aiFilters } from '@/utils/productAi'
import { useListFavorites } from '@/composables/useListFavorites'
import { toTriBool, toSelectionItem } from '@/utils/productList'
import { useProductColumns } from '@/composables/useProductColumns'
import { useProductListActions } from '@/composables/useProductListActions'
import BatchSalePriceModal from '@/components/product/BatchSalePriceModal.vue'
import dayjs from 'dayjs'
import ProductAiReview from '@/components/product/ProductAiReview.vue'

const aiIds = ref<string[]>([])
const router = useRouter()
const route = useRoute()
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

const {
  favoritedIds,
  favoriteToggling,
  favoriteFolders,
  showFavoriteFolderModal,
  selectedFavoriteFolderId,
  pendingFavoriteRow,
  refreshFavoritedStatus,
  loadFavoriteFolders,
  toggleFavorite,
  confirmAddFavorite
} = useListFavorites({ products, isRecycledTab, message })

// ---------- 批量修改状态 ----------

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
const {
  batchDeleting, batchRestoring, batchPurging, batchPriceVisible, batchPriceIds, batchStatusVisible,
  batchStatusValue, batchStatusSaving, canDeleteRow, canManageRow, deletableSelectedKeys,
  restorableSelectedKeys, purgeableSelectedKeys, handleToggleStatus, handleRecycle, handleRestore,
  handlePermanentDelete, handleBatchStatus, confirmBatchStatus, handleBatchPrice,
  handleBatchPriceSaved, handleBatchDelete, handleBatchRestore, handleBatchPurge
} = useProductListActions({
  products, selectedRowKeys, page, errorMessage, refreshAll, canDeleteProduct, canUpdateProduct,
  isReadOnlyFullCatalog, isRecycledTab, isPlatformStaff, isFactoryAdmin, hasSelection, factoryCodes
})

const rowKey = (row: ProductSummary) => row.rspuId

const { columns } = useProductColumns({
  styleOptions,
  levelOptions,
  isRecycledTab,
  canManageRow,
  handleToggleStatus,
  favoritedIds,
  favoriteToggling,
  toggleFavorite,
  handleAddToBasket,
  canDeleteRow,
  handleRecycle,
  canDeleteProduct,
  handleRestore,
  handlePermanentDelete,
  isPlatformStaff
})

function handleBuildQuote() {
  if (selectedRowKeys.value.length === 0) return
  router.push(`/quotes/build?rspuIds=${selectedRowKeys.value.join(',')}`)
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

<style scoped src="../styles/views/ProductListView.css"></style>
