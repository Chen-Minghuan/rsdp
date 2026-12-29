<script setup lang="ts">
import {
  NAlert, NButton, NCheckbox, NEmpty, NImage, NModal, NPagination, NProgress, NSelect, NSpace,
  NTag, NText, useMessage
} from 'naive-ui'
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { adoptEntryMedia, entryMediaJobs, fillEntryMedia, retryEntryMedia } from '@/api/entryTask'
import { getTaskStatus } from '@/api/task'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS } from '@/utils/constants'
import { aiLabel, automaticLabels } from '@/utils/productAi'
import type { DictItem } from '@/types/dict'
import type { EntryDraft, EntryMediaJob } from '@/types/entryTask'
import type { TaskItem } from '@/types/task'
import { useEntryApproval, needCheck, failed } from './useEntryApproval'
import EntryMediaReview from './EntryMediaReview.vue'
import EntryMediaTags from './EntryMediaTags.vue'
import ProductEntryReview from '@/components/product/ProductEntryReview.vue'

const props = defineProps<{ id: string; revision: number; finished: boolean; drafts: EntryDraft[]; categories: DictItem[] }>()
const emit = defineEmits<{ images: [images: Map<string, string>] }>()
const message = useMessage()
const user = useUserStore()
const jobs = ref<EntryMediaJob[]>([])
const review = ref<TaskItem>()
const prefill = ref(false)
const fillStyle = ref(false)
const error = ref('')
const open = ref(false)
const busy = ref(false)
const approving = ref(false)
const page = ref(1)
const ready = computed(() => jobs.value.filter(j => j.status === 'done' && !j.autoPending && !failed(j)).length)
const automaticCount = computed(() => jobs.value.filter(j => automaticLabels(j).length || (!j.automaticDimensions && j.automatic)).length)
const writable = computed(() => user.hasPermission(PERMISSIONS.PRODUCT_UPDATE))
const { filter, groups, visible, eligible, chosen, selected, toggle, completions } = useEntryApproval(jobs)
const filters = { check: '逐款核对', recommended: '可批量通过', failed: '处理失败', all: '全部' }
const sources = computed(() => new Map(props.drafts.map(d => [
  d.id, d.rows[0] < 0 ? '画册拆款 #' + -d.rows[0] : '第 ' + d.rows.join('、') + ' 行'
])))
const priority = computed(() => groups.value.check.length ? 'check' : groups.value.recommended.length ? 'recommended'
  : groups.value.failed.length ? 'failed' : 'all')
const panel = ref<HTMLElement>()
const reloadKey = ref(0)
async function reload() {
  if (await refresh()) reloadKey.value++
}
defineExpose({
  remaining: computed(() => groups.value.check.length + groups.value.recommended.length),
  focusReview() {
    if (!busy.value && (!open.value || !['check', 'recommended'].includes(filter.value))) show(priority.value)
    nextTick(() => panel.value?.scrollIntoView({ block: 'start', behavior: 'smooth' }))
  }
})
const requested = ref('')
const canReview = computed(() => writable.value && user.hasPermission(PERMISSIONS.PRODUCT_READ))
const focusReview = computed(() => filter.value === 'check' && canReview.value && groups.value.check.length > 0)
let navigated = false
function show(key: typeof filter.value) {
  navigated = true
  requested.value = ''
  filter.value = key
  open.value = true
}
function focusPending() {
  if (!navigated && props.finished && priority.value !== 'all') {
    open.value = true
    filter.value = priority.value
    navigated = true
  } else if (filter.value !== 'all' && !visible.value.length) {
    filter.value = priority.value
    if (priority.value === 'all') {
      open.value = false
      navigated = false
    }
  }
}
watch(() => props.finished, focusPending)
const uncertainCount = computed(() => selected.value.filter(j => j.inferredDimensions?.length || j.ambiguousDimensions?.length).length)
const recognize = ref(true)
const vectorize = ref(true)
const scope = ref<string[]>([])
const options = computed(() => props.drafts.filter(d => !d.note?.startsWith('已复用本厂单品')).map(d => {
  const job = jobs.value.find(j => j.draft === d.id)
  return { value: d.id, label: (job?.name ?? '原表') + ' · 第 ' + d.rows.join('、') + ' 行' }
}))
const showFill = ref(false)
function startFill() {
  scope.value = options.value.map(o => o.value)
  recognize.value = vectorize.value = true
  showFill.value = true
}
watch(filter, () => { page.value = 1 })
watch(visible, rows => { page.value = Math.min(page.value, Math.max(1, Math.ceil(rows.length / 10))) })

async function submit(action: 'fill' | 'adopt' | 'complete') {
  const fill = action === 'fill'
  const items = action === 'complete' ? completions.value
    : selected.value.map(({ draft, taskId, suggestionTaskId }) => ({ draft, taskId: suggestionTaskId ?? taskId }))
  if (busy.value || !writable.value || (!fill && (!items.length || error.value))) return
  busy.value = true
  approving.value = !fill
  try {
    const result = fill
      ? await fillEntryMedia(props.id, scope.value, recognize.value, vectorize.value)
      : await adoptEntryMedia(props.id, items)
    const info = (fill ? '已提交 ' : action === 'complete' ? '已补齐识别信息 ' : '已通过复核 ') + result.processed + ' 款'
    if (result.skipped.length) message.warning(info + '，跳过 ' + result.skipped.length + ' 款，请核对最新状态')
    else message.success(info)
    showFill.value = false
    if (fill) show('all')
    if (action !== 'complete') open.value = true
    await refresh()
  } catch (e) {
    message.error(e instanceof Error ? e.message : '提交失败，请刷新')
  } finally {
    approving.value = false
    busy.value = false
  }
}
const labels = { pending: '排队中', processing: '处理中', done: '已完成', partial_success: '部分成功', failed: '失败' }
let timer: ReturnType<typeof setTimeout> | undefined
let generation = 0
let disposed = false

function setSaving(value: boolean) {
  busy.value = value
  if (disposed) return
  if (value) {
    clearTimeout(timer)
    generation++
  } else if (!error.value) schedulePolling()
}

function schedulePolling() {
  clearTimeout(timer)
  if (jobs.value.some(j => j.running || j.autoPending || j.status === 'pending' || j.status === 'processing')) {
    timer = setTimeout(refresh, 4000)
  }
}

async function refresh() {
  if (disposed) return
  clearTimeout(timer)
  const current = ++generation
  try {
    const rows = await entryMediaJobs(props.id)
    if (generation !== current) return
    error.value = ''
    jobs.value = rows
    emit('images', new Map(rows.map(j => [j.draft, j.imageId])))
    focusPending()
    schedulePolling()
    return rows
  } catch {
    if (generation === current) {
      error.value = '读取图片任务失败，商品录入结果不受影响'
      timer = setTimeout(refresh, 12000)
    }
  }
}
watch(() => props.revision, () => { void refresh() }, { immediate: true })
onUnmounted(() => { disposed = true; generation++; clearTimeout(timer) })

async function act(job: EntryMediaJob, retry: boolean) {
  if (busy.value) return
  busy.value = true
  try {
    if (retry) {
      await retryEntryMedia(props.id, job.draft, job.taskId)
      await refresh()
    } else {
      const task = await getTaskStatus(job.suggestionTaskId ?? job.taskId)
      prefill.value = !!job.canAdopt
      fillStyle.value = job.fillStyle !== false
      review.value = { ...task, rspuId: job.rspuId, imageIds: [job.imageId], fileName: job.name }
    }
  } catch (e) {
    message.error(e instanceof Error ? e.message : '操作失败，请刷新')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section ref="panel" class="media">
    <div class="toolbar">
      <div class="headline">
        <strong>主图识别</strong>
        <span v-if="jobs.length">六维已保存 {{ jobs.filter(j => j.saved).length }} / {{ jobs.length }} 款</span>
        <span v-else-if="!error">本次录入暂无图片任务</span>
        <span v-if="jobs.length" class="subtle">
          已识别 {{ jobs.filter(j => (j.visionReady && j.current !== false) || j.alreadyRecognized).length }} 款 ·
          已生成向量 {{ jobs.filter(j => j.vectorReady).length }} 款
          <template v-if="automaticCount"> · 已自动写入 {{ automaticCount }} 款</template>
        </span>
        <n-text v-if="jobs.length && ready < jobs.length" depth="3">任务完成 {{ ready }} / {{ jobs.length }}</n-text>
        <n-text v-if="error" type="error">{{ error }}</n-text>
      </div>
      <n-space align="center" size="small">
        <n-button text size="small" :disabled="busy" @click="reload">刷新</n-button>
        <n-button v-if="writable && completions.length" type="primary" size="small" :loading="approving" :disabled="busy || !!error" @click="submit('complete')">
          一键补齐识别信息 {{ completions.length }} 款
        </n-button>
        <n-button v-if="writable && options.length" size="small" :disabled="busy" @click="startFill">补识别与向量</n-button>
        <n-button
          v-if="jobs.length" size="small" :disabled="busy" :type="!open && priority !== 'all' ? 'primary' : 'default'"
          @click="open ? (open = false) : show(priority)"
        >
          {{ open ? '收起' : priority === 'all' ? '查看任务' : filters[priority] + ' ' + groups[priority].length + ' 款' }}
        </n-button>
      </n-space>
    </div>
    <p v-if="writable && completions.length" class="subtle">用本批识别结果补充六维、所需的二级类型、适用场景、主色和面料。只补空项，保留人工修改，无需重新识别。</p>
    <n-progress
      v-if="jobs.length && ready + groups.failed.length < jobs.length" type="line" :height="5"
      :percentage="Math.floor((ready + groups.failed.length) * 100 / jobs.length)" :show-indicator="false" style="margin-top:12px"
    />
    <div v-show="open" class="body">
      <div class="toolbar">
        <div class="modes">
          <button
            v-for="(label, key) in filters" v-show="groups[key].length" :key="key" type="button" :disabled="busy"
            :aria-pressed="filter === key" @click="show(key)"
          >
            {{ label }} {{ groups[key].length }}
          </button>
        </div>
        <n-space v-if="writable && eligible.length" align="center">
          <n-checkbox
            :checked="selected.length === eligible.length" :indeterminate="!!selected.length && selected.length < eligible.length" :disabled="busy"
            @update:checked="(v: boolean) => toggle(v)"
          >
            跨页全选 {{ eligible.length }} 款
          </n-checkbox>
          <n-button size="small" type="primary" :loading="approving" :disabled="busy || !selected.length || !!error" @click="submit('adopt')">
            通过复核并保存 {{ selected.length }} 款
          </n-button>
        </n-space>
      </div>
      <n-text v-if="writable && eligible.length" depth="3">
        通过复核后，为当前筛选中勾选的商品补齐二级类型、六维标签和缺失的风格。已有风格和人工清空的风格会保留。
        <n-text v-if="uncertainCount" type="warning">其中 {{ uncertainCount }} 款含推测或备选标签，可取消勾选或单独调整。</n-text>
      </n-text>
      <EntryMediaReview
        v-if="focusReview" :jobs="groups.check" :initial="requested" :rows="sources" :busy="busy" :stale="!!error" :refresh="refresh"
        :reload-key="reloadKey" :set-saving="setSaving" @detail="act($event, false)"
      />
      <template v-else-if="open">
        <n-empty v-if="!visible.length" description="当前筛选下暂无商品" />
        <div v-for="job in visible.slice((page - 1) * 10, page * 10)" :key="job.draft" class="job">
          <n-checkbox
            v-if="writable && job.mode !== 'smart' && job.canAdopt" :checked="chosen.has(job.taskId)" :disabled="busy"
            :aria-label="'采纳 ' + job.code"
            @update:checked="(v: boolean) => toggle(v, job)"
          />
          <n-image :src="'/api/v1/images/' + job.imageId" :width="56" :height="56" object-fit="contain" />
          <div class="detail">
            <n-space align="center" size="small">
              <strong>{{ job.name }}</strong><n-text depth="3">{{ job.code }}</n-text>
              <n-tag size="small" :type="failed(job) || needCheck(job) ? 'warning' : job.saved ? 'success' : 'default'">
                {{ job.mode === 'smart' ? aiLabel(job) : job.reviewReason || (job.canAdopt ? '推荐' : failed(job) ? '有失败步骤' : job.alreadyRecognized ? '已单独识别' : labels[job.status]) }}
              </n-tag>
              <span v-if="job.typeName || job.typeCode || job.style">
                {{ job.typeName || job.typeCode }} · {{ job.canAdopt && job.fillStyle === false ? '保留现有风格' : job.style || job.styleCode }}
              </span>
              <n-text v-if="job.vectorReady" depth="3">向量已生成</n-text>
              <n-text v-if="job.historical" type="warning">同版主图的历史建议</n-text>
              <n-text v-if="job.autoNote && !job.saved && !job.autoPending && !job.canComplete" type="warning">{{ job.autoNote }}</n-text>
              <n-text v-if="job.errorMessage" type="error">{{ job.errorMessage }}</n-text>
            </n-space>
            <EntryMediaTags v-if="job.tags && job.mode !== 'smart'" :job="job" />
          </div>
          <template v-if="job.mode === 'smart'">
            <router-link v-if="user.hasPermission(PERMISSIONS.PRODUCT_READ)" :to="'/products/' + job.rspuId">商品详情 ↗</router-link>
          </template>
          <n-button v-else-if="needCheck(job) && canReview" type="primary" size="small" :disabled="busy" @click="show('check'); requested = job.draft">逐款核对</n-button>
          <n-button v-else-if="job.visionReady && job.current !== false && !job.reviewBlocked && !job.autoPending" size="small" :disabled="busy" @click="act(job, false)">完整复核</n-button>
          <n-button v-if="(job.retryable ?? failed(job)) && writable" size="small" :disabled="busy" @click="act(job, true)">重试失败步骤</n-button>
        </div>
        <n-pagination v-if="visible.length > 10" v-model:page="page" :item-count="visible.length" :page-size="10" />
      </template>
    </div>
    <n-modal
      v-model:show="showFill" preset="card" title="补充主图任务"
      style="width: min(560px, 94vw)" :closable="!busy" :mask-closable="!busy" :close-on-esc="!busy"
    >
      <n-space vertical>
        <n-space align="center">
          <strong>已选 {{ scope.length }} 款</strong>
          <n-button text type="primary" @click="scope = options.map(o => o.value)">全选</n-button>
          <n-button text @click="scope = []">清空</n-button>
        </n-space>
        <n-select v-model:value="scope" :options="options" multiple filterable :max-tag-count="3" placeholder="按商品或原表行选择" />
        <n-checkbox v-model:checked="recognize">千问识别二级类型、风格和六维</n-checkbox>
        <n-checkbox v-model:checked="vectorize">生成以图搜图向量</n-checkbox>
        <n-alert type="warning">仅向外部服务发送选中商品的主图，可能产生费用。跳过已完成的步骤、在途任务和无图商品。自动写入时会补充六维、场景、主色和面料的空项。</n-alert>
      </n-space>
      <template #footer>
        <n-space justify="end">
          <n-button :disabled="busy" @click="showFill = false">取消</n-button>
          <n-button
            type="primary" :loading="busy"
            :disabled="!scope.length || !(recognize || vectorize)" @click="submit('fill')"
          >
            确认补充
          </n-button>
        </n-space>
      </template>
    </n-modal>
    <ProductEntryReview v-if="review" :task="review" :prefill="prefill" :fill-style="fillStyle" :categories="categories" @close="review = undefined; reload()" />
  </section>
</template>

<style scoped>
.media { scroll-margin-top: 68px; border-top: 1px solid var(--rsdp-border); padding-top: 16px; min-width: 0; }
.headline, .modes { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 14px; }
.headline strong { font-size: 17px; }
.subtle { font-size: 13px; color: var(--rsdp-text-secondary); }
.body { display: grid; grid-template-columns: minmax(0, 1fr); margin-top: 12px; gap: 10px; }
.modes { gap: 4px; }
.modes button { font: inherit; font-size: 13px; cursor: pointer; border: none; border-radius: 6px; color: inherit; padding: 6px 12px; background: var(--rsdp-bg); }
.modes button[aria-pressed=true] { background: var(--rsdp-text); color: var(--rsdp-card-bg); }
.modes button:not([aria-pressed=true]):hover:enabled { background: var(--rsdp-info-bg); }
.modes button:disabled { cursor: default; opacity: .7; }
@media (max-width: 580px) { .modes button { padding: 6px; font-size: 12px; } }
.toolbar, .job { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.toolbar { justify-content: space-between; }
.job { border-top: 1px solid var(--rsdp-border); padding: 12px 0; }
.detail { flex: 1 1 280px; min-width: 0; }
</style>
