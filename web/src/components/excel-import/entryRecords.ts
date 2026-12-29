import type { EntryRecord } from '@/types/entryTask'

export const recordStates = {
  unmapped: '待配置',
  pending: '待处理',
  active: '执行中',
  done: '已完成',
  closed: '已结束'
}

function stateOf(record: EntryRecord): keyof typeof recordStates {
  if (record.active) return 'active'
  if (record.unmapped) return 'unmapped'
  if (record.remaining > 0) return 'pending'
  // 被排除的款式不需要继续处理，也不能计作成功入库。
  return record.total > 0 && record.done === record.total ? 'done' : 'closed'
}

export function recordRows(records: EntryRecord[], names: Map<string, string>, keyword: string, state: string) {
  const query = keyword.trim().toLowerCase()
  return records.map(record => ({
    record,
    factoryName: names.get(record.factory),
    state: stateOf(record),
    excluded: Math.max(0, record.total - record.done - record.remaining),
    action: record.unmapped ? '继续配置' : record.active ? '查看进度' : record.remaining ? '继续处理' : '查看结果'
  })).filter(row => {
    if (state && row.state !== state) return false
    const { name, factory, collection } = row.record
    return !query || [name, factory, row.factoryName, collection].some(s => s?.toLowerCase().includes(query))
  })
}
