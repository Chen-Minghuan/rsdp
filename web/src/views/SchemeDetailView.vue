<script setup lang="ts">
import {
  NAlert, NButton, NCard, NDataTable, NDescriptions, NDescriptionsItem, NDivider, NEmpty, NForm,
  NFormItem, NInput, NModal, NRadioButton, NRadioGroup, NSelect, NSpace, NSpin, NSwitch, NTag, type
  DataTableColumns, useMessage
} from 'naive-ui'
import { formatQuotePrice } from '@/utils/format'
import { ref, onMounted, h, computed } from 'vue'
import { useRoute, useRouter, onBeforeRouteUpdate } from 'vue-router'
import { getSchemeDetail, generateQuoteFromScheme } from '@/api/scheme'
import { exportQuote } from '@/api/quote'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import { useRequestAbort } from '@/composables/useRequestAbort'
import type { Scheme, SchemeItem } from '@/types/scheme'
import type { PriceChange, QuoteItem, QuoteResponse } from '@/types/quote'
import { useSchemeZones } from '@/composables/useSchemeZones'
import { useSchemeActions } from '@/composables/useSchemeActions'
import HoverZoomImage from '@/components/HoverZoomImage.vue'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const signal = useRequestAbort()
const message = useMessage()
const schemeId = computed(() => route.params.schemeId as string)

const isAdmin = computed(() => userStore.hasRole(ROLES.ADMIN))
/** 平台员工（ADMIN/EDITOR）：可见成本口径总价（仅内部） */
const isPlatformStaff = computed(() => userStore.isPlatformStaff)
const currentUsername = computed(() => userStore.userInfo?.username || '')
const canEditScheme = computed(() => {
  if (!userStore.hasPermission(PERMISSIONS.SCHEME_UPDATE)) return false
  if (isAdmin.value) return true
  return scheme.value != null && scheme.value.createdBy === currentUsername.value
})
const canGenerateQuote = computed(() => userStore.hasPermission(PERMISSIONS.QUOTE_GENERATE))
const canExportQuote = computed(() => userStore.hasPermission(PERMISSIONS.QUOTE_EXPORT))
const canCreateScheme = computed(() => userStore.hasPermission(PERMISSIONS.SCHEME_CREATE))
const canCreateOrder = computed(() => userStore.hasPermission(PERMISSIONS.ORDER_CREATE))

const loading = ref(false)
const generating = ref(false)
const exporting = ref(false)
const errorMessage = ref('')
const scheme = ref<Scheme | null>(null)
const {
  showOrderModal, orderCreating, orderForm, openOrderModal, handleCreateOrder, showTemplateModal,
  templateTagsInput, templateSaving, showShareModal, shareEnabled, shareExpireDays, shareSaving,
  shareExpireOptions, shareLink, openShareModal, handleSaveShare, copyShareLink, formatShareExpire,
  showApplyModal, projectOptions, projectsLoading, applyProjectId, applySchemeName, applying,
  openTemplateModal, handleSetTemplate, handleUnsetTemplate, openApplyModal, handleApplyTemplate
} = useSchemeActions({
  scheme, schemeId, errorMessage, signal, loadDetail
})

const quoteResult = ref<QuoteResponse | null>(null)

// ---------- 空间分区视图 + 拖拽排序（阶段 9 / 方案 A 步骤 3：跨区拖拽=空间覆盖） ----------
/** 视图模式：zones=空间分区 / table=表格 */
const viewMode = ref<'zones' | 'table'>('zones')

const {
  orderedItems,
  draggingId,
  reordering,
  extraZones,
  zones,
  onDragStart,
  onDragEnd,
  onDropOnItem,
  onDropOnZone,
  showAddZoneModal,
  addZoneCode,
  addZoneOptions,
  openAddZoneModal,
  handleAddZone
} = useSchemeZones({ scheme, schemeId, message, loadDetail, signal })

const duplicateRspuIds = computed(() => {
  if (!scheme.value) return []
  const seen = new Set<string>()
  const duplicates = new Set<string>()
  for (const item of scheme.value.items) {
    if (seen.has(item.rspuId)) {
      duplicates.add(item.rspuId)
    } else {
      seen.add(item.rspuId)
    }
  }
  return Array.from(duplicates)
})

const itemColumns = computed<DataTableColumns<SchemeItem>>(() => {
  const columns: DataTableColumns<SchemeItem> = [
    {
      title: '图片',
      key: 'image',
      width: 100,
      render(row: SchemeItem) {
        return h(HoverZoomImage, {
          src: row.primaryImageUrl,
          width: 80,
          height: 80,
          objectFit: 'contain'
        })
      }
    },
    { title: 'RSPU', key: 'rspuId', width: 160 },
    { title: '名称', key: 'rspuName' },
    {
      title: '空间',
      key: 'spaceTagName',
      width: 120,
      render(row: SchemeItem) {
        return h('span', [
          row.spaceTagName || '-',
          row.spaceTagOverridden
            ? h(NTag, { size: 'tiny', type: 'warning', style: 'margin-left: 4px;' }, { default: () => '已调整' })
            : null
        ])
      }
    },
    { title: '工厂', key: 'factoryName' },
    {
      title: '售价',
      key: 'salePrice',
      width: 110,
      render(row: SchemeItem) {
        return formatQuotePrice(row.salePrice ?? undefined)
      }
    },
    { title: '数量', key: 'quantity', width: 80 },
    {
      title: '小计(售价)',
      key: 'saleSubtotal',
      width: 120,
      render(row: SchemeItem) {
        return row.salePrice != null ? formatQuotePrice(row.salePrice * (row.quantity || 1)) : '-'
      }
    }
  ]
  // 成本口径（出厂价/成本小计）仅平台员工可见；设计师只见售价口径
  if (isPlatformStaff.value) {
    columns.push({
      title: '出厂价',
      key: 'factoryPrice',
      width: 120,
      render(row: SchemeItem) {
        return formatQuotePrice(row.factoryPrice)
      }
    }, {
      title: '小计(成本)',
      key: 'subtotal',
      width: 120,
      render(row: SchemeItem) {
        return formatQuotePrice(row.subtotal)
      }
    })
  }
  columns.push(
    { title: '交期(天)', key: 'leadTimeDays', width: 100 },
    { title: 'MOQ', key: 'moq', width: 100 }
  )
  return columns
})

/** 报价结果表格列：图片 + 售价口径全角色可见；出厂价/成本小计仅平台员工。 */
const quoteColumns = computed<DataTableColumns<QuoteItem>>(() => {
  const columns: DataTableColumns<QuoteItem> = [
    {
      title: '产品',
      key: 'rspuName',
      render: (row: QuoteItem) => h('div', { style: { display: 'flex', alignItems: 'center', gap: '10px' } }, [
        h(HoverZoomImage, { src: row.primaryImageUrl, width: 44, height: 44, objectFit: 'contain' }),
        h('span', row.productName || row.rspuName)
      ])
    },
    { title: 'RSKU ID', key: 'rskuId', width: 160 },
    { title: '工厂', key: 'factoryName' },
    {
      title: '售价',
      key: 'salePrice',
      width: 120,
      render(row: QuoteItem) {
        return formatQuotePrice(row.salePrice)
      }
    },
    { title: '数量', key: 'quantity', width: 80 },
    {
      title: '小计(售价)',
      key: 'saleSubtotal',
      width: 120,
      render(row: QuoteItem) {
        return row.salePrice != null ? formatQuotePrice(row.salePrice * (row.quantity || 1)) : '-'
      }
    }
  ]
  if (isPlatformStaff.value) {
    columns.push({
      title: '出厂价',
      key: 'factoryPrice',
      width: 120,
      render(row: QuoteItem) {
        return formatQuotePrice(row.factoryPrice)
      }
    }, {
      title: '小计(成本)',
      key: 'subtotal',
      width: 120,
      render(row: QuoteItem) {
        return formatQuotePrice(row.subtotal)
      }
    })
  }
  columns.push(
    { title: '交期(天)', key: 'leadTimeDays', width: 100 },
    { title: 'MOQ', key: 'moq', width: 100 }
  )
  return columns
})

// ---------- 报价结果空间分组（方案 A 步骤 6：任一报价项带空间信息时按空间分组展示） ----------
const quoteHasSpaceGroups = computed(() => (quoteResult.value?.items ?? []).some(item => item.spaceTagName))

/** 按报价项原顺序首次出现分组；无空间信息的项归「其他」。 */
const quoteSpaceGroups = computed(() => {
  const map = new Map<string, QuoteItem[]>()
  for (const item of quoteResult.value?.items ?? []) {
    const key = item.spaceTagName || '其他'
    if (!map.has(key)) map.set(key, [])
    map.get(key)!.push(item)
  }
  return [...map.entries()].map(([name, items]) => ({ name, items }))
})

const priceChangeColumns: DataTableColumns<PriceChange> = [
  { title: 'RSPU', key: 'rspuName' },
  { title: 'RSKU ID', key: 'rskuId', width: 160 },
  {
    title: '保存时价格',
    key: 'oldPrice',
    width: 140,
    render(row: PriceChange) {
      return formatQuotePrice(row.oldPrice)
    }
  },
  {
    title: '当前价格',
    key: 'newPrice',
    width: 140,
    render(row: PriceChange) {
      return formatQuotePrice(row.newPrice)
    }
  },
  {
    title: '变动',
    key: 'diff',
    width: 120,
    render(row: PriceChange) {
      const oldPrice = row.oldPrice ?? 0
      const newPrice = row.newPrice ?? 0
      const diff = newPrice - oldPrice
      const sign = diff > 0 ? '+' : ''
      return h(
        'span',
        { style: `color: ${diff > 0 ? '#a1402f' : '#5b7163'}; font-weight: 500; font-family: var(--rsdp-font-mono);` },
        `${sign}¥${diff.toFixed(2)}`
      )
    }
  }
]

function validateSchemeId(): boolean {
  if (!schemeId.value?.trim()) {
    errorMessage.value = '缺少方案 ID'
    return false
  }
  return true
}

async function loadDetail() {
  if (!validateSchemeId()) return
  loading.value = true
  errorMessage.value = ''
  try {
    scheme.value = await getSchemeDetail(schemeId.value, { signal })
    // 重新加载后：前端空分区以服务端数据为准
    extraZones.value = []
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载方案详情失败'
  } finally {
    loading.value = false
  }
}

async function handleGenerateQuote() {
  if (!validateSchemeId()) return
  generating.value = true
  errorMessage.value = ''
  try {
    quoteResult.value = await generateQuoteFromScheme(schemeId.value, undefined, { signal })
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '生成报价单失败'
  } finally {
    generating.value = false
  }
}

async function handleExportQuote() {
  if (!validateSchemeId()) return
  if (!scheme.value || scheme.value.items.length === 0) {
    errorMessage.value = '方案中暂无产品，无法导出'
    return
  }

  exporting.value = true
  errorMessage.value = ''
  try {
    const items = scheme.value.items.map(item => ({
      rskuId: item.rskuId,
      quantity: item.quantity ?? 1
    }))
    await exportQuote({ items }, { signal })
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '导出报价单失败'
  } finally {
    exporting.value = false
  }
}

onMounted(() => {
  loadDetail()
})

onBeforeRouteUpdate((to) => {
  if (to.params.schemeId) {
    loadDetail()
  }
})
</script>

<template>
  <n-space vertical style="padding: 24px;">
    <n-card title="方案详情">
      <n-space vertical>
        <n-space>
          <n-button size="small" @click="router.push('/schemes')">返回方案列表</n-button>
          <n-button v-if="canEditScheme" size="small" @click="router.push(`/quotes/build?editSchemeId=${schemeId}`)">
            编辑方案
          </n-button>
          <n-button size="small" @click="router.push(`/schemes/${schemeId}/canvas`)">
            搭配画布
          </n-button>
          <n-button v-if="canEditScheme && scheme" size="small" @click="openShareModal">
            分享方案
          </n-button>
          <template v-if="scheme">
            <n-button v-if="canEditScheme && !scheme.isTemplate" size="small" @click="openTemplateModal">
              设为模板
            </n-button>
            <n-button v-if="canEditScheme && scheme.isTemplate" size="small" @click="handleUnsetTemplate">
              取消模板
            </n-button>
            <n-button v-if="canCreateScheme && scheme.isTemplate" size="small" type="info" @click="openApplyModal">
              套用此模板
            </n-button>
          </template>
          <n-button v-if="canGenerateQuote" type="primary" :loading="generating" @click="handleGenerateQuote">
            生成报价单
          </n-button>
          <n-button v-if="canCreateOrder && scheme && !scheme.isTemplate" type="info" @click="openOrderModal">
            转订单
          </n-button>
          <n-button v-if="canExportQuote" :loading="exporting" @click="handleExportQuote">
            导出 Excel
          </n-button>
        </n-space>

        <n-alert v-if="errorMessage" type="error" :show-icon="true">
          {{ errorMessage }}
        </n-alert>

        <n-spin v-if="loading" size="large" />

        <template v-if="scheme && !loading">
          <n-descriptions bordered :column="3" label-placement="left">
            <n-descriptions-item label="方案名称">
              {{ scheme.schemeName }}
            </n-descriptions-item>
            <n-descriptions-item label="项数">
              {{ scheme.itemCount }}
            </n-descriptions-item>
            <n-descriptions-item label="总数量">
              {{ scheme.items.reduce((sum, item) => sum + (item.quantity ?? 1), 0) }}
            </n-descriptions-item>
            <n-descriptions-item label="销售价合计">
              ¥{{ (scheme.totalSalePrice ?? 0).toFixed(2) }}
            </n-descriptions-item>
            <n-descriptions-item v-if="isPlatformStaff && scheme.totalPrice != null" label="成本合计（仅内部）">
              ¥{{ scheme.totalPrice.toFixed(2) }}
            </n-descriptions-item>
            <n-descriptions-item label="涉及工厂">
              {{ scheme.factoryCount }} 家
            </n-descriptions-item>
            <n-descriptions-item label="最大交期">
              {{ scheme.maxLeadTimeDays || '-' }} 天
            </n-descriptions-item>
            <n-descriptions-item label="创建人">
              {{ scheme.createdBy || '-' }}
            </n-descriptions-item>
            <n-descriptions-item label="创建时间">
              {{ scheme.createdAt }}
            </n-descriptions-item>
            <n-descriptions-item label="模板">
              <template v-if="scheme.isTemplate">
                <n-tag size="small" type="warning">模板</n-tag>
                <n-tag v-for="tag in scheme.templateTags ?? []" :key="tag" size="small" style="margin-left: 4px;">
                  {{ tag }}
                </n-tag>
              </template>
              <template v-else>否</template>
            </n-descriptions-item>
          </n-descriptions>

          <n-alert
            v-if="duplicateRspuIds.length > 0"
            type="info"
            :show-icon="true"
          >
            以下产品选择了多个 RSKU（不同工厂/材质报价）：{{ duplicateRspuIds.join('、') }}
          </n-alert>

          <n-card title="方案产品" size="small">
            <template #header-extra>
              <n-space align="center" :size="8">
                <n-button
                  v-if="viewMode === 'zones' && canEditScheme"
                  size="small"
                  @click="openAddZoneModal"
                >
                  + 添加空间
                </n-button>
                <n-radio-group v-model:value="viewMode" size="small">
                  <n-radio-button value="zones">空间分区</n-radio-button>
                  <n-radio-button value="table">表格</n-radio-button>
                </n-radio-group>
              </n-space>
            </template>

            <!-- 空间分区视图（阶段 9 / 方案 A）：按空间字典码分区，跨区拖拽 = 空间覆盖（仅本方案生效） -->
            <div v-if="viewMode === 'zones'">
              <n-empty v-if="orderedItems.length === 0 && zones.length === 0" description="方案中暂无产品" />
              <template v-else>
                <div v-for="zone in zones" :key="zone.name" class="zone">
                  <div class="zone-title">{{ zone.name }}（{{ zone.items.length }}）</div>
                  <div
                    class="zone-items"
                    :class="{ 'zone-items-empty': zone.items.length === 0 }"
                    @dragover.prevent
                    @drop.prevent="onDropOnZone(zone)"
                  >
                    <div v-if="zone.items.length === 0" class="zone-empty">拖拽产品卡片到此处加入「{{ zone.name }}」</div>
                    <div
                      v-for="item in zone.items"
                      :key="item.schemeItemId"
                      class="zone-item"
                      :class="{ dragging: draggingId === item.schemeItemId, draggable: canEditScheme }"
                      :draggable="canEditScheme"
                      @dragstart="onDragStart(item.schemeItemId)"
                      @dragend="onDragEnd"
                      @dragover.prevent
                      @drop.prevent.stop="onDropOnItem(item)"
                    >
                      <HoverZoomImage
                        :src="item.primaryImageUrl"
                        :width="64"
                        :height="64"
                        radius="8px"
                        object-fit="contain"
                        preview-disabled
                      />
                      <div class="zone-item-body">
                        <div class="zone-item-name" :title="item.rspuName || item.rspuId">
                          {{ item.rspuName || item.rspuId }}
                          <n-tag
                            v-if="item.spaceTagOverridden"
                            size="tiny"
                            type="warning"
                            style="margin-left: 4px;"
                          >
                            已调整
                          </n-tag>
                        </div>
                        <div class="zone-item-meta">
                          x{{ item.quantity ?? 1 }}
                          <span v-if="item.factoryName"> · {{ item.factoryName }}</span>
                        </div>
                        <div v-if="item.salePrice != null" class="zone-item-price">
                          ¥{{ (item.salePrice * (item.quantity ?? 1)).toFixed(2) }}
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
                <p v-if="canEditScheme" class="zone-hint">
                  {{ reordering ? '正在保存排序…' : '拖拽卡片可调整分区与顺序' }}
                </p>
              </template>
            </div>

            <n-data-table
              v-else
              :columns="itemColumns"
              :data="scheme.items"
              :bordered="true"
              :single-line="false"
            >
              <template #empty>
                <n-empty description="方案中暂无产品" />
              </template>
            </n-data-table>
          </n-card>

          <template v-if="quoteResult && quoteResult.priceChanges && quoteResult.priceChanges.length > 0">
            <n-divider />
            <n-card title="价格变动提示" size="small">
              <n-alert type="warning" :show-icon="true" style="margin-bottom: 12px;">
                以下产品的出厂价较方案保存时发生变化，报价单已按最新价格计算。
              </n-alert>
              <n-data-table
                :columns="priceChangeColumns"
                :data="quoteResult.priceChanges"
                :bordered="true"
                :single-line="false"
              />
            </n-card>
          </template>

          <template v-if="quoteResult">
            <n-divider />
            <n-card title="报价单" size="small">
              <!-- 任一报价项带空间信息时按空间分组展示 -->
              <template v-if="quoteHasSpaceGroups">
                <div v-for="group in quoteSpaceGroups" :key="group.name" class="quote-space-group">
                  <div class="quote-space-title">{{ group.name }}（{{ group.items.length }}）</div>
                  <n-data-table
                    :columns="quoteColumns"
                    :data="group.items"
                    :bordered="true"
                    :single-line="false"
                  />
                </div>
              </template>
              <n-data-table
                v-else
                :columns="quoteColumns"
                :data="quoteResult.items"
                :bordered="true"
                :single-line="false"
              />
              <n-descriptions bordered :column="4" label-placement="left" style="margin-top: 16px;">
                <n-descriptions-item label="总价">
                  ¥{{ (quoteResult.summary.totalPrice ?? 0).toFixed(2) }}
                </n-descriptions-item>
                <n-descriptions-item label="项数">
                  {{ quoteResult.summary.itemCount }}
                </n-descriptions-item>
                <n-descriptions-item label="总数量">
                  {{ quoteResult.summary.totalQuantity }}
                </n-descriptions-item>
                <n-descriptions-item label="涉及工厂">
                  {{ quoteResult.summary.factoryCount }} 家
                </n-descriptions-item>
                <n-descriptions-item label="最大交期">
                  {{ quoteResult.summary.maxLeadTimeDays || '-' }} 天
                </n-descriptions-item>
              </n-descriptions>
            </n-card>
          </template>
        </template>
      </n-space>
    </n-card>

    <!-- 设为模板弹窗 -->
    <n-modal
      v-model:show="showTemplateModal"
      preset="card"
      title="设为方案模板"
      style="width: 440px;"
      :mask-closable="false"
    >
      <n-form label-placement="top">
        <n-form-item label="模板标签">
          <n-select
            v-model:value="templateTagsInput"
            multiple
            filterable
            tag
            placeholder="输入标签后回车，如：客厅、现代"
          />
        </n-form-item>
      </n-form>
      <template #footer>
        <n-space justify="end">
          <n-button @click="showTemplateModal = false">取消</n-button>
          <n-button type="primary" :loading="templateSaving" @click="handleSetTemplate">设为模板</n-button>
        </n-space>
      </template>
    </n-modal>

    <!-- 套用模板弹窗 -->
    <n-modal
      v-model:show="showApplyModal"
      preset="card"
      title="套用此模板"
      style="width: 440px;"
      :mask-closable="false"
    >
      <n-spin :show="projectsLoading">
        <n-form label-placement="top">
          <n-form-item label="目标项目" required>
            <n-select
              v-model:value="applyProjectId"
              :options="projectOptions"
              placeholder="选择要归属的设计项目"
            />
          </n-form-item>
          <n-form-item label="新方案名称">
            <n-input v-model:value="applySchemeName" placeholder="留空则自动生成（模板名-套用）" />
          </n-form-item>
        </n-form>
      </n-spin>
      <template #footer>
        <n-space justify="end">
          <n-button @click="showApplyModal = false">取消</n-button>
          <n-button type="primary" :loading="applying" @click="handleApplyTemplate">创建方案</n-button>
        </n-space>
      </template>
    </n-modal>
    <!-- 添加空间弹窗（前端空分区，拖入卡片后随 reorder 生效） -->
    <n-modal
      v-model:show="showAddZoneModal"
      preset="card"
      title="添加空间"
      style="width: 420px;"
    >
      <n-form label-placement="top">
        <n-form-item label="空间（来自场景字典，已存在的分区不可重复添加）">
          <n-select
            v-model:value="addZoneCode"
            :options="addZoneOptions"
            placeholder="选择空间，如：客厅、卧室"
            filterable
          />
        </n-form-item>
      </n-form>
      <template #footer>
        <n-space justify="end">
          <n-button @click="showAddZoneModal = false">取消</n-button>
          <n-button type="primary" @click="handleAddZone">添加</n-button>
        </n-space>
      </template>
    </n-modal>

    <!-- 分享方案弹窗 -->
    <n-modal v-model:show="showShareModal" preset="card" title="分享方案" style="width: 480px;">
      <n-space vertical :size="12">
        <n-space align="center">
          <span>开启分享</span>
          <n-switch v-model:value="shareEnabled" @update:value="handleSaveShare" :loading="shareSaving" />
        </n-space>
        <template v-if="shareEnabled">
          <div>
            <div style="margin-bottom: 6px;">有效期</div>
            <n-select
              :value="shareExpireDays"
              :options="shareExpireOptions"
              @update:value="(v: number | null) => { shareExpireDays = v; handleSaveShare() }"
            />
          </div>
          <div>
            <div style="margin-bottom: 6px;">分享链接（{{ formatShareExpire(scheme?.shareExpireAt) }}）</div>
            <n-space align="center">
              <n-input :value="shareLink" readonly style="width: 300px;" />
              <n-button type="primary" @click="copyShareLink">复制链接</n-button>
            </n-space>
          </div>
          <p style="font-size: 12px; color: var(--rsdp-text-secondary); margin: 0;">
            访客通过链接可查看方案的只读视图（空间分区/产品/数量，不含价格与工厂信息）。
          </p>
        </template>
      </n-space>
    </n-modal>

    <!-- 转订单弹窗 -->
    <n-modal
      v-model:show="showOrderModal"
      preset="card"
      title="方案转订单"
      style="width: 520px;"
      :mask-closable="false"
    >
      <n-form label-placement="left" label-width="90">
        <n-form-item label="收件人">
          <n-input v-model:value="orderForm.receiverName" placeholder="收件人姓名（可稍后补充）" />
        </n-form-item>
        <n-form-item label="联系电话">
          <n-input v-model:value="orderForm.receiverPhone" placeholder="联系电话" />
        </n-form-item>
        <n-form-item label="收件地区">
          <n-input v-model:value="orderForm.receiverArea" placeholder="省市区" />
        </n-form-item>
        <n-form-item label="详细地址">
          <n-input v-model:value="orderForm.receiverAddress" placeholder="详细地址" />
        </n-form-item>
        <n-form-item label="备注">
          <n-input v-model:value="orderForm.remark" type="textarea" :rows="3" placeholder="订单备注" />
        </n-form-item>
      </n-form>
      <p style="color: #999; font-size: 12px; margin: 0;">
        将按当前 RSKU 出厂价 × 全局折扣率生成价格快照，订单生成后价格不可变。
      </p>
      <template #footer>
        <n-space justify="end">
          <n-button @click="showOrderModal = false">取消</n-button>
          <n-button type="primary" :loading="orderCreating" @click="handleCreateOrder">生成订单</n-button>
        </n-space>
      </template>
    </n-modal>
  </n-space>
</template>

<style scoped src="../styles/views/SchemeDetailView.css"></style>
