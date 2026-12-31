import { computed, ref, watch, onScopeDispose, type Ref } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { evidenceOnly as isEvidenceOnly, overrideRow, pictureChoice } from './cleanPhotos'
import { getBookRowImages } from './rowImages'
import { pdf } from '@/api/pdfEntry'
import { frame, sameBox } from '@/utils/pdfEntry'
import { explainPhoto } from '@/utils/bookPhoto'
import type { VisualHit } from '@/utils/bookVisualMatch'
import { fullBox, readablePages, type GalleryRole } from '@/utils/bookGallery'
import { prepareBookPicture } from '@/utils/bookAdoption'
import type { Asset, Task, Draft, Workspace, Frame } from '@/types/pdfEntry'
import type { EntryPicture } from '@/types/entryTask'
import type { PreviewDataGroup, PreviewDataRow } from '@/types/product'

export function useBookPictures(
  batch: string,
  task: Ref<Task | undefined>,
  draft: Ref<Draft | undefined>,
  pageNo: Ref<number>,
  current: Ref<number | undefined>,
  group: Ref<PreviewDataGroup | undefined>,
  row: Ref<PreviewDataRow | undefined>,
  siblings: Ref<number[]>,
  unavailable: Ref<boolean>,
  error: Ref<string>,
  active: Ref<boolean>,
  visual?: Ref<VisualHit | undefined>,
  scanning?: Ref<boolean>,
) {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  const images = ref<{ src: string; imageKey: string; hash?: string; row: number }[]>([])
  const match = computed(() => entry.book?.rows[current.value!])
  const attached = computed(() => (match.value?.candidate === draft.value?.id ? match.value : undefined))
  const page = computed(() => task.value?.book.pages.find((p) => p.number === pageNo.value))
  const suggested = ref<Awaited<ReturnType<typeof explainPhoto>>['suggestion']>()
  const photoReason = ref('')
  const alternatives = ref<Asset[]>([])
  const comparing = ref(false)
  const loading = ref(false)
  let disposed = false
  onScopeDispose(() => {
    disposed = true
  })
  const customRow = computed(() => overrideRow(excel.rowImageOverrides, group.value, current.value))
  const custom = computed(() => customRow.value && excel.rowImageOverrides[customRow.value])
  const imageRow = computed(() => customRow.value ?? (group.value?.variantModelPrefix ? current.value : group.value?.imageRowIndex))
  const primaryKeys = computed(() => {
    if (custom.value) return custom.value
    const own = row.value?.images?.filter(i => i.primaryCandidate) ?? []
    const shared = group.value?.variantModelPrefix ? [] : group.value?.images ?? []
    return [...own, ...shared].map(i => i.imageKey)
  })
  watch([current, imageRow, active, custom], async ([n, i, visible], _, cleanup) => {
    let stale = false
    cleanup(() => {
      stale = true
    })
    images.value = []
    loading.value = !!(visible && n)
    if (!n || !visible) return
    try {
      const indexes = new Set(i && custom.value ? [i] : [n, i].filter((v): v is number => !!v))
      const lists = await Promise.all(
        [...indexes].map(async (index) =>
          (await getBookRowImages(batch, index)).flatMap((p) =>
            p.thumbnailBase64 || p.imageKey
              ? [{ src: p.thumbnailBase64 || '', imageKey: p.imageKey, hash: p.contentHash, row: index }]
              : [],
          ),
        ),
      )
      if (!stale) images.value = [...new Map(lists.flat().map((p) => [p.hash || p.imageKey, p])).values()]
    } catch {
      if (!stale) error.value = '原表缩略图加载失败，可继续核对文字和画册'
    } finally {
      if (!stale) loading.value = false
    }
  })
  function originalChoice(hash?: string) {
    return pictureChoice(entry.specs, [current.value!, ...siblings.value], hash)
  }
  function evidenceOnly(hash?: string) {
    return isEvidenceOnly(originalChoice(hash)?.decision)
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

  const anchor = computed(() => {
    const available = images.value.filter((p) => !evidenceOnly(p.hash))
    for (const key of primaryKeys.value) {
      const image = available.find(p => p.imageKey === key)
      if (image) return image
    }
    return undefined
  })
  const selectedIds = computed(() => Object.keys(attached.value?.pictures ?? {}))
  const usedElsewhere = computed(
    () =>
      new Set(
        siblings.value
          .filter((n) => n !== current.value && !(entry.book?.rows[n]?.photosOnly && (visual?.value || attached.value?.photosOnly)))
          .flatMap((n) => Object.keys(entry.book?.rows[n]?.pictures ?? {})),
      ),
  )
  const stored = computed(() => {
    const pictures = draft.value?.item.form.pictures ?? []
    const eligible = pictures.filter((p) =>
      ['style', 'variant'].includes(attached.value?.pictures[p.id]?.role ?? p.role),
    )
    return eligible.find((p) => selectedIds.value.includes(p.id)) ?? (eligible.length === 1 ? eligible[0] : undefined)
  })
  const compare = computed(() => active.value && !visual?.value && !scanning?.value)
  watch([compare, draft, page, anchor, loading, stored], async ([visible, d, p, a, wait, saved], _, cleanup) => {
    const ctrl = new AbortController()
    cleanup(() => ctrl.abort())
    suggested.value = undefined
    alternatives.value = []
    comparing.value = false
    photoReason.value = ''
    if (!visible || !task.value || !d || !p || p.failure || wait || saved) return
    comparing.value = true
    try {
      const result = await explainPhoto(task.value, d, p, a?.src, ctrl.signal)
      if (!ctrl.signal.aborted) {
        suggested.value = result.suggestion
        alternatives.value = result.alternatives ?? []
        photoReason.value = result.reason
      }
    } catch {
      // 图片不可解码时仍可通过原页人工选图。
    } finally {
      if (!ctrl.signal.aborted) comparing.value = false
    }
  })
  const roles = ['variant', 'style', 'scene', 'dimension', 'module', 'bundle', 'detail'].map((value, i) => ({
    value,
    label: ['规格图', '整款图', '场景图', '尺寸证据', '模块图', '组合图', '细节图'][i],
  }))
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

  async function crop(f: Frame, supplement?: GalleryRole) {
    const t = task.value!,
      d = draft.value!,
      n = current.value,
      selectedPage = pageNo.value
    if (!n || unavailable.value) throw Error('请重新核对图片归属')
    if (supplement) {
      const source = readablePages(t).find((p) => p.number === f.page)
      if (
        !source ||
        !sameBox(f.box, fullBox) ||
        (source.preview.id !== f.source && !source.images.some((a) => a.id === f.source))
      )
        throw Error('请从已解析页面选择原图')
    } else if (selectedPage !== f.page || !d.item.pages.includes(f.page)) throw Error('请重新选择来源页')
    const box = { ...f.box }
    const copy: Draft[] = JSON.parse(JSON.stringify(t.drafts))
    const target = copy.find((x) => x.id === d.id)!
    const work = JSON.parse(
      JSON.stringify(t.book.workspace || { page: f.page, handled: [], skipped: [], frames: [] }),
    ) as Workspace
    const { id, added } = await prepareBookPicture(target, work, f, supplement ?? 'scene', n, () => pdf.crop(t, f))
    if (
      disposed ||
      t !== task.value ||
      draft.value !== d ||
      n !== current.value ||
      unavailable.value ||
      pageNo.value !== selectedPage ||
      !sameBox(box, f.box)
    )
      throw Error('来源或归属已变化，请重新选择')
    if (!added) return id
    const saved = await pdf.save(t, copy, work)
    if (disposed || t !== task.value || n !== current.value) throw Error('画册已变化，请重新载入')
    task.value = saved
    if (entry.book) {
      entry.book.revision = saved.revision
      for (const m of Object.values(entry.book.rows)) if (m.candidate === d.id) m.checked = false
    }

    return id
  }
  async function supplementId(number: number, source: string, type: GalleryRole) {
    return crop(frame(number, source, { ...fullBox }), type)
  }
  return {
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
  }
}
