import { computed, ref, shallowRef, type Ref } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import {
  bookIdentity,
  compareBook,
  fields,
  hasBookQuotes,
  variantFacts,
  type Facts,
  type Field,
} from '@/utils/entryBook'
import { matchSheet } from '@/utils/bookMatches'
import type { VisualHit } from '@/utils/bookVisualMatch'
import { mappedRowHeader } from '@/utils/excelFields'
import type { Task } from '@/types/pdfEntry'
import type { PreviewDataRow } from '@/types/product'
import { bookThumbnails, type BookThumbnail } from './bookThumbnails'

export type ReviewRow = {
  value: number
  label: string
  status: 'exact' | 'review' | 'none' | 'done' | 'disabled'
  series?: string
  thumbnail?: BookThumbnail
}

/** 沿当前列表向后核对，走到底再看前面的遗漏，暂放的行本轮不再打扰。 */
export function nextBookRow(todo: ReviewRow[], current: number, later: Set<number>) {
  const start = todo.findIndex((r) => r.value === current)
  for (let i = 1; i <= todo.length; i++) {
    const item = todo[(start + i) % todo.length]
    if (item.value !== current && !later.has(item.value)) return item
  }
}

export function useBookQueue(task: Ref<Task | undefined>, current: Ref<number | undefined>) {
  const excel = useExcelImportStore(),
    entry = useEntryTask()
  const occupied = ref(new Set<string>())
  const dict = ref({ color: new Map<string, string>(), material: new Map<string, string>() })
  const scores = ref<Record<string, number>>({})
  const linked = computed(() => new Set(Object.values(entry.book?.rows || {}).map((m) => m.candidate)))
  const pending = computed(() => task.value?.drafts.filter((d) => !d.target && !d.item.excluded) || [])
  const pages = computed(() => new Map(task.value?.book.pages.map((p) => [p.number, p])))
  const groups = computed(() => entry.groupsByRow)
  const group = computed(() => groups.value.get(current.value!))
  const isDisabled = (n: number) => entry.locked.has(n) || excel.skippedRows.has(n) || !!entry.references[n]
  const rows = computed(() => {
    const splitSources = new Set(
      Object.entries(entry.book?.rows ?? {})
        .filter(([k]) => +k < 0 && !entry.locked.has(+k))
        .map(([, m]) => m.sourceRow),
    )
    return excel.previewData.filter(
      (r) =>
        (!r.systemExcluded || entry.specs[r.rowIndex]?.rowAction === 'restore') &&
        (!entry.locked.has(r.rowIndex) || splitSources.has(r.rowIndex)),
    )
  })
  const row = computed(() => rows.value.find((r) => r.rowIndex === current.value))
  const unavailable = computed(() => !row.value || isDisabled(row.value.rowIndex))
  const keys = Object.keys(fields) as Field[]
  const header = (key: Field, r = row.value) => r && mappedRowHeader(excel.confirmedMapping, r, key)
  const combinedFor = (r?: PreviewDataRow) => {
    const h = header('externalCode', r)
    return h && h === header('productName', r) ? h : undefined
  }
  const combined = computed(() => combinedFor(row.value))
  function factsFor(r: PreviewDataRow): Facts {
    const facts: Facts = {}
    const g = groups.value.get(r.rowIndex)
    for (const k of keys) {
      const h = header(k, r)
      const edit = h && excel.previewEdits[r.rowIndex + ':' + h]
      const fallback = k === 'productName' ? g?.productName : k === 'externalCode' ? g?.externalCode : null
      facts[k] = edit ? edit.value : (h && r.rawValues[h]) || fallback
      if (k === 'dimensions' && facts[k]) {
        facts.sizeHeader = h
        facts.sizeUnit = entry.specs[r.rowIndex]?.unit
      }
    }
    const shared = combinedFor(r)
    if (shared) Object.assign(facts, bookIdentity(excel.getPreviewCellValue(r, shared)))
    return facts
  }
  const facts = computed(() => new Map(rows.value.map((r) => [r.rowIndex, factsFor(r)])))
  const sheet = computed(() => facts.value.get(current.value!) ?? {})
  const items = computed(() =>
    pending.value.map((d) => {
      const variants = variantFacts(d.item, pages.value, task.value?.book.workspace?.variantHints, dict.value)
      if (!variants.length) variants.push({ externalCode: d.item.model, productName: d.item.form.productName })
      return {
        id: d.id,
        variants,
        d,
        unavailable:
          !['ready', 'failed'].includes(d.state) ||
          occupied.value.has(d.id) ||
          linked.value.has(d.id) ||
          hasBookQuotes(d),
      }
    }),
  )
  const visuals = shallowRef(new Map<number, VisualHit | null>())
  const results = computed(() => {
    const matches = matchSheet(
      rows.value.map((r) => ({ row: r.rowIndex, facts: facts.value.get(r.rowIndex)!, combined: !!combinedFor(r) })),
      items.value,
    )
    for (const [n, visual] of visuals.value) {
      if (!matches.has(n) || entry.book?.rows[n]) continue
      if (!visual) {
        matches.set(n, { kind: 'review', suggestion: matches.get(n)?.suggestion, reason: '多款图片相似，请核对' })
        continue
      }
      matches.set(n, {
        kind: 'exact',
        suggestion: visual.candidate,
        visual,
        reason: '图片相似度 ' + Math.round(visual.score) + '% · 第 ' + visual.page + ' 页',
      })
    }
    return matches
  })
  const thumbnails = computed(() =>
    bookThumbnails(excel.mappingResponse?.batchId ?? '', rows.value, groups.value, excel.rowImageOverrides, entry.specs),
  )
  const queue = computed<ReviewRow[]>(() => {
    const list: ReviewRow[] = []
    for (const [n, result] of results.value) {
      const m = entry.book?.rows[n]
      const f = facts.value.get(n)!
      const code = f.externalCode?.trim()
      const name = entry.specs[n]?.name?.trim() || f.productName?.trim()
      const withCode = code && name && (name === code || name.endsWith(' ' + code) || name.startsWith(code + ' '))
      const label = withCode ? name : [code, name].filter(Boolean).join(' ') || '第 ' + n + ' 行'
      const status = isDisabled(n) ? 'disabled' : m?.checked ? 'done' : m ? 'review' : result.kind
      list.push({ value: n, label, status, series: result.series, thumbnail: thumbnails.value.get(n) })
    }
    return list
  })
  const todo = computed(() => queue.value.filter((r) => r.status === 'exact' || r.status === 'review'))
  const recommendation = computed(() => results.value.get(current.value!))
  const candidates = computed(() =>
    items.value
      .map(({ d, variants }) => {
        const { item } = d
        const best = variants
          .map((facts) => ({ facts, ...compareBook(sheet.value, facts, scores.value[d.id]) }))
          .sort((a, b) => b.score - a.score)[0]
        const label = [
          [item.model, best.facts.productName].filter(Boolean).join(' ') || '无型号',
          'P' + item.pages.join('/') + ' · #' + item.key,
          best.conflicts.length
            ? best.conflicts.map((k) => fields[k]).join('/') + '不同'
            : best.same.length
              ? best.same.map((k) => fields[k]).join('/') + '相符'
              : '',
          best.similarity != null && '图似度 ' + best.similarity + '%',
          occupied.value.has(d.id) ? '其他工作表已用' : linked.value.has(d.id) && '已关联',
        ]
          .filter(Boolean)
          .join(' · ')
        return { d, value: d.id, label, ...best }
      })
      .sort((a, b) => (b.similarity ?? -1) - (a.similarity ?? -1) || b.score - a.score),
  )
  return {
    occupied,
    dict,
    scores,
    linked,
    pending,
    pages,
    group,
    groups,
    visuals,
    facts,
    results,
    rows,
    row,
    unavailable,
    keys,
    header,
    combined,
    sheet,
    queue,
    todo,
    recommendation,
    candidates,
  }
}
