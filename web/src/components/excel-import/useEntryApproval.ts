import { computed, ref, type Ref } from 'vue'
import type { EntryMediaJob } from '@/types/entryTask'

/** 以最新任务 ID 勾选，翻页不改变范围。人工选择后，轮询不会勾回已取消项或换图后的新任务。 */
export function useEntryApproval(jobs: Ref<EntryMediaJob[]>) {
  const filter = ref<'all' | 'recommended' | 'check' | 'failed'>('all')
  const explicit = ref<Set<string>>()
  const groups = computed(() => ({
    all: jobs.value,
    recommended: jobs.value.filter(j => j.mode !== 'smart' && j.canAdopt),
    check: jobs.value.filter(needCheck),
    failed: jobs.value.filter(failed)
  }))
  const visible = computed(() => groups.value[filter.value])
  const eligible = computed(() => visible.value.filter(j => j.mode !== 'smart' && j.canAdopt))
  const chosen = computed(() => explicit.value ?? new Set(groups.value.recommended.filter(j => !j.historical).map(j => j.taskId)))
  const completions = computed(() => jobs.value.flatMap(job =>
    job.mode === 'smart' && job.canComplete && job.suggestionTaskId && job.visionReady && job.current
      && !job.historical && !job.running && !job.autoPending && !job.reviewBlocked
      ? [{ draft: job.draft, taskId: job.suggestionTaskId, complete: true }] : []))
  const selected = computed(() => eligible.value.filter(j => chosen.value.has(j.taskId)))

  function toggle(value: boolean, job?: EntryMediaJob) {
    const next = new Set(chosen.value)
    for (const item of job ? [job] : eligible.value) {
      if (item.mode !== 'smart' && item.canAdopt && value) next.add(item.taskId)
      else next.delete(item.taskId)
    }
    explicit.value = next
  }

  return { filter, groups, visible, eligible, chosen, selected, toggle, completions }
}

export function needCheck(job: EntryMediaJob) {
  if (job.mode === 'smart' || !job.visionReady || job.current === false || job.running || job.autoPending || job.reviewBlocked
    || job.saved || job.canAdopt) return false
  if (job.pendingDimensions) return job.pendingDimensions.length > 0
  return job.reviewReason !== '已有标注' && job.reviewReason !== '已人工修订'
}

export function failed(job: EntryMediaJob) {
  return job.failed ?? (job.status === 'failed' || job.status === 'partial_success')
}
