<script setup lang="ts">
import {
  NAlert, NButton, NDatePicker, NEmpty, NInput, NPagination, NSelect, NSkeleton, NSpace, NTabPane,
  NTable, NTabs, NText, useMessage
} from 'naive-ui'
import { computed, onMounted, reactive, ref } from 'vue'
import PageContainer from '@/components/PageContainer.vue'
import ProductAiReview from '@/components/product/ProductAiReview.vue'
import { aiReport } from '@/api/productAi'
import type { AiReport, AiReportQuery, AiUsage, AiCounts } from '@/types/productAi'
import { aiFields, aiFilters, aiRatio } from '@/utils/productAi'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS } from '@/utils/constants'

const user = useUserStore()
const message = useMessage()
const filters = reactive({ keyword: '', factory: '', batch: '', category: '', model: '' })
const dates = ref<[string, string] | null>(null)
const report = ref<AiReport>()
const current = ref<AiReportQuery>({ state: 'all', page: 1, size: 50 })
const tab = ref('review')
const loading = ref(false)
const failed = ref(false)
const key = 'rsdp-ai-review:' + user.userInfo?.userId
const lastIds = ref<string[]>([])
const reviewingLast = ref<string[]>()
const previewVersion = ref(0)
function remember(ids: string[]) {
  lastIds.value = ids
  try { sessionStorage.setItem(key + ':last', JSON.stringify(ids)) } catch { /* 当前页仍可续办 */ }
}
const options = [
  { label: '全部商品', value: 'all' }, ...aiFilters,
  { label: '已识别', value: 'recognized' }, { label: '有图缺向量', value: 'vector' },
  ...Object.entries(aiFields).map(([value, label]) => ({ label: '缺' + label, value }))
]
const metrics = computed(() => {
  const s = report.value?.summary
  return s ? [
    ['全部商品', s.total, 'all'], ['已识别', s.recognized, 'recognized'], ['有图未识别', s.unrecognized, 'unrecognized'],
    ['缺少主图', s.no_image, 'noImage'], ['识别中', s.running, 'running'], ['有失败步骤', s.failed, 'failed'], ['待复核', s.pending, 'pending']
  ] as const : []
})
const totals = computed(() => {
  const data = report.value?.usage || []
  const sum = (name: keyof AiUsage) => data.reduce((n, row) => n + Number(row[name] ?? 0), 0)
  return { calls: sum('calls'), failed: sum('failed'), blocked: sum('blocked'), unknown: sum('unknown'),
    actual: data.some(row => row.actual != null) ? sum('actual') : null,
    estimate: data.some(row => row.estimate != null) ? sum('estimate') : null }
})
function money(value: number | null) {
  return value == null ? '—' : '¥' + Number(value.toFixed(8))
}
let version = 0
async function load(query: AiReportQuery, keep = false) {
  const request = ++version
  loading.value = true
  failed.value = false
  try {
    const next = await aiReport(query)
    if (request !== version) return
    if (keep && report.value) next.products = report.value.products
    else if (!next.products.rows.length && query.page > 1) {
      await load({ ...query, page: 1 })
      return
    }
    if (!keep) {
      reviewingLast.value = undefined
      previewVersion.value++
    }
    report.value = next
    current.value = query
    try { sessionStorage.setItem(key, JSON.stringify(query)) } catch { /* 禁用本地存储时仍可处理 */ }
  } catch {
    if (request === version) {
      failed.value = true
      message.error('统计读取失败，请检查筛选条件及商品权限')
    }
  } finally {
    if (request === version) loading.value = false
  }
}
function search() {
  load({ ...filters, page: 1, state: current.value.state, size: current.value.size, from: dates.value?.[0], to: dates.value?.[1] })
}
function reset() {
  Object.assign(filters, { keyword: '', factory: '', batch: '', category: '', model: '' })
  dates.value = null
  load({ state: 'all', page: 1, size: 50 })
}
function select(state: string) {
  tab.value = 'review'
  load({ ...current.value, state, page: 1 })
}
onMounted(() => {
  try {
    const last = JSON.parse(sessionStorage.getItem(key + ':last') || '[]')
    if (Array.isArray(last) && last.length <= 500 && last.every(id => typeof id === 'string')) lastIds.value = last
    const saved: AiReportQuery = JSON.parse(sessionStorage.getItem(key) || 'null')
    if (saved) {
      for (const k of Object.keys(filters) as (keyof typeof filters)[]) filters[k] = saved[k] || ''
      if (saved.from && saved.to) dates.value = [saved.from, saved.to]
      current.value = saved
    }
  } catch { /* 恢复失败时按默认范围查询 */ }
  load(current.value)
})
</script>

<template>
  <PageContainer title="AI 识别管理" subtitle="按可维护商品统计，已智能采纳的维度可直接使用，其余按需复核。">
    <template #actions>
      <n-button :loading="loading" @click="load(current)">刷新</n-button>
    </template>
    <div class="panel">
      <form class="filters" @submit.prevent="search">
        <n-input v-model:value="filters.keyword" clearable placeholder="名称、编码或商品 ID" />
        <n-input v-model:value="filters.factory" clearable placeholder="工厂代码" />
        <n-input v-model:value="filters.category" clearable placeholder="一级品类码" />
        <n-input v-if="user.hasPermission(PERMISSIONS.PRODUCT_IMPORT)" v-model:value="filters.batch" clearable placeholder="本人录入批次 ID" />
        <n-space>
          <n-button type="primary" attr-type="submit" :loading="loading">查询</n-button>
          <n-button @click="reset">重置</n-button>
        </n-space>
      </form>
      <n-alert v-if="failed" type="error">无法读取本次统计，请重置或重新查询。</n-alert>
      <template v-else-if="report">
        <div class="metrics">
          <button v-for="[label, value, state] in metrics" :key="state" :class="{ active: current.state === state }" @click="select(state)">
            {{ label }}<strong :class="{ warning: state === 'failed' && value }">{{ value }}</strong>
          </button>
        </div>
        <div class="rates">
          <span>六维完整 {{ aiRatio(report.summary.complete, report.summary.total) }}</span>
          <span>主图向量覆盖 {{ aiRatio(report.summary.encoded, report.summary.total - report.summary.no_image) }}</span>
          <span>有采纳记录 {{ report.summary.adopted }} / {{ report.summary.suggested }} 款 · {{ aiRatio(report.summary.adopted, report.summary.suggested) }}</span>
        </div>
        <n-text depth="3">状态可重叠。六维按全部款式统计，向量按有主图款式统计。待复核指有建议、仍有未受人工保护的空维度的非在途款式。历史人工采纳未单独记录，采纳率仅反映有记录的当前建议。</n-text>
        <n-tabs v-model:value="tab" type="line" animated>
          <n-tab-pane name="review" tab="商品复核">
            <n-space align="center" justify="space-between">
              <n-text depth="3">每批最多 500 款。刷新或重新进入会核对任务状态，不会自动提交。</n-text>
              <n-button v-if="lastIds.length" size="small" @click="reviewingLast = reviewingLast ? undefined : lastIds">
                {{ reviewingLast ? '返回筛选结果' : '查看上次提交（' + lastIds.length + ' 款）' }}
              </n-button>
            </n-space>
            <n-alert v-if="reviewingLast" type="info" style="margin-top: 12px">以下为本标签页上次提交的商品，独立于上方统计范围。请先核对最新状态。</n-alert>
            <n-space v-else align="center" justify="space-between" style="margin-top: 12px">
              <n-space align="center">
                <n-select style="width: 162px" :value="current.state" :options="options" @update:value="select" />
                <span>共 {{ report.products.total }} 款</span>
              </n-space>
              <n-pagination
                :page="current.page" :page-size="current.size" :item-count="report.products.total" :page-slot="5"
                show-size-picker :page-sizes="[20, 50, 100, 500]" @update:page="(page: number) => load({ ...current, page })"
                @update:page-size="(size: number) => load({ ...current, size, page: 1 })"
              />
            </n-space>
            <ProductAiReview
              v-if="reviewingLast || report.products.rows.length" :key="previewVersion"
              :ids="reviewingLast || report.products.rows" center
              @submitted="remember" @saved="load(current, true)"
            />
            <n-empty v-else description="当前范围内没有匹配商品" />
          </n-tab-pane>
          <n-tab-pane name="coverage" tab="品类缺项">
            <p>点击缺失字段可查看相应商品。斜杠、未知或待识别的主色仅提示核对，保留原有值。</p>
            <n-space>
              <n-button v-for="(label, field) in aiFields" :key="field" @click="select(String(field))">
                缺{{ label }} {{ report.summary[field as keyof AiCounts] }}
              </n-button>
            </n-space>
            <div class="table">
              <n-table size="small" :single-line="true">
                <thead><tr><th>一级品类</th><th>商品数</th><th>六维完整</th><th>完整率</th><th>有向量</th><th v-for="label in aiFields" :key="label">缺{{ label }}</th></tr></thead>
                <tbody>
                  <tr v-for="row in report.categories" :key="row.category">
                    <td>{{ row.category || '未分类' }}</td><td>{{ row.total }}</td><td>{{ row.complete }}</td>
                    <td>{{ aiRatio(row.complete, row.total) }}</td><td>{{ row.encoded }}</td>
                    <td v-for="(_, field) in aiFields" :key="field">{{ row[field as keyof AiCounts] }}</td>
                  </tr>
                </tbody>
              </n-table>
            </div>
          </n-tab-pane>
          <n-tab-pane name="usage" tab="调用与抽检">
            <n-space align="center">
              <n-date-picker v-model:formatted-value="dates" type="daterange" clearable value-format="yyyy-MM-dd" />
              <n-input v-model:value="filters.model" placeholder="模型全名" clearable @keyup.enter="search" />
              <n-button type="primary" @click="search">查询记录</n-button>
            </n-space>
            <p>模型、北京时间日期仅筛选调用和抽检。每次重试单独计费预估。用量只累计服务返回值，横线表示无记录。</p>
            <n-alert v-if="report.dailyBudget != null && report.today != null && report.today >= 0.8 * report.dailyBudget" type="warning">
              {{ report.today >= report.dailyBudget ? '今日预算已用尽' : '今日预算已使用至少 80%' }}。系统会在每次发送前检查可用额度。
            </n-alert>
            <n-alert v-if="totals.blocked || totals.failed || totals.unknown" type="warning">
              {{ totals.failed }} 次请求失败，{{ totals.blocked }} 次被预算拦截，{{ totals.unknown }} 次费用未知。
            </n-alert>
            <div class="rates">
              <span>请求 {{ totals.calls }} 次</span><span>实报 {{ money(totals.actual) }}</span><span>另计估算 {{ money(totals.estimate) }}</span>
              <span v-if="report.dailyBudget != null">今日已占 {{ money(report.today) }} / {{ money(report.dailyBudget) }}</span>
            </div>
            <div v-if="report.usage.length" class="table">
              <n-table size="small">
                <thead><tr><th v-for="title in ['日期', '模型', '来源', '任务', '请求', '失败', '重试', '拦截', '累计 ms', '输入 / 输出 Token', '总 Token', '图片', '实报', '估算', '费用未知']" :key="title">{{ title }}</th></tr></thead>
                <tbody>
                  <tr v-for="(row, index) in report.usage" :key="index">
                    <td>{{ row.day }}</td><td>{{ row.model }}</td><td>{{ row.source }}</td><td>{{ row.operation }}</td>
                    <td>{{ row.calls }}</td><td>{{ row.failed }}</td><td>{{ row.retries }}</td><td>{{ row.blocked }}</td>
                    <td>{{ row.millis ?? '—' }}</td><td>{{ row.inputs ?? '—' }} / {{ row.outputs ?? '—' }}</td><td>{{ row.tokens ?? '—' }}</td>
                    <td>{{ row.images ?? '—' }}</td><td>{{ money(row.actual) }}</td><td>{{ money(row.estimate) }}</td><td>{{ row.unknown }}</td>
                  </tr>
                </tbody>
              </n-table>
            </div>
            <n-empty v-else description="没有调用记录" />
            <h3>字段质量与采纳</h3>
            <p>按当前主图版本和一级品类下的原识别任务统计，日期取建议生成时间。更正二级类型后保留原评价，重新识别单独计数。每个原任务每字段只计一次。采纳率按有字段快照的建议计算，正确率和人工修正率按最新明确评价计算。后续修改与清空仅显示最后一次操作。</p>
            <div v-if="report.quality.length" class="table">
              <n-table size="small">
                <thead><tr><th>模型</th><th>品类</th><th>字段</th><th>建议</th><th>采纳率</th><th>智能保存</th><th>后续修改</th><th>清空</th><th>已核</th><th>正确率</th><th>人工修正率</th></tr></thead>
                <tbody>
                  <tr v-for="(row, index) in report.quality" :key="index">
                    <td>{{ row.model }}</td><td>{{ row.category }}</td><td>{{ aiFields[row.field] || row.field }}</td>
                    <td>{{ row.suggested }}</td><td>{{ aiRatio(row.adopted, row.suggested) }}</td>
                    <td>{{ row.automatic }}</td><td>{{ row.edited }}</td><td>{{ row.cleared }}</td><td>{{ row.reviewed }}</td>
                    <td>{{ aiRatio(row.correct, row.reviewed) }}</td><td>{{ aiRatio(row.corrected, row.reviewed) }}</td>
                  </tr>
                </tbody>
              </n-table>
            </div>
            <n-empty v-else description="尚无字段建议或评价" />
          </n-tab-pane>
        </n-tabs>
      </template>
      <n-skeleton v-else height="180px" />
    </div>
  </PageContainer>
</template>

<style scoped>
.panel { padding: 20px; background: var(--rsdp-card-bg); border: 1px solid var(--rsdp-border); border-radius: 6px; min-width: 0; }
.filters, .metrics { display: grid; grid-template-columns: repeat(auto-fit, minmax(155px, 1fr)); gap: 10px; margin-bottom: 20px; }
.metrics { grid-template-columns: repeat(7, 1fr); gap: 6px; margin-bottom: 12px; }
.metrics button { border-radius: 6px; border: 1px solid transparent; text-align: left; background: var(--rsdp-bg); padding: 12px; color: var(--rsdp-text-secondary); cursor: pointer; }
.metrics button:hover, .metrics .active { border-color: var(--rsdp-primary); background: white; }
.metrics strong { display: block; margin-top: 6px; font-size: 24px; color: var(--rsdp-text); font-variant-numeric: tabular-nums; }
.metrics .warning { color: var(--rsdp-error); }
.rates { display: flex; flex-wrap: wrap; gap: 8px 30px; margin: 16px 0 8px; font-weight: 600; }
.table { margin: 16px 0; overflow-x: auto; white-space: nowrap; }
p { color: var(--rsdp-text-secondary); margin: 12px 0; }
h3 { margin: 24px 0 0; }
@media (max-width: 950px) { .metrics { grid-template-columns: repeat(auto-fit, minmax(95px, 1fr)); } .panel { padding: 12px; } }
</style>
