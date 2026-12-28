<script setup lang="ts">
import { rowNumbers } from '@/utils/entryDisplay'
import EntryDepthReview from './EntryDepthReview.vue'
import PdfPageImages from '@/components/product/PdfPageImages.vue'
import { entryIdentity } from '@/utils/entryIdentity'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { NButton, NSelect, NModal, NAlert, NCheckbox } from 'naive-ui'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { pdf } from '@/api/pdfEntry'
import { listDicts } from '@/api/dict'
import { single } from '@/api/singleEntry'
import { getExcelAiPreviewRowImages } from '@/api/product'
import { addPage, candidate, frame, preferredOriginal, sameBox, sourceOptions } from '@/utils/pdfEntry'
import {
  fields,
  bookIdentity,
  sizeInMaterial,
  compareBook,
  suggestedBook,
  bookTextOptions,
  occupiedByOthers,
  hasBookQuotes,
  fingerprint,
  similarity,
  bookPrices,
  splitKey,
  variantFacts,
  type Facts,
  type Field,
} from '@/utils/entryBook'
import type { Task, Draft, Frame, Workspace, RecordRow } from '@/types/pdfEntry'
import type { EntryPicture } from '@/types/entryTask'
import BookTextComparison from './BookTextComparison.vue'
import PdfSubjectCanvas from '@/components/product/PdfSubjectCanvas.vue'

defineProps<{ compact?: boolean }>()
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
  source = ref(''),
  pageNo = ref(1),
  boxes = ref<Frame[]>([]),
  selected = ref('')
const start = ref(1),
  end = ref(1),
  stop = ref(false),
  unmatched = ref(false)
const images = ref<{ src: string; hash?: string; row: number }[]>([]),
  scores = ref<Record<string, number>>({})
const batch = excel.mappingResponse!.batchId
let disposed = false
onBeforeUnmount(() => {
  disposed = true
  stop.value = true
})
const rows = computed(() =>
  excel.previewData.filter(
    (r) =>
      (!r.systemExcluded || entry.specs[r.rowIndex]?.rowAction === 'restore') &&
      (!entry.locked.has(r.rowIndex) ||
        Object.entries(entry.book?.rows || {}).some(
          ([k, m]) => +k < 0 && !entry.locked.has(+k) && m.sourceRow === r.rowIndex,
        )),
  ),
)
const continuation = computed(() => rows.value.find(r => r.previousRow === current.value))
const row = computed(() => rows.value.find((r) => r.rowIndex === current.value))
const group = computed(() => excel.previewGroups.find((g) => g.variants.some((v) => v.rowIndex === current.value)))
const siblings = computed(
  () => group.value?.variants.filter((v) => !excel.skippedRows.has(v.rowIndex)).map((v) => v.rowIndex) || [],
)
const keys = Object.keys(fields) as Field[]
const header = (key: Field) =>
  Object.keys(excel.confirmedMapping).find((h) => excel.confirmedMapping[h]?.split(',').some(k => k.trim() === key))
const combined = computed(() => {
  const code = header('externalCode')
  return code && code === header('productName') ? code : undefined
})
const combinedValue = computed(() =>
  combined.value && row.value ? excel.getPreviewCellValue(row.value, combined.value) : null,
)
const sharedCell = (key: Field) => !!combined.value && header(key) === combined.value
function field(key: Field) {
  const h = header(key),
    r = row.value
  if (h && r) {
    const edit = excel.previewEdits[r.rowIndex + ':' + h]
    if (edit) return edit.value
    if (r.rawValues[h]) return r.rawValues[h]
  }
  if (key === 'productName') return group.value?.productName
  if (key === 'externalCode') return group.value?.externalCode
}
const sheet = computed<Facts>(() => ({
  ...Object.fromEntries(keys.map((k) => [k, field(k)])),
  ...(combined.value ? bookIdentity(combinedValue.value) : {}),
}))
const rowOptions = computed(() =>
  rows.value.map((r) => {
    const m = entry.book?.rows[r.rowIndex]
    const identity = entryIdentity(excel, r)
    return {
      value: r.rowIndex,
      label:
        (m?.checked ? '✓ ' : m ? '待复核 ' : '') +
        '第 ' +
        r.rowIndex +
        ' 行 · ' +
        [identity.externalCode, entry.specs[r.rowIndex]?.name || identity.productName || r.suggestedName]
          .filter(Boolean)
          .join(' '),
    }
  }),
)
const match = computed(() => (current.value && entry.book?.rows[current.value]) || undefined)
const linked = computed(() => new Set(Object.values(entry.book?.rows || {}).map((m) => m.candidate)))
const pending = computed(() => task.value?.drafts.filter((d) => !d.target && !d.item.excluded) || [])
const unused = computed(() => pending.value.filter((d) => !linked.value.has(d.id)))
const readPages = computed(() => (task.value?.book.pages ?? []).map(p => p.number).sort((a,b) => a-b))
const pages = computed(() => new Map(task.value?.book.pages.map((p) => [p.number, p])))
const dict = ref({ color: new Map<string, string>(), material: new Map<string, string>() })
const page = computed(() => pages.value.get(pageNo.value))
const wholePage = computed(() => !chosen.value?.d.item.model || chosen.value?.manual || !page.value?.text.trim())
const asset = computed(() => page.value?.images.find((a) => a.id === source.value) ||
  (!source.value && !wholePage.value && preferredOriginal(page.value)) || page.value?.preview)
const candidates = computed(() =>
  pending.value
    .map((d) => {
      const item = d.item,
        f = item.form
      const options = variantFacts(item, pages.value, task.value?.book.workspace?.variantHints, dict.value)
        .map((facts) => ({ facts, ...compareBook(sheet.value, facts, scores.value[d.id]) }))
        .sort((a, b) => b.score - a.score)
      const best = options[0] || { facts: {}, ...compareBook(sheet.value, {}) }
      const label =
        '#' +
        item.key +
        ' · ' +
        (item.model || '无型号') +
        ' ' +
        (f.productName || '待核对') +
        ' · P' +
        item.pages.join('/') +
        (best.same.length ? ' · ' + best.same.map((k) => fields[k]).join('/') + '相符' : '') +
        (best.conflicts.length ? ' · ' + best.conflicts.map((k) => fields[k]).join('/') + '差异' : '') +
        (best.similarity != null ? ' · 图似度 ' + best.similarity + '%' : '') +
        (linked.value.has(d.id) ? ' · 已关联' : '')
      return { d, label, value: d.id, ...best }
    })
    .sort((a, b) => b.score - a.score),
)
const options = computed(() =>
  candidates.value
    .filter((o) => !unmatched.value || !linked.value.has(o.value))
    .map((o) => ({ label: o.label, value: o.value })),
)
const chosen = computed(() => candidates.value.find((c) => c.value === choice.value))
const attached = computed(() => (match.value && match.value.candidate === choice.value ? match.value : undefined))
const sourceSplits = computed(() =>
  Object.entries(entry.book?.rows || {}).filter(([k, m]) => +k < 0 && m.sourceRow === current.value),
)
const splitRows = computed(() => sourceSplits.value.filter(([k]) => !entry.locked.has(+k)))
const unavailable = computed(
  () =>
    !row.value ||
    entry.locked.has(row.value.rowIndex) ||
    excel.skippedRows.has(row.value.rowIndex) ||
    !!entry.references[row.value.rowIndex],
)
const isStale = computed(() => task.value && entry.book && task.value.revision !== entry.book.revision)
const currentFrame = computed(() => boxes.value.find((b) => b.id === selected.value))
const quoteConflict = computed(() => chosen.value && hasBookQuotes(chosen.value.d))
const occupied = ref(new Set<string>())
const textOptions = computed(() => bookTextOptions(candidates.value, occupied.value))
const prices = computed(() => {
  const r = row.value
  if (!r) return []
  return bookPrices(
    excel.priceColumnRoles,
    r.rawValues,
    (h) => excel.getPreviewCellValue(r, h),
    !!entry.specs[r.rowIndex]?.omitQuote,
  )
})
// 拆出的字段仅用于排序和提示，不据此代替操作员选择或关联。
// 唯一的纯图片候选可直接打开整页。只给出裁剪画布，不做关联和选图。
const automatic = computed(() => {
  const only = pending.value.length === 1 ? pending.value[0] : undefined
  if (only && !only.item.model && !only.item.form.productName && only.item.pages.length === 1) return only.id
  return combined.value ? undefined : suggestedBook(candidates.value)
})
const roles = ['variant', 'style', 'scene', 'dimension', 'module', 'bundle', 'detail'].map((value, i) => ({
  value,
  label: ['规格图', '整款图', '场景证据', '尺寸证据', '模块图', '组合图', '细节图'][i],
}))
function pick(id?: string) {
  choice.value = id
  pageNo.value = attached.value?.depthPage || chosen.value?.d.item.pages[0] || readPages.value[0] || 1
  source.value = ''
  boxes.value = []
}
watch([pageNo, source, choice], () => {
  boxes.value = []
  selected.value = ''
})
watch(pageNo, () => {
  source.value = ''
})
watch(current, async (n) => {
  images.value = []
  scores.value = {}
  unmatched.value = false
  pick(match.value?.candidate || automatic.value)
  if (!n) return
  try {
    const indexes = new Set([n, group.value?.imageRowIndex].filter((v): v is number => !!v))
    const lists = await Promise.all(
      [...indexes].map(async (i) =>
        (await getExcelAiPreviewRowImages(batch, i)).flatMap((p) =>
          p.thumbnailBase64 ? [{ src: p.thumbnailBase64, hash: p.contentHash, row: i }] : [],
        ),
      ),
    )
    if (n === current.value) images.value = [...new Map(lists.flat().map((p) => [p.hash || p.src, p])).values()]
  } catch {
    if (n === current.value) error.value = '原表缩略图加载失败，可继续核对文字和画册'
  }
})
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
  const last = readPages.value.at(-1)
  end.value = last ?? Math.min(t.book.count, 20)
  start.value = last ?? 1
  while (start.value > 1 && pages.value.has(start.value - 1)) start.value--
  scores.value = {}
  pick(match.value?.candidate || automatic.value)
}
function launch(rowIndex?: number, candidateId?: string) {
  open.value = true
  unmatched.value = false
  current.value = rowIndex ?? current.value ?? rows.value[0]?.rowIndex
  run('载入任务', async () => {
    const [recordsList, colors, materials] = await Promise.all([pdf.list(), listDicts('color'), listDicts('material')])
    records.value = recordsList
    dict.value = {
      color: new Map(colors.map((d) => [d.dictCode, d.dictName])),
      material: new Map(materials.map((d) => [d.dictCode, d.dictName])),
    }
    if (entry.book) {
      show(await pdf.resume(entry.book.task))
      if (candidateId && current.value === rowIndex) pick(candidateId)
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
  scores.value = {}
}
function connect() {
  if (!task.value || disposed) return
  const old = entry.book
  if (!old) {
    entry.vectorize = false
    entry.recognize = false
  } else if (isStale.value) for (const [n, m] of Object.entries(old.rows)) if (!entry.locked.has(+n)) m.checked = false
  entry.book = { task: task.value.task, revision: task.value.revision, rows: old?.rows || {} }
}
function workspace(t: Task): Workspace {
  return t.book.workspace || { page: 1, handled: [], skipped: [], frames: [] }
}
function parse() {
  run('读取页面', async () => {
    const t = await pdf.resume(task.value!.task)
    if (t.revision !== task.value!.revision) throw Error('画册已变化，请刷新')
    const work = workspace(t)
    if (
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
    show(await pdf.save(t, t.drafts, work))
    if (entry.book) connect()
  })
}
function link(split = false) {
  const d = chosen.value?.d,
    n = current.value
  if (!entry.book || !d || !n || unavailable.value) return
  const key = split ? splitKey(entry.book, entry.task, d.id) : n
  if (split) setQuote(false)
  entry.book.rows[key] = { candidate: d.id, sourceRow: n, checked: false, pictures: {} }
  unmatched.value = false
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
  if (entry.book && !entry.locked.has(n)) delete entry.book.rows[n]
}
function edited(key: Field) {
  const h = header(key)
  return !!h && !!excel.previewEdits[current.value + ':' + h]
}
function changeField(key: Field, value?: string) {
  if (!sharedCell(key)) changeCell(header(key), value)
}
function recordDepth(value: number | null) {
  const target = attached.value
  if (!target || unavailable.value || value === target.depthMm) return
  target.depthMm = value ?? undefined
  target.depthPage = value == null ? undefined : pageNo.value
  target.checked = false
}
function changeCell(h: string | undefined, value?: string) {
  if (!h || !current.value || !attached.value || unavailable.value) return
  if (value == null) {
    excel.restorePreviewCell(current.value, h)
  } else excel.updatePreviewEdit(current.value, h, value)
  attached.value.checked = false
}
function adopt(key: Field) {
  const h = header(key),
    v = chosen.value?.facts[key]
  if (h && v && current.value && attached.value) {
    changeField(key, v)
  }
}
function originalChoice(hash?: string) {
  if (!hash) return
  for (const n of new Set([current.value!, ...siblings.value])) {
    const decision = entry.specs[n]?.pictures?.[hash]
    if (decision) return { n, decision }
  }
}
function evidenceOnly(hash?: string) {
  const p = originalChoice(hash)?.decision
  return p && p.role !== 'style' && !p.targets.length
}
function toggleOriginal(hash?: string) {
  const n = current.value
  if (!hash || !n || unavailable.value) return
  const prior = originalChoice(hash)
  if (prior) {
    if (!evidenceOnly(hash)) return
    delete entry.specs[prior.n].pictures![hash]
  } else {
    const spec = (entry.specs[n] ??= { imageRole: 'variant', primary: false, shareWith: [] })
    spec.pictures ??= {}
    spec.pictures[hash] = { role: 'variant', targets: [], primary: false }
  }
  if (match.value) match.value.checked = false
  for (const sibling of siblings.value) {
    const m = entry.book?.rows[sibling]
    if (m) m.checked = false
  }
}
function picture(id: string) {
  if (!attached.value || !current.value) return
  const m = attached.value
  if (m.pictures[id]) delete m.pictures[id]
  else m.pictures[id] = { role: 'scene', targets: [current.value], primary: false }
  m.checked = false
}
function role(pic: EntryPicture, value: string) {
  pic.role = value
  pic.primary = false
  pic.targets = value === 'style' ? [] : [current.value!]
  if (attached.value) attached.value.checked = false
}
function crop() {
  run('保存画册裁剪', async () => {
    const t = task.value!,
      d = chosen.value!.d
    const f = currentFrame.value || frame(pageNo.value, asset.value!.id, { x: 0, y: 0, width: 1, height: 1 })
    const box = { ...f.box }
    const activeFrame = currentFrame.value
    const image = await pdf.crop(t, f)
    if (disposed || t !== task.value || chosen.value?.d !== d || activeFrame !== currentFrame.value ||
      pageNo.value !== f.page || asset.value?.id !== f.source || !sameBox(box, f.box)) {
      throw Error('来源或归属已变化，请重新选择')
    }
    const copy: Draft[] = JSON.parse(JSON.stringify(t.drafts))
    const item = copy.find((x) => x.id === d.id)!.item
    if (item.form.pictures.some((p) => p.id === image.id)) throw Error('此图已在候选中')
    item.form.pictures.push({ id: image.id, role: 'scene', targets: [], primary: false })
    item.verified = false
    const work = JSON.parse(JSON.stringify(workspace(t))) as Workspace
    if (work.frames.some(old => old.owner === item.key && old.hash === image.hash &&
        item.form.pictures.some(p => p.id === old.picture))) throw Error('此候选已有相同内容的图片')
    work.frames.push({
      ...f,
      picture: image.id,
      hash: image.hash,
      version: f.version + 1,
      owner: item.key,
      changed: false,
    })
    const saved = await pdf.save(t, copy, work)
    if (disposed) return
    task.value = saved
    if (entry.book) {
      entry.book.revision = saved.revision
      for (const m of Object.values(entry.book.rows)) if (m.candidate === d.id) m.checked = false
    }
    boxes.value = []
    selected.value = ''
  })
}
function similar() {
  run('比对图片', async () => {
    const anchor = await fingerprint(images.value[0].src)
    const t = task.value!,
      values: Record<string, number> = {}
    for (const d of pending.value) {
      if (stop.value) break
      const p = d.item.form.pictures[0]
      const r = t.book.workspace?.references?.[d.item.key]?.[0]
      const a = (r && pages.value.get(r.page)?.images[r.image]) || pages.value.get(d.item.pages[0])?.thumbnail
      const src = p ? single.image(p.id) : a && pdf.image(t, a.id)
      if (!src) continue
      const score = similarity(anchor, await fingerprint(src))
      if (score != null) values[d.id] = score
    }
    scores.value = values
    if (!match.value) pick(automatic.value)
  })
}
</script>
<template>
  <div v-if="!compact" class="bar intro">
    <strong>Excel + PDF 联合录入</strong>
    <span>{{
      entry.book
        ? '已关联 ' + Object.keys(entry.book.rows).length + ' 项，保存草稿后生效'
        : '可选 · 从同厂画册补图、核对规格或拆款'
    }}</span>
    <n-button size="small" @click="launch()">{{ entry.book ? '继续核对' : '选择画册' }}</n-button>
  </div>
  <n-modal
    v-model:show="open"
    preset="card"
    title="联合核对"
    style="width: min(1350px, 96vw)"
    :mask-closable="false"
    :closable="!busy"
  >
    <div class="bar">
      <strong>报价工厂 {{ excel.defaultFactoryCode }}</strong>
      <span v-if="task">{{ task.book.name }} · {{ task.book.count }} 页</span>
      <a
        :href="task ? '/products/pdf-entry?task=' + encodeURIComponent(task.task) : '/products/pdf-entry'"
        target="_blank"
        rel="noopener"
      >画册工作台 · 拆分、合并与核实资料 ↗</a>
      <span v-if="busy">{{ busy }}</span>
      <n-button v-if="busy" size="small" @click="stop = true">停止后续页面</n-button>
    </div>
    <n-alert v-if="error" type="error">{{ error }}</n-alert>
    <div :inert="!!busy" class="review">
      <div class="bar">
        <template v-if="!entry.book">
          <input aria-label="上传同厂 PDF" type="file" accept=".pdf" @change="upload">
          <n-select
            class="grow"
            filterable
            placeholder="选择本人已保存的画册"
            :options="
              records.map((t) => ({
                label: t.name + ' · ' + t.pages + ' 页 · 已完成 ' + t.done + '/' + t.total,
                value: t.task,
              }))
            "
            :value="task?.task"
            @update:value="(id: string) => run('打开中', async () => show(await pdf.resume(id)))"
          />
          <n-button v-if="task" type="primary" @click="connect">确认同厂并关联</n-button>
        </template>
        <template v-else>
          <n-button size="small" @click="run('刷新', async () => show(await pdf.resume(entry.book!.task)))">
            刷新画册
          </n-button>
          <n-button v-if="isStale" type="warning" @click="connect">更新来源并重新核实</n-button>
          <n-button size="small" @click="disconnect"> 解除待入库关联 </n-button>
          <span>报价仅取自 Excel。关联时默认关闭识别和向量任务。</span>
        </template>
      </div>
      <template v-if="task && !isStale">
        <div class="bar">
          准备解析范围 <input v-model.number="start" aria-label="起始页" type="number" min="1" :max="task.book.count"> 至
          <input v-model.number="end" aria-label="结束页" type="number" min="1" :max="task.book.count">
          <n-button size="small" @click="parse">解析选页并保存画册草稿</n-button>
          {{ readPages.length ? '已读取第 ' + rowNumbers(readPages) + ' 页' : '尚未解析' }} · 未关联 {{ unused.length }} 款
          <span class="warn" v-if="task.book.pages.some((p) => p.failure)">失败页
            {{
              task.book.pages
                .filter((p) => p.failure)
                .map((p) => p.number)
                .join('、')
            }}，可重新解析</span>
        </div>
        <div v-if="entry.book" class="columns">
          <section>
            <h3>工作表 · {{ rows.length }} 行待处理</h3>
            <n-select v-model:value="current" filterable :options="rowOptions" placeholder="选择原表行" />
            <div class="bar" v-if="continuation">
              <n-button text @click="current = continuation.rowIndex">查看第 {{ continuation.rowIndex }} 行 · {{ continuation.rowHint === 'accessory' ? '附件' : '可能的续行' }}</n-button>
              <span v-if="excel.skippedRows.has(continuation.rowIndex)">已跳过，未比对</span>
            </div>
            <n-button v-if="row?.previousRow" text @click="current = row.previousRow">返回第 {{ row.previousRow }} 行</n-button>
            <p v-if="unavailable" class="warn">已完成、排除或复用的行不能新增关联</p>
            <div class="photos">
              <div v-for="(img, i) in images" :key="i">
                <img :src="img.src" alt="表格原图">
                <small>原表行 {{ img.row }}</small>
                <n-button
                  v-if="img.hash"
                  size="tiny"
                  :disabled="unavailable || (!!originalChoice(img.hash) && !evidenceOnly(img.hash))"
                  @click="toggleOriginal(img.hash)"
                >
                  {{
                    evidenceOnly(img.hash)
                      ? '仅留证据 · 恢复'
                      : originalChoice(img.hash)
                        ? '已在清单指定用途'
                        : '错图 · 不入库'
                  }}
                </n-button>
              </div>
              <span v-if="!images.length">原表未找到图片，可从画册补图</span>
            </div>
            <small v-if="images.length">核对原图是否错行或混有多款。排除后本款同一张图仅留在来源中。</small>
            <n-button v-if="images.length && pending.length" size="small" @click="similar">
              用首图在本地比对候选
            </n-button>
            <p v-if="sizeInMaterial(sheet.materialTags)" class="warn">
              材质列疑似填入尺寸，已跳过该值的文字比对。请对照原页核实尺寸单位、材质和报价列，再确认关联。
            </p>
            <BookTextComparison
              v-if="!unavailable && current && textOptions.length"
              :key="task.task + ':' + current"
              :row="current" :pdf-revision="task.revision" :baseline="suggestedBook(textOptions)"
              :options="textOptions"
            />
            <small v-else-if="!unavailable && candidates.length">暂无可文字对照的候选，可继续人工核对。</small>
            <table>
              <thead>
                <tr>
                  <th>字段</th>
                  <th>表格当前值</th>
                  <th>画册候选</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="combined">
                  <td>合并列</td>
                  <td colspan="3">
                    <textarea
                      v-if="attached && !unavailable"
                      class="cell"
                      rows="2"
                      aria-label="型号与品名原格"
                      :value="combinedValue ?? ''"
                      @change="changeCell(combined, ($event.target as HTMLTextAreaElement).value)"
                    />
                    <div v-else class="excerpt">{{ combinedValue || '—' }}</div>
                    <small>型号和品名共用一格，修改时请保留两项。</small>
                    <small v-if="edited('externalCode')">已修改 · 原值 {{ row?.rawValues[combined] || '空' }}
                      <n-button v-if="attached && !unavailable" size="tiny" text @click="changeCell(combined)">恢复</n-button>
                    </small>
                  </td>
                </tr>
                <tr v-for="k in keys" :key="k" :class="{ warn: chosen?.conflicts.includes(k) }">
                  <td>{{ fields[k] }}</td>
                  <td>
                    <input
                      v-if="attached && header(k) && !sharedCell(k) && !unavailable"
                      class="cell"
                      :aria-label="fields[k]"
                      :value="sheet[k] || ''"
                      @change="changeField(k, ($event.target as HTMLInputElement).value)"
                    >
                    <template v-else>{{ sheet[k] || '—' }}</template>
                    <small v-if="edited(k) && !sharedCell(k)">已修改 · 原值 {{ row?.rawValues[header(k)!] || '空' }}
                      <n-button size="tiny" text @click="changeField(k)">恢复</n-button></small>
                  </td>
                  <td>{{ chosen?.facts[k] || '—' }}</td>
                  <td>
                    <n-button
                      v-if="attached && !unavailable && header(k) && !sharedCell(k) && chosen?.facts[k] && !chosen.same.includes(k)"
                      size="tiny"
                      @click="adopt(k)"
                    >
                      采用
                    </n-button>
                  </td>
                </tr>
              </tbody>
            </table>
            <EntryDepthReview
              v-if="current && (chosen || excel.skippedRows.has(current))" :key="current + '-' + choice + '-' + pageNo"
              :sheet="sheet.dimensions" :header="header('dimensions')" :unit="entry.specs[current]?.unit"
              :book="chosen?.facts.dimensions" :page="pageNo" :match="attached"
              :skipped="excel.skippedRows.has(current)" :disabled="unavailable" @record="recordDepth"
            />
            <table v-if="prices.length" class="prices" aria-label="原行报价核对">
              <thead>
                <tr>
                  <th>报价列</th>
                  <th>原表金额</th>
                  <th>当前金额</th>
                  <th>本次用途</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="p in prices" :key="p.header" :class="{ warn: p.original !== p.current }">
                  <td>{{ p.header }}</td>
                  <td>{{ p.original }}</td>
                  <td>
                    <strong>{{ p.current }}</strong>
                  </td>
                  <td>{{ p.state }}</td>
                </tr>
              </tbody>
            </table>
            <p v-else>本行未配置报价列</p>
            <p v-if="current && entry.specs[current]?.omitQuote" class="warn">已停用本行报价</p>
            <p>橙色字段存在差异。采用后写入清洗编辑，取消关联仍保留已采用值。未映射字段请在清洗页核实。</p>
            <div class="bar" v-if="match && !entry.locked.has(current!)">
              <n-button text @click="pick(match.candidate)">查看本行已关联候选</n-button>
              <n-button size="small" @click="remove(current!)">解除本行关联</n-button>
            </div>
            <div v-if="attached && !unavailable" class="decisions">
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
                  :options="siblings.map((n) => ({ label: '行 ' + n, value: n }))"
                  @update:value="attached.checked = false"
                />
                <n-checkbox
                  v-if="['style', 'variant'].includes(decision.role)"
                  v-model:checked="decision.primary"
                  @update:checked="attached.checked = false"
                >
                  主图
                </n-checkbox>
                <n-button text @click="picture(String(id))">移除</n-button>
              </div>
              <p v-if="Object.keys(attached.pictures).length">
                选用图片默认作场景证据。确认主体清晰、无遮挡且颜色相符后，再改为整款图或规格图。
              </p>
              <span v-if="current && !attached.checked && entry.bookWarnings[current]" class="warn">{{ entry.bookWarnings[current] }}</span>
              <n-checkbox v-model:checked="attached.checked">
                已核对型号、差异、报价与图文归属，保留表格当前值
              </n-checkbox>
            </div>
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
          </section>
          <section>
            <div class="bar">
              <strong>画册 · {{ pending.length }} 款</strong>
              <n-checkbox v-model:checked="unmatched" @update:checked="pick()">仅看未关联</n-checkbox>
            </div>
            <n-select
              filterable
              :value="choice"
              :options="options"
              placeholder="按型号、品名或页码搜索候选"
              @update:value="pick"
            />
            <p v-if="!chosen">{{ readPages.length ? '请选择候选商品，核对型号、图片和报价后勾选确认。' : '请先在上方指定页码并解析选页。' }}未关联的候选不会入库。</p>
            <template v-else>
              <n-alert v-if="quoteConflict" type="warning">
                画册含独立报价或组合引用，请先在画册工作台核对并移除冲突，或换用其他候选。不会自动覆盖或平摊表格价格。
              </n-alert>
              <div class="bar">
                <n-button
                  v-if="!match && !quoteConflict"
                  type="primary"
                  size="small"
                  :disabled="unavailable"
                  @click="link()"
                >
                  关联此款
                </n-button>
                <n-button
                  v-if="!linked.has(chosen.value)"
                  size="small"
                  :disabled="unavailable || quoteConflict || !chosen.d.item.verified"
                  @click="link(true)"
                >
                  拆为独立商品
                </n-button>
                <span v-if="!chosen.d.item.verified">拆款前需在画册工作台核实资料</span>
              </div>
              <details>
                <summary>全部规格与颜色 · {{ chosen.d.item.form.variants.length }} 项</summary>
                <p v-for="v in chosen.d.item.form.variants" :key="v.id">
                  {{ v.name }} · {{ v.size }}{{ v.size ? v.unit : '' }} {{ v.material }} {{ v.color }} {{ v.source }}
                </p>
              </details>
              <div class="bar">
                <select v-model="pageNo" aria-label="候选来源页">
                  <option v-for="n in chosen.d.item.pages" :key="n" :value="n">P{{ n }}</option>
                </select>
                <select v-if="page?.preview" :value="asset?.id" aria-label="选择图片" @change="source = ($event.target as HTMLSelectElement).value">
                  <option v-for="o in sourceOptions(page)" :key="o.value" :value="o.value">{{ o.label }}</option>
                </select>
                <n-button v-if="asset" size="small" @click="crop">
                  {{ currentFrame ? '保存选框' : '保存整图' }}到候选
                </n-button>
              </div>
              <PdfPageImages v-if="page?.preview && asset" :task="task" :page="page" :current="asset.id" :disabled="!!busy" @choose="source = $event" />
              <small v-if="wholePage && asset === page?.preview">请在整页上拖动框选单件，再保存选框并核实用途。候选不代表主图已确认。</small>
              <div v-if="asset" class="stage">
                <PdfSubjectCanvas
                  v-model="selected"
                  :asset="asset"
                  :src="pdf.image(task, asset.id)"
                  :page="pageNo"
                  :frames="boxes"
                  :locked="[]"
                  @add="boxes = [$event]"
                />
              </div>
              <p class="excerpt">{{ page?.text.trim() || '本页无文字层，请手工核对' }}</p>
              <div class="photos" v-if="chosen.d.item.form.pictures.length">
                <button
                  v-for="p in chosen.d.item.form.pictures"
                  :key="p.id"
                  :class="{ used: attached?.pictures[p.id] }"
                  :disabled="!attached || unavailable"
                  @click="picture(p.id)"
                >
                  <img :src="single.image(p.id)" alt="画册图">
                  {{ attached?.pictures[p.id] ? '已采用' : '选用' }}
                </button>
              </div>
              <small>拖框保存后点选图片，再指定用途和适用行。场景及尺寸图不能设为主图。</small>
            </template>
          </section>
        </div>
      </template>
      <div class="bar foot">
        <span>关联修改会随 Excel 草稿保存。画册选页与裁剪单独保存。</span><n-button type="primary" @click="open = false">{{ compact ? '返回入库清单' : '返回清洗' }}</n-button>
      </div>
    </div>
  </n-modal>
</template>

<style scoped src="./EntryBookReview.css"></style>
