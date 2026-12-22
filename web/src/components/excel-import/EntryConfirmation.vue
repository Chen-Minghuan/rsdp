<script setup lang="ts">
import {
  NAlert, NButton, NCheckbox, NEmpty, NInput, NModal,
  NPagination, NRadioButton, NRadioGroup, NSelect, NSpace, NText
} from 'naive-ui'
import { rowNumbers, unitConflict } from '@/utils/entryDisplay'
import { computed, ref, watch } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import EntryMediaJobs from './EntryMediaJobs.vue'
import type { DictItem } from '@/types/dict'
import EntryFollowup from './EntryFollowup.vue'
import EntryRelationReview from './EntryRelationReview.vue'
import EntrySpecificationEditor from './EntrySpecificationEditor.vue'
import type { EntryDraft } from '@/types/entryTask'

defineProps<{ categories: DictItem[] }>()
const entry = useEntryTask()
const excel = useExcelImportStore()
const query = ref('')
const page = ref(1)
const filter = ref('remaining')
const labels = { ready: '可入库', blocked: '待核实', done: '已入库', failed: '写入失败', excluded: '已排除' }
const names = computed(() => new Map(excel.previewGroups.flatMap(group =>
  group.variants.map(row => [row.rowIndex, [group.externalCode, group.productName].filter(Boolean).join(' · ')] as const))))
const title = (draft: EntryDraft) => draft.rows[0] < 0
  ? '画册拆款 #' + -draft.rows[0] + ' · 仅建档'
  : entry.specs[draft.rows[0]]?.name || names.value.get(draft.rows[0]) || '第 ' + draft.rows[0] + ' 行'
const matches = computed(() => (entry.task?.drafts ?? []).filter(d =>
  (filter.value === 'all' || (filter.value === 'remaining' ? !['done', 'excluded'].includes(d.state) : d.state === filter.value))
  && (title(d) + ' ' + d.rows.join(' ')).toLowerCase().includes(query.value.toLowerCase().trim())))
const available = computed(() => matches.value.filter(d => ['ready', 'failed'].includes(d.state)))
const visible = computed(() => matches.value.slice((page.value - 1) * 25, page.value * 25))
const otherSelections = computed(() => entry.selected.filter(id => !visible.value.some(d => d.id === id)).length)
watch([query, filter, () => entry.task?.revision], () => { page.value = 1 })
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
function unitRows(d: EntryDraft) {
  if (d.state !== 'blocked' || entry.task?.active) return []
  const rows = unitConflict(d.note)
  return rows.every(n => d.rows.includes(n) && !excel.skippedRows.has(n) && !entry.specs[n]?.unit) ? rows : []
}
async function markMillimeters(d: EntryDraft) {
  const rows = unitRows(d)
  if (!rows.length) return
  for (const row of rows) {
    entry.specs[row] ??= { imageRole: 'variant', primary: false, shareWith: [] }
    entry.specs[row].unit = 'mm'
  }
  await entry.save()
}
const expanded = ref('')
function expand(d: EntryDraft) {
  if (expanded.value === d.id) {
    expanded.value = ''
    return
  }
  for (const row of d.rows) {
    const source = excel.previewData.find(r => r.rowIndex === row)
    entry.specs[row] ??= { imageRole: 'variant', primary: false, shareWith: [] }
    entry.specs[row].name ??= source?.suggestedName
    entry.specs[row].structure ??= source?.suggestedStructure || undefined
    entry.specs[row].finish ??= source?.suggestedFinish
  }
  expanded.value = d.id
}
</script>

<template>
  <section v-if="entry.task" class="confirm">
    <div class="checklist">
      <div class="heading">
        <strong>入库清单 · {{ entry.task.drafts.length }} 款</strong>
        <span>{{ entry.dirty ? '修改待保存' : entry.savedAt ? '草稿已保存 ' + entry.savedAt : entry.task.fileName }}</span>
        <n-button v-if="!entry.task.active && entry.done.length < entry.task.drafts.length" size="small" @click="excel.currentStep = 3">返回数据清洗</n-button>
      </div>
      <div class="status">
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
      <n-space v-if="entry.missing.length && !entry.task.active" vertical class="options">
        <n-space align="center">
          <strong>入库后处理主图</strong>
          <n-checkbox v-model:checked="entry.recognize" :disabled="entry.busy">千问识别六维、风格与二级类型</n-checkbox>
          <n-checkbox v-model:checked="entry.vectorize" :disabled="entry.busy">生成以图搜图向量</n-checkbox>
        </n-space>
        <n-space v-if="entry.recognize" align="center">
          <span>识别后</span>
          <n-radio-group v-model:value="entry.reviewMode" size="small">
            <n-radio-button value="manual">人工复核</n-radio-button>
            <n-radio-button value="smart">智能采纳</n-radio-button>
            <n-radio-button value="suggest">仅生成建议</n-radio-button>
          </n-radio-group>
          <n-text depth="3">
            {{ entry.reviewMode === 'smart' ? '仅对已验收的模型和品类自动补齐高置信度、无推测的完整建议，其他转人工。'
              : entry.reviewMode === 'suggest' ? '保存建议，不预选、不自动写入。' : '完整建议默认勾选，核对后需点击通过复核并保存。' }}
          </n-text>
        </n-space>
        <n-text depth="3">
          默认处理新建商品的主图，可取消勾选。调用外部接口可能产生费用。
        </n-text>
      </n-space>
      <n-space v-if="entry.done.length" align="center">
        <strong>本次录入结果</strong>
        <span>已入库 {{ counts.done }} / {{ entry.task.drafts.length }} 款</span>
        <n-button
          v-if="counts.blocked || counts.failed" size="small" secondary type="warning"
          @click="query = ''; filter = counts.blocked ? 'blocked' : 'failed'"
        >
          处理异常 · 待核实 {{ counts.blocked }} / 写入失败 {{ counts.failed }}
        </n-button>
        <n-button size="small" @click="$router.push({ name: 'ProductList', query: { entryBatch: entry.task.id } })">查看本批商品</n-button>
      </n-space>
      <EntryMediaJobs
        v-if="entry.done.length" :key="entry.task.id" :id="entry.task.id"
        :revision="entry.task.revision" :categories="categories" :drafts="entry.done"
      />
      <EntryFollowup v-if="entry.done.length && !entry.task.active" :key="entry.task.id" />
      <EntryRelationReview v-if="entry.missing.length && !entry.task.active" :key="entry.task.id" />
      <n-space align="center">
        <n-input v-model:value="query" clearable placeholder="搜索型号、商品名或行号" />
        <n-select
          v-model:value="filter" style="width: 140px" :options="[
            { label: '未完成', value: 'remaining' }, { label: '全部', value: 'all' },
            ...Object.entries(labels).map(([value, label]) => ({ label, value }))
          ]"
        />
        <n-button :disabled="!available.length" @click="selectAvailable">选择结果中可入库的 {{ available.length }} 件</n-button>
        <n-button text @click="entry.selected = []">清空选择</n-button>
      </n-space>
      <div>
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
              <template v-if="unitRows(d).length">
                · 第 {{ rowNumbers(unitRows(d)) }} 行按厘米换算后尺寸异常
                <n-button size="tiny" secondary type="warning" @click="markMillimeters(d)">按毫米保存</n-button>
              </template>
              <template v-else>{{ d.note }}</template>
            </n-text>
            <n-button
              v-if="!d.target && entry.references[d.rows[0]]" text type="warning"
              @click="delete entry.references[d.rows[0]]"
            >
              仅复用供应 · 撤销
            </n-button>
            <n-button v-else-if="d.rows[0] > 0 && !d.target && d.state !== 'excluded'" text @click="expand(d)">{{ expanded === d.id ? '收起 ↑' : '核对规格与图片 ↓' }}</n-button>
            <n-text v-else depth="3">{{ d.target }}</n-text>
          </div>
          <EntrySpecificationEditor
            v-if="expanded === d.id && !d.target" :key="d.id"
            :rows="d.rows.filter(n => !excel.skippedRows.has(n))"
          />
        </div>
      </div>
      <n-empty v-if="!matches.length" :description="entry.missing.length ? '无匹配商品' : '没有待处理商品'" />
      <n-pagination v-if="matches.length > 25" v-model:page="page" :item-count="matches.length" :page-size="25" />
      <div class="footer" :class="{ docked: visible.length > 6 || expanded }">
        <span>
          已选 <strong>{{ entry.selected.length }}</strong> 款
          <template v-if="otherSelections"> · 其中 {{ otherSelections }} 款不在当前页</template>
          <template v-if="entry.dirty"> · 请保存以刷新状态</template>
        </span>
        <n-button :disabled="entry.busy || entry.dirty" @click="excel.clearAll()">返回录入记录</n-button>
        <n-button :loading="entry.busy" :disabled="!!entry.task.active" @click="entry.save">保存并刷新清单</n-button>
        <n-button
          type="primary" :loading="entry.busy" :disabled="!entry.selected.length || !!entry.task.active || !!excel.unconfirmedPriceColumns.length"
          @click="entry.preview"
        >
          查看 {{ entry.selected.length }} 件摘要
        </n-button>
      </div>
    </div>
    <n-modal
      :show="!!entry.summary" preset="dialog" title="确认入库" :closable="!entry.busy" :mask-closable="false"
      @close="entry.summary = undefined"
    >
      <template v-if="entry.summary">
        <p v-if="entry.recognize || entry.vectorize">
          入库后将发送新建商品的主图，用于{{ [entry.recognize && '千问识别', entry.vectorize && '生成向量'].filter(Boolean).join('、') }}。外部调用可能产生费用，无主图的商品会跳过。
        </p>
        <p>工厂 {{ entry.summary.factory }}，本次新建 {{ entry.summary.products }} 款，复用 {{ entry.summary.references ?? 0 }} 项，涉及 {{ entry.summary.rows }} 行资料。</p>
        <p v-if="entry.scope.modules || entry.scope.bundles">
          模块 {{ entry.scope.modules }} 行，整套 {{ entry.scope.bundles }} 行。有整套报价时不叠加模块价格。
        </p>
        <p v-if="entry.scope.splits">含画册拆款 {{ entry.scope.splits }} 件，独立建档，不带原行报价。</p>
        <p v-if="entry.scope.bookPictures">本次从画册补充 {{ entry.scope.bookPictures }} 张图片，按核对时指定的用途绑定。</p>
        <p v-if="entry.scope.pictures">
          单独指定 {{ entry.scope.pictures }} 张图，其中共用 {{ entry.scope.shared }} 张，仅留来源 {{ entry.scope.evidence }} 张。
        </p>
        <p>仅提交本次勾选商品。已有型号不会自动更新，未完成项保留在原任务。</p>
        <p v-if="entry.scope.pending">将独立建档并保留厂号待校正的来源行 {{ entry.scope.pending }} 条</p>
        <p v-if="entry.scope.omitted">不采用来源报价的行 {{ entry.scope.omitted }} 条</p>
        <p>含税出厂价列 {{ Object.keys(excel.priceColumnRoles).filter(k => excel.priceColumnRoles[k] === 'factory').join('、') || '无' }}</p>
      </template>
      <template #action>
        <n-button :disabled="entry.busy" @click="entry.summary = undefined">返回修改</n-button>
        <n-button type="primary" :loading="entry.busy" @click="entry.confirm">确认入库</n-button>
      </template>
    </n-modal>
  </section>
</template>

<style scoped>
.confirm { padding: clamp(14px,2vw,24px); background: var(--rsdp-card-bg); border: 1px solid var(--rsdp-border); border-radius: var(--rsdp-radius-lg); }
.checklist { display: flex; flex-direction: column; gap: 14px; min-width: 0; }
.heading, .footer, .status { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; }
.heading strong { font-size: 18px; }
.heading span, .footer span { flex: 1; color: var(--rsdp-text-secondary); font-size: 13px; }
.status button { display: flex; flex: 1; align-items: center; justify-content: space-between; gap: 12px; background: var(--rsdp-bg); border: 1px solid transparent; color: inherit; font-size: 14px; padding: 10px 16px; border-radius: 8px; cursor: pointer; white-space: nowrap; }
.status b { font-size: 20px; font-weight: 600; }
.status .attention { color: var(--rsdp-warning); background: var(--rsdp-warning-bg); }
.status button:hover, .status button[aria-pressed=true] { border-color: currentColor; }
.options { padding: 14px 16px; border: 1px solid var(--rsdp-border); border-radius: 8px; }
.draft-name { color: var(--rsdp-text); }
.product { border-top: 1px solid var(--rsdp-border); padding: 12px 6px; }
.line { display: grid; grid-template-columns: minmax(200px,1.2fr) minmax(95px,.55fr) minmax(180px,1.7fr) minmax(110px,auto); align-items: center; gap: 12px; overflow-wrap: anywhere; }
.footer { position: sticky; bottom: 0; background: var(--rsdp-card-bg); padding: 14px 54px 14px 0; z-index: 3; border-top: 1px solid var(--rsdp-border); }
@media(min-width: 821px) {
  .checklist:has(.docked) { padding-bottom: 74px; }
  .footer.docked { position: fixed; inset: auto 0 0; margin: auto; width: min(calc(100% - 80px), 1576px); box-sizing: border-box; padding-left: 24px; border: 1px solid var(--rsdp-border); border-radius: 10px 10px 0 0; box-shadow: 0 -4px 16px rgb(0 0 0 / 4%); }
}
@media(max-width: 820px) {
  .line { grid-template-columns: minmax(0,1fr) auto; }
  .footer span { flex: 100%; }
  .footer { gap: 6px; padding-right: 0; position: static; }
}
</style>
