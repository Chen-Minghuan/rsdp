<script setup lang="ts">
import { computed, ref } from 'vue'
import { NButton, NInput, NSelect } from 'naive-ui'
import type { EntryRecord } from '@/types/entryTask'
import { recordRows, recordStates } from './entryRecords'

const props = defineProps<{
  records: EntryRecord[]
  factoryNames: Map<string, string>
  busy: boolean
}>()
const emit = defineEmits<{ open: [record: EntryRecord]; remove: [record: EntryRecord] }>()

const keyword = ref('')
const state = ref('')
const filters = [
  { label: '全部状态', value: '' },
  ...Object.entries(recordStates).map(([value, label]) => ({ label, value }))
]
const rows = computed(() => recordRows(props.records, props.factoryNames, keyword.value, state.value))

function clearFilters() {
  state.value = ''
  keyword.value = ''
}
</script>

<template>
  <section class="history" aria-labelledby="entry-history-title">
    <div class="toolbar">
      <h2 id="entry-history-title">
        录入记录 <span aria-live="polite">{{ rows.length }}</span>
      </h2>
      <div class="filters">
        <n-input
          v-model:value="keyword" clearable size="small" placeholder="搜索文件名或工厂"
          :input-props="{ 'aria-label': '搜索文件名或工厂' }"
        >
          <template #prefix>
            <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.8" /><path d="m16 16 5 5" /></svg>
          </template>
        </n-input>
        <n-select v-model:value="state" size="small" aria-label="录入状态" :options="filters" />
      </div>
    </div>
    <table v-if="rows.length" aria-label="录入记录">
      <thead>
        <tr>
          <th scope="col">报价文件</th>
          <th scope="col">所属工厂</th>
          <th scope="col">入库数量</th>
          <th scope="col">状态</th>
          <th scope="col">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="{ record, factoryName, state: status, excluded, action } in rows" :key="record.id">
          <td class="source-file">
            <div class="file">
              <span class="sheet-icon">
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M13.5 2.5H6A1.5 1.5 0 0 0 4.5 4v16A1.5 1.5 0 0 0 6 21.5h12a1.5 1.5 0 0 0 1.5-1.5V8z" />
                  <path d="M13.5 2.5V8h6M8 11.5h8v6H8zM8 14.5h8m-5-3v6" />
                </svg>
              </span>
              <div class="file-info">
                <strong :title="record.name">{{ record.name }}</strong>
                <small class="location">
                  <span>第 {{ record.sheet + 1 }} 张表<template v-if="record.first_row"> · 第 {{ record.first_row }} 行起</template></span>
                  <span v-if="record.collection" :title="record.collection">同厂批次 {{ record.collection.slice(0, 8) }}</span>
                </small>
              </div>
            </div>
          </td>
          <td class="factory">
            <span v-if="factoryName" :title="factoryName">{{ factoryName }}</span>
            <span :class="{ secondary: factoryName }">{{ record.factory || '待选择' }}</span>
          </td>
          <td class="quantity">
            <template v-if="record.total">
              <span class="mobile-label">已入库 </span>
              <strong>{{ record.done }}</strong><span class="secondary"> / {{ record.total }} 款</span>
              <small v-if="record.remaining || excluded">
                <span v-if="record.remaining">待处理 {{ record.remaining }} 款</span>
                <span v-if="excluded">排除 {{ excluded }} 款</span>
              </small>
            </template>
            <span v-else class="secondary">—</span>
          </td>
          <td class="state">
            <span :class="['badge', status]">
              <svg v-if="status === 'done'" viewBox="0 0 16 16" aria-hidden="true"><path d="m3 8 3.5 3.5L13 5" /></svg>
              <i v-else aria-hidden="true" />
              {{ recordStates[status] }}
            </span>
          </td>
          <td class="operations">
            <div>
              <button
                type="button" class="open" :disabled="busy"
                :title="action === '查看结果' ? '查看结果与 AI 建议' : action"
                :aria-label="action + ' ' + record.name" @click="emit('open', record)"
              >
                {{ action }}
                <svg viewBox="0 0 16 16" aria-hidden="true"><path d="m6 3.5 4.5 4.5L6 12.5" /></svg>
              </button>
              <button
                type="button" class="remove" :disabled="busy || record.active"
                :aria-label="'删除录入记录 ' + record.name" :title="record.active ? '执行中，暂不可删' : '删除记录'"
                @click="emit('remove', record)"
              >
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M3.5 6h17M9 6V3.5h6V6M6 6l1 14.5h10L18 6m-8 4v6.5m4-6.5v6.5" />
                </svg>
              </button>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
    <div v-else class="no-match">
      没有符合条件的录入记录
      <n-button text @click="clearFilters">清除筛选</n-button>
    </div>
  </section>
</template>

<style scoped>
.history {
  overflow: hidden;
  background: var(--rsdp-card-bg);
  border: 1px solid var(--rsdp-border);
  border-radius: var(--rsdp-radius-lg);
  font-variant-numeric: tabular-nums;
}
.toolbar, h2, .filters, .file, .operations > div, button, .no-match {
  display: flex;
  align-items: center;
}
.toolbar { padding: 17px 24px; justify-content: space-between; gap: 12px; }
h2 { margin: 0; font-size: 17px; font-weight: 600; gap: 9px; }
h2 span {
  padding: 0 7px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 500;
  line-height: 20px;
  background: var(--rsdp-primary-suppl);
}
.filters { gap: 10px; width: min(100%, 336px); }
.filters .n-select { flex: 0 0 108px; }
.filters .n-input { flex: 1; min-width: 0; }
svg {
  width: 16px;
  height: 16px;
  stroke: currentColor;
  stroke-width: 1.7;
  stroke-linecap: round;
  stroke-linejoin: round;
  fill: none;
}
.filters svg, .secondary, small, .no-match, .remove { color: var(--rsdp-text-secondary); }
table { width: 100%; border-spacing: 0; table-layout: fixed; text-align: left; }
th, td { padding: 14px 12px; border-top: 1px solid var(--rsdp-border); }
th { background: var(--rsdp-bg); padding-block: 9px; font-weight: 500; font-size: 13px; color: #626662; }
th:first-child, td:first-child { padding-left: 24px; }
th:nth-child(2) { width: 21%; }
th:nth-child(3) { width: 17%; }
th:nth-child(4) { width: 14%; }
th:last-child { width: 166px; text-align: center; }
td:last-child { padding-right: 18px; }
tr:hover td { background: var(--rsdp-bg); }
.file { gap: 12px; }
.sheet-icon {
  display: grid;
  place-items: center;
  width: 36px;
  height: 36px;
  flex-shrink: 0;
  color: var(--rsdp-success);
  background: var(--rsdp-success-bg);
  border-radius: 8px;
}
.sheet-icon svg { width: 22px; height: 22px; stroke-width: 1.5; }
.file-info { min-width: 0; }
.file-info strong, .factory span { display: block; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
strong { font-weight: 600; }
small, .factory .secondary { display: block; font-size: 12px; margin-top: 2px; overflow-wrap: anywhere; }
.location, .quantity small { display: flex; gap: 0 10px; flex-wrap: wrap; }
.mobile-label { display: none; }
.badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  font-weight: 500;
  line-height: 24px;
  padding: 0 9px;
  border-radius: 6px;
  background: var(--rsdp-info-bg);
  white-space: nowrap;
}
.badge svg { width: 14px; height: 14px; stroke-width: 2; }
.badge i { width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.done { background: var(--rsdp-success-bg); color: #3d634e; }
.pending, .unmapped { background: var(--rsdp-warning-bg); color: #92481f; }
.active { background: var(--rsdp-serve-bg); color: #38556f; }
.operations > div { justify-content: flex-end; gap: 12px; }
button {
  background: transparent;
  border: 0;
  border-radius: var(--rsdp-radius);
  cursor: pointer;
  height: 34px;
  justify-content: center;
  padding: 0 6px;
  font: inherit;
  white-space: nowrap;
}
button:disabled { cursor: not-allowed; opacity: .4; }
.open { color: var(--rsdp-text); gap: 6px; font-size: 13px; font-weight: 500; }
.open svg { width: 13px; height: 13px; }
.open:enabled:hover { background: var(--rsdp-primary-suppl); }
.remove { width: 34px; }
.remove svg { width: 18px; height: 18px; }
.remove:enabled:hover, .remove:focus-visible { color: var(--rsdp-error); background: var(--rsdp-error-bg); }
.no-match { gap: 12px; justify-content: center; padding: 36px 12px; border-top: 1px solid var(--rsdp-border); }
@media (min-width: 801px) and (max-width: 960px) {
  th:nth-child(2) { width: 19%; }
  th:nth-child(4) { width: 13%; }
  th:last-child { width: 152px; }
}
@media (max-width: 800px) {
  .toolbar { padding: 16px; }
  thead { display: none; }
  table, tbody { display: block; }
  tr {
    display: grid;
    grid-template-columns: minmax(0, 1fr) 48px 74px;
    grid-template-areas: "file file state" "factory factory factory" "quantity operations operations";
    align-items: center;
    border-top: 1px solid var(--rsdp-border);
    gap: 4px 8px;
    padding: 14px 16px 10px;
  }
  td, td:first-child, td:last-child { border: 0; min-width: 0; padding: 0; }
  .source-file { grid-area: file; }
  .file { gap: 8px; align-items: start; }
  .state { grid-area: state; place-self: start end; }
  .factory { grid-area: factory; margin-left: 44px; font-size: 12px; color: var(--rsdp-text-secondary); }
  .factory::before { content: "工厂 "; }
  .factory span, .factory .secondary { display: inline; white-space: normal; overflow-wrap: anywhere; }
  .factory .secondary { margin-left: 6px; }
  .quantity { grid-area: quantity; font-size: 13px; }
  .mobile-label { display: inline; }
  .operations { grid-area: operations; }
  .operations > div { gap: 4px; }
  .operations button { height: 40px; }
  .remove { width: 40px; }
}
@media (max-width: 520px) {
  .toolbar { flex-direction: column; align-items: stretch; }
  .filters { width: 100%; gap: 8px; }
  .filters .n-select { flex-basis: 100px; }
  .file-info strong { white-space: normal; overflow-wrap: anywhere; }
}
</style>
