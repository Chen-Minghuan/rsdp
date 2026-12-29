<script setup lang="ts">
import {
  NAlert, NButton, NCard, NDataTable, NDropdown, NModal, NPagination, NRadioButton, NRadioGroup,
  NSelect, NSpace, NSwitch, NText, useMessage
} from 'naive-ui'
import { ref, onMounted, computed } from 'vue'
import { storeToRefs } from 'pinia'
import { useRoute, useRouter } from 'vue-router'
import { listProducts, startProductImageSearch, getProductStatusCounts } from '@/api/product'
import { updateMyPreferences } from '@/api/auth'
import { listDicts } from '@/api/dict'
import ProductSearchTools from '@/components/product/ProductSearchTools.vue'
import type { FilterChoices } from '@/types/productFilters'
import { productFilterParams } from '@/utils/productFilters'
import { useUserStore } from '@/stores/user'
import { useSelectionStore, describeAddManyResult, MAX_SELECTION_ITEMS } from '@/stores/selection'
import { useProductListQueryStore } from '@/stores/productListQuery'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import { useRequestAbort } from '@/composables/useRequestAbort'
import type { ProductListParams, ProductSort, ProductSummary, SpuStatusCounts, SpuStatusTab } from '@/types/product'
import { useListFavorites } from '@/composables/useListFavorites'
import { toSelectionItem } from '@/utils/productList'
import { useProductColumns } from '@/composables/useProductColumns'
import { useProductListActions } from '@/composables/useProductListActions'
import BatchSalePriceModal from '@/components/product/BatchSalePriceModal.vue'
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
  page, size, entryBatch, keyword, imageSearchId, filters, sort, statusTab
} = storeToRefs(listQueryStore)

const canDeleteProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_DELETE))
const canUpdateProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_UPDATE))
const canImportProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_IMPORT))
const canCreateProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_CREATE)
  && userStore.hasAnyRole([ROLES.ADMIN, ROLES.EDITOR, ROLES.FACTORY_ADMIN]))
const uploadingSearchImage = ref(false)
const canGenerateQuote = computed(() => userStore.hasPermission(PERMISSIONS.QUOTE_GENERATE))
const isFactoryAdmin = computed(() => userStore.hasRole(ROLES.FACTORY_ADMIN))
const isPlatformStaff = computed(() => userStore.isPlatformStaff)
const factoryCodes = computed(() => userStore.userInfo?.factoryCodes || [])

const sortOptions: { label: string; key: ProductSort }[] = [
  { label: '最新创建', key: 'newest' },
  { label: '价格升序', key: 'price_asc' },
  { label: '价格降序', key: 'price_desc' }
]
const sortLabel = computed(() => sortOptions.find(o => o.key === sort.value)?.label)
const choices = ref<FilterChoices>({ category: [], level: [], style: [], scene: [], material: [] })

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
    handleSearch()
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

// ---------- 数据加载 ----------
function buildParams(includeTab: boolean): ProductListParams {
  const params: ProductListParams = {
    ...productFilterParams(filters.value, canUpdateProduct.value),
    entryBatch: canImportProduct.value ? entryBatch.value : undefined,
    page: page.value,
    size: size.value,
    keyword: imageSearchId.value ? undefined : keyword.value || undefined,
    semantic: !imageSearchId.value && keyword.value ? true : undefined,
    imageSearchId: imageSearchId.value,
    sort: sort.value === 'newest' ? undefined : sort.value,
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
  selectedRowKeys.value = []
  page.value = 1
  refreshAll()
}

function changeSort(key: string) {
  const next = sortOptions.find(option => option.key === key)
  if (next && sort.value !== next.key) {
    sort.value = next.key
    handleSearch()
  }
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
    handleSearch()
  } catch (e) {
    if (!signal.aborted) message.error(e instanceof Error ? e.message : '图片搜索失败')
  } finally {
    uploadingSearchImage.value = false
  }
}

function changePage(next: number) {
  selectedRowKeys.value = []
  page.value = next
  loadProducts()
}

function handleTabChange(tab: SpuStatusTab) {
  if (statusTab.value === tab) return
  statusTab.value = tab
  changePage(1)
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
  styleOptions: computed(() => choices.value.style),
  levelOptions: computed(() => choices.value.level),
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

const moreActions = computed(() => [
  { key: 'basket', label: '批量入篮' },
  ...(canGenerateQuote.value ? [{ key: 'quote', label: '生成报价单' }] : []),
  ...(deletableSelectedKeys.value.length
    ? [{ key: 'delete', label: '批量删除（' + deletableSelectedKeys.value.length + '）', disabled: batchDeleting.value }]
    : [])
])

function runMoreAction(key: string) {
  if (key === 'basket') handleBatchAddToBasket()
  else if (key === 'quote') handleBuildQuote()
  else if (key === 'delete') handleBatchDelete()
}

async function loadDicts() {
  const load = async (type: string) => (await listDicts(type, { signal }))
    .map(d => ({ label: d.dictName, value: d.dictCode }))
  try {
    const [category, level, style, scene, material] = await Promise.all([
      load('category'), load('factory_level'), load('style'), load('scene'), load('material')
    ])
    choices.value = { category, level, style, scene, material }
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
  if (fromEntry) {
    listQueryStore.reset()
    statusTab.value = 'onSale'
    entryBatch.value = String(query.entryBatch)
    router.replace({ query: { ...query, entryBatch: undefined } })
  }
  if (!canUpdateProduct.value) filters.value.aiStatus = null
  if (!canImportProduct.value) entryBatch.value = undefined
  if (typeof query.keyword === 'string') {
    keyword.value = query.keyword.trim()
    imageSearchId.value = undefined
  }
  if (typeof query.positioningLabel === 'string') filters.value.styleCode = query.positioningLabel
  if (typeof query.sceneCode === 'string') filters.value.sceneCode = query.sceneCode
  if (typeof query.materialTag === 'string') filters.value.materialTag = query.materialTag
  loadDicts()
  loadFavoriteFolders()
  refreshAll()
})
</script>

<template>
  <div class="product-list-page">
    <n-modal :show="aiIds.length > 0" preset="card" title="批量 AI 复核" style="width:min(900px,95vw)" @update:show="v => { if (!v) aiIds = [] }">
      <ProductAiReview v-if="aiIds.length" :ids="aiIds" @saved="refreshAll" />
    </n-modal>
    <n-card class="catalog-card" :bordered="false">
      <header class="catalog-header">
        <h1>商品列表</h1>
        <div class="header-actions">
          <n-button v-if="canImportProduct" @click="router.push('/products/excel-ai-import')">
            <template #icon>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 16V3m-5 5 5-5 5 5M4 15v4a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-4" /></svg>
            </template>
            批量导入
          </n-button>
          <n-button v-if="canCreateProduct" type="primary" @click="router.push({ name: 'SingleEntry' })">
            <template #icon>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 12h16M12 4v16" /></svg>
            </template>
            新增商品
          </n-button>
        </div>
      </header>
      <div class="views">
        <nav class="status-tabs" aria-label="销售状态">
          <button
            v-for="tab in tabs" :key="tab.key" type="button" class="status-tab"
            :aria-pressed="statusTab === tab.key" @click="handleTabChange(tab.key)"
          >
            {{ tab.label }}
            <span v-if="counts[tab.countKey] || statusTab === tab.key">{{ counts[tab.countKey] }}</span>
          </button>
        </nav>
        <n-dropdown v-if="!isRecycledTab" trigger="click" :options="sortOptions" @select="changeSort">
          <n-button text class="sort" :aria-label="'排序，当前' + sortLabel">
            <template #icon>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 20V4m-4 4 4-4 4 4m6-4v16m-4-4 4 4 4-4" /></svg>
            </template>
            <span>{{ sortLabel }}</span>
          </n-button>
        </n-dropdown>
      </div>

      <ProductSearchTools
        :choices="choices" :can-update="canUpdateProduct" :platform-staff="isPlatformStaff"
        :uploading="uploadingSearchImage" :selected="hasSelection" :recycled="isRecycledTab"
        @search="handleSearch" @image="handleImageSearch"
      >
        <strong class="selected-count" aria-live="polite">已选 {{ selectedRowKeys.length }} 件</strong>
        <template v-if="!isRecycledTab">
          <n-button v-if="canUpdateProduct" quaternary :disabled="selectedRowKeys.length > 500" @click="aiIds = [...selectedRowKeys]">AI 复核</n-button>
          <n-button v-if="canUpdateProduct" quaternary @click="handleBatchStatus">修改状态</n-button>
          <n-button v-if="canUpdateProduct && isPlatformStaff" quaternary @click="handleBatchPrice">设置售价</n-button>
          <n-dropdown v-if="canUpdateProduct" trigger="click" :options="moreActions" @select="runMoreAction">
            <n-button quaternary :loading="batchDeleting">
              更多
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6" /></svg>
            </n-button>
          </n-dropdown>
          <template v-else>
            <n-button quaternary @click="handleBatchAddToBasket">批量入篮</n-button>
            <n-button v-if="canGenerateQuote" quaternary @click="handleBuildQuote">生成报价单</n-button>
            <n-button v-if="deletableSelectedKeys.length" type="error" text :loading="batchDeleting" @click="handleBatchDelete">
              批量删除（{{ deletableSelectedKeys.length }}）
            </n-button>
          </template>
        </template>
        <template v-else>
          <n-button v-if="restorableSelectedKeys.length" quaternary :loading="batchRestoring" @click="handleBatchRestore">
            批量恢复（{{ restorableSelectedKeys.length }}）
          </n-button>
          <n-button v-if="purgeableSelectedKeys.length" type="error" text :loading="batchPurging" @click="handleBatchPurge">
            批量彻底删除（{{ purgeableSelectedKeys.length }}）
          </n-button>
        </template>
        <n-button text class="cancel-selection" @click="selectedRowKeys = []">取消选择</n-button>
      </ProductSearchTools>

      <!-- 工厂管理员视图切换 -->
      <n-space v-if="isFactoryAdmin" align="center" style="margin: 12px 0;">
        <n-select
          :value="factoryCode"
          @update:value="code => { factoryCode = code; handleSearch() }"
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

      <n-alert v-if="errorMessage" type="error" :show-icon="true" style="margin: 12px 0;">
        {{ errorMessage }}
      </n-alert>

      <n-alert v-if="isReadOnlyFullCatalog" type="info" :show-icon="true" style="margin: 12px 0;">
        当前展示授权公共库。已核验归属本厂的商品可编辑和上下架，其他工厂的商品仅供查看。
      </n-alert>

      <div :class="{ 'recycle-list': isRecycledTab && !hasSelection }">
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
            :page="page"
            v-model:page-size="size"
            :item-count="total"
            :page-sizes="[10, 20, 50, 100, 200]"
            show-size-picker
            show-quick-jumper
            @update:page="changePage"
            @update:page-size="(s: number) => { size = s; changePage(1) }"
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
