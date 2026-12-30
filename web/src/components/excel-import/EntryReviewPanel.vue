<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { NButton, NInput, useMessage } from 'naive-ui'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { entryIdentity } from '@/utils/entryIdentity'
import { rowNumbers } from '@/utils/entryDisplay'
import type { EntryDraft } from '@/types/entryTask'
import type { DictItem } from '@/types/dict'
import { specChange, type ReviewGroup } from '@/utils/entryResolution'
import EntryReviewEvidence from './EntryReviewEvidence.vue'
import EntrySpecificationEditor from './EntrySpecificationEditor.vue'
import EntryConflictLinks from './EntryConflictLinks.vue'
import { useEntryResolution } from './useEntryResolution'

const props = defineProps<{ matches: EntryDraft[]; categories: DictItem[] }>()
const emit = defineEmits<{
  clean: [row: number]
  settings: []
  book: [draft: EntryDraft]
  relations: []
  passed: []
  restored: []
}>()
const entry = useEntryTask()
const excel = useExcelImportStore()
const toast = useMessage()
const { groups, canApply, resolve, reversible, undo } = useEntryResolution()
const currentKey = ref('')
const panel = ref<HTMLElement>()
const editing = ref(false)
const structures = ref<Record<number, string>>({})
const sources = computed(() => new Map(excel.previewData.map(row => [row.rowIndex, row])))
const queue = computed(() => {
  const ids = new Set(props.matches.map(d => d.id))
  return groups.value.filter(g => g.drafts.some(d => ids.has(d.id)))
})
const active = computed(() => queue.value.find(g => g.key === currentKey.value) ?? queue.value[0])
const number = computed(() => queue.value.indexOf(active.value))
const count = computed(() => queue.value.reduce((sum, g) => sum + g.drafts.length, 0))
const included = (d: EntryDraft) => d.rows.filter(n => n > 0 && !excel.skippedRows.has(n))
function identity(d: EntryDraft) {
  const n = included(d)[0] ?? entry.book?.rows[d.rows[0]]?.sourceRow
  const source = sources.value.get(n)
  const info = entryIdentity(excel, source)
  return { code: info.externalCode, name: entry.specs[n]?.name || info.productName || source?.suggestedName }
}
function label(group: ReviewGroup) {
  const info = identity(group.drafts[0])
  return info.code || info.name || group.issue
}
const distinctNames = computed(() => {
  const names = active.value.drafts.map(d => identity(d).name?.trim()).filter(Boolean)
  return new Set(names).size > 1
})
const repeat = computed(() => active.value.action === 'separate')
const suggest = computed(() => canApply(active.value))
const needsStructure = computed(() => active.value.action === 'structure' && suggest.value)
const missingStructure = computed(() => needsStructure.value && active.value.rows.some(n => !structures.value[n]?.trim()))
const settings = computed(() => !!excel.unconfirmedPriceColumns.length)
const inline = computed(() => ['dimensions', 'category', 'price'].includes(active.value.action)
  || (active.value.action === 'mm' && !suggest.value))
const rowLabel = computed(() => '第 ' + rowNumbers(active.value.rows) + ' 行')
const manual = computed(() => entry.dirty || editing.value)
const unavailable = computed(() => !!specChange(active.value.action) && !suggest.value && !entry.dirty)
const actionLabel = computed(() => {
  if (settings.value) return '确认价格用途'
  if (inline.value) return '保存并复核'
  if (entry.dirty) return '保存修改并复核'
  if (unavailable.value) return '去核对原表'
  if (repeat.value && active.value.drafts.length === 1) return '单独建档，通过复核'
  return active.value.button
})
watch(active, group => {
  editing.value = false
  structures.value = {}
  if (group?.action === 'structure') {
    for (const n of group.rows) structures.value[n] = entry.specs[n]?.structure ?? sources.value.get(n)?.suggestedStructure ?? ''
  }
}, { immediate: true })
function change() {
  currentKey.value = queue.value[(number.value + 1) % queue.value.length].key
}
async function restore() {
  const key = await undo()
  if (!key) {
    if (excel.errorMessage) toast.error(excel.errorMessage)
    return
  }
  currentKey.value = key
  emit('restored')
}
async function proceed() {
  const group = active.value
  if (!group || entry.busy) return
  if (settings.value) return emit('settings')
  if (inline.value && !entry.dirty) return
  if (!entry.dirty && !suggest.value) {
    const draft = group.drafts[0]
    if (group.action === 'book' && entry.book) return emit('book', draft)
    if (group.action === 'settings') return emit('settings')
    if (group.action === 'relations') return emit('relations')
    if (group.action === 'specs') { editing.value = true; return }
    return emit('clean', group.rows[0])
  }
  const next = queue.value[number.value + 1]
  const result = await resolve(group, structures.value, entry.dirty)
  if (!result) {
    if (excel.errorMessage) toast.error(excel.errorMessage)
    return
  }
  if (result.remaining) {
    toast.warning('已重新校验，仍有 ' + result.remaining + ' 款需要核对，请查看最新提示。')
  } else {
    currentKey.value = next?.key ?? ''
    toast.success('复核通过 ' + result.passed + ' 款，已勾选待入库')
  }
  if (result.passed) emit('passed')
  await nextTick()
  if (panel.value && panel.value.getBoundingClientRect().top < 0) panel.value.scrollIntoView({ block: 'start' })
}
</script>

<template>
  <section v-if="active" ref="panel" class="review" :class="{ single: queue.length === 1 }" aria-label="未入库商品复核">
    <aside v-if="queue.length > 1">
      <div class="total">待复核 <b>{{ queue.length }} 组 · {{ count }} 款</b></div>
      <nav aria-label="选择复核组">
        <button v-for="(g,i) in queue" :key="g.key" type="button" :aria-current="g === active" @click="currentKey = g.key">
          <span class="number">{{ i + 1 }}</span>
          <span>
            <strong>{{ label(g) }}</strong>
            <small>{{ g.issue }} · {{ g.drafts.length }} 款</small>
          </span>
        </button>
      </nav>
    </aside>
    <div class="review-body">
      <div v-if="queue.length > 1" class="progress">
        <span>第 {{ number + 1 }} / {{ queue.length }} 组</span>
        <span>复核通过后自动勾选，确认入库后才写入商品</span>
        <n-button text size="small" @click="change">稍后处理 →</n-button>
      </div>
      <div aria-live="polite">
        <h3 v-if="repeat">{{ label(active) }} · {{ active.drafts.length > 1 ? '这 ' + active.drafts.length + ' 款商品需要分别建档吗？' : '这款商品要单独建档吗？' }}</h3>
        <h3 v-else-if="inline">{{ rowLabel }} · {{ active.issue }}</h3>
        <h3 v-else>{{ active.issue }} · {{ label(active) }}</h3>
        <p v-if="repeat && active.drafts.length > 1">
          第 {{ rowNumbers(active.drafts.flatMap(included)) }} 行{{ distinctNames ? '厂号相同，品名不同。' : '使用了相同厂号，单看品名无法判断是否同款。' }}请对照图片、尺寸和材质。
        </p>
        <p v-else-if="active.action === 'dimensions'">只需核对标出的行。复核通过后自动勾选，确认入库后才写入商品。</p>
        <p v-else-if="!suggest || repeat">{{ active.drafts[0].note }}</p>
        <p v-else>{{ active.effect }}</p>
      </div>
      <div class="compare">
        <EntryReviewEvidence
          v-for="d in active.drafts" :key="d.id" :draft="d" :review="active" :categories="categories"
        />
      </div>
      <template v-for="d in active.drafts" :key="d.id">
        <EntryConflictLinks :draft="d.id" />
        <div v-for="n in d.rows.filter(n => entry.bookWarnings[n] && entry.book?.rows[n] && !entry.book.rows[n].checked)" :key="n">
          {{ entry.bookWarnings[n] }}
        </div>
      </template>
      <div v-if="needsStructure" class="inputs">
        <label v-for="n in active.rows" :key="n">
          第 {{ n }} 行规格名
          <n-input v-model:value="structures[n]" :maxlength="96" placeholder="请输入规格或结构" />
        </label>
      </div>
      <div class="solution">
        <div>
          <strong v-if="settings">请先确认出厂价列的用途</strong>
          <strong v-else-if="entry.dirty">修改尚未保存，复核后更新清单</strong>
          <strong v-else-if="inline">请先修改{{ rowLabel }}，再保存复核</strong>
          <strong v-else-if="unavailable">已有设置与建议不一致，请核对原表或手动调整。</strong>
          <strong v-else>{{ suggest ? '建议' : '下一步' }} · {{ active.proposal }}</strong>
          <p v-if="repeat && !manual && suggest && !settings">{{ active.effect }}</p>
          <p v-else-if="inline">信息不确定时可保留待复核，先入库其他商品。</p>
          <p v-else-if="manual">只会勾选校验通过的商品。其他待复核商品可以继续处理。</p>
        </div>
        <n-button
          type="primary" :loading="entry.busy" :disabled="!settings && (missingStructure || (!entry.dirty && (inline || (editing && active.action === 'specs'))))"
          @click="proceed"
        >
          {{ actionLabel }}
        </n-button>
      </div>
      <div class="more">
        <n-button v-if="active.drafts.some(d => included(d).length && !entry.references[d.rows[0]])" secondary size="small" :aria-expanded="editing" @click="editing = !editing">
          {{ editing ? '收起更多设置' : '更多规格、报价与图片设置' }}
        </n-button>
        <n-button v-if="entry.book && active.action !== 'book'" text size="small" @click="emit('book',active.drafts[0])">核对画册</n-button>
        <span v-if="repeat">若是同款或厂号有误，可点上方「编辑本行」核对厂号。</span>
        <details v-if="active.action === 'dimensions'"><summary>查看校验详情</summary>{{ active.drafts[0].note }}</details>
      </div>
      <template v-if="editing">
        <section v-for="d in active.drafts" :key="d.id">
          <template v-if="included(d).length && !entry.references[d.rows[0]]">
            <strong>{{ identity(d).name }} · 第 {{ rowNumbers(included(d)) }} 行</strong>
            <EntrySpecificationEditor :rows="included(d)" />
          </template>
        </section>
      </template>
    </div>
  </section>
  <div v-if="reversible" class="undo">
    <span>第 {{ rowNumbers(reversible.rows) }} 行已通过复核，等待入库</span>
    <n-button text size="small" :disabled="entry.busy" @click="restore">撤销上次复核</n-button>
  </div>
</template>

<style scoped src="./EntryReviewPanel.css"></style>
