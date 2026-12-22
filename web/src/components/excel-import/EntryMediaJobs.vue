<script setup lang="ts">
import {
  NAlert, NButton, NCard, NCheckbox, NEmpty, NImage, NModal, NPagination, NProgress, NSelect, NSpace,
  NTag, NText, useMessage
} from 'naive-ui'
import { computed, onUnmounted, ref, watch } from 'vue'
import { adoptEntryMedia, entryMediaJobs, fillEntryMedia, retryEntryMedia } from '@/api/entryTask'
import { getTaskStatus } from '@/api/task'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS } from '@/utils/constants'
import type { DictItem } from '@/types/dict'
import type { EntryDraft, EntryMediaJob } from '@/types/entryTask'
import type { TaskItem } from '@/types/task'
import { useEntryApproval, needCheck, failed } from './useEntryApproval'
import ProductEntryReview from '@/components/product/ProductEntryReview.vue'

const props = defineProps<{ id: string; revision: number; drafts: EntryDraft[]; categories: DictItem[] }>()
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
const ready = computed(() => jobs.value.filter(j => j.status === 'done' && !failed(j)).length)
const writable = computed(() => user.hasPermission(PERMISSIONS.PRODUCT_UPDATE))
const { filter, groups, visible, eligible, chosen, selected, toggle } = useEntryApproval(jobs)
const filters = { all: '全部', recommended: '待通过', check: '需处理', failed: '处理失败' }
const inferredCount = computed(() => selected.value.filter(j => j.inferredDimensions?.length).length)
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

async function submit(fill: boolean) {
  if (busy.value || !writable.value || (!fill && (!selected.value.length || error.value))) return
  busy.value = true
  approving.value = !fill
  try {
    const result = fill
      ? await fillEntryMedia(props.id, scope.value, recognize.value, vectorize.value)
      : await adoptEntryMedia(props.id, selected.value.map(({ draft, taskId, suggestionTaskId }) => ({ draft, taskId: suggestionTaskId ?? taskId })))
    const info = (fill ? '已提交 ' : '已通过复核 ') + result.processed + ' 款'
    if (result.skipped.length) message.warning(info + '，跳过 ' + result.skipped.length + ' 款，请核对最新状态')
    else message.success(info)
    showFill.value = false
    if (fill) filter.value = 'all'
    open.value = true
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

async function refresh() {
  if (disposed) return
  clearTimeout(timer)
  const current = ++generation
  try {
    const rows = await entryMediaJobs(props.id)
    if (generation !== current) return
    error.value = ''
    jobs.value = rows
    if (filter.value === 'recommended' && !groups.value.recommended.length) filter.value = 'all'
    if (rows.some(j => j.autoPending || j.status === 'pending' || j.status === 'processing')) timer = setTimeout(refresh, 4000)
  } catch {
    if (generation === current) {
      error.value = '读取图片任务失败，商品录入结果不受影响'
      timer = setTimeout(refresh, 12000)
    }
  }
}
watch(() => props.revision, refresh, { immediate: true })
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
  <n-card size="small" embedded>
    <div class="toolbar">
      <n-space align="center">
        <strong>主图识别</strong>
        <n-tag v-if="jobs.length" size="small" type="success">任务中六维已保存 {{ jobs.filter(j => j.saved).length }} 款</n-tag>
        <n-tag v-if="jobs.some(j => j.automatic)" size="small">智能采纳 {{ jobs.filter(j => j.automatic).length }} 款</n-tag>
        <n-text v-if="jobs.length">已完成 {{ ready }} / {{ jobs.length }}</n-text>
        <n-text v-else-if="!error" depth="3">本次录入暂无图片任务</n-text>
        <n-text v-if="jobs.length" depth="2">
          已识别 {{ jobs.filter(j => (j.visionReady && j.current !== false) || j.alreadyRecognized).length }} 款 ·
          已生成向量 {{ jobs.filter(j => j.vectorReady).length }} 款
        </n-text>
        <n-text v-if="groups.recommended.length" type="success">{{ groups.recommended.length }} 款待通过</n-text>
        <n-text v-if="groups.check.length" type="warning">{{ groups.check.length }} 款需处理</n-text>
        <n-text v-if="groups.failed.length" type="error">{{ groups.failed.length }} 项失败或部分成功</n-text>
        <n-text v-if="error" type="error">{{ error }}</n-text>
      </n-space>
      <n-space align="center">
        <n-button v-if="groups.recommended.length" type="primary" size="small" @click="filter = 'recommended'; open = true">复核识别建议</n-button>
        <n-button text @click="refresh">刷新</n-button>
        <n-button v-if="writable && options.length" size="small" :disabled="busy" @click="startFill">补识别与向量</n-button>
        <n-button v-if="jobs.length" size="small" type="primary" secondary @click="open = !open">
          {{ open ? '收起' : '查看进度与识别建议' }}
        </n-button>
      </n-space>
    </div>
    <n-alert v-if="groups.recommended.length" type="info" :show-icon="false">
      {{ groups.recommended.length }} 款已生成建议，仍需复核并保存后才会显示在商品详情中。已有建议无需重跑。
    </n-alert>
    <n-progress
      v-if="jobs.length && ready + groups.failed.length < jobs.length" type="line" :height="5"
      :percentage="Math.floor((ready + groups.failed.length) * 100 / jobs.length)" :show-indicator="false" style="margin-top:12px"
    />
    <n-space v-if="open" vertical style="margin-top: 16px">
      <div class="toolbar">
        <n-space>
          <n-button
            v-for="(label, key) in filters" :key="key" size="small"
            :type="filter === key ? 'primary' : 'default'" @click="filter = key"
          >
            {{ label }} {{ groups[key].length }}
          </n-button>
        </n-space>
        <n-space v-if="writable && eligible.length" align="center">
          <n-checkbox
            :checked="selected.length === eligible.length" :indeterminate="!!selected.length && selected.length < eligible.length" :disabled="busy"
            @update:checked="(v: boolean) => toggle(v)"
          >
            跨页全选 {{ eligible.length }} 款
          </n-checkbox>
          <n-button size="small" type="primary" :loading="approving" :disabled="busy || !selected.length || !!error" @click="submit(false)">
            通过复核并保存 {{ selected.length }} 款
          </n-button>
        </n-space>
      </div>
      <n-text v-if="writable && eligible.length" depth="3">
        通过复核后，为当前筛选中勾选的商品补齐二级类型、六维标签和缺失的风格。已有风格和人工清空的风格会保留。
        <n-text v-if="inferredCount" type="warning">其中 {{ inferredCount }} 款含推测标签，可取消勾选或单独调整。</n-text>
      </n-text>
      <n-empty v-if="!visible.length" description="当前筛选下暂无商品" />
      <div v-for="job in visible.slice((page - 1) * 10, page * 10)" :key="job.draft" class="job">
        <n-checkbox
          v-if="writable" :checked="chosen.has(job.taskId)" :disabled="!job.canAdopt || busy"
          :aria-label="'采纳 ' + job.code"
          @update:checked="(v: boolean) => toggle(v, job)"
        />
        <n-image :src="'/api/v1/images/' + job.imageId" :width="56" :height="56" object-fit="contain" />
        <div class="detail">
          <n-space align="center" size="small">
            <strong>{{ job.name }}</strong><n-text depth="3">{{ job.code }}</n-text>
            <n-tag size="small" :type="failed(job) || needCheck(job) ? 'warning' : job.canAdopt ? 'success' : 'default'">
              {{ job.reviewReason || (job.canAdopt ? '推荐' : failed(job) ? '有失败步骤' : job.alreadyRecognized ? '已单独识别' : labels[job.status]) }}
            </n-tag>
            <span v-if="job.typeName || job.typeCode || job.style">
              {{ job.typeName || job.typeCode }} · {{ job.canAdopt && job.fillStyle === false ? '保留现有风格' : job.style || job.styleCode }}
            </span>
            <n-text v-if="job.vectorReady" depth="3">向量已生成</n-text>
            <n-text v-if="job.historical" type="warning">同版主图的历史建议，请手动复核</n-text>
            <n-text v-if="job.autoNote && !job.saved" type="warning">{{ job.autoNote }}</n-text>
            <n-text v-if="job.errorMessage" type="error">{{ job.errorMessage }}</n-text>
          </n-space>
          <div v-if="job.tags" class="tags">
            <n-text v-for="(values, dim) in job.tags" :key="dim" :type="job.inferredDimensions?.includes(String(dim)) ? 'warning' : 'default'">
              {{ dim }} {{ values.join('、') }}{{ job.inferredDimensions?.includes(String(dim)) ? '（推测）' : '' }}
            </n-text>
          </div>
        </div>
        <n-button v-if="job.visionReady && job.current !== false && !job.reviewBlocked" size="small" :disabled="busy" @click="act(job, false)">核对识别建议</n-button>
        <n-button v-if="(job.retryable ?? failed(job)) && writable" size="small" :disabled="busy" @click="act(job, true)">重试失败步骤</n-button>
      </div>
      <n-pagination v-if="visible.length > 10" v-model:page="page" :item-count="visible.length" :page-size="10" />
    </n-space>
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
        <n-alert type="warning">仅向外部服务发送选中商品的主图，可能产生费用。跳过已完成的步骤、在途任务和无图商品。识别结果需另行确认。</n-alert>
      </n-space>
      <template #footer>
        <n-space justify="end">
          <n-button :disabled="busy" @click="showFill = false">取消</n-button>
          <n-button
            type="primary" :loading="busy"
            :disabled="!scope.length || !(recognize || vectorize)" @click="submit(true)"
          >
            确认补充
          </n-button>
        </n-space>
      </template>
    </n-modal>
    <ProductEntryReview v-if="review" :task="review" :prefill="prefill" :fill-style="fillStyle" :categories="categories" @close="review = undefined; refresh()" />
  </n-card>
</template>

<style scoped>
.toolbar, .job, .tags { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.toolbar { justify-content: space-between; }
.job { border-top: 1px solid var(--rsdp-border); padding: 12px 0; }
.detail { flex: 1 1 280px; min-width: 0; }
.tags { font-size: 12px; opacity: .8; margin-top: 6px; gap: 4px 12px; overflow-wrap: anywhere; }
</style>
