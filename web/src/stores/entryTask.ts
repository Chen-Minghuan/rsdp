import { computed, nextTick, ref, watch } from 'vue'
import { defineStore } from 'pinia'
import { confirmEntry, deleteEntry, listEntries, openEntry, previewEntry, saveEntry } from '@/api/entryTask'
import { getExcelAiPreviewData } from '@/api/product'
import { useUserStore } from './user'
import { useExcelImportStore } from './excelImport'
import { useSharedPrices } from './useSharedPrices'
import { entryVariantGroups } from '@/utils/entryVariantGroups'
import type { EntryAdvice, EntryComponent, EntryForm, EntryRecord, EntrySpec, EntrySummary, EntryTask, ReviewMode } from '@/types/entryTask'
import type { PriceColumnImportMode } from '@/types/product'

/** 仅依据结构或来源角色建议，需在确认清单主动采用。 */
export function suggestEntryKind(role?: string, structure?: string) {
  if (role === 'bundle' || /经典(?:模块)?组合|整套/.test(structure ?? '')) return 'bundle'
  if (role === 'module' || /模块\s*\d+/.test(structure ?? '')) return 'module'
  return undefined
}

export const useEntryTask = defineStore('entryTask', () => {
  const excel = useExcelImportStore()
  const task = ref<EntryTask>()
  const records = ref<EntryRecord[]>([])
  const busy = ref(false)
  const reviewMode = ref<ReviewMode>('smart')
  const recognize = ref(true)
  const vectorize = ref(true)
  const selected = ref<string[]>([])
  const summary = ref<EntrySummary>()
  const references = ref<Record<number, EntryComponent>>({})
  const book = ref<EntryForm['book']>()
  const bookWarnings = ref<Record<number, string>>({})
  const specs = ref<Record<number, EntrySpec>>({})
  const missing = computed(() => task.value?.drafts.filter(d => d.state !== 'done' && d.state !== 'excluded') ?? [])
  const done = computed(() => task.value?.drafts.filter(d => d.state === 'done') ?? [])
  const locked = computed(() => new Set(done.value.flatMap(d => d.rows)))
  const previewGroups = computed(() => entryVariantGroups(excel, specs.value, references.value, task.value?.drafts))
  const groupsByRow = computed(() => new Map(previewGroups.value.flatMap(g => g.variants.map(v => [v.rowIndex, g] as const))))
  useSharedPrices(excel, specs, locked)
  const eligible = computed(() => missing.value.filter(d => d.state !== 'blocked'))
  const dirty = ref(false)
  const savedAt = ref('')
  let session = 0
  let pending: { token: string; requestId: string } | undefined

  function reset() {
    task.value = undefined
    specs.value = {}
    book.value = undefined
    bookWarnings.value = {}
    reviewMode.value = 'smart'
    recognize.value = true
    vectorize.value = true
    references.value = {}
    selected.value = []
    summary.value = undefined
    pending = undefined
    savedAt.value = ''
    dirty.value = false
  }

  const user = useUserStore()
  watch(() => user.userInfo?.userId, () => {
    reset()
    session++
    records.value = []
    excel.clearAll()
  }, { flush: 'sync' })
  watch(() => excel.mappingResponse?.batchId, reset, { flush: 'sync' })
  watch(selected, () => {
    pending = undefined
    summary.value = undefined
  }, { deep: true, flush: 'sync' })

  const scope = computed(() => {
    const chosen = new Set(selected.value)
    const rows = eligible.value.filter(d => chosen.has(d.id)).flatMap(d => d.rows)
      .filter(row => !excel.skippedRows.has(row))
    const rules = rows.map(row => specs.value[row]).filter(Boolean)
    const associated = rows.flatMap(n => Object.values(book.value?.rows[n]?.pictures ?? {}))
    const pictures = rules.flatMap(s => Object.values(s.pictures ?? {})).concat(associated)
    return {
      covers: pictures.filter(p => p.primary).length,
      missingModel: rules.filter(s => s.missingModel).length,
      pending: rules.filter(s => s.pendingModel).length,
      omitted: rules.filter(s => s.omitQuote).length,
      modules: rules.filter(s => s.kind === 'module').length,
      bundles: rules.filter(s => s.kind === 'bundle').length,
      pictures: pictures.length,
      bookPictures: associated.length,
      splits: rows.filter(n => n < 0).length,
      shared: pictures.filter(p => p.role !== 'style' && p.targets.length > 1).length,
      evidence: pictures.filter(p => p.role !== 'style' && !p.targets.length).length
    }
  })

  // 画册只影响图片和匹配结果，主图处理始终沿用批次设置。
  function connectBook(taskId: string, revision: number, unchanged?: ReadonlySet<string>) {
    const previous = book.value?.task === taskId ? book.value : undefined
    if (previous && previous.revision !== revision) {
      for (const [row, match] of Object.entries(previous.rows)) {
        if (!locked.value.has(+row) && !unchanged?.has(match.candidate)) match.checked = false
      }
    }
    book.value = { task: taskId, revision, rows: previous?.rows ?? {} }
  }

  function checkSelection() {
    for (const draft of eligible.value.filter(d => selected.value.includes(d.id))) {
      const rows = new Set(draft.rows.filter(row => !excel.skippedRows.has(row)))
      for (const row of rows) {
        const spec = specs.value[row]
        if (!spec) continue
        if (spec.kind && spec.kind !== 'single' && !spec.structure?.trim()) {
          throw new Error('第 ' + row + ' 行请明确模块类型或整套构型')
        }
        for (const part of spec.components ?? []) {
          const valid = part.supply ? part.row === 0 && !!part.version : rows.has(part.row) && specs.value[part.row]?.kind === 'module'
          if (spec.kind !== 'bundle' || !valid ||
            !Number.isInteger(part.quantity) || part.quantity < 1 || part.quantity > 999) {
            throw new Error('第 ' + row + ' 行请核对本款同厂模块与数量')
          }
        }
        for (const picture of Object.values(spec.pictures ?? {})) {
          if (picture.targets.some(n => !rows.has(n))) throw new Error('第 ' + row + ' 行图片指向已排除或其他商品的规格')
        }
      }
    }
  }
  function form(): EntryForm {
    const mapping = Object.fromEntries(Object.entries(excel.confirmedMapping)
      .filter((item): item is [string, string] => !!item[1]))
    const priceColumnSelections = Object.entries(excel.priceColumnRoles)
      .filter((p): p is [string, PriceColumnImportMode] => p[1] !== 'review')
      .map(([header, role]) => ({ header, role }))
    return {
      reviewMode: reviewMode.value, recognize: recognize.value, vectorize: vectorize.value,
      book: book.value,
      revision: task.value?.revision ?? 0, specifications: specs.value, references: references.value,
      settings: {
        batchId: excel.mappingResponse?.batchId ?? '', mapping,
        expectedRevision: excel.currentRevision ?? undefined,
        categoryMode: excel.categoryMode ?? undefined,
        candidateCategoryCodes: excel.candidateCategoryCodes,
        categoryHint: excel.categoryHint ?? undefined,
        rowCategorySelections: excel.rowCategorySelections,
        categoryMapping: Object.fromEntries(Object.entries(excel.confirmedCategoryMapping)
          .filter((p): p is [string, string] => !!p[1])),
        defaultFactoryCode: excel.defaultFactoryCode,
        defaultShippingFrom: excel.defaultShippingFrom,
        defaultMoq: excel.defaultMoq ?? undefined,
        defaultProductLevel: excel.defaultProductLevel ?? undefined,
        defaultMaterialCode: excel.defaultMaterialCode ?? undefined,
        previewEdits: Object.values(excel.previewEdits),
        skipRows: [...excel.skippedRows], priceColumnSelections,
        saveAsTemplate: excel.saveAsTemplate, templateName: excel.templateName
      }
    }
  }

  watch(() => [form().settings, book.value, reviewMode.value, recognize.value, vectorize.value, specs.value, references.value, excel.rowImageOverrides], () => {
    if (excel.mappingResponse?.entryTask && !busy.value) {
      dirty.value = true
      summary.value = undefined
    }
  }, { deep: true })

  // 清洗页也能修改已核对的行，按实际变化撤销核实，保留用户的选图和无关行。
  watch(() => {
    const snapshots = new Map<number, { fields: string; prices: string; images: string }>()
    if (!book.value) return snapshots
    const edits = new Map<number, Record<string, string | null>>()
    for (const e of Object.values(excel.previewEdits)) {
      const row = edits.get(e.rowIndex) ?? {}
      row[e.header] = e.value
      edits.set(e.rowIndex, row)
    }
    const prices = Object.keys(excel.priceColumnRoles).sort()
    const sources = new Map(excel.previewData.map(r => [r.rowIndex, r.rawValues]))
    for (const { sourceRow: row } of Object.values(book.value.rows)) {
      if (snapshots.has(row)) continue
      const values = edits.get(row) ?? {}
      const raw = sources.get(row)
      const spec = specs.value[row]
      const affected = prices.filter(h => !raw || Object.hasOwn(values, h) || raw[h]?.trim())
      snapshots.set(row, {
        fields: JSON.stringify([!!spec?.omitQuote, spec?.unit, Object.entries(excel.confirmedMapping).filter(([, f]) =>
          f?.split(',').some(key => ['externalCode', 'dimensions'].includes(key.trim()))), values]),
        prices: JSON.stringify(affected.map(h => [h, excel.priceColumnRoles[h], Object.hasOwn(values, h), values[h]])),
        images: JSON.stringify([excel.rowImageOverrides[row] ?? [], spec?.imageRole ?? 'variant',
          !!spec?.primary, spec?.shareWith ?? [], spec?.pictures ?? {}])
      })
    }
    return snapshots
  }, (after, before) => {
    if (!book.value || busy.value) return
    for (const [key, match] of Object.entries(book.value.rows)) {
      const prev = before.get(match.sourceRow)
      const next = after.get(match.sourceRow)
      if (!prev || !next || locked.value.has(match.sourceRow)) continue
      if (prev.prices !== next.prices && +key < 0) match.originalQuoteVerified = false
      const reason = prev.prices !== next.prices ? '报价或用途' : prev.images !== next.images ? '图片'
        : prev.fields !== next.fields ? '型号、尺寸或原表字段' : ''
      if (!locked.value.has(+key) && reason && match.checked) {
        bookWarnings.value[+key] = '第 ' + match.sourceRow + ' 行' + reason + '已变，已保留选图，请重新核对'
        match.checked = false
      }
    }
  })

  async function run(action: () => Promise<void>) {
    if (busy.value) return
    const start = session
    busy.value = true
    excel.errorMessage = ''
    try {
      await action()
    } catch (err) {
      if (start === session) excel.errorMessage = err instanceof Error ? err.message : '录入任务操作失败'
    } finally {
      await nextTick()
      busy.value = false
    }
  }

  async function persist() {
    if (!excel.mappingResponse?.entryTask) throw new Error('请先打开录入任务')
    const data = form()
    const before = JSON.stringify(data)
    const saved = await saveEntry(data)
    if (data.settings.batchId !== excel.mappingResponse?.batchId) return
    task.value = saved
    dirty.value = JSON.stringify({ ...form(), revision: data.revision }) !== before
    summary.value = undefined
    savedAt.value = new Date().toLocaleTimeString()
    const valid = new Set(eligible.value.map(d => d.id))
    selected.value = selected.value.filter(id => valid.has(id))
  }

  async function loadRecords() {
    const start = session
    const result = await listEntries()
    if (start === session) records.value = result
  }

  async function removeRecord(record: EntryRecord) {
    if (record.active || busy.value || !records.value.some(r => r === record)) return false
    let removed = false
    await run(async () => {
      const start = session
      if (!await deleteEntry(record.id, record.revision)) throw new Error('删除录入记录失败，请刷新后重试')
      if (start !== session) return
      records.value = records.value.filter(r => r.id !== record.id)
      if (excel.mappingResponse?.batchId === record.id) excel.clearAll()
      removed = true
    })
    return removed
  }

  async function resume(id: string) {
    await run(async () => {
      const start = session
      const saved = await openEntry(id)
      const r = saved.form.settings
      const data = await getExcelAiPreviewData(id, r.mapping)
      if (start !== session) return
      excel.clearAll()
      excel.mappingResponse = { entryTask: true, batchId: id, headers: data.headers,
        priceColumns: saved.prices, suggestedMapping: r.mapping, previewRows: [] }
      excel.confirmedMapping = { ...r.mapping }
      excel.confirmedCategoryMapping = r.categoryMapping ?? {}
      excel.categoryMode = r.categoryMode ?? null
      excel.categoryHint = r.categoryHint ?? null
      excel.candidateCategoryCodes = r.candidateCategoryCodes ?? []
      excel.defaultFactoryCode = r.defaultFactoryCode ?? ''
      excel.defaultMaterialCode = r.defaultMaterialCode ?? null
      excel.defaultProductLevel = r.defaultProductLevel ?? null
      excel.defaultMoq = r.defaultMoq ?? null
      excel.saveAsTemplate = !!r.saveAsTemplate
      excel.templateName = r.templateName ?? ''
      excel.priceColumnRoles = Object.fromEntries(saved.prices.map(({ header }) => {
        const role = r.priceColumnSelections?.find(v => v.header === header)?.role
        if (role) return [header, role === 'factory' || role === 'none' ? role : 'review']
        // 只延续明确选择的旧版出厂价。没有选择记录时仍需人工核实。
        if (!r.priceColumnSelections && r.selectedPriceColumns) {
          return [header, r.selectedPriceColumns.includes(header) ? 'factory' : 'none']
        }
        return [header, 'review']
      }))
      excel.setPreviewLayout(data)
      await nextTick()
      excel.defaultShippingFrom = r.defaultShippingFrom ?? ''
      excel.rowCategorySelections = r.rowCategorySelections ?? {}
      excel.userEditedCategoryRows = new Set(Object.keys(excel.rowCategorySelections).map(Number))
      excel.currentRevision = data.previewRevision ?? null
      excel.categoryRevisionDirty = false
      excel.previewEdits = Object.fromEntries((r.previewEdits ?? []).map(e => [e.rowIndex + ':' + e.header, e]))
      excel.skippedRows = new Set(r.skipRows ?? [])
      excel.rowImageOverrides = Object.fromEntries(data.rows.map(row => [row.rowIndex, row.overrideImageAssetIds ?? []]))
      task.value = saved
      // 保留服务端分组快照，撤回后再选择同一候选仍能找到原拆款编号。
      bookWarnings.value = {}
      book.value = saved.form.book ? structuredClone(saved.form.book) : undefined
      specs.value = saved.form.specifications ?? {}
      reviewMode.value = saved.form.reviewMode === 'smart' ? 'smart' : 'manual'
      recognize.value = !!saved.form.recognize
      vectorize.value = !!saved.form.vectorize
      references.value = saved.form.references ?? {}
      excel.currentStep = 4
      dirty.value = false
    })
  }

  function preview() {
    return run(async () => {
      if (dirty.value) await persist()
      if (!task.value || dirty.value || !selected.value.length) throw new Error('请核对草稿，选择可入库商品')
      checkSelection()
      const current = task.value
      const ids = [...selected.value]
      const before = JSON.stringify(form())
      const result = await previewEntry(current.id, current.revision, ids)
      if (task.value !== current) return
      if (before !== JSON.stringify(form())) {
        dirty.value = true
        pending = undefined
        summary.value = undefined
        throw new Error('草稿已变化，请重新核对入库清单')
      }
      if (JSON.stringify(ids) !== JSON.stringify(selected.value)) return
      // 服务端确认凭据为随机 UUID，同一个摘要沿用同一提交标识。
      pending = { token: result.token, requestId: result.token }
      summary.value = result
    })
  }

  function confirm() {
    return run(async () => {
      const current = task.value
      const request = current?.active ?? pending
      if (!current || !request || (!current.active && (!summary.value || dirty.value))) return
      try {
        const result = await confirmEntry(current.id, request.token, request.requestId)
        if (task.value !== current) return
        task.value = result
      } catch (err) {
        const result = await openEntry(current.id)
        if (task.value !== current) return
        task.value = result
        if (task.value.revision === current.revision || task.value.active) throw err
        if (selected.value.some(id => result.drafts.find(d => d.id === id)?.state !== 'done')) {
          selected.value = []
          pending = undefined
          throw new Error('任务已变化，所选商品未全部完成。请重新核对清单。')
        }
      } finally {
        summary.value = undefined
      }
      selected.value = []
      pending = undefined
    })
  }

  function adopt(items: EntryAdvice[], whole: boolean) {
    const remaining = new Set(missing.value.filter(d => d.rows.length === 1).map(d => d.rows[0]))
    let changed = 0
    for (const item of items) {
      const row = item.row
      const spec = specs.value[row]
      if (!remaining.has(row) || excel.skippedRows.has(row) || item.issue || references.value[row] ||
        !item.parts.length || item.parts.some(part => !part.supply || !part.version || part.issue)) continue
      const parts = item.parts.map(({ quantity, supply, version }) => ({ row: 0, quantity, supply, version }))
      if (item.kind === 'reference') {
        if (parts.length !== 1 || parts[0].quantity !== 1 || spec?.pendingModel || spec?.primary ||
          (spec?.pictures && Object.keys(spec.pictures).length) || (spec?.kind && spec.kind !== 'single')) continue
        references.value[row] = parts[0]
      } else {
        if (spec?.components?.length || spec?.pendingModel || spec?.kind === 'module') continue
        specs.value[row] = { ...(spec ?? { imageRole: 'bundle', primary: false, shareWith: [] }),
          kind: 'bundle', structure: spec?.structure || item.name || '组合', components: parts, omitQuote: !whole }
      }
      changed++
    }
    return changed
  }

  return { task, records, book, bookWarnings, reviewMode, recognize, vectorize, selected, specs, references, adopt, scope, busy, summary, missing, done, locked, eligible, dirty, savedAt,
    previewGroups, groupsByRow, connectBook, removeRecord, resume, preview, confirm, save: () => run(persist), refresh: () => run(loadRecords), reset }
})
