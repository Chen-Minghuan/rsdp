import { computed, ref, watch, onScopeDispose, type Ref } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { pdf } from '@/api/pdfEntry'
import type { Task, Draft } from '@/types/pdfEntry'
import { applyBookPlans, type PhotoPlan } from '@/utils/bookAdoption'
import { explainPhoto } from '@/utils/bookPhoto'
import { relatedPhotos, type RelatedPhoto } from '@/utils/bookRelated'
import { getBookRowImages } from './rowImages'
import type { useBookQueue } from './useBookQueue'

type Queue = ReturnType<typeof useBookQueue>

/** 预选只在本次核对中暂存。切换商品不触发写入，点保存时再整批应用。 */
export function useBookAdoption(
  task: Ref<Task | undefined>,
  active: Ref<boolean>,
  current: Ref<number | undefined>,
  choice: Ref<string | undefined>,
  queue: Queue,
  batch: string,
  compact: boolean,
) {
  const entry = useEntryTask(),
    excel = useExcelImportStore()
  const proposals = ref(new Map<number, PhotoPlan>())
  const edits = ref(new Map<number, PhotoPlan>())
  const dismissed = ref<Record<number, string>>({})
  const scanning = ref(false)
  let disposed = false
  onScopeDispose(() => {
    disposed = true
  })
  const eligible = computed(() => {
    const accept = new Map<number, Draft>()
    if (compact) return accept
    const byId = new Map(queue.pending.value.map((d) => [d.id, d]))
    for (const r of queue.queue.value) {
      const n = r.value
      if (r.status !== 'exact' || entry.book?.rows[n] || entry.bookWarnings[n] || !queue.groups.value.has(n)) continue
      const id = queue.results.value.get(n)?.suggestion
      const draft = id && byId.get(id)
      if (draft && !draft.joined && draft.state === 'ready' && !draft.item.verified && !draft.item.form.pictures.length)
        accept.set(n, draft)
    }
    return accept
  })
  // 缩略图仅用于本地比对。覆盖原图、显式排除和共图决定不参与自动选图。
  function originalChanged(n: number) {
    const group = queue.groups.value.get(n)
    return (
      !group ||
      group.variants.some(
        (v) =>
          excel.rowImageOverrides[v.rowIndex]?.length || Object.keys(entry.specs[v.rowIndex]?.pictures ?? {}).length,
      )
    )
  }
  async function recommend(t: Task, n: number, d: Draft, signal: AbortSignal) {
    if (originalChanged(n)) return []
    const group = queue.groups.value.get(n)!
    const page = t.book.pages.find((p) => p.number === d.item.pages[0])
    let photos = relatedPhotos(t, d)
    if (page && page.hints.length > 1 && !photos.some((p) => p.auto)) {
      const row = group.imageRowIndex || n
      const key = group.images?.[0]?.imageKey
      const primary = key ? (await getBookRowImages(batch, row)).find((i) => i.imageKey === key) : undefined
      if (primary?.thumbnailBase64 && !signal.aborted) {
        const result = await explainPhoto(t, d, page, primary.thumbnailBase64, signal)
        if (result.suggestion) photos = relatedPhotos(t, d, result.suggestion.asset)
      }
    }
    return photos.filter((p) => p.auto)
  }

  watch(
    () => task.value?.task,
    (id, prev) => {
      if (!id || id === prev) return
      edits.value.clear()
      dismissed.value = { ...task.value?.book.workspace?.declinedPhotos?.[batch] }
    },
    { flush: 'sync', immediate: true },
  )

  watch(
    [active, task],
    async ([visible, t], _, cleanup) => {
      const ctrl = new AbortController()
      cleanup(() => ctrl.abort())
      proposals.value.clear()
      scanning.value = false
      if (!t || !visible || compact) return
      const jobs = [...eligible.value.entries()]
      jobs.sort(([a], [b]) => Number(b === current.value) - Number(a === current.value))
      scanning.value = true
      try {
        for (const [n, d] of jobs) {
          if (ctrl.signal.aborted) return
          if (dismissed.value[n] === d.id || edits.value.has(n)) continue
          try {
            const photos = await recommend(t, n, d, ctrl.signal)
            if (!ctrl.signal.aborted && photos.length) proposals.value.set(n, { candidate: d.id, photos })
          } catch {
            // 读取某行失败时留给逐款核对，其余行照常处理。
          }
        }
      } finally {
        if (!ctrl.signal.aborted) scanning.value = false
      }
    },
    { immediate: true },
  )

  const edited = computed(
    () =>
      !!edits.value.size ||
      JSON.stringify(dismissed.value) !== JSON.stringify(task.value?.book.workspace?.declinedPhotos?.[batch] || {}),
  )
  const plans = computed(() => {
    const accepted = new Map<number, PhotoPlan>()
    const owners = new Map<string, number>()
    for (const [n, p] of [...proposals.value, ...edits.value]) {
      if (edits.value.has(n) ? edits.value.get(n) !== p : eligible.value.get(n)?.id !== p.candidate) continue
      if (dismissed.value[n] === p.candidate) continue
      for (const { asset } of p.photos) {
        const key = asset.hash || asset.id
        owners.set(key, owners.has(key) && owners.get(key) !== n ? -1 : n)
      }
    }
    for (const [n, d] of eligible.value) {
      const p = edits.value.get(n) ?? proposals.value.get(n)
      if (!p || p.candidate !== d.id || dismissed.value[n] === d.id || (!edits.value.has(n) && originalChanged(n)))
        continue
      const photos = edits.value.has(n)
        ? p.photos
        : p.photos.filter(({ asset }) => owners.get(asset.hash || asset.id) === n)
      if (photos.length) accepted.set(n, { ...p, photos })
    }
    return accepted
  })
  const adopted = computed(() => new Map([...plans.value].map(([n, p]) => [n, p.photos.length])))
  // 改动清洗字段后，原先的自动推荐可能不再成立。手选图仍展示，需明确确认后才能采纳。
  const manualChoice = computed(() => edits.value.get(current.value!)?.candidate)
  const selected = computed(() => {
    const p = edits.value.get(current.value!) ?? plans.value.get(current.value!)
    return p?.candidate === choice.value ? (p?.photos ?? []) : []
  })
  const canStage = computed(
    () => !!choice.value && (manualChoice.value ?? eligible.value.get(current.value!)?.id) === choice.value,
  )
  const needsReview = computed(() => !!selected.value.length && !plans.value.has(current.value!))

  function decline(n: number, candidate?: string) {
    const id = candidate ?? plans.value.get(n)?.candidate
    if (!id) return
    dismissed.value[n] = id
    edits.value.delete(n)
  }
  function setPhoto(photo: RelatedPhoto, include: boolean) {
    const n = current.value!
    if (!canStage.value) return
    const photos = selected.value.filter(
      (p) => p.asset.id !== photo.asset.id && (!photo.asset.hash || p.asset.hash !== photo.asset.hash),
    )
    if (include) photos.push(photo)
    if (!photos.length) return decline(n, choice.value)
    delete dismissed.value[n]
    edits.value.set(n, { candidate: choice.value!, photos })
  }
  function clearDefaults() {
    for (const [n, p] of plans.value) if (!edits.value.has(n)) decline(n, p.candidate)
  }
  const defaultCount = computed(() => [...plans.value.keys()].filter((n) => !edits.value.has(n)).length)
  function pendingPlans(onlyRow?: number) {
    if (onlyRow != null) {
      const plan = edits.value.get(onlyRow) ?? plans.value.get(onlyRow)
      if (!plan || plan.candidate !== choice.value) throw Error('当前选图已变化，请重新核对')
      return new Map([[onlyRow, plan]])
    }
    for (const n of edits.value.keys()) {
      if (!plans.value.has(n)) throw Error('第 ' + n + ' 行的匹配条件已变化，请先确认本款及选图，或取消选图')
    }
    return plans.value
  }

  function stillSelected(n: number, plan: PhotoPlan) {
    const other = edits.value.get(n) ?? plans.value.get(n)
    return (
      current.value === n &&
      choice.value === plan.candidate &&
      !queue.unavailable.value &&
      !queue.occupied.value.has(plan.candidate) &&
      !queue.linked.value.has(plan.candidate) &&
      other?.candidate === plan.candidate &&
      other.photos.length === plan.photos.length &&
      other.photos.every((photo, index) => photo === plan.photos[index])
    )
  }

  async function apply(progress: (done: number, total: number) => void, onlyRow?: number) {
    const t = task.value,
      book = entry.book
    if (!book || !t || book.task !== t.task || t.revision !== book.revision) throw Error('画册已变化，请刷新后再保存')
    const pending = pendingPlans(onlyRow)
    if (!pending.size && !edited.value) return
    // 整批保存时 plans 依赖行状态、规格和归属。单行保存时，其他行仍可在后台完成比图。
    const valid = () =>
      !disposed &&
      t === task.value &&
      book === entry.book &&
      t.revision === book.revision &&
      (onlyRow == null
        ? plans.value === pending
        : !book.rows[onlyRow] && stillSelected(onlyRow, pending.get(onlyRow)!))
    const { saved, matches } = await applyBookPlans(t, pending, batch, dismissed.value, pdf, valid, progress)
    if (onlyRow != null) matches[onlyRow].checked = false
    book.revision = saved.revision
    task.value = saved
    Object.assign(book.rows, matches)
    for (const n of pending.keys()) edits.value.delete(n)
  }

  /** 单行关联时先保存当前选图。已有关联保留深度、图片、用途和主图设置。 */
  async function linkCurrent() {
    const n = current.value,
      candidate = choice.value,
      book = entry.book
    if (!book || !n || !candidate || queue.unavailable.value || book.task !== task.value?.task ||
      book.revision !== task.value.revision) throw Error('请重新选择可关联的商品')
    if (!book.rows[n] && selected.value.length) await apply(() => {}, n)
    const match = book.rows[n]
    if (match && match.candidate !== candidate) throw Error('本行已有其他匹配，请重新选择')
    if (!match) book.rows[n] = { candidate, sourceRow: n, checked: false, pictures: {} }
    return book.rows[n]
  }
  return {
    adopted, selected, scanning, canStage, decline, setPhoto, clearDefaults, defaultCount, apply, edited,
    linkCurrent, manualChoice, needsReview,
  }
}
