import { ref } from 'vue'
import { describe, expect, it } from 'vitest'
import type { EntryMediaJob } from '@/types/entryTask'
import { useEntryApproval } from './useEntryApproval'

function job(n: number, overrides: Partial<EntryMediaJob> = {}): EntryMediaJob {
  return {
    draft: String(n), name: '餐桌', taskId: 'task' + n, rspuId: 'product' + n, imageId: 'img' + n,
    code: 'DT-' + n, status: 'done', progress: 100, recognize: true, vectorize: true,
    visionReady: true, canAdopt: true, inferredDimensions: n < 13 ? [] : ['D'], ...overrides
  }
}

describe('主图建议复核', () => {
  it('逐款核对排除在途、旧图、模拟和已处理的建议', () => {
    const rows = ref([{ running: true }, { autoPending: true }, { reviewBlocked: true }, { current: false },
      { reviewReason: '已有标注' }, { reviewReason: '六维部分已填，请人工补齐' }]
      .map((flags, n) => job(n, { canAdopt: false, ...flags })))
    expect(useEntryApproval(rows).groups.value.check.map(j => j.taskId)).toEqual(['task5'])
  })

  it('智能模式不进入人工通过清单，即使全选也不混入', () => {
    const rows = ref([job(1), job(2, { mode: 'smart' }), job(3, { mode: 'manual' })])
    const selection = useEntryApproval(rows)
    expect(selection.selected.value.map(j => j.taskId)).toEqual(['task1', 'task3'])
    selection.toggle(true, rows.value[1])
    expect(selection.selected.value.map(j => j.taskId)).toEqual(['task1', 'task3'])
    expect(selection.groups.value.recommended).toHaveLength(2)
  })

  it('智能批次跳过在途、旧建议和无权限项，六维已齐仍可补场景', () => {
    const row = job(1, { mode: 'smart', automatic: true, canAdopt: false, current: true, canComplete: true,
      suggestionTaskId: 'vision1', automaticDimensions: ['A', 'B', 'C', 'D'],
      pendingDimensions: ['E', 'F'], reviewReason: '六维部分已填，请人工补齐' })
    const rows = ref([row])
    const selection = useEntryApproval(rows)
    expect(selection.selected.value).toHaveLength(0)
    expect(selection.groups.value.check).toHaveLength(0)
    expect(selection.completions.value).toEqual([{ draft: '1', taskId: 'vision1', complete: true }])
    for (const change of [{ running: true }, { autoPending: true }, { reviewBlocked: true }, { historical: true },
      { canComplete: false }, { current: false }, { suggestionTaskId: undefined }, { visionReady: false }]) {
      rows.value = [{ ...row, ...change }]
      expect(selection.completions.value).toHaveLength(0)
    }
    rows.value = [{ ...row, saved: true, pendingDimensions: [], missingFields: ['scene'] }]
    expect(selection.completions.value).toHaveLength(1)
    rows.value = [{ ...row, saved: true, pendingDimensions: [], canComplete: false }]
    expect(selection.completions.value).toHaveLength(0)
    expect(selection.groups.value.check).toHaveLength(0)
  })

  it('人工清空类型仍需核对剩余维度，全部空项受保护时不再催办', () => {
    const rows = ref([
      job(1, { canAdopt: false, pendingDimensions: ['B'], reviewReason: '已人工修订' }),
      job(2, { canAdopt: false, pendingDimensions: [] }),
    ])
    expect(useEntryApproval(rows).groups.value.check.map(j => j.taskId)).toEqual(['task1'])
  })

  it('新任务失败后显示上次有效建议，须重新勾选', () => {
    const rows = ref([job(1)])
    const selection = useEntryApproval(rows)
    rows.value = [job(2, { historical: true, suggestionTaskId: 'task1', status: 'failed' })]
    expect(selection.selected.value).toEqual([])
    selection.toggle(true, rows.value[0])
    expect(selection.selected.value[0].suggestionTaskId).toBe('task1')
  })

  it('向量任务已完成仍展示未解决的视觉失败，不默认勾选历史建议', () => {
    const rows = ref([job(3, { recognize: false, status: 'done', historical: true, suggestionTaskId: 'task1', failed: true })])
    const selection = useEntryApproval(rows)
    expect(selection.groups.value.failed).toHaveLength(1)
    expect(selection.selected.value).toEqual([])
  })

  it('含推测项的完整建议默认跨页选中，排除已有标注、缺项和失败', () => {
    const rows = ref([...Array.from({ length: 41 }, (_, n) => job(n)),
      job(41, { canAdopt: false, reviewReason: '已有标注' }),
      job(42, { canAdopt: false, reviewReason: '缺少有效建议' }),
      job(43, { canAdopt: false, visionReady: false, status: 'failed' }),
      job(44, { canAdopt: false, reviewReason: '已人工修订' })])
    const selection = useEntryApproval(rows)
    expect(selection.selected.value).toHaveLength(41)
    selection.toggle(false, rows.value[29])
    expect(selection.selected.value).toHaveLength(40)
    selection.filter.value = 'check'
    expect(selection.visible.value).toHaveLength(1)
    expect(selection.selected.value).toEqual([])
    selection.filter.value = 'recommended'
    expect(selection.selected.value).toHaveLength(40)
    selection.toggle(false)
    expect(selection.selected.value).toHaveLength(0)
    selection.toggle(true)
    expect(selection.selected.value).toHaveLength(41)
  })

  it('未操作时自动勾选新结果，修改后保留选择且不提交换图后的任务', () => {
    const rows = ref([job(1)])
    const selection = useEntryApproval(rows)
    rows.value.push(job(2), job(3))
    expect(selection.selected.value).toHaveLength(3)
    selection.toggle(false, rows.value[0])
    rows.value = [job(1), job(2, { taskId: 'replacement' }), job(3), job(4)]
    expect(selection.selected.value.map(j => j.taskId)).toEqual(['task3'])
    rows.value[2].canAdopt = false
    expect(selection.selected.value).toHaveLength(0)
  })
})
