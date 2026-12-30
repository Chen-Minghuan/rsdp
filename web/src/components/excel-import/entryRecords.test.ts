import { describe, expect, it } from 'vitest'
import type { EntryRecord } from '@/types/entryTask'
import { recordRows, recordStates } from './entryRecords'

const names = new Map([['A019', '示例家具厂']])
const completed: EntryRecord = {
  id: 'first', name: '柜体.xlsx', revision: 3, active: false, sheet: 0, first_row: 5,
  factory: 'A019', total: 61, done: 61, remaining: 0
}

describe('录入记录', () => {
  it('状态筛选只展示待处理、执行中和已完成', () => {
    expect(Object.values(recordStates)).toEqual(['待处理', '执行中', '已完成'])
  })

  it('同名不同工作表保持原顺序，传给删除操作的仍是原始记录', () => {
    const next = { ...completed, id: 'second', sheet: 1 }
    const rows = recordRows([completed, next], names, ' 柜体.XLSX ', '')
    expect(rows.map(r => r.record.sheet)).toEqual([0, 1])
    expect(rows[1].record).toBe(next)
    expect(rows[0]).toMatchObject({ state: 'done', excluded: 0, action: '查看结果' })
  })

  it('按工厂名称、编码和批次搜索并叠加状态筛选', () => {
    const records = [completed, { ...completed, id: 'other', collection: 'BATCH-02', done: 50, remaining: 7 }]
    for (const term of ['示例家具', 'a019', 'batch-02']) {
      const rows = recordRows(records, names, term, 'pending')
      expect(rows).toHaveLength(1)
      expect(rows[0]).toMatchObject({ record: records[1], action: '继续处理', excluded: 4 })
    }
    expect(recordRows(records, names, 'BATCH-02', 'done')).toEqual([])
    expect(recordRows(records, new Map(), '示例家具', '')).toEqual([])
  })

  it('有后台任务时优先显示执行中，待处理筛选包含未配置文件并保留配置入口', () => {
    const records = [
      { ...completed, active: true },
      { ...completed, id: 'second', unmapped: true, total: 0, done: 0 }
    ]
    expect(recordRows(records, names, '', 'active')).toMatchObject([{ action: '查看进度' }])
    expect(recordRows(records, names, '', 'pending')).toMatchObject([{ action: '继续配置' }])
    expect(recordRows(records, names, '', 'done')).toEqual([])
  })

  it.each([0, 20, 21])('共 21 款，入库 %i 款、其余排除时归入已完成，保留实际数量', done => {
    const records = [{ ...completed, total: 21, done }]
    expect(recordRows(records, names, '', 'done')).toMatchObject([
      { record: { done, total: 21 }, excluded: 21 - done, action: '查看结果' }
    ])
  })
})
