<script setup lang="ts">
import {
  NAlert, NButton, NCheckbox, NEmpty, NInput, NModal,
  NPagination, NRadioButton, NRadioGroup, NSelect, NSpace, NText
} from 'naive-ui'
import { entryIdentity, entrySearchText } from '@/utils/entryIdentity'
import { rowNumbers } from '@/utils/entryDisplay'
import { computed, nextTick, ref, watch } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import EntryBookReview from './EntryBookReview.vue'
import EntryConflictLinks from './EntryConflictLinks.vue'
import EntryReviewPanel from './EntryReviewPanel.vue'
import EntryReviewEvidence from './EntryReviewEvidence.vue'
import EntryMediaJobs from './EntryMediaJobs.vue'
import type { DictItem } from '@/types/dict'
import EntryFollowup from './EntryFollowup.vue'
import EntryRelationReview from './EntryRelationReview.vue'
import EntrySpecificationEditor from './EntrySpecificationEditor.vue'
import type { EntryDraft } from '@/types/entryTask'

defineProps<{ categories: DictItem[] }>()
defineEmits<{ clean: [row: number]; settings: [] }>()
const entry = useEntryTask()
const excel = useExcelImportStore()
const bookPanel = ref<InstanceType<typeof EntryBookReview>>()
const relations = ref<InstanceType<typeof EntryRelationReview>>()
const relationArea = ref<HTMLElement>()
function reviewRelations() {
  void relations.value?.refresh()
  relationArea.value?.scrollIntoView({ block: 'center' })
}
function reviewBook(d: EntryDraft) {
  bookPanel.value?.launch(bookRow(d), d.rows[0] < 0 ? entry.book?.rows[d.rows[0]]?.candidate : undefined)
}
function bookRow(d: EntryDraft) {
  const rows = d.rows.filter(n => !excel.skippedRows.has(n))
  const linked = rows.map(n => entry.book?.rows[n]).filter(m => !!m)
  return linked.find(m => !m.checked)?.sourceRow ?? linked[0]?.sourceRow ?? rows[0]
}
const quoted = computed(() => (entry.summary?.details ?? []).map(r => Object.keys(r.amounts ?? {}).length).filter(Boolean))
const query = ref('')
const page = ref(1)
// 从录入记录打开全部排除的批次时，直接展示排除明细。
const filter = ref(entry.task?.drafts.length && entry.task.drafts.every(d => d.state === 'excluded') ? 'excluded' : 'remaining')
const labels = { ready: '可入库', blocked: '待复核', done: '已入库', failed: '写入失败', excluded: '已排除' }
const identities = computed(() => new Map(excel.previewData.map(row => {
  const identity = entryIdentity(excel, row)
  const name = entry.specs[row.rowIndex]?.name || identity.productName || row.suggestedName
  return [row.rowIndex, { code: identity.externalCode, name }] as const
})))
function productLabel(row: number, model = identities.value.get(row)?.code) {
  const name = identities.value.get(row)?.name
  if (model && name?.endsWith(' ' + model)) return name
  return [...new Set([model, name].filter(Boolean))].join(' · ')
}
function title(draft: EntryDraft) {
  if (draft.rows[0] < 0) return '画册拆款 #' + -draft.rows[0] + ' · 仅建档'
  const row = draft.rows.find(n => !excel.skippedRows.has(n)) ?? draft.rows[0]
  const group = entry.groupsByRow.get(row)
  const prefix = draft.rows.length > 1 && group?.variantModelPrefix
  return productLabel(row, prefix || undefined) || '第 ' + draft.rows[0] + ' 行'
}
const index = computed(() => new Map(excel.previewData.map(r => [r.rowIndex, entrySearchText(excel, r, entry.specs[r.rowIndex])])))
const keyword = computed(() => query.value.normalize('NFKC').trim().toLowerCase())
function matchesSearch(d: EntryDraft) {
  const text = keyword.value
  return !text || title(d).toLowerCase().includes(text) || d.rows.some(n =>
    String(n) === text || index.value.get(entry.book?.rows[n]?.sourceRow ?? n)?.includes(text))
}
const matches = computed(() => (entry.task?.drafts ?? []).filter(d =>
  (filter.value === 'all' || (filter.value === 'remaining' ? !['done', 'excluded'].includes(d.state) : d.state === filter.value))
  && matchesSearch(d)))
const reviewing = computed(() => !entry.task?.active && matches.value.some(d => d.state === 'blocked'))
const list = computed(() => reviewing.value ? matches.value.filter(d => d.state !== 'blocked') : matches.value)
const available = computed(() => list.value.filter(d => ['ready', 'failed'].includes(d.state)))
const visible = computed(() => list.value.slice((page.value - 1) * 25, page.value * 25))
const otherSelections = computed(() => entry.selected.filter(id => !visible.value.some(d => d.id === id)).length)
watch([query, filter, () => entry.task?.id], () => { page.value = 1 })
watch(() => list.value.length, n => { page.value = Math.min(page.value, Math.max(1, Math.ceil(n / 25))) })
const images = ref(new Map<string, string>())
const finished = computed(() => !!entry.done.length && !entry.missing.length && !entry.task?.active)
const summarized = computed(() => finished.value && filter.value === 'remaining' && !query.value)
const media = ref<InstanceType<typeof EntryMediaJobs>>()
const followup = ref<InstanceType<typeof EntryFollowup>>()
watch(finished, done => {
  if (done) {
    filter.value = 'remaining'
    query.value = ''
  }
})
const completedSearch = computed(() => {
  const results = entry.task?.drafts.filter(d => d.state !== 'excluded' && matchesSearch(d)) ?? []
  return results.length > 0 && results.every(d => d.state === 'done')
})
function toggle(id: string, value: boolean) {
  entry.selected = value ? Array.from(new Set([...entry.selected, id])) : entry.selected.filter(v => v !== id)
}
function selectAvailable() {
  entry.selected = Array.from(new Set([...entry.selected, ...available.value.map(d => d.id)]))
}
const counts = computed(() => {
  const result = { ready: 0, blocked: 0, done: 0, failed: 0, excluded: 0 }
  for (const d of entry.task?.drafts ?? []) result[d.state]++
  return result
})
async function afterReview() {
  if (!reviewing.value) {
    query.value = ''
    filter.value = 'remaining'
  }
  await nextTick()
  if (!counts.value.blocked && !counts.value.failed && counts.value.ready === entry.selected.length &&
    entry.selected.length && !entry.dirty && !entry.busy && !excel.unconfirmedPriceColumns.length) await entry.preview()
}
watch(() => counts.value.done, (n, previous) => {
  if (n > previous && counts.value.blocked && !reviewing.value) {
    query.value = ''
    filter.value = 'remaining'
  }
})
function readyNote(d: EntryDraft) {
  const rules = d.rows.filter(n => !excel.skippedRows.has(n)).map(n => entry.specs[n])
  return [rules.some(r => r?.pendingModel) && '独立建档，厂号待校正',
    rules.some(r => r?.missingModel) && '厂号待补', rules.some(r => r?.omitQuote) && '含不采用报价的行',
    rules.some(r => r?.sharedPrice) && '可选尺寸共价'].filter(Boolean).join(' · ')
}
const expanded = ref('')
function expand(d: EntryDraft) {
  expanded.value = expanded.value === d.id ? '' : d.id
}
</script>

<template>
  <section v-if="entry.task" class="confirm">
    <EntryBookReview v-if="entry.book" ref="bookPanel" compact />
    <div class="checklist">
      <div class="heading">
        <template v-if="summarized">
          <strong class="completed">✓ 已入库 {{ counts.done }} 款</strong>
          <small v-if="counts.excluded">已排除 {{ counts.excluded }} 款</small>
          <n-button v-if="media?.remaining" size="small" secondary type="warning" @click="media.focusReview()">
            主图待复核 {{ media.remaining }} 款 ↓
          </n-button>
          <n-button v-if="followup?.remaining" size="small" secondary type="warning" @click="followup.focusReview()">
            厂号待核对 {{ followup.remaining }} 项 ↓
          </n-button>
          <span />
        </template>
        <template v-else>
          <strong>入库清单 · {{ entry.task.drafts.length }} 款</strong>
          <span>{{ entry.dirty ? '修改待保存' : entry.done.length ? '已入库 ' + counts.done + ' / ' + entry.task.drafts.length + ' 款' : entry.savedAt ? '草稿已保存 ' + entry.savedAt : entry.task.fileName }}</span>
          <n-input v-model:value="query" style="width: min(254px, 75vw)" clearable placeholder="搜索型号、商品名、行号或规格" />
          <n-select
            v-model:value="filter" style="width: 140px" :options="[
              { label: '未完成', value: 'remaining' }, { label: '全部', value: 'all' },
              ...Object.entries(labels).map(([value, label]) => ({ label, value }))
            ]"
          />
        </template>
        <n-button v-if="finished" size="small" @click="query = ''; filter = summarized ? 'all' : 'remaining'">
          {{ summarized ? '展开入库清单' : '收起入库清单' }}
        </n-button>
        <n-button v-if="entry.done.length" size="small" text @click="$router.push({ name: 'ProductList', query: { entryBatch: entry.task.id } })">查看本批商品 →</n-button>
        <n-button v-if="!entry.task.active && entry.done.length < entry.task.drafts.length" size="small" @click="excel.currentStep = 3">返回数据清洗</n-button>
      </div>
      <div v-if="!summarized" class="status">
        <button
          v-for="(count, key) in counts" :key="key" type="button" :aria-pressed="filter === key"
          :class="{ attention: count && (key === 'blocked' || key === 'failed') }"
          @click="filter = filter === key ? 'remaining' : key"
        >
          {{ labels[key] }} <b>{{ count }}</b>
        </button>
      </div>
      <n-alert v-if="entry.task.active" type="warning">
        上次提交尚未结束。继续执行只处理原清单内没有结果的商品。
        <n-button :loading="entry.busy" @click="entry.confirm">继续原提交</n-button>
      </n-alert>
      <div v-if="entry.missing.length && !entry.task.active" ref="relationArea" class="relations">
        <EntryRelationReview ref="relations" :key="entry.task.id" />
      </div>
      <EntryReviewPanel
        v-if="!entry.task.active" :key="'review-' + entry.task.id" :matches="matches" :categories="categories"
        @clean="$emit('clean', $event)" @settings="$emit('settings')" @relations="reviewRelations"
        @book="reviewBook" @passed="afterReview" @restored="query = ''; filter = 'remaining'"
      />
      <details v-if="entry.missing.length && !entry.task.active" class="options" :open="!counts.blocked && !entry.done.length">
        <summary>
          入库后处理主图 · {{ [entry.recognize && (entry.reviewMode === 'smart' ? '识别并自动写入' : '千问识别后人工复核'), entry.vectorize && '生成向量'].filter(Boolean).join('、') || '已关闭' }}
          <span v-if="entry.recognize || entry.vectorize">外部调用可能产生费用</span>
        </summary>
        <n-space vertical>
          <n-space align="center">
            <strong>入库后处理主图</strong>
            <n-checkbox v-model:checked="entry.recognize" :disabled="entry.busy">千问识别商品特征、风格与二级类型</n-checkbox>
            <n-checkbox v-model:checked="entry.vectorize" :disabled="entry.busy">生成以图搜图向量</n-checkbox>
          </n-space>
          <n-space v-if="entry.recognize" align="center">
            <span>识别后</span>
            <n-radio-group v-model:value="entry.reviewMode" size="small">
              <n-radio-button value="smart">自动写入</n-radio-button>
              <n-radio-button value="manual">人工复核</n-radio-button>
            </n-radio-group>
            <n-text depth="3">
              {{ entry.reviewMode === 'smart' ? '六维自动保存最贴近的标签，并补充适用场景、主色和面料。保留已有值和人工修改，备选可在商品详情查看。'
                : '识别结果须人工确认后保存，完整建议可批量通过。' }}
            </n-text>
          </n-space>
          <n-text depth="3">
            仅处理新建商品的主图。调用外部接口可能产生费用。
          </n-text>
        </n-space>
      </details>
      <n-space v-if="available.length || entry.selected.length || query || filter !== 'remaining'" align="center">
        <n-button v-if="available.length" @click="selectAvailable">选择可入库的 {{ available.length }} 款</n-button>
        <n-button v-if="entry.selected.length" text @click="entry.selected = []">清空选择</n-button>
        <n-button v-if="query || filter !== 'all'" text @click="query = ''; filter = 'all'">清除筛选</n-button>
      </n-space>
      <div v-if="visible.length">
        <div v-for="d in visible" :key="d.id" class="product">
          <div class="line">
            <n-checkbox
              :checked="entry.selected.includes(d.id)" :disabled="!['ready', 'failed'].includes(d.state)"
              @update:checked="(v: boolean) => toggle(d.id, v)"
            >
              <span class="draft-name">{{ title(d) }}</span>
            </n-checkbox>
            <n-text v-if="d.rows[0] < 0" depth="3">来源行 {{ entry.book?.rows[d.rows[0]]?.sourceRow ?? '见档案' }}</n-text>
            <n-text v-else depth="3">第 {{ rowNumbers(d.rows) }} 行{{ d.rows.some(n => entry.book?.rows[n]) ? ' · 含画册证据' : '' }}</n-text>
            <n-text :type="d.state === 'failed' ? 'error' : d.state === 'blocked' ? 'warning' : d.state === 'done' ? 'success' : 'default'">
              {{ labels[d.state] }}
              {{ d.state === 'ready' ? readyNote(d) || d.note : d.note }}
            </n-text>
            <n-button
              v-if="!d.target && entry.references[d.rows[0]]" text type="warning"
              @click="delete entry.references[d.rows[0]]"
            >
              仅复用供应 · 撤销
            </n-button>
            <n-button
              v-else-if="d.rows[0] > 0 && !d.target && d.state !== 'excluded' && !entry.task.active" size="small"
              secondary :aria-expanded="expanded === d.id" @click="expand(d)"
            >
              {{ expanded === d.id ? '收起' : '核对与修改' }}
            </n-button>
            <n-text v-else depth="3">{{ d.target }}</n-text>
          </div>
          <div v-for="n in d.rows.filter(n => entry.bookWarnings[n] && entry.book?.rows[n] && !entry.book.rows[n].checked)" :key="n">
            <n-text type="warning">{{ entry.bookWarnings[n] }}</n-text>
          </div>
          <EntryConflictLinks v-if="d.state === 'blocked'" :draft="d.id" />
          <n-button
            v-if="entry.book && !d.target && d.state !== 'excluded' && !entry.task.active" size="small" secondary
            :disabled="entry.busy" @click="reviewBook(d)"
          >
            去核对画册 · 第 {{ bookRow(d) }} 行
          </n-button>
          <div v-if="expanded === d.id && !d.target && !entry.task.active && d.state !== 'excluded'" class="row-editor">
            <EntryReviewEvidence :draft="d" :categories="categories" />
            <details>
              <summary>更多规格、报价与图片设置</summary>
              <EntrySpecificationEditor :rows="d.rows.filter(n => !excel.skippedRows.has(n))" />
            </details>
          </div>
        </div>
      </div>
      <n-empty v-if="!matches.length && !summarized" :description="completedSearch ? '已完成，可查看本批商品' : '没有匹配项，请检查搜索词或清除筛选'" />
      <n-pagination v-if="list.length > 25" v-model:page="page" :item-count="list.length" :page-size="25" />
      <EntryMediaJobs
        v-if="entry.done.length" ref="media" :key="entry.task.id" :id="entry.task.id"
        :revision="entry.task.revision" :categories="categories" :drafts="entry.done" :finished="finished" @images="images = $event"
      />
      <EntryFollowup v-if="entry.done.length && !entry.task.active" ref="followup" :key="'followup-' + entry.task.id" :images="images" />
      <div class="footer" :class="{ docked: !summarized && (visible.length > 6 || expanded), settled: summarized }">
        <span v-if="finished && !entry.dirty">商品已入库，可在商品详情查看和修改六维标签。</span>
        <span v-else>
          <template v-if="!entry.selected.length && reviewing">请先复核上方商品，通过后自动勾选</template>
          <template v-else>已选 <strong>{{ entry.selected.length }}</strong> 款</template>
          <template v-if="otherSelections"> · 其中 {{ otherSelections }} 款不在当前页</template>
          <template v-if="entry.dirty"> · 请保存以刷新状态</template>
        </span>
        <n-button :disabled="entry.busy || entry.dirty" @click="excel.clearAll()">返回录入记录</n-button>
        <n-button v-if="entry.dirty || (!reviewing && !finished)" :loading="entry.busy" :disabled="!!entry.task.active" @click="entry.save">保存并刷新清单</n-button>
        <n-button
          v-if="entry.selected.length" type="primary" :loading="entry.busy" :disabled="!!entry.task.active || !!excel.unconfirmedPriceColumns.length"
          @click="entry.preview"
        >
          查看 {{ entry.selected.length }} 款入库摘要
        </n-button>
      </div>
    </div>
    <n-modal
      :show="!!entry.summary" preset="dialog" :title="'确认入库 · ' + entry.selected.length + ' 款'"
      style="width: min(620px, 94vw)" :closable="!entry.busy" :mask-closable="false"
      @close="entry.summary = undefined"
    >
      <div v-if="entry.summary" class="summary-body">
        <strong>工厂 {{ entry.summary.factory }} · 新建 {{ entry.summary.products }} 款 · 复用 {{ entry.summary.references ?? 0 }} 项 · 原表 {{ entry.summary.rows }} 行</strong>
        <div v-if="entry.scope.pending || entry.scope.missingModel || entry.scope.omitted" class="decisions">
          <p v-if="entry.scope.pending">{{ entry.scope.pending }} 行分别按款建档，原厂号保留待校正，不关联已有商品。</p>
          <p v-if="entry.scope.missingModel">{{ entry.scope.missingModel }} 行未提供厂号，建档后待补号。</p>
          <p v-if="entry.scope.omitted">{{ entry.scope.omitted }} 行不采用原表报价。</p>
        </div>
        <p v-if="quoted.length">预计采用 {{ quoted.reduce((sum,n) => sum + n, 0) }} 格含税出厂价，涉及 {{ quoted.length }} 行。</p>
        <n-alert v-else-if="entry.summary.details" type="warning">本次仅建档或复用，不新增供应报价。</n-alert>
        <details v-if="entry.summary.details?.length" open>
          <summary>核对商品、尺寸、含税价与共图</summary>
          <div class="review-lines">
            <div v-for="item in entry.summary.details" :key="item.row">
              <strong>第 {{ item.row }} 行 · {{ productLabel(item.row, item.model || '无型号') }}<template v-if="item.variants"> · {{ item.variants }} 个规格</template></strong>
              <div>{{ item.dimensions?.join('、') || '无主体尺寸' }} {{ item.parameters?.join('、') }}</div>
              <div v-for="(amount,h) in item.amounts" :key="h">{{ h }} · {{ amount }} 元 {{ item.revisions?.[h] }}</div>
              <div v-if="!Object.keys(item.amounts ?? {}).length">仅建档，不采用报价</div>
              <div v-if="item.imageSources?.length">采用第 {{ rowNumbers(item.imageSources) }} 行共图</div>
            </div>
          </div>
        </details>
        <p v-if="entry.scope.covers">已明确选定 {{ entry.scope.covers }} 张主图。</p>
        <p v-if="entry.scope.modules || entry.scope.bundles">
          模块 {{ entry.scope.modules }} 行，整套 {{ entry.scope.bundles }} 行。有整套报价时不叠加模块价格。
        </p>
        <p v-if="entry.scope.splits">含画册拆款 {{ entry.scope.splits }} 件，独立建档，不带原行报价。</p>
        <p v-if="entry.scope.bookPictures">本次从画册补充 {{ entry.scope.bookPictures }} 张图片，按核对时指定的用途绑定。</p>
        <p v-if="entry.scope.pictures">
          单独指定 {{ entry.scope.pictures }} 张图，其中共用 {{ entry.scope.shared }} 张，仅留来源 {{ entry.scope.evidence }} 张。
        </p>
        <details>
          <summary>查看含税出厂价列</summary>
          {{ Object.keys(excel.priceColumnRoles).filter(k => excel.priceColumnRoles[k] === 'factory').join('、') || '无' }}
        </details>
        <p v-if="entry.recognize || entry.vectorize">
          入库后，后台将对新建商品的主图进行{{ [entry.recognize && '千问识别', entry.vectorize && '向量化存储'].filter(Boolean).join('、') }}。无主图的商品会跳过，调用外部服务可能产生费用。
          <template v-if="entry.recognize">{{ entry.reviewMode === 'smart' ? '六维标签自动写入，备选在商品详情查看。' : '所有建议均须人工确认。' }}</template>
        </p>
        <n-alert v-else type="warning">本批已关闭主图识别和向量生成。如需自动打标，请返回「入库后处理主图」开启千问识别并选择「自动写入」。</n-alert>
        <p>仅提交本次勾选商品。已有型号不会自动更新，未完成项保留在原任务。</p>
      </div>
      <template #action>
        <n-button :disabled="entry.busy" @click="entry.summary = undefined">返回修改</n-button>
        <n-button type="primary" :loading="entry.busy" @click="entry.confirm">确认入库</n-button>
      </template>
    </n-modal>
  </section>
</template>

<style scoped>
.summary-body { display: grid; gap: 9px; max-height: 66vh; overflow: auto; overflow-wrap: anywhere; }
.summary-body p { margin: 0; }
.summary-body summary { cursor: pointer; font-weight: 500; }
.decisions { background: var(--rsdp-warning-bg); padding: 9px 12px; border-radius: var(--rsdp-radius); }
.review-lines { max-height: 30vh; overflow: auto; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
.review-lines > div { padding: 7px 0; border-bottom: 1px solid var(--rsdp-border); }
.confirm { padding: clamp(14px,2vw,24px); background: var(--rsdp-card-bg); border: 1px solid var(--rsdp-border); border-radius: var(--rsdp-radius-lg); }
.checklist { display: flex; flex-direction: column; gap: 14px; min-width: 0; }
.heading, .footer, .status { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; }
.completed { color: var(--rsdp-success); }
.footer.settled { position: static; padding-bottom: 0; }
.heading strong { font-size: 18px; }
.heading span, .footer span { flex: 1; color: var(--rsdp-text-secondary); font-size: 13px; }
.status button { display: flex; flex: 1; align-items: center; justify-content: space-between; gap: 12px; background: var(--rsdp-bg); border: 1px solid transparent; color: inherit; font-size: 14px; padding: 10px 16px; border-radius: 8px; cursor: pointer; white-space: nowrap; }
.status b { font-size: 20px; font-weight: 600; }
.status .attention { color: var(--rsdp-warning); background: var(--rsdp-warning-bg); }
.status button:hover, .status button[aria-pressed=true] { border-color: currentColor; }
.heading :deep(.n-input), .heading :deep(.n-select) { flex-shrink: 0; }
.relations:not(:has(.n-space)) { display: none; }
.options { font-size: 13px; }
.options > summary { cursor: pointer; }
.options > summary span { color: var(--rsdp-text-secondary); margin-left: 8px; }
.options[open] > summary { margin-bottom: 8px; }
.draft-name { color: var(--rsdp-text); }
.product { border-top: 1px solid var(--rsdp-border); padding: 12px 6px; }
.row-editor { margin-top: 12px; display: grid; gap: 10px; grid-template-columns: minmax(0,1fr); }
.row-editor summary { cursor: pointer; font-weight: 500; }
.line > :deep(.n-button) { padding-inline: 14px; justify-self: end; border-radius: var(--rsdp-radius); }
.footer :deep(.n-button), .heading :deep(.n-button) { border-radius: 8px; padding-inline: 16px; min-height: 34px; }
.line { display: grid; grid-template-columns: minmax(200px,1.2fr) minmax(95px,.55fr) minmax(180px,1.7fr) minmax(110px,auto); align-items: center; gap: 12px; overflow-wrap: anywhere; }
.footer { position: sticky; bottom: 0; background: var(--rsdp-card-bg); padding: 14px 54px 14px 0; z-index: 3; border-top: 1px solid var(--rsdp-border); }
@media(min-width: 821px) {
  .checklist:has(.docked) { padding-bottom: 74px; }
  .footer.docked { position: fixed; inset: auto 0 0; margin: auto; width: min(calc(100% - 80px), 1576px); box-sizing: border-box; padding-left: 24px; border: 1px solid var(--rsdp-border); border-radius: 10px 10px 0 0; box-shadow: 0 -4px 16px rgb(0 0 0 / 4%); }
}
@media(max-width: 820px) {
  .heading span { flex: 1 0 auto; }
  .heading :deep(.n-input) { order: 1; flex: 1 1 120px; }
  .heading :deep(.n-select) { order: 2; }
  .status { gap: 4px; }
  .status button { flex-direction: column; padding: 5px; gap: 0; font-size: 12px; }
  .status b { font-size: 16px; }
  .line { grid-template-columns: minmax(0,1fr) auto; }
  .footer span { flex: 100%; }
  .footer { gap: 6px; padding-right: 0; position: static; }
}
</style>
