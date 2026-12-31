<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { NButton, NSelect, NModal, NCheckbox, NPopconfirm } from 'naive-ui'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { pdf } from '@/api/pdfEntry'
import { listDicts } from '@/api/dict'
import { single } from '@/api/singleEntry'
import { addPage, candidate } from '@/utils/pdfEntry'
import { rowNumbers } from '@/utils/entryDisplay'
import {
  fields,
  bookSize,
  sizeInMaterial,
  suggestedBook,
  bookTextOptions,
  bookLinkIssue,
  occupiedByOthers,
  hasBookQuotes,
  splitKey,
} from '@/utils/entryBook'
import type { Task, Workspace, RecordRow, Frame } from '@/types/pdfEntry'
import BookTextComparison from './BookTextComparison.vue'
import BookMatchRail from './BookMatchRail.vue'
import BookSheetPrices from './BookSheetPrices.vue'
import BookSource from './BookSource.vue'
import BookFieldReview from './BookFieldReview.vue'
import BookCropPanel from './BookCropPanel.vue'
import BookGallery from './BookGallery.vue'
import BookResults from './BookResults.vue'
import ExcelOriginal from './ExcelOriginal.vue'
import { useBookAdoption } from './useBookAdoption'
import type { RelatedPhoto } from '@/utils/bookRelated'
import { type GalleryRole } from '@/utils/bookGallery'
import { nextBookRow, useBookQueue } from './useBookQueue'
import { useBookPictures } from './useBookPictures'
import { rankBook } from './scanBook'

const props = defineProps<{ compact?: boolean; initialRow?: number | null }>()
defineExpose({ launch })
const entry = useEntryTask(),
  excel = useExcelImportStore()
const open = ref(false),
  busy = ref(''),
  error = ref(''),
  task = ref<Task>(),
  records = ref<RecordRow[]>([])
const current = ref<number>(),
  choice = ref<string>(),
  pageNo = ref(1),
  start = ref<number | null>(1),
  end = ref<number | null>(1)
const stop = ref(false),
  settings = ref(false),
  changing = ref(false),
  unmatched = ref(false)
const advanced = ref(false),
  panel = ref(''),
  content = ref<HTMLElement>(),
  tools = ref<HTMLElement>()
const later = ref(new Set<number>()),
  finished = ref(false),
  notice = ref('')
const batch = excel.mappingResponse!.batchId
const queueState = useBookQueue(task, current)
const {
  occupied,
  dict,
  scores,
  linked,
  pending,
  pages,
  group,
  rows,
  row,
  unavailable,
  header,
  combined,
  sheet,
  queue,
  recommendation,
  candidates,
} = queueState
const continuation = computed(() => rows.value.find((r) => r.previousRow === current.value))
const siblings = computed(
  () => group.value?.variants.filter((v) => !excel.skippedRows.has(v.rowIndex)).map((v) => v.rowIndex) || [],
)
const targetOptions = computed(() => siblings.value.map(value => {
  const model = group.value?.variantModelPrefix && queueState.facts.value.get(value)?.externalCode
  return { value, label: ['行 ' + value, model].filter(Boolean).join(' · ') }
}))
const readPages = computed(() =>
  (task.value?.book.pages ?? [])
    .filter((p) => !p.failure)
    .map((p) => p.number)
    .sort((a, b) => a - b),
)
const match = computed(() => entry.book?.rows[current.value!])
const chosen = computed(() => candidates.value.find((c) => c.value === choice.value))
const draft = computed(() => chosen.value?.d)
const identified = computed(() => pending.value.filter((d) => d.item.model || d.item.form.productName).length)
const attached = computed(() => (match.value?.candidate === choice.value ? match.value : undefined))
const visual = computed(() => recommendation.value?.visual?.candidate === choice.value ? recommendation.value?.visual : undefined)
const isStale = computed(() => !!(task.value && entry.book && task.value.revision !== entry.book.revision))
const ready = computed(() => !!entry.book && !isStale.value && !!pending.value.length)
const reviewing = computed(() => open.value && ready.value && !settings.value)
const active = computed(() => reviewing.value && !finished.value)
const { adopted, selected, scanning, canStage, decline, setPhoto, clearDefaults, defaultCount, apply, edited,
  linkCurrent, manualChoice, needsReview, index: bookIndex } =
  useBookAdoption(task, reviewing, current, choice, queueState, batch, !!props.compact)
const todo = computed(() => queueState.todo.value.filter((r) => !adopted.value.has(r.value)))
const total = computed(() => [...adopted.value.values()].reduce((sum, count) => sum + count, 0))
const {
  images,
  loading,
  anchor,
  comparing,
  suggested,
  alternatives,
  photoReason,
  selectedIds,
  usedElsewhere,
  originalChoice,
  evidenceOnly,
  toggleOriginal,
  picture,
  role,
  roles,
  crop,
  supplementId,
} = useBookPictures(
  batch,
  task,
  draft,
  pageNo,
  current,
  group,
  row,
  siblings,
  unavailable,
  error,
  active,
  visual,
  scanning,
)
const sourceSplits = computed(() =>
  Object.entries(entry.book?.rows || {}).filter(([k, m]) => +k < 0 && m.sourceRow === current.value),
)
const splitRows = computed(() => sourceSplits.value.filter(([k]) => !entry.locked.has(+k)))
const done = computed(() => queue.value.filter((r) => r.status === 'done').length)
const textOptions = computed(() => bookTextOptions(candidates.value, occupied.value))
const options = computed(() =>
  candidates.value
    .filter((c) => !unmatched.value || !linked.value.has(c.value))
    .map((c) => ({ value: c.value, label: c.label })),
)
const automatic = computed(() => {
  const only = pending.value[0]
  if (pending.value.length === 1 && !only.item.model && !only.item.form.productName && only.item.pages.length === 1)
    return only.id
  return recommendation.value?.suggestion
})
const blocked = computed(() => {
  const d = draft.value
  if (unavailable.value) return '此行已入库、已排除或引用其他商品，不能新增匹配。'
  if (!d) return match.value ? '已关联的款式不可用，请解除后重新选择。' : ''
  if (occupied.value.has(d.id)) return '其他工作表已使用这款，请换一款。'
  if (hasBookQuotes(d)) return '画册含独立报价或组合引用，请换一款，或在画册工作台核对。'
  if (!['ready', 'failed'].includes(d.state)) return '这款暂不可用，请在画册工作台查看状态。'
  return bookLinkIssue(entry.book, current.value!, d.id, siblings.value, !!(attached.value?.photosOnly || visual.value))
})
const reason = computed(() => {
  const c = chosen.value
  if (!c) return recommendation.value?.reason || '请选择画册商品'
  if (attached.value?.photosOnly) return '按图匹配 · 保留 Excel 资料'
  if (visual.value) return recommendation.value!.reason
  if (recommendation.value?.series && recommendation.value.suggestion === choice.value)
    return recommendation.value.reason
  if (c.conflicts.length) return c.conflicts.map((k) => fields[k]).join('、') + '不同'
  if (!attached.value && recommendation.value && recommendation.value.suggestion === choice.value)
    return recommendation.value.reason
  return c.same.length ? c.same.map((k) => fields[k]).join('、') + '一致' : '请核对是否同款'
})
const conflict = computed(() => !!chosen.value?.conflicts.length)
const simple = computed(
  () =>
    !!chosen.value &&
    !conflict.value &&
    chosen.value.same.includes('externalCode') &&
    (attached.value || recommendation.value?.kind === 'exact'),
)
const canSplit = computed(() => {
  const d = draft.value
  return (
    !!d &&
    !unavailable.value &&
    !!d.item.verified &&
    !d.item.form.vectorize &&
    !linked.value.has(d.id) &&
    !occupied.value.has(d.id) &&
    !hasBookQuotes(d) &&
    ['ready', 'failed'].includes(d.state)
  )
})
function selectPicture(id: string) {
  if (!valid.value || usedElsewhere.value.has(id)) return
  run('关联画册图', async () => {
    const m = await linkCurrent(!!visual.value)
    picture(id)
    if (m.photosOnly && !Object.keys(m.pictures).length) remove(m.sourceRow)
  })
}
const valid = computed(() => !!chosen.value && !blocked.value)
const nextRow = computed(() => nextBookRow(todo.value, current.value!, later.value))
const splitChoice = computed(() => sourceSplits.value.some(([, m]) => m.candidate === choice.value))
let disposed = false
onBeforeUnmount(() => {
  disposed = true
  stop.value = true
})

function pick(id?: string) {
  advanced.value = false
  choice.value = id
  pageNo.value = attached.value?.depthPage || draft.value?.item.pages[0] || readPages.value[0] || 1
  changing.value = false
  panel.value = splitChoice.value ? 'split' : ''
  unmatched.value = false
  content.value?.scrollTo({ top: 0 })
}
let manual = false
function choose(id: string) {
  manual = true
  if (id !== choice.value && canStage.value) decline(current.value!, choice.value)
  pick(id)
}
function select(n?: number, id?: string) {
  current.value = n
  manual = !!id
  finished.value = false
  scores.value = {}
  notice.value = ''
  error.value = ''
  pick(id || match.value?.candidate || manualChoice.value || automatic.value)
}
watch(() => recommendation.value?.visual, (hit) => {
  if (hit && !manual && !match.value && !manualChoice.value && !finished.value) {
    if (choice.value !== hit.candidate) pick(hit.candidate)
    pageNo.value = hit.page
  }
})
function focusQueue() {
  later.value.clear()
  settings.value = false
  select(todo.value[0]?.value ?? queue.value.find((r) => r.status !== 'disabled')?.value ?? queue.value[0]?.value)
}
function advance(confirmed: boolean, next = nextRow.value?.value) {
  const n = current.value!
  if (!confirmed) later.value.add(n)
  else later.value.delete(n)
  if (next != null) select(next)
  else finished.value = true
  notice.value = entry.book?.rows[n]?.checked ? '已确认第 ' + n + ' 行' : '已暂放第 ' + n + ' 行，未排除商品'
}
function expand(name: string) {
  panel.value = panel.value === name ? '' : name
  if (panel.value) void nextTick(() => tools.value?.scrollIntoView({ block: 'nearest' }))
}
watch(open, (v) => {
  if (!v) panel.value = ''
})
function setVisibility(visible: boolean) {
  // 大图与弹窗都会收到同一次 Esc，只关闭最上层。
  if (!visible && document.querySelector('.n-image-preview-container')) return
  open.value = visible
}
async function run(label: string, action: () => Promise<void>) {
  if (busy.value) return
  error.value = ''
  busy.value = label
  stop.value = false
  try {
    await action()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败，请重试'
  } finally {
    busy.value = ''
  }
}
function show(t: Task) {
  if (disposed) return
  if (t.running) throw Error('画册正在确认，请先处理原任务')
  const saved = entry.task?.form.book
  occupied.value = occupiedByOthers(t.drafts, saved?.task === t.task ? saved : undefined)
  task.value = t
  const last = readPages.value.at(-1) || t.book.pages.at(-1)?.number
  end.value = last ?? 1
  start.value = last ?? 1
  while (start.value > 1 && pages.value.has(start.value - 1)) start.value--
  scores.value = {}
  select(current.value)
}

function launch(rowIndex?: number, candidateId?: string) {
  open.value = true
  settings.value = false
  task.value = undefined
  finished.value = false
  later.value.clear()
  current.value = rowIndex
  run('载入画册', async () => {
    const [list, colors, materials, t] = await Promise.all([
      entry.book ? [] : pdf.list(),
      listDicts('color'),
      listDicts('material'),
      entry.book ? pdf.resume(entry.book.task) : undefined,
    ])
    if (disposed) return
    records.value = list
    dict.value = {
      color: new Map(colors.map((d) => [d.dictCode, d.dictName])),
      material: new Map(materials.map((d) => [d.dictCode, d.dictName])),
    }
    if (t) {
      show(t)
      if (rowIndex != null) select(rowIndex, candidateId)
      else focusQueue()
    }
  })
}
function upload(event: Event) {
  const input = event.target as HTMLInputElement,
    file = input.files?.[0]
  input.value = ''
  if (!file) return
  run('上传中', async () => show(await pdf.upload(file, (p) => (busy.value = '上传 ' + p + '%'))))
}
function disconnect() {
  entry.book = undefined
  task.value = undefined
  choice.value = undefined
  records.value = []
  run('读取画册列表', async () => {
    records.value = await pdf.list()
  })
}
function connect(unchanged?: Set<string>) {
  if (!task.value || disposed) return
  entry.connectBook(task.value.task, task.value.revision, unchanged)
  if (current.value && row.value && !unavailable.value) {
    settings.value = false
    select(current.value)
  } else focusQueue()
}
function workspace(t: Task): Workspace {
  return t.book.workspace || { page: 1, handled: [], skipped: [], frames: [] }
}

function parse() {
  run('读取页面', async () => {
    const t = await pdf.resume(task.value!.task)
    if (t.revision !== task.value!.revision) throw Error('画册已变化，请刷新')
    // 补读可能合并同号款。只沿用本次补读前后内容完全一致的核对结果。
    const previous = new Map(t.drafts.filter((d) => linked.value.has(d.id)).map((d) => [d.id, JSON.stringify(d.item)]))
    const work = workspace(t)
    if (
      !start.value ||
      !end.value ||
      !Number.isInteger(start.value) ||
      !Number.isInteger(end.value) ||
      start.value < 1 ||
      end.value > t.book.count ||
      end.value < start.value
    )
      throw Error('请核对页码')
    for (let n = start.value; n <= end.value && !stop.value; n++) {
      busy.value = '解析 P' + n + ' / ' + end.value
      if (work.skipped.includes(n)) continue
      let p = t.book.pages.find((p) => p.number === n)
      if (!p || p.failure) {
        p = await pdf.parse(t, n, p?.correction || 0, !!p)
        t.revision++
        t.book.pages = t.book.pages.filter((x) => x.number !== n).concat(p)
      }
      if (!p.failure && !work.handled.includes(n)) {
        addPage(t.drafts, work, p, t.book.pages)
        if (!p.hints.length && !t.drafts.some((d) => d.item.pages.includes(n))) t.drafts.push(candidate(t.drafts, n))
      }
    }
    if (disposed) return
    const latest = await pdf.save(t, t.drafts, work)
    show(latest)
    connect(
      new Set(
        latest.drafts
          .filter((d) => previous.has(d.id) && previous.get(d.id) === JSON.stringify(d.item))
          .map((d) => d.id),
      ),
    )
    if (stop.value) notice.value = '已停止，已解析的页面保留在草稿中。'
  })
}
function split() {
  const d = chosen.value?.d,
    n = current.value
  if (!entry.book || !d || !n || !canSplit.value) return
  const key = splitKey(entry.book, entry.task, d.id)
  setQuote(false)
  entry.book.rows[key] = { candidate: d.id, sourceRow: n, checked: false, pictures: {} }
  unmatched.value = false
}
function linkDepth() {
  if (!valid.value) return
  run('关联画册与选图', async () => {
    await linkCurrent()
  })
}
function setQuote(use: boolean) {
  const n = current.value
  if (!n || entry.locked.has(n)) return
  const spec = (entry.specs[n] ??= { imageRole: 'variant', primary: false, shareWith: [] })
  spec.omitQuote = !use
  if (match.value) match.value.checked = false
  for (const [key, m] of sourceSplits.value) {
    m.originalQuoteVerified = use
    if (!entry.locked.has(+key)) m.checked = false
  }
}
function remove(n: number) {
  if (entry.book && !entry.locked.has(n)) {
    if (n > 0) decline(n, entry.book.rows[n]?.candidate)
    delete entry.book.rows[n]
  }
}

function confirm() {
  if (!valid.value || busy.value) return
  const next = nextRow.value?.value
  run('确认匹配', async () => {
    if (!valid.value || !entry.book || !current.value) throw Error('画册或商品已变化，请重新核对')
    const m = await linkCurrent()
    m.checked = true
    delete entry.bookWarnings[current.value]
    advance(true, next)
  })
}
function saveCrop(f: Frame, use: boolean) {
  run('保存到画册', async () => {
    const photosOnly = !!visual.value
    if (selected.value.length) await linkCurrent()
    const id = await crop(f)
    if (use) {
      if (!valid.value || usedElsewhere.value.has(id)) throw Error('请重新核对图片归属')
      const m = await linkCurrent(photosOnly)
      m.pictures[id] = { role: 'style', targets: [], primary: m.pictures[id]?.primary ?? false }
      m.checked = false
    }
    notice.value = use ? '已选为整款图，请确认匹配' : '已保存到画册，选用后可设置图片用途'
    await nextTick()
    tools.value?.scrollIntoView({ block: 'start' })
  })
}
function changePhoto(photo?: RelatedPhoto, id?: string, type?: GalleryRole) {
  if (!valid.value || !current.value || (id && usedElsewhere.value.has(id))) return
  if (photo && canStage.value) return setPhoto({ ...photo, role: type || photo.role }, !!type)
  if (id) {
    run('更新画册图', async () => {
      const m = await linkCurrent(!!visual.value)
      const confirmed = m.checked
      if (!type) picture(id)
      else if (m.pictures[id]) role(m.pictures[id], type)
      else m.pictures[id] = { role: type, primary: false, targets: type === 'style' ? [] : [m.sourceRow] }
      m.checked = confirmed
      if (m.photosOnly && !Object.keys(m.pictures).length) remove(m.sourceRow)
    })
  } else if (photo && type) useSupplement(photo.page, photo.asset.id, type)
}
function useSupplement(page: number, source: string, type: GalleryRole) {
  if (!valid.value || !current.value) return
  if (canStage.value) {
    const p = pages.value.get(page)
    const asset = p && [p.preview, ...p.images].find((a) => a.id === source)
    if (asset) setPhoto({ asset, page, role: type, auto: false, reason: '手动选图' }, true)
    panel.value = ''
    return
  }
  run('保存画册图片', async () => {
    const photosOnly = !!visual.value
    const confirmed = attached.value?.checked
    const id = await supplementId(page, source, type)
    if (!valid.value || !current.value || usedElsewhere.value.has(id)) throw Error('请重新核对图片归属')
    const m = await linkCurrent(photosOnly)
    if (m.pictures[id]) throw Error('图片归属已变化，请重新核对')
    m.pictures[id] = { role: type, targets: type === 'style' ? [] : [current.value], primary: false }
    m.checked = !!confirmed
    notice.value =
      '已选第 ' + page + ' 页' + roles.find((r) => r.value === type)?.label + (confirmed ? '' : '，请确认匹配')
  })
}
function save(close = true) {
  if (entry.busy || scanning.value) return
  run('保存 Excel 草稿', async () => {
    await apply((i, n) => {
      busy.value = '准备画册图 ' + i + ' / ' + n
    })
    await nextTick()
    busy.value = '保存 Excel 草稿'
    await entry.save()
    if (excel.errorMessage || entry.dirty) throw Error(excel.errorMessage || '草稿有新改动，请再次保存')
    if (close) open.value = false
  })
}
function similar() {
  const src = anchor.value?.src
  if (!src) return
  run('比对图片', async () => {
    const controller = new AbortController()
    const cancel = watch(stop, () => controller.abort(), { flush: 'sync' })
    try {
      const values = await rankBook(task.value!, src, controller.signal, bookIndex)
      if (stop.value) return
      if (!Object.keys(values).length) throw Error('没有可比对的商品图，请手动选择画册商品')
      scores.value = values
      changing.value = true
      content.value?.scrollTo({ top: 0 })
    } finally {
      cancel()
    }
  })
}
</script>
<template>
  <div v-if="!compact" class="bar intro">
    <strong>画册匹配</strong>
    <span>{{ entry.book ? '已确认 '+done+' 行 · 可继续从 PDF 补图' : '选择同厂 PDF，自动匹配并预选图片' }}</span>
    <n-button size="small" @click="launch(props.initialRow ?? undefined)">{{ entry.book?'继续匹配':'选择画册' }}</n-button>
  </div>
  <n-modal :show="open" :mask-closable="false" :close-on-esc="!busy && !edited" @update:show="setVisibility">
    <div class="book" :class="{wide:ready&&!settings}" role="dialog" aria-label="画册匹配">
      <header class="bar head">
        <strong>画册匹配</strong>
        <span class="filename" :title="task?.book.name">{{ ready?excel.defaultFactoryCode:'' }} {{ ready?task?.book.name:'' }}</span>
        <span v-if="ready" class="source-info">第 {{ rowNumbers(readPages) }} 页 · {{ identified }} 款</span>
        <n-button v-if="ready" size="small" :disabled="!!busy" @click="settings=!settings">{{ settings?'返回匹配':'选页与设置' }}{{ task?.book.pages.some(p=>p.failure)?' · 有失败页':'' }}</n-button>
        <n-popconfirm v-if="edited" @positive-click="open=false" positive-text="放弃选图" negative-text="继续编辑">
          <template #trigger><button type="button" class="close" aria-label="关闭" :disabled="!!busy">×</button></template>
          关闭会放弃本次尚未保存的预选调整。
        </n-popconfirm>
        <button v-else type="button" class="close" aria-label="关闭" :disabled="!!busy" @click="open=false">×</button>
      </header>
      <div v-if="error" role="alert" class="bar alert">{{ error }}<n-button size="small" @click="error=''">知道了</n-button></div>
      <div v-if="busy" role="status" class="bar progress">
        {{ busy }}…
        <n-button v-if="busy.startsWith('解析')||busy==='比对图片'" size="small" :disabled="stop" @click="stop=true">{{ stop?'正在停止':'停止后续处理' }}</n-button>
      </div>
      <div v-if="!ready||settings" class="setup" :inert="!!busy">
        <BookSource
          v-if="task || !busy" v-model:start="start" v-model:end="end" :task="task" :records="records" :factory="excel.defaultFactoryCode"
          :connected="!!entry.book" :ready="ready" :stale="isStale" @connect="connect()" @parse="parse"
          @refresh="run('刷新画册',async()=>show(await pdf.resume(entry.book!.task)))" @disconnect="disconnect" @upload="upload"
          @resume="id=>run('打开画册',async()=>show(await pdf.resume(id)))"
        />
      </div>
      <template v-else-if="task">
        <div class="workspace" :inert="!!busy">
          <BookMatchRail :rows="queue" :adopted="adopted" :current="current" :later="later" @choose="select" />
          <div ref="content" class="detail">
            <section v-if="finished || !current || !row" class="summary">
              <strong>已确认 {{ done }} 行</strong>
              <p>{{ todo.length?'还有 '+todo.length+' 行可以继续核对。':'本次推荐已核对完。' }} 未匹配的行保留 Excel 数据，可直接返回。</p>
              <div class="bar">
                <n-button v-if="todo.length" @click="focusQueue">继续核对</n-button>
                <n-button @click="settings=true">解析其他页</n-button>
              </div>
            </section>
            <template v-else>
              <div class="bar title">
                <h2>{{ [...new Set([sheet.externalCode,sheet.productName].filter(Boolean))].join(' ')||'第 '+current+' 行' }}</h2>
                <span class="pill" :class="{uncertain:!simple && !visual && !attached?.photosOnly}">{{ reason }}</span>
                <div class="bar push">
                  <n-button v-if="chosen" size="small" @click="changing=!changing">{{ changing?'收起选择':'换一款' }}</n-button>
                  <n-button size="small" :aria-expanded="advanced" @click="advanced=!advanced;panel=''">{{ advanced?'收起操作':'更多操作' }}</n-button>
                </div>
              </div>
              <div class="bar chooser" v-if="!chosen||changing" :inert="scanning">
                <n-select class="grow" filterable :value="choice" :options="options" placeholder="从画册选择商品，输入型号、品名或页码搜索" @update:value="choose" />
                <n-checkbox v-model:checked="unmatched">只看未关联</n-checkbox>
                <n-button v-if="anchor?.src" size="small" @click="similar">按首图排序</n-button>
              </div>
              <div class="source">
                <div class="original">
                  <ExcelOriginal v-if="anchor" :batch="batch" :image-key="anchor.imageKey" :thumbnail="anchor.src" alt="Excel 商品图" />
                  <span v-else>{{ loading?'读取中…':'暂无可用商品图' }}</span>
                </div>
                <div class="spec">
                  <div class="bar">
                    <strong>Excel 第 {{ current }} 行</strong>
                    <button class="action" v-if="images.length" @click="expand('original')">{{ panel==='original'?'收起原图':'查看原图 · '+images.length+' 张' }}</button>
                  </div>
                  <span>{{ [sheet.dimensions,bookSize(sheet).note,sheet.materialTags,sheet.colorPrimaryName].filter(Boolean).join(' · ')||'未填写规格' }}</span>
                  <span v-if="chosen && !simple">画册商品 · {{ chosen.facts.externalCode||'无型号' }} {{ chosen.facts.productName }}</span>
                </div>
              </div>
              <div v-if="blocked || (!attached?.checked && entry.bookWarnings[current])" class="alert">{{ blocked || entry.bookWarnings[current] }}</div>
              <div v-if="needsReview" class="alert">
                匹配条件已变化，手选图片已保留。请重新确认本款及选图。
                <button class="action" @click="decline(current, choice)">取消选图</button>
              </div>
              <div v-if="match&&!attached" class="bar">
                <n-button size="small" @click="pick(match.candidate)">查看原匹配</n-button>
                <n-button v-if="!entry.locked.has(current)" size="small" @click="remove(current)">解除原匹配</n-button>
              </div>
              <div v-if="visual || attached?.photosOnly" class="progress">
                只补充勾选的图片，型号、尺寸和报价沿用 Excel。取消勾选只影响当前行。
              </div>
              <div v-else-if="recommendation?.series && recommendation.suggestion===choice" class="alert">
                画册仅标注系列号，请按图片、尺寸和材质核对。<button class="action" @click="expand('fields')">核对规格</button>
              </div>
              <div v-else-if="conflict" class="alert">
                <div v-for="k in chosen?.conflicts" :key="k">{{ fields[k] }}待核对 · Excel「{{ sheet[k] }}」 / 画册「{{ chosen?.facts[k] || '未填写' }}」</div>
                确认后保留 Excel 当前值。<button class="action" @click="expand('fields')">核对并修改</button>
              </div>
              <div v-if="sizeInMaterial(sheet.materialTags)" class="alert">材质列疑似填入尺寸，请核实尺寸单位、材质和报价。</div>
              <BookResults
                v-if="draft" :key="current+':'+draft.id" :task="task" :draft="draft" :attached="attached"
                :visual="visual" :suggestion="visual?.asset || suggested?.asset" :alternatives="alternatives" :selected="selected" :needs-review="needsReview" :unavailable="usedElsewhere" :disabled="!valid || !!busy || scanning"
                :loading="comparing||loading" :empty="photoReason" :roles="roles" :browsing="panel==='gallery'" :has-original="!!anchor"
                @change="changePhoto" @browse="expand('gallery')" @crop="expand('photo')"
              />
              <div v-else-if="scanning" class="summary">正在比对已读页面中的商品图片…</div>
              <div v-else class="summary">已读页面没有明确的同款图片，保留 Excel 资料。<n-button size="small" @click="settings=true">补读画册</n-button></div>
              <div v-if="advanced || panel" ref="tools" class="additional">
                <BookGallery
                  v-if="panel==='gallery' && draft" :key="draft.id" :task="task" :draft="draft" :selected="attached?.pictures" :staged="selected"
                  :unavailable="usedElsewhere" :disabled="!valid || !!busy"
                  @use="useSupplement" @remove="selectPicture" @unstage="p=>setPhoto(p,false)" @more="settings=true"
                />
                <nav class="bar" v-if="advanced">
                  <button
                    v-for="(label,k) in {prices:'报价明细',fields:'规格与字段',photo:'选图与裁剪',original:'表格原图',split:'拆款'+(splitRows.length?' ('+splitRows.length+')':''),more:'更多核对'}" :key="k"
                    :aria-expanded="panel===k" @click="expand(k)"
                  >
                    {{ label }} <span>{{ panel===k?'−':'+' }}</span>
                  </button>
                </nav>
                <BookSheetPrices v-if="panel==='prices'" :row="row" :disabled="unavailable" />
                <div v-if="panel==='fields'">
                  <BookFieldReview
                    :current="current" :row="row" :page-no="pageNo" :sheet="sheet" :facts="chosen?.facts"
                    :conflicts="chosen?.conflicts||[]" :same="chosen?.same||[]" :combined="combined" :header="header"
                    :unavailable="!valid" :candidate="choice" @link="linkDepth"
                  />
                  <details v-if="draft">
                    <summary>画册全部规格与颜色 · {{ draft.item.form.variants.length }} 项</summary>
                    <p v-for="v in draft.item.form.variants" :key="v.id">{{ v.name }} · {{ v.size }}{{ v.size?v.unit:'' }} {{ v.material }} {{ v.color }} {{ v.source }}</p>
                  </details>
                </div>

                <div v-if="panel==='original'">
                  <p>排除错图后，本款只在来源中保留这张图片，随时可以恢复。</p>
                  <div class="photos">
                    <div v-for="(img, i) in images" :key="i">
                      <div class="original"><ExcelOriginal :batch="batch" :image-key="img.imageKey" :thumbnail="img.src" alt="表格原图" /></div>
                      <small>原表行 {{ img.row }}</small>
                      <n-button
                        v-if="img.hash"
                        size="tiny"
                        :disabled="unavailable || (!!originalChoice(img.hash) && !evidenceOnly(img.hash))"
                        @click="toggleOriginal(img.hash)"
                      >
                        {{
                          evidenceOnly(img.hash)
                            ? '已排除 · 恢复'
                            : originalChoice(img.hash)
                              ? '已在清单指定用途'
                              : '排除此图'
                        }}
                      </n-button>
                    </div>
                    <span v-if="!images.length">原表未找到图片，可从画册补图</span>
                  </div>
                </div>
                <div v-if="panel==='photo'">
                  <template v-if="draft">
                    <div class="photos" v-if="draft.item.form.pictures.length">
                      <button
                        v-for="p in draft.item.form.pictures" :key="p.id" :class="{used:attached?.pictures[p.id]}"
                        :disabled="!!blocked||usedElsewhere.has(p.id)" @click="selectPicture(p.id)"
                      >
                        <img :src="single.image(p.id)" alt="画册图">
                        {{ usedElsewhere.has(p.id)?'同款已选':attached?.pictures[p.id]?'已选 · 移除':'选用此图' }}
                      </button>
                    </div>
                    <p v-if="draft.item.form.pictures.length">这里选用的图片默认标为场景图，可在下方修改用途和适用行。</p>
                    <template v-if="attached && !unavailable">
                      <div v-for="(decision, id) in attached.pictures" :key="id" class="bar">
                        <img :src="single.image(String(id))" alt="已选" width="58">
                        <n-select
                          style="width: 106px"
                          :value="decision.role"
                          :options="roles"
                          @update:value="(v: string) => role(decision, v)"
                        />
                        <n-select
                          v-if="decision.role !== 'style'"
                          class="grow"
                          v-model:value="decision.targets"
                          multiple
                          :options="targetOptions"
                          @update:value="attached!.checked = false"
                        />
                        <n-checkbox
                          v-if="['style', 'variant'].includes(decision.role)"
                          v-model:checked="decision.primary"
                          @update:checked="attached!.checked = false"
                        >
                          主图
                        </n-checkbox>
                        <n-button text @click="selectPicture(String(id))">移除</n-button>
                      </div>
                    </template>
                    <BookCropPanel :key="draft.id" :initial="suggested?.asset.id" :task="task" :draft="draft" :disabled="!!busy||!!blocked" v-model="pageNo" @crop="saveCrop" />
                  </template>
                  <p v-else>请先在上方选择画册商品。</p>
                </div>
                <div v-if="panel==='split'">
                  <div v-if="draft&&!linked.has(draft.id)" class="bar">
                    <n-button size="small" :disabled="!canSplit" @click="split">拆为独立商品</n-button>
                    <span v-if="!draft.item.verified||draft.item.form.vectorize">请先在画册工作台核实资料并关闭向量任务。</span>
                    <span v-else>只建档，不复制报价。请核实原商品报价归属。</span>
                  </div>
                  <p v-else-if="!splitRows.length">请先用「换一款」选择未关联的画册商品。</p>
                  <div v-if="sourceSplits.length && current && !entry.locked.has(current)" class="bar">
                    <n-checkbox
                      :checked="!entry.specs[current]?.omitQuote && sourceSplits.every(([, m]) => m.originalQuoteVerified)"
                      @update:checked="setQuote"
                    >
                      已核实原行价格只属于原商品，沿用其报价
                    </n-checkbox>
                    <small>拆款时默认停用本行报价。撤回拆款后，可在入库清单重新核价。</small>
                  </div>
                  <div v-for="[key, m] in splitRows" :key="key" class="bar">
                    <n-checkbox v-model:checked="m.checked">
                      确认拆款 #{{ -Number(key) }} · 画册 #{{ pending.find((d) => d.id === m.candidate)?.item.key }}
                      {{ pending.find((d) => d.id === m.candidate)?.item.form.productName }}，仅建档，不复制价格
                    </n-checkbox>
                    <n-button text @click="pick(m.candidate)">查看规格和图片</n-button>
                    <n-button text @click="remove(Number(key))">取消拆款</n-button>
                  </div>
                </div>
                <div v-if="panel==='more'">
                  <div class="bar" v-if="continuation">
                    <n-button text @click="select(continuation.rowIndex)">查看第 {{ continuation.rowIndex }} 行 · {{ continuation.rowHint === 'accessory' ? '附件' : '可能的续行' }}</n-button>
                    <span v-if="excel.skippedRows.has(continuation.rowIndex)">已跳过，未比对</span>
                  </div>
                  <n-button v-if="row?.previousRow" text @click="select(row.previousRow)">返回第 {{ row.previousRow }} 行</n-button>
                  <BookTextComparison
                    v-if="!unavailable && current && textOptions.length"
                    :key="task.task + ':' + current"
                    :row="current" :pdf-revision="task.revision" :baseline="suggestedBook(textOptions)"
                    :options="textOptions" :staged="edited || !!adopted.size" :scanning="scanning" @save="save(false)"
                  />
                  <small v-else-if="!unavailable && candidates.length">暂无可文字对照的候选，可继续人工核对。</small>
                  <a :href="'/products/pdf-entry?task='+encodeURIComponent(task.task)" target="_blank" rel="noopener">前往画册工作台核实资料 ↗</a>
                </div>
              </div>
            </template>
          </div>
        </div>
        <footer class="bar" :inert="!!busy">
          <span class="status" role="status">
            {{ scanning?'正在匹配画册…':notice||(done?'已确认 '+done+' 行':'') }}
            <strong v-if="adopted.size">将采纳 {{ adopted.size }} 行，共 {{ total }} 张图</strong>
            <span v-else-if="!scanning && !done && !notice">未匹配的商品保留 Excel 资料</span>
          </span>
          <n-popconfirm v-if="defaultCount && !scanning" @positive-click="clearDefaults" positive-text="清除" negative-text="取消">
            <template #trigger><n-button text size="small">清除预选</n-button></template>
            清除 {{ defaultCount }} 行自动预选，保留手动选图。
          </n-popconfirm>
          <div class="bar controls">
            <template v-if="!finished && current && row">
              <n-popconfirm v-if="attached && !entry.locked.has(current)" @positive-click="remove(current!)" positive-text="解除" negative-text="取消">
                <template #trigger><n-button text>解除匹配</n-button></template>
                解除此行匹配和选图，已采用的字段值会保留。
              </n-popconfirm>
              <template v-if="valid && !scanning && !attached?.checked && (!selected.length || needsReview) && (!visual || needsReview)">
                <n-button text @click="advance(false)">稍后处理</n-button>
                <n-button @click="confirm">{{ selectedIds.length || selected.length?'确认本款及选图':'仅确认匹配' }}</n-button>
              </template>
            </template>
            <n-button :disabled="entry.busy || scanning" type="primary" @click="save()">保存草稿并返回</n-button>
          </div>
        </footer>
      </template>
    </div>
  </n-modal>
</template>
<style scoped src="./EntryBookReview.css"></style>
