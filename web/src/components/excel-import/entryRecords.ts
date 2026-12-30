import type { EntryRecord } from '@/types/entryTask'

export const recordStates = {
  pending: '待处理',
  active: '执行中',
  done: '已完成'
}

function stateOf(record: EntryRecord): keyof typeof recordStates {
  if (record.active) return 'active'
  if (record.unmapped || record.remaining > 0) return 'pending'
  // 已完成表示整批处理完毕，排除款数仍单列，不计入已入库数量。
  return 'done'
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
