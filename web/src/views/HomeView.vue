<script setup lang="ts">
import { formatTime } from '@/utils/format'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import PageContainer from '@/components/PageContainer.vue'
import StatusPill from '@/components/StatusPill.vue'
import ImageMagnifier from '@/components/ImageMagnifier.vue'
import { getDashboardSummary, type DashboardSummary } from '@/api/dashboard'
import { listProducts } from '@/api/product'
import { listRecentTasks, type RecentTaskItem } from '@/api/task'
import { listLeads, getLeadSourceStats } from '@/api/lead'
import { listFloorPlanAnalyses } from '@/api/floorPlan'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import { LEAD_SOURCE_TEXT, LEAD_STATUS_TEXT, type LeadItem } from '@/types/lead'
import { FLOOR_PLAN_SOURCE_TEXT, type FloorPlanListItem } from '@/types/floorPlan'
import type { ProductSummary } from '@/types/product'
import { formatPrice, taskTypeText, taskStatusText, taskDuration } from '@/utils/dashboardDisplay'

/**
 * 产品数字化工作台首页（style-b 现代极简）。
 * 结构对齐 docs/09-design/admin-workbench.html（docs/09-design/ 已删除，现行以本文件 tokens/实现为准）：
 * 页头 hero → 统计带 → 左列（最新入库/识别任务队列/户型图待复核）→ 右栏（今日待办/意向客户/数据完备度/快捷操作）。
 * 每个区块独立 try/catch：接口失败显示空态或 --，整页不白屏。
 */
const router = useRouter()
const userStore = useUserStore()

const isPlatformOperator = computed(() => userStore.hasAnyRole([ROLES.ADMIN, ROLES.EDITOR]))
const canReadProduct = computed(() => userStore.hasPermission(PERMISSIONS.PRODUCT_READ))

function navigate(path: string) {
  router.push(path)
}

// ---------- 页头 ----------

const todayText = new Date().toLocaleDateString('zh-CN', {
  year: 'numeric', month: '2-digit', day: '2-digit', weekday: 'long'
}).replaceAll('/', '-')

// ---------- 统计带（常驻渲染，失败显示 --） ----------

const dashboardSummary = ref<DashboardSummary | null>(null)

const dashboardStats = computed(() => {
  const s = dashboardSummary.value
  return [
    { label: '产品总数 RSPU', value: s ? s.rspuTotal.toLocaleString('zh-CN') : '--' },
    { label: '工厂报价 RSKU', value: s ? s.rskuTotal.toLocaleString('zh-CN') : '--' },
    { label: 'AI 识别通过率', value: s ? (s.aiPassRate != null ? `${s.aiPassRate}%` : '—') : '--' },
    { label: '本月订单金额', value: s ? `¥${Number(s.monthOrderAmount).toLocaleString('zh-CN')}` : '--' },
    { label: '今日意向客户', value: s ? String(s.todayLeadCount) : '--' }
  ]
})

// ---------- 左列：产品库 · 最新入库 ----------

const latestProducts = ref<ProductSummary[]>([])
const productsLoaded = ref(false)

// ---------- 左列：识别任务队列 ----------

const recentTasks = ref<RecentTaskItem[]>([])
const tasksLoaded = ref(false)

// ---------- 右栏：最新意向客户 ----------

const latestLeads = ref<LeadItem[]>([])
const leadsLoaded = ref(false)
const leadPendingCount = ref<number | null>(null)

// ---------- 左列：户型图分析 · 待复核队列 ----------

const pendingFloorPlans = ref<FloorPlanListItem[]>([])
const floorPlanPendingCount = ref<number | null>(null)
const floorPlansLoaded = ref(false)

// ---------- 右栏：今日待办（由真实数据推导） ----------

interface TodoItem {
  level: 'bad' | 'terra' | 'ok' | 'info'
  text: string
  time: string
  path?: string
}

const todos = computed<TodoItem[]>(() => {
  const list: TodoItem[] = []
  if (leadPendingCount.value != null && leadPendingCount.value > 0) {
    list.push({
      level: 'terra',
      text: `${leadPendingCount.value} 位意向客户待跟进`,
      time: '今日',
      path: '/leads'
    })
  }
  const failedCount = recentTasks.value.filter(t => t.status === 'failed').length
  if (failedCount > 0) {
    list.push({ level: 'bad', text: `${failedCount} 个识别任务失败`, time: '最近', path: undefined })
  }
  const processingCount = recentTasks.value.filter(t => t.status === 'processing' || t.status === 'pending').length
  if (processingCount > 0) {
    list.push({ level: 'info', text: `${processingCount} 个识别任务进行中`, time: '最近', path: undefined })
  }
  return list
})

// ---------- 加载（每区块独立 try/catch，互不影响） ----------

onMounted(async () => {
  if (isPlatformOperator.value) {
    try {
      dashboardSummary.value = await getDashboardSummary()
    } catch (e) {
      console.error('加载工作台统计失败', e)
    }
    try {
      const stats = await getLeadSourceStats()
      leadPendingCount.value = stats.pending
    } catch (e) {
      console.error('加载意向客户统计失败', e)
    }
    try {
      latestLeads.value = (await listLeads({ page: 1, size: 3 })).rows
    } catch (e) {
      console.error('加载最新意向客户失败', e)
    } finally {
      leadsLoaded.value = true
    }
    try {
      const result = await listFloorPlanAnalyses({ page: 1, size: 3, status: 'awaiting_confirm' })
      pendingFloorPlans.value = result.rows
      floorPlanPendingCount.value = result.total
    } catch (e) {
      console.error('加载户型图待复核队列失败', e)
    } finally {
      floorPlansLoaded.value = true
    }
  }

  if (canReadProduct.value) {
    try {
      latestProducts.value = (await listProducts({ page: 1, size: 4 })).rows
    } catch (e) {
      console.error('加载最新入库失败', e)
    } finally {
      productsLoaded.value = true
    }
  }

  try {
    recentTasks.value = await listRecentTasks(5)
  } catch (e) {
    console.error('加载识别任务队列失败', e)
  } finally {
    tasksLoaded.value = true
  }
})
</script>

<template>
  <PageContainer>
    <!-- 页头 hero -->
    <section class="hero">
      <div>
        <div class="hero-label">DASHBOARD / OVERVIEW</div>
        <h1>产品数字化工作台</h1>
        <p>
          今天是 <span class="mono">{{ todayText }}</span>
          <template v-if="leadPendingCount != null">
            · 有 <b>{{ leadPendingCount }} 位新意向客户</b> 待处理
          </template>
        </p>
      </div>
      <div class="hero-btns">
        <button class="btn-a" @click="navigate('/products/excel-ai-import')">批量导入</button>
        <button class="btn-b" @click="navigate('/quotes/build')">新建报价单</button>
      </div>
    </section>

    <!-- 统计带（常驻渲染，接口失败显示 --；仅 ADMIN/EDITOR 可见） -->
    <div v-if="isPlatformOperator" class="stats">
      <div v-for="stat in dashboardStats" :key="stat.label" class="stat">
        <div class="num">{{ stat.value }}</div>
        <div class="lab">{{ stat.label }}</div>
      </div>
    </div>

    <div class="cols">
      <!-- 左列 -->
      <div>
        <!-- 产品库 · 最新入库 -->
        <section class="section" style="margin-top: 0;">
          <div class="section-head">
            <div class="section-title">产品库 · 最新入库</div>
            <span class="section-more" @click="navigate('/products')">进入产品库 →</span>
          </div>
          <div v-if="latestProducts.length" class="grid4">
            <div
              v-for="product in latestProducts"
              :key="product.rspuId"
              class="card"
              @click="navigate(`/products/${product.rspuId}`)"
            >
              <div class="img">
                <ImageMagnifier
                  v-if="product.primaryImageUrl"
                  :src="product.primaryImageUrl"
                  :alt="product.productName || product.categoryPath"
                  fluid
                  :click-viewer="false"
                />
              </div>
              <div class="body">
                <div class="prow">
                  <span class="pname">{{ product.productName || product.categoryPath }}</span>
                  <span class="price">{{ formatPrice(product.minFactoryPrice) }}</span>
                </div>
                <div class="pmeta">{{ product.rspuCode || product.rspuId }}</div>
                <div class="pbar">
                  <span v-if="product.positioningLabel" class="chip">{{ product.positioningLabel }}</span>
                  <span v-if="(product.rskuCount ?? 0) > 0" class="chip hot">报价×{{ product.rskuCount }}</span>
                </div>
              </div>
            </div>
          </div>
          <div v-else class="empty-box">
            {{ productsLoaded ? '暂无入库产品' : '加载中…' }}
          </div>
        </section>

        <!-- 识别任务队列 -->
        <section class="section">
          <div class="section-head">
            <div class="section-title">识别任务队列</div>
          </div>
          <div class="table">
            <div class="trow head">
              <span>任务</span><span>类型</span><span>提交人</span><span>耗时</span><span>状态</span><span />
            </div>
            <template v-if="recentTasks.length">
              <div v-for="task in recentTasks" :key="task.taskId" class="trow">
                <span class="mono">{{ task.taskId }}</span>
                <span>{{ taskTypeText(task.taskType) }}</span>
                <span class="mono">{{ task.createdBy || '-' }}</span>
                <span class="mono">{{ taskDuration(task) }}</span>
                <span><StatusPill :value="task.status" :label="taskStatusText(task.status)" /></span>
                <span>
                  <span v-if="task.rspuId" class="link" @click="navigate(`/products/${task.rspuId}`)">查看</span>
                </span>
              </div>
            </template>
            <div v-else class="empty-row">{{ tasksLoaded ? '暂无识别任务' : '加载中…' }}</div>
          </div>
        </section>

        <!-- 户型图分析 · 待复核队列（仅 ADMIN/EDITOR 拉取，接口失败回退空态） -->
        <section v-if="isPlatformOperator" class="section">
          <div class="section-head">
            <div class="section-title">
              户型图分析 · 待复核队列
              <span v-if="floorPlanPendingCount != null" class="mono fp-count">{{ floorPlanPendingCount }}</span>
            </div>
            <span class="section-more" @click="navigate('/floor-plan/history')">全部分析 →</span>
          </div>
          <div class="table">
            <template v-if="pendingFloorPlans.length">
              <div v-for="item in pendingFloorPlans" :key="item.analysisId" class="fp-row">
                <span class="chip">{{ FLOOR_PLAN_SOURCE_TEXT[item.source] ?? item.source }}</span>
                <span class="mono fp-time">{{ formatTime(item.createdAt) }}</span>
                <span class="link" @click="navigate(`/floor-plan?analysisId=${item.analysisId}`)">去校正</span>
              </div>
            </template>
            <div v-else class="empty-row">
              {{ floorPlansLoaded ? '暂无待复核的户型图分析' : '加载中…' }}
            </div>
          </div>
        </section>
      </div>

      <!-- 右栏 -->
      <div>
        <!-- 今日待办 -->
        <div class="panel">
          <div class="panel-h"><h2>今日待办</h2></div>
          <div class="panel-b" style="padding-top: 2px;">
            <template v-if="todos.length">
              <div v-for="(todo, i) in todos" :key="i" class="task" :class="{ clickable: todo.path }" @click="todo.path && navigate(todo.path)">
                <i class="dot" :class="`dot-${todo.level}`" />
                <div class="t-b">{{ todo.text }}</div>
                <div class="t-t">{{ todo.time }}</div>
              </div>
            </template>
            <div v-else class="empty-row">今日暂无待办</div>
          </div>
        </div>

        <!-- 最新意向客户 -->
        <div class="panel">
          <div class="panel-h">
            <h2>最新意向客户</h2>
            <a @click="navigate('/leads')">全部客户 →</a>
          </div>
          <div class="panel-b" style="padding-top: 2px;">
            <template v-if="latestLeads.length">
              <div v-for="lead in latestLeads" :key="lead.leadId" class="lead-row">
                <span>{{ lead.name }} <span class="src">{{ lead.phoneMasked }}</span></span>
                <span class="src">{{ LEAD_SOURCE_TEXT[lead.source] ?? lead.source }}</span>
                <span class="lead-intent">{{ lead.intent || '-' }}</span>
                <span><StatusPill :value="lead.status" :label="LEAD_STATUS_TEXT[lead.status] ?? lead.status" /></span>
              </div>
            </template>
            <div v-else class="empty-row">
              {{ leadsLoaded ? '暂无意向客户' : '加载中…' }}
            </div>
          </div>
        </div>

        <!-- AI 搭配数据完备度 -->
        <div class="panel">
          <div class="panel-h"><h2>AI 搭配数据完备度</h2></div>
          <div class="panel-b">
            <div v-for="label in ['主图覆盖率', '报价覆盖率']" :key="label" class="meter-row">
              {{ label }} <span class="mv">--</span>
              <div class="meter"><i style="width: 0%;" /></div>
            </div>
          </div>
        </div>

        <!-- 快捷操作 -->
        <div class="panel">
          <div class="panel-h"><h2>快捷操作</h2></div>
          <div class="panel-b quick">
            <button @click="navigate('/products/excel-ai-import')">⬆ 批量导入</button>
            <button @click="navigate('/quotes/build')">＋ 新建报价单</button>
            <button @click="navigate('/products')">🛋 产品库</button>
            <button @click="navigate('/leads')">📋 意向客户</button>
          </div>
        </div>
      </div>
    </div>
  </PageContainer>
</template>

<style scoped src="../styles/views/HomeView.css"></style>
