<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import EntrySpecificationEditor from './EntrySpecificationEditor.vue'
import type { EntryDraft } from '@/types/entryTask'

const entry = useEntryTask()
const excel = useExcelImportStore()
const query = ref('')
const page = ref(1)
const filter = ref('remaining')
const labels = { ready: '可入库', blocked: '待核对', done: '已入库', failed: '写入失败', excluded: '已排除' }
const names = computed(() => new Map(excel.previewGroups.flatMap(group =>
  group.variants.map(row => [row.rowIndex, [group.externalCode, group.productName].filter(Boolean).join(' · ')] as const))))
const title = (draft: EntryDraft) => names.value.get(draft.rows[0]) || '第 ' + draft.rows[0] + ' 行'
const matches = computed(() => (entry.task?.drafts ?? []).filter(d =>
  (filter.value === 'all' || (filter.value === 'remaining' ? !['done', 'excluded'].includes(d.state) : d.state === filter.value))
  && (title(d) + ' ' + d.rows.join(' ')).toLowerCase().includes(query.value.toLowerCase().trim())))
const available = computed(() => matches.value.filter(d => ['ready', 'failed'].includes(d.state)))
const visible = computed(() => matches.value.slice((page.value - 1) * 25, page.value * 25))
watch([query, filter, () => entry.task?.revision], () => { page.value = 1 })
function toggle(id: string, value: boolean) {
  entry.selected = value ? Array.from(new Set([...entry.selected, id])) : entry.selected.filter(v => v !== id)
}
function selectAvailable() {
  entry.selected = Array.from(new Set([...entry.selected, ...available.value.map(d => d.id)]))
}
const expanded = ref('')
function expand(d: EntryDraft) {
  if (expanded.value === d.id) {
    expanded.value = ''
    return
  }
  for (const row of d.rows) {
    entry.specs[row] ??= { imageRole: 'variant', primary: false, shareWith: [] }
  }
  expanded.value = d.id
}
</script>

<template>
  <n-card v-if="entry.task" title="本次入库清单" size="small">
    <n-space vertical :size="14">
      <n-space align="center">
        <strong>已入库 {{ entry.done.length }} / {{ entry.task.drafts.length }}</strong>
        <n-text>待处理 {{ entry.missing.length }} 件</n-text>
        <n-text depth="3">{{ entry.dirty ? '修改待保存' : entry.savedAt ? '草稿已保存 ' + entry.savedAt : entry.task.fileName }}</n-text>
      </n-space>
      <n-alert v-if="entry.task.active" type="warning">
        上次提交尚未结束。继续执行只处理原清单内没有结果的商品。
        <n-button :loading="entry.busy" @click="entry.confirm">继续原提交</n-button>
      </n-alert>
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
              {{ title(d) }}
            </n-checkbox>
            <n-text depth="3">原表 {{ d.rows.join('、') }} 行</n-text>
            <n-text :type="d.state === 'failed' ? 'error' : d.state === 'blocked' ? 'warning' : d.state === 'done' ? 'success' : 'default'">
              {{ labels[d.state] }} {{ d.note }}
            </n-text>
            <n-button v-if="!d.target && d.state !== 'excluded'" text @click="expand(d)">规格、组合与图片</n-button>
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
      <n-space align="center" justify="end">
        <n-button :disabled="entry.busy || entry.dirty" @click="excel.clearAll()">返回录入记录</n-button>
        <n-button :loading="entry.busy" :disabled="!!entry.task.active" @click="entry.save">保存并刷新清单</n-button>
        <n-button
          type="primary" :loading="entry.busy" :disabled="!entry.selected.length || !!entry.task.active || !!excel.unconfirmedPriceColumns.length"
          @click="entry.preview"
        >
          查看 {{ entry.selected.length }} 件摘要
        </n-button>
      </n-space>
    </n-space>
    <n-modal
      :show="!!entry.summary" preset="dialog" title="确认入库" :closable="!entry.busy" :mask-closable="false"
      @close="entry.summary = undefined"
    >
      <template v-if="entry.summary">
        <p>工厂 {{ entry.summary.factory }}，本次新建 {{ entry.summary.products }} 款，涉及 {{ entry.summary.rows }} 行资料。</p>
        <p v-if="entry.scope.modules || entry.scope.bundles">
          模块 {{ entry.scope.modules }} 行，整套 {{ entry.scope.bundles }} 行。有整套报价时不叠加模块价格。
        </p>
        <p v-if="entry.scope.pictures">
          单独指定 {{ entry.scope.pictures }} 张图，其中共用 {{ entry.scope.shared }} 张，仅留来源 {{ entry.scope.evidence }} 张。
        </p>
        <p>仅提交本次勾选商品。已有型号不会自动更新，未完成项保留在原任务。</p>
        <p>出厂价列：{{ Object.keys(excel.priceColumnRoles).filter(k => excel.priceColumnRoles[k] === 'factory').join('、') || '无' }}</p>
      </template>
      <template #action>
        <n-button :disabled="entry.busy" @click="entry.summary = undefined">返回修改</n-button>
        <n-button type="primary" :loading="entry.busy" @click="entry.confirm">确认入库</n-button>
      </template>
    </n-modal>
  </n-card>
</template>

<style scoped>
.product { border-bottom: 1px solid var(--rsdp-border); padding: 10px 0; }
.line { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; overflow-wrap: anywhere; }
.line + .line { margin-top: 12px; }
</style>
