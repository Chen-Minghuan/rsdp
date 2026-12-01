<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { NAlert, NButton, NCard, NCheckbox, NEmpty, NImage, NImageGroup, NInput, NInputNumber, NPagination, NSelect, NSpin, NTable, NTag } from 'naive-ui'
import { decideOfficeReviewItem, getOfficeReviewBatch, listOfficeReviewBatches, listOfficeReviewMatches, officeReviewImageUrl } from '@/api/officeProductReview'
import { listDicts } from '@/api/dict'
import type { OfficeReviewBatch, OfficeReviewDecision, OfficeReviewItem, OfficeReviewMatch, OfficeReviewState } from '@/types/officeProductReview'

const page = ref(1)
const total = ref(0)
const batches = ref<OfficeReviewBatch[]>([])
const batch = ref<OfficeReviewBatch | null>(null)
const items = ref<OfficeReviewItem[]>([])
const current = ref<OfficeReviewItem | null>(null)
const matches = ref<OfficeReviewMatch[]>([])
const openState = ref<'ALL' | OfficeReviewState>('ALL')
const selected = ref<string[]>([])
const levels = ref<{ label: string, value: string }[]>([])
const level = ref<string | null>(null)
const retailPrice = ref<number | null>(null)
const linked = ref<string | null>(null)
const reason = ref('')
const loading = ref(false)
const matchLoading = ref(false)
const saving = ref(false)
const error = ref('')
const notice = ref('')
let matchRequest = 0
const batchSource = 'Office'

const labels: Record<OfficeReviewState, string> = { PENDING: '待审核', ACCEPTED: '已收入', DECLINED: '不收入', SUPERSEDED: '已有新版' }
const filterOptions = [{ label: '全部商品', value: 'ALL' }, ...Object.entries(labels).map(([value, label]) => ({ label, value }))]
const shown = computed(() => openState.value === 'ALL' ? items.value : items.value.filter(item => item.state === openState.value))
const checkedItems = computed(() => items.value.filter(item => selected.value.includes(item.id) && item.state === 'PENDING'))
const canSetRetailPrice = computed(() => current.value?.state === 'PENDING' && !current.value.managed
  && !current.value.linkedRspuId && !matchLoading.value && matches.value.length === 0)
const matchOptions = computed(() => matches.value.filter(item => !item.deleted && (!current.value?.linkedRspuId
  || item.rspuId === current.value.linkedRspuId)).map(item => ({
  label: [item.code, item.name, item.categoryCode].filter(Boolean).join(' · ') || item.rspuId, value: item.rspuId
})))

onMounted(() => {
  void loadList()
  void listDicts('factory_level').then(data => {
    levels.value = data.map(item => ({ label: item.dictName, value: item.dictCode }))
  }).catch(cause => { error.value = errorText(cause) })
})

function errorText(cause: unknown) {
  return cause instanceof Error ? cause.message : '请求失败'
}

function dateText(value: string) {
  return new Date(value).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false })
}

async function loadList(next = page.value) {
  loading.value = true
  error.value = ''
  notice.value = ''
  batch.value = null
  current.value = null
  try {
    const data = await listOfficeReviewBatches(next)
    batches.value = data.rows
    total.value = data.total
    page.value = next
  } catch (cause) {
    error.value = errorText(cause)
  } finally {
    loading.value = false
  }
}

async function loadDetail(id: string, keepItem?: string) {
  loading.value = true
  try {
    const data = await getOfficeReviewBatch(id)
    batch.value = data.batch
    items.value = data.items
    selected.value = selected.value.filter(key => data.items.some(item => item.id === key && item.state === 'PENDING'))
    if (keepItem) await showItem(data.items.find(item => item.id === keepItem) ?? null, false)
  } catch (cause) {
    error.value = errorText(cause)
  } finally {
    loading.value = false
  }
}

function openBatch(id: string) {
  current.value = null
  selected.value = []
  openState.value = 'ALL'
  error.value = ''
  notice.value = ''
  return loadDetail(id)
}

async function showItem(item: OfficeReviewItem | null, clearMessages = true) {
  const request = ++matchRequest
  if (item?.id !== current.value?.id || item?.state !== 'PENDING') retailPrice.value = null
  current.value = item
  matches.value = []
  linked.value = null
  matchLoading.value = false
  if (clearMessages) {
    error.value = ''
    notice.value = ''
  }
  if (!item || item.state !== 'PENDING' || item.managed) return
  matchLoading.value = true
  try {
    const options = await listOfficeReviewMatches(item.id)
    if (request !== matchRequest) return
    matches.value = options
    if (matchOptions.value.length === 1) linked.value = matchOptions.value[0]!.value
  } catch (cause) {
    if (request === matchRequest) error.value = errorText(cause)
  } finally {
    if (request === matchRequest) matchLoading.value = false
  }
}

function toggleItem(id: string, checked: boolean) {
  selected.value = checked ? [...new Set([...selected.value, id])] : selected.value.filter(value => value !== id)
}

async function apply(items: OfficeReviewItem[], action: 'accept' | 'decline', single = false) {
  if (!batch.value || !items.length || saving.value) return
  error.value = ''
  notice.value = ''
  if (action === 'decline' && !reason.value.trim()) {
    error.value = '请填写不收入的理由'
    return
  }
  const plan = items.map(item => {
    let decision: OfficeReviewDecision
    if (action === 'decline') {
      decision = { action: 'DECLINE', reason: reason.value.trim() }
    } else if (item.managed) {
      decision = { action: 'UPDATE' }
    } else if (single && linked.value) {
      decision = { action: 'LINK', existingRspuId: linked.value }
    } else if (item.linkedRspuId) {
      decision = { action: 'LINK', existingRspuId: item.linkedRspuId }
    } else {
      decision = {
        action: 'CREATE',
        productLevel: level.value ?? undefined,
        retailPrice: item.id === current.value?.id && canSetRetailPrice.value ? retailPrice.value ?? undefined : undefined,
      }
    }
    return { item, decision }
  })
  if (plan.some(row => row.decision.action === 'CREATE') && !level.value) {
    error.value = '新建公共商品前请选择产品等级'
    return
  }
  saving.value = true
  const batchId = batch.value.id
  const itemId = current.value?.id
  try {
    const problems: string[] = []
    for (const { item, decision } of plan) {
      try {
        await decideOfficeReviewItem(item.id, decision)
      } catch (cause) {
        problems.push(`${item.product.name}：${errorText(cause)}`)
      }
    }
    const succeeded = plan.length - problems.length
    if (succeeded) notice.value = `已处理 ${succeeded} 件商品`
    if (problems.length) error.value = problems.join('\n')
    await loadDetail(batchId, itemId)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="office-review">
    <div class="heading">
      <div>
        <h1>商品审核</h1>
        <p v-if="batch">来源 {{ batchSource }} · {{ batch.workspaceId }} · {{ batch.actorName }} · {{ dateText(batch.createdAt) }}</p>
      </div>
      <n-button v-if="batch" :disabled="saving || loading" @click="loadList()">返回审核单</n-button>
      <n-button v-else :disabled="loading" @click="loadList()">刷新</n-button>
    </div>
    <n-alert v-if="error" type="error" class="messages">{{ error }}</n-alert>
    <n-alert v-if="notice" type="success">{{ notice }}</n-alert>
    <n-spin :show="loading">
      <n-card v-if="!batch">
        <n-empty v-if="!batches.length" description="暂无审核批次" />
        <template v-else>
          <div class="table-wrap">
            <n-table :single-line="false">
              <thead><tr><th>来源</th><th>工作区</th><th>录入人</th><th>上传时间</th><th>商品</th><th>待审核</th><th>已收入</th><th>不收入</th><th>操作</th></tr></thead>
              <tbody>
                <tr v-for="row in batches" :key="row.id">
                  <td>{{ batchSource }}</td><td>{{ row.workspaceId }}</td><td>{{ row.actorName }}</td><td>{{ dateText(row.createdAt) }}</td><td>{{ row.total }}</td>
                  <td>{{ row.pending }}</td><td>{{ row.accepted }}</td><td>{{ row.declined }}</td>
                  <td><n-button text type="primary" @click="openBatch(row.id)">打开审核单</n-button></td>
                </tr>
              </tbody>
            </n-table>
          </div>
          <n-pagination v-if="total > 30" :page="page" :item-count="total" :page-size="30" class="pagination" @update:page="loadList" />
        </template>
      </n-card>

      <div v-else class="workspace">
        <n-card :title="`本次上传 · ${batch.total} 件`">
          <div class="batch-count">待审 {{ batch.pending }} · 已收入 {{ batch.accepted }} · 不收入 {{ batch.declined }}<span v-if="batch.superseded"> · 已有新版 {{ batch.superseded }}</span></div>
          <n-select v-model:value="openState" :options="filterOptions" />
          <n-empty v-if="!shown.length" description="当前状态没有商品" class="empty" />
          <div v-for="item in shown" :key="item.id" class="review-row" :class="{ chosen: current?.id === item.id }">
            <n-checkbox
              :aria-label="`选择 ${item.product.name}`" :disabled="item.state !== 'PENDING' || saving"
              :checked="selected.includes(item.id)" @update:checked="toggleItem(item.id, $event)"
            />
            <button type="button" class="product-link" :disabled="saving" @click="showItem(item)">
              <strong>{{ item.product.name }}</strong>
              <span>{{ item.product.factoryModel }} · {{ item.product.variants.length }} 个规格</span>
            </button>
            <n-tag size="small" :type="item.state === 'ACCEPTED' ? 'success' : item.state === 'PENDING' ? 'warning' : 'default'">{{ labels[item.state] }}</n-tag>
          </div>
          <div v-if="checkedItems.length" class="bulk">
            <span>已选 {{ checkedItems.length }} 件</span>
            <n-button size="small" :loading="saving" @click="apply(checkedItems, 'decline')">所选不收入</n-button>
            <n-button size="small" type="primary" :loading="saving" @click="apply(checkedItems, 'accept')">收入所选</n-button>
          </div>
        </n-card>
        <n-card :title="current?.product.name || '审核决定'">
          <template v-if="current">
            <p class="product-meta">{{ current.product.categoryCode }} · 供应厂 {{ current.product.factoryCode }} · 型号 {{ current.product.factoryModel }} · 版本 {{ current.product.revision }}</p>
            <div class="table-wrap">
              <n-table size="small" :single-line="false">
                <thead><tr><th>规格</th><th>尺寸（mm）</th><th>颜色</th><th>材质</th></tr></thead>
                <tbody>
                  <tr v-for="variant in current.product.variants" :key="variant.id">
                    <td>{{ variant.name }}</td><td>{{ [variant.dimensions.w, variant.dimensions.d, variant.dimensions.h].filter(value => value !== null).join(' × ') }}</td>
                    <td>{{ variant.color || '—' }}</td><td>{{ variant.material || '—' }}</td>
                  </tr>
                </tbody>
              </n-table>
            </div>
            <div v-if="current.product.images.length" class="images">
              <n-image-group>
                <n-image
                  v-for="image in current.product.images" :key="image.id" :src="officeReviewImageUrl(current.id, image.id)" :alt="current.product.name"
                  width="88" height="74" object-fit="contain"
                />
              </n-image-group>
            </div>
            <p v-else class="product-meta">本次上传缺少商品图</p>
            <div v-if="current.state !== 'PENDING'" class="product-meta">
              {{ labels[current.state] }}<span v-if="current.reason"> · {{ current.reason }}</span>
              <RouterLink v-if="current.rspuId" :to="`/products/${current.rspuId}`"> 查看正式商品</RouterLink>
            </div>
            <div v-else-if="current.managed" class="product-meta">
              更新原商品 <RouterLink :to="`/products/${current.linkedRspuId}`">{{ current.linkedRspuId }}</RouterLink>
            </div>
            <div v-else-if="matchOptions.length || matches.length" class="fields">
              <label for="office-review-link">同厂同型号商品</label>
              <n-select v-model:value="linked" input-id="office-review-link" :disabled="saving" :options="matchOptions" placeholder="选择关联商品" />
              <span v-if="!matchOptions.length" class="product-meta">匹配商品位于回收站，恢复后可关联</span>
            </div>
          </template>
          <n-empty v-if="!current && !checkedItems.length" description="点击商品查看规格和图片" />
          <div v-if="current?.state === 'PENDING' || checkedItems.length" class="fields">
            <template v-if="checkedItems.some(item => !item.linkedRspuId) || (current && !linked && !current.linkedRspuId)">
              <label for="office-review-level">新建商品等级</label>
              <n-select v-model:value="level" input-id="office-review-level" :disabled="saving" :options="levels" placeholder="选择产品等级" />
            </template>
            <template v-if="canSetRetailPrice">
              <label for="office-review-retail-price">当前商品的公共销售价（元）</label>
              <n-input-number v-model:value="retailPrice" input-id="office-review-retail-price" :disabled="saving"
                :min="0.01" :max="999999999999.99" :precision="2" clearable placeholder="选填，也可入库后补" />
            </template>
            <label for="office-review-reason">审核意见</label>
            <n-input v-model:value="reason" id="office-review-reason" type="textarea" :maxlength="1000" :disabled="saving" placeholder="不收入时必填" />
          </div>
          <div v-if="current?.state === 'PENDING'" class="actions">
            <n-button :loading="saving" @click="apply([current], 'decline', true)">不收入</n-button>
            <n-button
              type="primary" :disabled="matchLoading || (matches.length > 0 && !linked)" :loading="saving"
              @click="apply([current], 'accept', true)"
            >
              {{ linked ? '关联正式商品' : current.managed ? '确认更新' : '收入公共库' }}
            </n-button>
          </div>
        </n-card>
      </div>
    </n-spin>
  </div>
</template>

<style scoped>
.office-review { display: grid; gap: 16px; }
.heading { display: flex; justify-content: space-between; gap: 16px; align-items: center; }
.heading h1 { margin: 0; font-size: 23px; font-weight: 650; }
.heading p, .product-meta, .batch-count { margin: 4px 0 12px; color: var(--n-text-color-3, #6b7280); }
.workspace { display: grid; grid-template-columns: minmax(300px, 0.85fr) minmax(360px, 1.15fr); align-items: start; gap: 16px; }
.table-wrap { overflow: auto; }
.messages { white-space: pre-wrap; }
.pagination, .empty { margin-top: 16px; }
.review-row { display: flex; align-items: center; gap: 12px; padding: 9px 5px; border-bottom: 1px solid var(--n-border-color, #e5e7eb); }
.review-row.chosen { background: var(--n-td-color-hover, #f2f5f4); }
.product-link { flex: 1; min-width: 0; color: inherit; background: none; border: 0; cursor: pointer; text-align: left; padding: 3px; }
.product-link span, .product-link strong { display: block; overflow-wrap: anywhere; }
.product-link span { color: var(--n-text-color-3, #6b7280); font-size: 12px; }
.images, .actions, .bulk { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 14px; }
.fields { display: grid; gap: 6px; margin-top: 14px; }
.actions { justify-content: flex-end; }
@media (max-width: 1000px) { .workspace { grid-template-columns: 1fr; } }
</style>
