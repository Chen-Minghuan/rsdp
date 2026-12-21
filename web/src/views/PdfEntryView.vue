<script setup lang="ts">
import { computed, ref, onMounted } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { useEventListener } from '@vueuse/core'
import {
  NButton,
  NCheckbox,
  NCheckboxGroup,
  NInput,
  NSelect,
  NAlert,
  NPopconfirm,
  NProgress,
  NEmpty,
  useMessage,
} from 'naive-ui'
import SingleEditor from '@/components/product/SingleEditor.vue'
import PdfSubjectCanvas from '@/components/product/PdfSubjectCanvas.vue'
import { pdf } from '@/api/pdfEntry'
import type { Draft, Frame, Task, Workspace, Plan, RecordRow, Receipt } from '@/types/pdfEntry'
import { candidate, addPage, mergeDrafts, splitVariant, problems, frame } from '@/utils/pdfEntry'
import { useUserStore } from '@/stores/user'

const message = useMessage(),
  user = useUserStore()
const memoryKey = 'pdf-entry:' + user.userInfo?.userId
const task = ref<Task>(),
  records = ref<RecordRow[]>([]),
  drafts = ref<Draft[]>([])
const fresh = (): Workspace => ({ page: 1, skipped: [], frames: [], handled: [] })
const work = ref(fresh())
const busy = ref(''),
  working = ref(false),
  error = ref(''),
  saved = ref(''),
  step = ref(1),
  progress = ref(0)
const collapsed = ref(false),
  source = ref(''),
  selected = ref(''),
  mergeKey = ref<number>(),
  checked = ref<number[]>([])
const plan = ref<Plan>(),
  receipt = ref<Receipt>(),
  role = ref('style'),
  filter = ref(false)
const input = ref<HTMLInputElement>(),
  range = ref<number[]>([])
const active = computed(() => drafts.value.find((d) => d.item.key === work.value.active))
const current = computed(() => task.value?.book.pages.find((p) => p.number === work.value.page))
const pages = computed(() => Array.from({ length: task.value?.book.count || 0 }, (_, i) => i + 1))
const byPage = computed(() => new Map(task.value?.book.pages.map((p) => [p.number, p])))
const assets = computed(() => (current.value?.preview ? [current.value.preview, ...current.value.images] : []))
const asset = computed(() => assets.value.find((a) => a.id === source.value) || assets.value[0])
const boxes = computed(() =>
  work.value.frames.filter((f) => f.page === work.value.page && f.source === asset.value?.id),
)
const box = computed(() => boxes.value.find((f) => f.id === selected.value))
const done = computed(() => drafts.value.filter((d) => d.target))
const locked = computed(() => done.value.map((d) => d.item.key))
const pending = computed(() => drafts.value.filter((d) => !d.target && !d.item.excluded))
const group = computed(() => pending.value.find((d) => d === active.value))
const problemMap = computed(() => {
  const changed = new Set(work.value.frames.filter(f => f.changed && f.picture).map(f => f.picture))
  return new Map(pending.value.map(d => {
    const list = problems(d,drafts.value)
    if (d.item.form.pictures.some(p => changed.has(p.id))) {
      list.unshift({id: 'crop', text: '选框已调整，请重新裁剪或删框保留旧图'})
    }
    return [d.item.key, list] as const
  }))
})
const visible = computed(() =>
  filter.value ? pending.value.filter((d) => problemMap.value.get(d.item.key)?.length || d.note) : drafts.value,
)
const items = computed(() => drafts.value.map((d) => ({ label: title(d), value: d.item.key })))
const roles = [
  { label: '单品图', value: 'style' },
  { label: '场景图', value: 'scene' },
  { label: '尺寸图', value: 'dimension' },
  { label: '细节图', value: 'detail' },
]
const snapshot = () => JSON.stringify([work.value, drafts.value.map((d) => d.item)])
const dirty = computed(() => !!task.value && saved.value !== snapshot())
const disabled = computed(() => !!busy.value || working.value)
function title(d: Draft) {
  return (
    '#' +
    d.item.key +
    ' ' +
    (d.item.model || '待核型号') +
    ' · ' +
    (d.item.form.productName || '未命名') +
    (d.target ? ' ✓' : d.item.excluded ? '（取消）' : d.note ? '（失败）' : '')
  )
}
async function run(label: string, action: () => Promise<void>) {
  if (disabled.value) return
  busy.value = label
  error.value = ''
  try {
    await action()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '操作失败，请重试'
  } finally {
    busy.value = ''
  }
}
function show(t: Task) {
  task.value = t
  drafts.value = t.drafts
  work.value = t.book.workspace || fresh()
  const parsedBefore = work.value.handled.length
  for (const p of t.book.pages) addPage(drafts.value, work.value, p, t.book.pages)
  if (!active.value) work.value.active = pending.value[0]?.item.key
  source.value = selected.value = ''
  range.value = []
  checked.value = []
  plan.value = undefined
  receipt.value = t.running || undefined
  saved.value = parsedBefore !== work.value.handled.length || !t.book.workspace ? '' : snapshot()
  step.value = t.running ? 4 : t.drafts.length ? 3 : 2
  sessionStorage.setItem(memoryKey, t.task)
}
function resume(id: string) {
  return run('恢复画册', async () => show(await pdf.resume(id)))
}
onMounted(async () => {
  const requested = new URLSearchParams(window.location.search).get('task')
  const id = requested?.match(/^pdf-[0-9a-f-]{36}$/)?.[0] || sessionStorage.getItem(memoryKey)
  if (id) await resume(id)
  if (!task.value)
    await run('读取任务', async () => {
      records.value = await pdf.list()
    })
})
function readInput(e: Event) {
  const el = e.target as HTMLInputElement
  upload(el.files?.[0])
  el.value = ''
}
function editGroup(key: number) {
  choose(key)
  navigate(3)
}
function openPage(n: number) {
  work.value.page = n
  setSource('')
}
function setSource(id: string) {
  source.value = id
  selected.value = ''
}
function upload(file?: File) {
  if (!file) return
  progress.value = 0
  void run('上传及校验', async () => {
    if (!file.name.toLowerCase().endsWith('.pdf') || file.size > 100 * 1024 * 1024)
      throw new Error('请选择 100 MB 以内的 PDF')
    show(await pdf.upload(file, (p) => (progress.value = p)))
  })
}
async function persist() {
  if (!task.value || !dirty.value) return
  const t = await pdf.save(task.value, drafts.value, work.value)
  task.value.revision = t.revision
  for (const d of drafts.value) {
    const stored = t.drafts.find((x) => x.item.key === d.item.key)
    if (stored) {
      d.id = stored.id
      d.note = stored.note
      d.state = stored.state
    }
  }
  saved.value = snapshot()
}
function exit(discard = false) {
  void run('关闭任务', async () => {
    if (discard) await pdf.discard(task.value!)
    else if (!receipt.value) await persist()
    task.value = undefined
    step.value = 1
    sessionStorage.removeItem(memoryKey)
    records.value = await pdf.list()
  })
}
function go(n: number) {
  if (working.value) return
  mergeKey.value = undefined
  work.value.page = n
  source.value = selected.value = ''
  const match = pending.value.find((d) => d.item.pages.includes(n))
  if (match) work.value.active = match.item.key
}
function choose(key: number) {
  if (working.value) return
  document.querySelector('.book .review .scroll')?.scrollTo(0,0)
  work.value.active = key
  mergeKey.value = undefined
  const d = drafts.value.find((x) => x.item.key === key)
  if (d && !d.item.pages.includes(work.value.page)) {
    work.value.page = d.item.pages[0]
    source.value = selected.value = ''
  }
}
function shift(delta: number) {
  const i = drafts.value.findIndex((d) => d === active.value)
  if (drafts.value[i + delta]) choose(drafts.value[i + delta].item.key)
}
function skip() {
  const w = work.value,
    n = w.page
  if (w.skipped.includes(n)) w.skipped = w.skipped.filter((p) => p !== n)
  else {
    w.skipped.push(n)
    if (n < pages.value.length) go(n + 1)
  }
}
let stop = false
function parse(list: number[], retry = false, rotate = false) {
  const todo = list.filter((n) => !work.value.skipped.includes(n))
  if (!todo.length) return message.info('请先选择未跳过的页面')
  stop = false
  void run('准备解析', async () => {
    const t = task.value!
    await persist()
    for (const [i, n] of todo.entries()) {
      if (stop) break
      busy.value = '解析 P' + n + ' · ' + (i + 1) + ' / ' + todo.length
      const old = byPage.value.get(n)
      const p = await pdf.parse(t, n, ((old?.correction || 0) + (rotate ? 90 : 0)) % 360, retry)
      t.revision++
      t.book.pages = t.book.pages.filter((x) => x.number !== n).concat(p)
      addPage(drafts.value, work.value, p, t.book.pages)
      if (i === 0) go(n)
    }
    await persist()
    range.value = []
  })
}
const references = computed(() => {
  const seen = new Set<string>()
  return (work.value.references?.[work.value.active || 0] || []).filter((r) => {
    const a = byPage.value.get(r.page)?.images[r.image]
    if (!a || seen.has(a.hash)) return false
    seen.add(a.hash)
    return true
  })
})
function seeImage(n: number, index: number) {
  work.value.page = n
  setSource(byPage.value.get(n)!.images[index].id)
}
function whole() {
  const a = asset.value!
  const f = frame(work.value.page, a.id, { x: 0, y: 0, width: 1, height: 1 })
  f.label = '整图'
  work.value.frames.push(f)
  selected.value = f.id
}
function detect() {
  const a = asset.value!
  void run('定位主体', async () => {
    const { subjects } = await pdf.detect(task.value!, a.id)
    if (!subjects.length) message.info('未找到匹配主体，可以手动框选')
    for (const s of subjects) {
      if (boxes.value.some((f) => JSON.stringify(f.box) === JSON.stringify(s.box))) continue
      const f = { ...frame(work.value.page, a.id, s.box), ...s }
      work.value.frames.push(f)
      selected.value = f.id
    }
    await persist()
  })
}
function add() {
  const d = candidate(drafts.value, work.value.page)
  drafts.value.push(d)
  choose(d.item.key)
}
function removeBox(f: Frame) {
  work.value.frames = work.value.frames.filter((x) => x !== f)
  selected.value = ''
}
function crop(asNew = false) {
  const f = box.value
  if (!f || (!asNew && !group.value)) return
  void run('裁剪原图', async () => {
    const pic = await pdf.crop(task.value!, f)
    if (asNew) add()
    const item = group.value!.item
    const form = item.form
    if (
      work.value.frames.some(
        (other) =>
          other !== f &&
          other.hash === pic.hash &&
          other.owner === item.key &&
          form.pictures.some((p) => p.id === other.picture),
      )
    )
      throw new Error('当前商品已经有相同图片')
    const old = drafts.value.find((d) => d.item.key === f.owner)?.item
    const index = form.pictures.findIndex((p) => p.id === f.picture)
    if (old && old !== item) {
      old.form.pictures = old.form.pictures.filter((p) => p.id !== f.picture)
      old.verified = false
    }
    if (index >= 0) form.pictures[index] = { ...form.pictures[index], id: pic.id }
    else
      form.pictures.push({
        id: pic.id,
        role: role.value,
        targets: [],
        primary: role.value === 'style' && !form.pictures.length,
      })
    if (!item.pages.includes(f.page)) item.pages.push(f.page)
    if (asNew && f.label !== '手动框选') form.productName = f.label
    f.owner = item.key
    f.picture = pic.id
    f.hash = pic.hash
    f.changed = false
    f.version++
    item.verified = false
    if (Math.min(pic.width, pic.height) < 320) message.warning('图片分辨率偏低，可先建档再补图')
    await persist()
  })
}
function merge() {
  const other = pending.value.find((d) => d.item.key === mergeKey.value)
  if (other && group.value) {
    const refs = work.value.references
    const key = group.value.item.key
    if (refs) refs[key] = [...(refs[key] || []), ...(refs[other.item.key] || [])]
    mergeDrafts(group.value, other, work.value.frames)
  }
  mergeKey.value = undefined
}
function split(i: number) {
  try {
    choose(splitVariant(drafts.value, group.value!, i))
  } catch (e) {
    message.warning((e as Error).message)
  }
}
function review() {
  const list = pending.value.filter((d) => checked.value.includes(d.item.key))
  if (!list.length) return message.info('请勾选需要入库的商品')
  const issue = list.find((d) => problemMap.value.get(d.item.key)?.length)
  if (issue) {
    choose(issue.item.key)
    step.value = 3
    return message.warning('请先处理 #' + issue.item.key + ' 的核对项')
  }
  void run('核对商品和售价', async () => {
    await persist()
    plan.value = await pdf.preview(
      task.value!,
      list.map((d) => d.id),
    )
    receipt.value = undefined
    step.value = 4
  })
}
function confirm() {
  void run('逐款确认', async () => {
    receipt.value ??= { token: plan.value!.token, requestId: plan.value!.token }
    const result = await pdf.confirm(task.value!, receipt.value)
    show(result)
    step.value = 4
  })
}
function locate(id: string) {
  if (id === 'crop') {
    const f = work.value.frames.find(x => x.changed && group.value?.item.form.pictures.some(p => p.id === x.picture))
    if (f) {
      work.value.page = f.page
      source.value = f.source
      selected.value = f.id
      if (!boxes.value.includes(f)) message.warning('请先将页面旋转回原来的方向')
    }
    return
  }
  const el = document.getElementById(id)
  if (el instanceof HTMLDetailsElement) el.open = true
  el?.scrollIntoView({ block: 'center' })
  el?.querySelector('input')?.focus()
}
function navigate(next: number) {
  if (next === 4) {
    step.value = 4
    return
  }
  if (receipt.value) return
  step.value = next
  plan.value = undefined
}
onBeforeRouteLeave(() => !disabled.value && (!dirty.value || window.confirm('有未暂存修改，仍要离开吗？')))
useEventListener(window, 'beforeunload', (e) => {
  if (dirty.value) {
    e.preventDefault()
    e.returnValue = ''
  }
})
useEventListener(window, 'keydown', (e) => {
  if (!task.value || disabled.value || step.value === 4 || e.isComposing) return
  if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 's') {
    e.preventDefault()
    void run('保存草稿', persist)
  }
  if (e.altKey && ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(e.key)) {
    e.preventDefault()
    if (e.key === 'ArrowUp' || e.key === 'ArrowDown') shift(e.key === 'ArrowUp' ? -1 : 1)
    else go(Math.max(1, Math.min(pages.value.length, work.value.page + (e.key === 'ArrowLeft' ? -1 : 1))))
  }
})
</script>
<template>
  <main class="book">
    <header>
      <h2>画册录入</h2>
      <nav>
        <button
          v-for="(label, i) in ['上传画册', '选页与提图', '商品核对', '确认与结果']"
          :key="i"
          :class="{ on: step === i + 1 }"
          :disabled="!task || disabled || !!receipt || !i"
          @click="navigate(i + 1)"
        >
          {{ i + 1 }} · {{ label }}
        </button>
      </nav>
      <span class="spacer" />
      <small v-if="busy">{{ busy }}</small>
      <n-button v-if="busy.startsWith('解析 P')" size="small" @click="stop = true">本页后暂停</n-button>
      <template v-if="task">
        <small v-if="!busy" :class="{ warn: dirty }">{{ dirty ? '有未保存修改' : '已保存 · v' + task.revision }}</small>
        <n-button
          v-if="!receipt"
          size="small"
          :disabled="disabled || !dirty"
          title="Ctrl + S"
          @click="run('保存草稿', persist)"
        >
          暂存
        </n-button>
        <n-button size="small" :disabled="disabled" @click="exit()">{{ receipt ? '退出' : '保存退出' }}</n-button>
      </template>
    </header>
    <n-alert v-if="error" type="error" closable @close="error = ''">
      {{ error }}
      <n-button v-if="task" text @click="resume(task.task)">重新加载已保存版本</n-button>
    </n-alert>
    <section v-if="!task" class="start">
      <input ref="input" hidden type="file" accept=".pdf,application/pdf" @change="readInput">
      <button
        class="drop"
        :disabled="disabled"
        @dragover.prevent
        @drop.prevent="upload($event.dataTransfer?.files[0])"
        @click="input?.click()"
      >
        <strong>选择 PDF 画册，或拖到这里</strong>
        <span>每份不超过 100 MB、100 页。选页后本地解析，确认后才建档。</span>
        <n-progress v-if="busy" type="line" :percentage="progress" />
      </button>
      <h3>我的画册 <small>自上次保存起保留 30 天</small></h3>
      <button v-for="r in records" :key="r.task" class="record" :disabled="disabled" @click="resume(r.task)">
        <b>{{ r.name }}</b><span>{{ r.pages }} 页</span><span>已入库 {{ r.done }} / {{ r.total }}</span><small>{{ new Date(r.saved).toLocaleString() }}</small>打开 →
      </button>
      <n-empty v-if="!records.length && !busy" description="暂无画册任务" />
    </section>
    <template v-else>
      <div class="row sub">
        <b class="filename" :title="task.book.name">{{ task.book.name }}</b>
        <small>已解析 {{ task.book.pages.filter((p) => !p.failure).length }} / {{ task.book.count }} 页 · 跳过
          {{ work.skipped.length }} · 待核 {{ pending.length }} · 已入库 {{ done.length }}</small>
        <span class="spacer" />
        <n-popconfirm v-if="!receipt" @positive-click="exit(true)">
          <template #trigger><n-button text :disabled="disabled">放弃草稿</n-button></template>
          关闭任务并移除画册临时素材？已入库商品保留。
        </n-popconfirm>
        <n-button v-if="step < 4" type="primary" size="small" :disabled="disabled" @click="navigate(step === 2 ? 3 : 4)">
          {{ step === 2 ? '核对商品' : '选择入库' }} →
        </n-button>
      </div>
      <div v-if="step !== 4" class="desk" :class="{ collapsed, clean: step === 3 }" :inert="!!busy">
        <aside :inert="working">
          <n-button text @click="collapsed = !collapsed">{{ collapsed ? '»' : '« 收起页栏' }}</n-button>
          <template v-if="!collapsed">
            <div class="row">
              <n-button
                size="tiny"
                @click="range = range.length ? [] : pages.filter((n) => !work.skipped.includes(n))"
              >
                {{ range.length ? '清空' : '全选' }}
              </n-button>
              <n-button
                size="tiny"
                type="primary"
                :disabled="disabled"
                @click="parse(range.length ? range : pages.filter((n) => !byPage.get(n) || byPage.get(n)?.failure))"
              >
                {{ range.length ? '解析 ' + range.length : '解析剩余' }}
              </n-button>
            </div>
            <n-checkbox-group v-model:value="range" class="rail">
              <div v-for="n in pages" :key="n" class="thumb" :class="{ here: n === work.page }">
                <n-checkbox :value="n" :disabled="work.skipped.includes(n)" />
                <button @click="go(n)">
                  <img
                    v-if="byPage.get(n)?.thumbnail"
                    loading="lazy"
                    :src="pdf.image(task, byPage.get(n)!.thumbnail.id)"
                    :alt="'第' + n + '页'"
                  >
                  <span :class="{ warn: byPage.get(n)?.failure }">P{{ n }} ·
                    {{
                      work.skipped.includes(n)
                        ? '跳过'
                        : byPage.get(n)?.failure
                          ? '失败'
                          : byPage.has(n)
                            ? '已解析'
                            : '待解析'
                    }}</span>
                </button>
              </div>
            </n-checkbox-group>
          </template>
        </aside>
        <section class="preview" :inert="working">
          <div class="row">
            <n-button size="small" :disabled="work.page === 1" title="Alt + ←" @click="go(work.page - 1)">‹</n-button>
            <n-select
              size="small"
              style="width: 95px"
              :value="work.page"
              filterable
              :options="pages.map((n) => ({ label: 'P ' + n, value: n }))"
              @update:value="go"
            />
            <n-button size="small" :disabled="work.page === pages.length" title="Alt + →" @click="go(work.page + 1)">
              ›
            </n-button>
            <n-button size="small" text @click="skip">
              {{
                work.skipped.includes(work.page) ? '恢复' : '跳过'
              }}
            </n-button>
            <span class="spacer" />
            <n-button v-if="current?.preview" size="small" :disabled="disabled" @click="parse([work.page], true, true)">
              旋转 90°
            </n-button>
            <n-button size="small" :disabled="disabled" @click="parse([work.page], true)">
              {{
                current ? '重解析' : '解析本页'
              }}
            </n-button>
          </div>
          <template v-if="asset && current">
            <div class="row">
              <n-select
                :value="asset.id"
                size="small"
                class="fill"
                :options="
                  assets.map((a, i) => ({
                    label: i ? '原图 ' + i + ' · ' + a.width + ' × ' + a.height : '高清页图',
                    value: a.id,
                  }))
                "
                @update:value="setSource"
              />
              <n-button size="small" :disabled="disabled" title="会将当前图发送给视觉模型，可能产生费用" @click="detect">
                千问定位主体
              </n-button>
            </div>
            <small v-if="asset === current.preview && current.sampled?.length" class="warn">
              超大图已安全采样，当前裁剪来源为高清页图
            </small>
            <pdf-subject-canvas
              v-model="selected"
              class="stage"
              :asset="asset"
              :src="pdf.image(task, asset.id)"
              :frames="boxes"
              :locked="locked"
              :page="work.page"
              @add="work.frames.push($event)"
              @select="
                (f) => {
                  if (f.owner) choose(f.owner)
                }
              "
            />
            <div class="row strip">
              <n-button
                v-for="(f, i) in boxes"
                :key="f.id"
                size="tiny"
                :type="f === box ? 'primary' : 'default'"
                @click="selected = f.id"
              >
                {{ i + 1 }} {{ f.label }} {{ f.owner ? '→ #' + f.owner : '' }}{{ f.changed ? ' *' : '' }}
              </n-button>
              <n-button v-if="asset !== current.preview" size="tiny" @click="whole">选整张原图</n-button>
              <small v-if="!boxes.length">在图上拖动框选商品。可分别裁剪多个主体。</small>
            </div>
            <template v-if="box">
              <small v-if="box.reason || box.occlusion">{{ box.category }} {{ box.reason }} · {{ box.occlusion }}
                {{ box.confidence != null ? Math.round(box.confidence * 100) + '%' : '' }}</small>
              <div v-if="!box.owner || !locked.includes(box.owner)" class="row">
                <n-select v-model:value="role" size="small" style="width: 108px" :options="roles" />
                <n-select
                  v-if="pending.length > 1"
                  class="fill"
                  style="min-width: 100px"
                  size="small"
                  :disabled="disabled"
                  :value="group?.item.key"
                  placeholder="选择归属商品"
                  :options="pending.map((d) => ({ label: title(d), value: d.item.key }))"
                  @update:value="work.active = $event"
                />
                <n-button size="small" type="primary" :disabled="!group || disabled" @click="crop()">
                  {{ box.owner === group?.item.key && box.picture ? '重新裁剪' : box.owner ? '移到' : '裁给' }} #{{
                    group?.item.key || '—'
                  }}
                </n-button>
                <n-button size="small" :disabled="disabled" @click="crop(true)">裁为新款</n-button>
                <n-button size="small" text title="已裁图片在商品中单独移除" @click="removeBox(box)">删框</n-button>
              </div>
            </template>
            <details>
              <summary>第 {{ work.page }} 页文字与线索 · {{ current.hints.length }} 条</summary>
              <div class="evidence">
                <p v-for="(h, i) in current.hints" :key="i">
                  {{ h.model }} {{ h.name }} {{ h.size }}{{ h.unit }} {{ h.color }} {{ h.material }}
                  <n-button v-if="h.image != null" text @click="source = current!.images[h.image].id">
                    查看邻近原图 {{ h.image + 1 }}
                  </n-button>
                </p>
                <pre>{{ current.text || '无文字层，按原图核对' }}</pre>
              </div>
            </details>
          </template>
          <div v-else class="empty">
            <n-empty :description="current?.failure || '选择页面开始解析，可跳过封面和目录'" />
            <n-button
              type="primary"
              :disabled="disabled || work.skipped.includes(work.page)"
              @click="parse([work.page], true)"
            >
              {{ current ? '重试本页' : '解析第 ' + work.page + ' 页' }}
            </n-button>
          </div>
        </section>
        <section class="review">
          <div class="row">
            <strong>商品候选 · {{ drafts.length }}</strong><span class="spacer" />
            <n-button size="small" :disabled="disabled || !asset" @click="add">＋ 新增商品</n-button>
          </div>
          <div v-if="drafts.length" class="row">
            <n-button size="small" :disabled="working" title="上一款 Alt + ↑" @click="shift(-1)">‹</n-button>
            <n-select
              class="fill"
              size="small"
              :disabled="working"
              :value="work.active"
              filterable
              :options="items"
              @update:value="choose"
            />
            <n-button size="small" :disabled="working" title="下一款 Alt + ↓" @click="shift(1)">›</n-button>
          </div>
          <div v-if="step === 2" class="list">
            <n-checkbox v-model:checked="filter">仅看需核对</n-checkbox>
            <button v-for="d in visible" :key="d.item.key" :class="{ here: d === active }" @click="choose(d.item.key)">
              <b>{{ title(d) }}</b>
              <small>P{{ d.item.pages.join('、') }} · {{ d.item.form.variants.length }} 规格 ·
                {{ d.item.form.pictures.length }} 图</small>
              <span class="warn">{{ d.note || problemMap.get(d.item.key)?.[0]?.text }}</span>
            </button>
          </div>
          <n-empty v-if="!active" description="解析后生成候选，也可手动新增" />
          <template v-else-if="active.target">
            <router-link :to="'/products/' + active.target">已入库 · 打开商品补录 →</router-link>
          </template>
          <template v-else-if="active.item.excluded">
            {{ active.item.excluded }}
            <n-button v-if="active.item.excluded === '人工取消'" size="small" @click="active.item.excluded = null">
              恢复候选
            </n-button>
          </template>
          <template v-else-if="group">
            <div class="row">
              <n-button v-for="n in group.item.pages" :key="n" text @click="openPage(n)">P{{ n }}</n-button>
              <span class="spacer" />
              <n-button text :disabled="working" @click="group.item.excluded = '人工取消'">取消候选</n-button>
              <n-button v-if="step === 2" size="small" @click="navigate(3)">编辑此款 →</n-button>
            </div>
            <div v-if="references.length" class="row strip">
              <small>邻近原图 · 待核</small>
              <n-button
                v-for="r in references"
                :key="r.page + '-' + r.image"
                size="tiny"
                @click="seeImage(r.page, r.image)"
              >
                P{{ r.page }} · 图 {{ r.image + 1 }}
              </n-button>
            </div>
            <div v-if="step === 3" class="scroll">
              <div class="row" id="model">
                <n-input
                  class="fill"
                  v-model:value="group.item.model"
                  placeholder="厂内型号，可留空"
                  @update:value="group.item.verified = false"
                />
                <n-checkbox v-model:checked="group.item.verified">已核实型号及归属</n-checkbox>
              </div>
              <details :inert="working">
                <summary>合并候选 / 拆出规格</summary>
                <div class="row">
                  <n-select
                    class="fill"
                    v-model:value="mergeKey"
                    placeholder="合入其他候选的规格和图片"
                    :options="pending.filter((d) => d !== group).map((d) => ({ label: title(d), value: d.item.key }))"
                  />
                  <n-popconfirm @positive-click="merge">
                    <template #trigger><n-button :disabled="!mergeKey">合并</n-button></template>保留当前款式信息，追加对方规格及图片，取消对方候选？
                  </n-popconfirm>
                </div>
                <template v-if="group.item.form.variants.length > 1">
                  <n-button v-for="(v, i) in group.item.form.variants" :key="v.id" size="small" @click="split(i)">
                    拆出 {{ i + 1 }} {{ v.name }}
                  </n-button>
                </template>
              </details>
              <div v-if="group.note" class="warn">{{ group.note }}</div>
              <div class="row">
                <button class="issue" v-for="p in problemMap.get(group.item.key)" :key="p.text" @click="locate(p.id)">
                  {{ p.text }}
                </button>
              </div>
              <single-editor
                :embedded-key="group.item.key"
                :embedded="group.item.form"
                :book-images="work.frames.map((f) => f.picture || '')"
                @working="working = $event"
              />
            </div>
          </template>
        </section>
      </div>
      <section v-else class="results" :inert="!!busy">
        <div class="row">
          <h3>{{ plan ? '核对本次清单' : '入库清单' }} · {{ pending.length }} 款待办</h3>
          <span class="spacer" />
          <n-button v-if="receipt" type="primary" @click="confirm">查询并继续原提交</n-button>
          <template v-else-if="plan">
            <n-button @click="plan = undefined">重新选择</n-button>
            <n-button type="primary" @click="confirm">确认入库 {{ plan.lines.length }} 款</n-button>
          </template>
          <template v-else>
            <n-button
              @click="checked = pending.filter((d) => !problemMap.get(d.item.key)?.length).map((d) => d.item.key)"
            >
              选中已核实款
            </n-button>
            <n-button type="primary" :disabled="!checked.length" @click="review">预检 {{ checked.length }} 款</n-button>
          </template>
        </div>
        <n-checkbox-group v-model:value="checked" :disabled="!!plan || !!receipt">
          <div v-for="d in drafts.filter((x) => !x.item.excluded)" :key="d.item.key" class="result">
            <div class="row">
              <n-checkbox v-if="!d.target" :value="d.item.key">{{ title(d) }}</n-checkbox>
              <router-link v-else :to="'/products/' + d.target">{{ title(d) }} · 已入库，查看或补录 →</router-link>
              <small>P{{ d.item.pages.join('、') }} · {{ d.item.form.variants.length }} 规格 ·
                {{ d.item.form.pictures.length }} 图</small>
              <span class="warn">{{ d.note || problemMap.get(d.item.key)?.[0]?.text }}</span>
              <span class="spacer" />
              <n-button v-if="!d.target && !receipt" text @click="editGroup(d.item.key)">返回核对</n-button>
            </div>
            <div v-for="line in plan?.lines.filter((l) => l.id === d.id)" :key="line.id">
              <p>{{ line.sizes.join(' / ') }}</p>
              <template v-for="v in d.item.form.variants" :key="v.id">
                <p v-for="q in v.quotes" :key="q.id">
                  {{ v.name }} · {{ q.factory }} {{ q.configuration }} 含税出厂价 ¥{{ q.price }} → 售价 ¥{{
                    line.salePrices[q.id]
                  }}
                </p>
              </template>
              <small class="warn">{{ line.warnings.join(' · ') }}</small>
            </div>
          </div>
        </n-checkbox-group>
        <n-empty v-if="!drafts.length" description="还没有商品，请先解析或新增" />
      </section>
    </template>
  </main>
</template>
<style scoped>
.book {
  padding: var(--rsdp-page-padding);
  color: var(--rsdp-text);
  max-width: 2100px;
  margin: auto;
}
header,
.row,
nav,
.record {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
h2 {
  font-size: 21px;
  margin: 0 18px 0 0;
}
h3 {
  margin: 20px 0 14px;
}
button {
  cursor: pointer;
  background: none;
  border: none;
  color: inherit;
  font: inherit;
}
button:disabled {
  cursor: default;
}
nav button {
  border-bottom: 2px solid transparent;
  padding: 9px 10px;
  color: var(--rsdp-text-secondary);
}
nav .on {
  color: var(--rsdp-text);
  border-color: currentColor;
  font-weight: 600;
}
.spacer,
.fill {
  flex: 1;
  min-width: 0;
}
.sub {
  margin: 10px 0;
}
.filename {
  max-width: 30vw;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
small,
.drop span {
  color: var(--rsdp-text-secondary);
  font-size: 13px;
}
.warn,
.issue {
  color: var(--rsdp-warning);
  font-size: 13px;
}
.issue {
  padding: 4px 8px;
  border-radius: 4px;
  background: var(--rsdp-warning-bg);
}
.start,
.results {
  max-width: 1100px;
  margin: 28px auto;
}
.drop,
.empty {
  display: flex;
  flex-direction: column;
  gap: 16px;
  align-items: center;
  justify-content: center;
}
.empty {
  flex: 1;
}
.drop {
  width: 100%;
  background: var(--rsdp-card-bg);
  padding: 64px 24px;
  border: 1px dashed var(--rsdp-text-secondary);
  border-radius: 12px;
}
.drop strong {
  font-size: 19px;
}
.record,
.result {
  border-bottom: 1px solid var(--rsdp-border);
  padding: 15px 12px;
  width: 100%;
  background: var(--rsdp-card-bg);
}
.record b {
  flex: 1;
  text-align: left;
}
.record:hover,
.list button:hover,
.thumb:hover,
.drop:hover {
  background: var(--rsdp-primary-suppl);
}
.desk {
  display: grid;
  grid-template-columns: 146px minmax(0, 1fr) minmax(335px, 29%);
  height: calc(100dvh - 210px);
  min-height: 540px;
  background: var(--rsdp-card-bg);
  border: 1px solid var(--rsdp-border);
  border-radius: 10px;
  overflow: hidden;
}
.desk.clean {
  grid-template-columns: 146px minmax(0, 1fr) minmax(410px, 46%);
}
.desk.collapsed {
  grid-template-columns: 38px minmax(0, 1fr) minmax(350px, 32%);
}
.desk.clean.collapsed {
  grid-template-columns: 38px minmax(0, 1fr) minmax(410px, 48%);
}
aside,
.preview,
.review {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  gap: 10px;
  padding: 14px;
  overflow: auto;
}
aside {
  padding: 12px 7px;
  border-right: 1px solid var(--rsdp-border);
  align-items: center;
}
.review {
  border-left: 1px solid var(--rsdp-border);
}
.rail,
.list,
.scroll {
  width: 100%;
  overflow: auto;
  min-height: 0;
  flex: 1;
  overscroll-behavior: contain;
}
.rail {
  display: block;
}
.thumb {
  display: flex;
  align-items: center;
  gap: 4px;
  border: 1px solid transparent;
  padding: 5px;
  border-radius: 6px;
}
.thumb button {
  flex: 1;
  font-size: 12px;
  padding: 4px 0;
}
.thumb img {
  display: block;
  max-height: 100px;
  width: 100%;
  object-fit: contain;
  margin-bottom: 4px;
}
.here,
.list .here {
  background: var(--rsdp-success-bg);
  border-color: var(--rsdp-success);
}
.list button {
  display: grid;
  gap: 4px;
  text-align: left;
  padding: 12px;
  width: 100%;
  overflow-wrap: anywhere;
  border-bottom: 1px solid var(--rsdp-border);
}
.stage {
  flex: 1;
}
.strip {
  max-height: 78px;
  overflow: auto;
}
details {
  margin: 4px 0 8px;
}
summary {
  cursor: pointer;
  color: var(--rsdp-text-secondary);
  padding: 4px 0;
}
.evidence {
  max-height: 155px;
  overflow: auto;
}
pre {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font: inherit;
}
@media (max-width: 1100px) {
  .desk,
  .desk.clean {
    grid-template-columns: 118px minmax(0, 1fr) minmax(345px, 45%);
  }
}
@media (max-width: 900px) {
  .desk,
  .desk.clean,
  .desk.collapsed,
  .desk.clean.collapsed {
    display: flex;
    flex-direction: column;
    height: auto;
  }
  aside {
    align-items: flex-start;
  }
  .rail {
    display: flex;
    max-height: 110px;
  }
  .thumb {
    min-width: 90px;
  }
  .thumb img {
    height: 48px;
  }
  .preview {
    height: 75vh;
    min-height: 500px;
  }
  .review {
    border-top: 1px solid var(--rsdp-border);
  }
  .list {
    max-height: 280px;
  }
}
</style>
