import { computed, nextTick, shallowRef } from 'vue'
import { useEntryTask } from '@/stores/entryTask'
import { useExcelImportStore } from '@/stores/excelImport'
import { reviewGroups, specChange, type ReviewGroup } from '@/utils/entryResolution'

export function useEntryResolution() {
  const entry = useEntryTask()
  const excel = useExcelImportStore()
  const groups = computed(() => entry.task ? reviewGroups(entry.task, excel.skippedRows) : [])
  // 只撤回最近一次建议代填的规格字段。任务刷新、手工改动或正式提交后不能回放旧快照。
  const last = shallowRef<{ task: typeof entry.task; group: ReviewGroup; restore: () => void }>()
  const reversible = computed(() => last.value?.task === entry.task && !entry.dirty && !entry.task?.active
    ? last.value?.group : undefined)

  async function undo() {
    const change = last.value
    if (!change || !reversible.value || entry.busy || entry.summary) return
    last.value = undefined
    change.restore()
    await nextTick()
    if (entry.task !== change.task || entry.busy) return
    await entry.save()
    if (excel.errorMessage || entry.dirty || entry.task?.id !== change.task?.id) return
    return change.group.key
  }

  function canApply(group: ReviewGroup) {
    if (!specChange(group.action) || !group.rows.length || entry.dirty) return false
    const available = new Set(group.drafts.flatMap(d => d.rows))
    return group.rows.every(n => {
      const spec = entry.specs[n]
      if (n <= 0 || !available.has(n) || entry.locked.has(n) || excel.skippedRows.has(n) || entry.references[n]) return false
      if (group.action === 'mm') return !spec?.unit
      if (group.action === 'separate') return !spec?.missingModel && !spec?.pendingModel
      if (group.action === 'missing' || group.action === 'independent') return !spec?.pendingModel && spec?.rowAction !== 'join'
      return true
    })
  }

  /** 同一组只保存一次。校验通过与否使用本次服务器返回的状态，已有勾选继续保留。 */
  async function resolve(group: ReviewGroup, structures: Record<number, string> = {}, manual = false) {
    const task = entry.task
    if (!task || task.active || entry.busy || !groups.value.includes(group) || excel.unconfirmedPriceColumns.length) return
    const prior = group.rows.map(n => [n, entry.specs[n]] as const)
    if (!manual) {
      if (!canApply(group)) return
      if (group.action === 'structure' && !group.rows.every(n => structures[n]?.trim())) return
      for (const n of group.rows) {
        entry.specs[n] = {
          ...(entry.specs[n] ?? { imageRole: 'variant', primary: false, shareWith: [] }),
          ...specChange(group.action, structures[n])
        }
      }
      // 在保存前让画册的报价、尺寸关联校验先处理这次变化。
      await nextTick()
      if (entry.task !== task || entry.busy) return
    }
    const ids = new Set(group.drafts.map(d => d.id))
    await entry.save()
    if (excel.errorMessage || entry.dirty || entry.task?.id !== task.id || entry.task.revision <= task.revision) return
    const ready = entry.task.drafts.filter(d => ids.has(d.id) && d.state === 'ready').map(d => d.id)
    if (ready.length) entry.selected = [...new Set([...entry.selected, ...ready])]
    if (!manual && ready.length === ids.size) {
      last.value = { task: entry.task, group, restore() {
        for (const [n, spec] of prior) {
          if (spec) entry.specs[n] = spec
          else delete entry.specs[n]
        }
      } }
    }
    return { passed: ready.length, remaining: ids.size - ready.length }
  }

  return { groups, resolve, canApply, reversible, undo }
}
