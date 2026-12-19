import { computed, nextTick, ref, watch } from 'vue'
import { defineStore } from 'pinia'
import { confirmEntry, listEntries, openEntry, previewEntry, saveEntry } from '@/api/entryTask'
import { getExcelAiPreviewData } from '@/api/product'
import { useUserStore } from './user'
import { useExcelImportStore } from './excelImport'
import type { EntryForm, EntryRecord, EntrySpec, EntrySummary, EntryTask } from '@/types/entryTask'
import type { PriceColumnImportMode } from '@/types/product'

export const useEntryTask = defineStore('entryTask', () => {
  const excel = useExcelImportStore()
  const task = ref<EntryTask>()
  const records = ref<EntryRecord[]>([])
  const busy = ref(false)
  const selected = ref<string[]>([])
  const summary = ref<EntrySummary>()
  const specs = ref<Record<number, EntrySpec>>({})
  const missing = computed(() => task.value?.drafts.filter(d => d.state !== 'done' && d.state !== 'excluded') ?? [])
  const done = computed(() => task.value?.drafts.filter(d => d.state === 'done') ?? [])
  const locked = computed(() => new Set(done.value.flatMap(d => d.rows)))
  const eligible = computed(() => missing.value.filter(d => d.state !== 'blocked'))
  const dirty = ref(false)
  const savedAt = ref('')
  let session = 0
  let pending: { token: string; requestId: string } | undefined

  function reset() {
    task.value = undefined
    specs.value = {}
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
    const pictures = rules.flatMap(s => Object.values(s.pictures ?? {}))
    return {
      modules: rules.filter(s => s.kind === 'module').length,
      bundles: rules.filter(s => s.kind === 'bundle').length,
      pictures: pictures.length,
      shared: pictures.filter(p => p.role !== 'style' && p.targets.length > 1).length,
      evidence: pictures.filter(p => p.role !== 'style' && !p.targets.length).length
    }
  })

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
          if (spec.kind !== 'bundle' || !rows.has(part.row) || specs.value[part.row]?.kind !== 'module' ||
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
      revision: task.value?.revision ?? 0, specifications: specs.value,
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

  watch(() => [form().settings, specs.value, excel.rowImageOverrides], () => {
    if (excel.mappingResponse?.entryTask && !busy.value) {
      dirty.value = true
      summary.value = undefined
    }
  }, { deep: true })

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
      excel.priceColumnRoles = Object.fromEntries(saved.prices.map(p => [p.header,
        r.priceColumnSelections?.find(v => v.header === p.header)?.role ?? 'review']))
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
      specs.value = saved.form.specifications ?? {}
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
      const result = await previewEntry(current.id, current.revision, ids)
      if (task.value !== current || JSON.stringify(ids) !== JSON.stringify(selected.value)) return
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
      } finally {
        summary.value = undefined
      }
      selected.value = []
      pending = undefined
    })
  }

  return { task, records, selected, specs, scope, busy, summary, missing, done, locked, eligible, dirty, savedAt,
    resume, preview, confirm, save: () => run(persist), refresh: () => run(loadRecords), reset }
})
