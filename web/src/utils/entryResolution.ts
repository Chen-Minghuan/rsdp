import type { EntryDraft, EntrySpec, EntryTask } from '@/types/entryTask'
import { rowNumbers, unitConflict } from './entryDisplay'

type Action = 'separate' | 'missing' | 'independent' | 'mm' | 'shared' | 'omit' | 'structure'
  | 'clean' | 'book' | 'settings' | 'history' | 'relations' | 'specs' | 'dimensions' | 'price' | 'category'
interface Solution {
  action: Action
  issue: string
  proposal: string
  effect: string
  button: string
  rows: number[]
}
export interface ReviewGroup extends Solution {
  drafts: EntryDraft[]
  key: string
}

// 现有草稿只存服务端的核实说明。只有完整命中已知规则才允许代填，不能截取其中一句放行。
const repeat = /^同一厂号分属多组，原表行 \[(\d+(?:, \d+)+)\]，请比对图片、尺寸和材质，核实厂号$/
function affected(note: string, pattern: RegExp) {
  const lines = note.split(/、(?=第\s*\d+\s*行)/).map(line => pattern.exec(line.trim()))
  return lines.every(Boolean) ? lines.map(m => Number(m![1])) : []
}

function solution(d: EntryDraft, conflict: boolean): Solution {
  const note = d.note ?? ''
  const first = Number(/第\s*(\d+)\s*行/.exec(note)?.[1])
  const source = d.rows.includes(first) ? first : d.rows[0]
  const route = (action: Action, issue: string, proposal: string, button: string): Solution =>
    ({ action, issue, proposal, effect: note, button, rows: [source] })
  // 优先定位服务端指出的原表行。混合提示中不能把同款的正常行标为出错行。
  const inline = (action: 'dimensions' | 'price' | 'category', issue: string, match: RegExp): Solution => {
    const rows = note.split(/、(?=第\s*\d+\s*行)/).filter(s => match.test(s))
      .map(s => Number(/第\s*(\d+)\s*行/.exec(s)?.[1])).filter(n => n > 0 && d.rows.includes(n))
    return { ...route(action, issue, '在上方修改后重新校验', '保存并复核'), rows: rows.length ? [...new Set(rows)] : [source] }
  }
  if (conflict || /本厂型号已存在|核对历史记录|厂号存在待校正商品/.test(note)) {
    return route('history', '已有商品记录', '先核对已有商品。若是重复记录，请在清洗页跳过该款。', '去核对原表')
  }
  if (/画册|拆款后/.test(note)) return route('book', '画册归属待核对', '核对画册图片、规格和报价归属，确认后返回清单。', '核对画册')
  if (note.includes('同一厂号分属多组')) return route('clean', '厂号待核实', '对照原表核实厂号与商品归属。', '去核对原表')
  if (/跨表引用|为套装/.test(note)) return route('relations', '引用或套装待核对', '先录入独立单品，再核对引用的商品和数量。', '核对引用与套装')
  if (/缺产品等级/.test(note)) return route('settings', '缺少产品等级', '为缺少等级的商品选择默认等级，保留原表已有等级。', '设置产品等级')
  if (/待确认品类|同款品类冲突/.test(note)) return inline('category', '品类待确认', /品类/)
  if (/款图位于/.test(note)) return route('clean', '款图来自跳过的行', '在清洗页指定款图用途，保留需要的图片。', '去选择款图')
  if (/同一规格与档位价格不同/.test(note)) return route('specs', '同规格报价不同', '按原表区分材质、结构或报价档位，再重新核验。', '调整规格与档位')
  const units = unitConflict(note)
  if (units.length) return {
    action: 'mm', rows: units, issue: '尺寸单位异常', proposal: '按毫米读取第 ' + rowNumbers(units) + ' 行',
    effect: '按表头厘米换算后尺寸过大。若原表数值已是毫米，直接保留数值。', button: '按毫米复核'
  }
  const missing = affected(note, /^第\s*(\d+)\s*行未提供厂家型号，请确认独立建档或补充型号$/)
  if (missing.length) return {
    action: 'missing', rows: missing, issue: '缺少厂号', proposal: '先独立建档，之后补厂号',
    effect: '保留现有规格和报价。入库后可在「厂号待补或待校正」中补号。', button: '确认无厂号建档'
  }
  if (/^第\s*(\d+)\s*行请确认并入上一款、独立建档或跳过、第\s*\1\s*行未提供厂家型号，请确认独立建档或补充型号$/.test(note)) {
    return { action: 'independent', rows: [first], issue: '可能是上一款的续行', proposal: '如为独立商品，先无厂号建档',
      effect: '若属于上一款，请在清洗页选择「并入上一款」，避免重复建档。', button: '确认是独立商品' }
  }
  const shared = affected(note, /^第\s*(\d+)\s*行存在多种可选尺寸，请确认共价或拆分规格$/)
  if (shared.length) return {
    action: 'shared', rows: shared, issue: '多个尺寸共用一行', proposal: '第 ' + rowNumbers(shared) + ' 行按可选尺寸共价',
    effect: '同一行的各个尺寸沿用该行报价。若不同尺寸价格不同，请先核对原表。', button: '确认尺寸共价'
  }
  const omit = affected(note, /^第\s*(\d+)\s*行(?:所选出厂价列均为空，请补价或明确勾选不采用本行报价|含面积、长度或条件价，请核实整件含税价或暂不采用报价)$/)
  if (omit.length) return {
    action: 'omit', rows: omit, issue: '缺少整件含税价', proposal: '暂不录入第 ' + rowNumbers(omit) + ' 行的报价',
    effect: '这几行只保存商品资料和规格，不生成供应报价。也可以点「编辑本行」补价。', button: '确认不采用这些报价'
  }
  const structures = affected(note, /^第\s*(\d+)\s*行缺少独立规格，请补规格名、结构或已核实的尺寸$/)
  if (structures.length) return {
    action: 'structure', rows: structures, issue: '缺少独立规格', proposal: '补充规格名或结构',
    effect: '请按原表填写，例如「左扶手」或「三人位」。有尺寸时也可点「编辑本行」补齐。', button: '保存规格并复核'
  }
  if (/尺寸|多宽度共用深高/.test(note)) return inline('dimensions', '尺寸待确认', /尺寸|多宽度共用深高/)
  if (/报价|金额|出厂价|核价/.test(note)) return inline('price', '报价待核对', /报价|金额|出厂价|核价/)
  return route('clean', '需要核对原表', '对照原表修改标出的项目，再返回清单复核。', '去核对原表')
}

/** 先在全任务中核对关联，再筛选。只操作本次明确列出的待核款，不把同名或同型号当作关联依据。 */
export function reviewGroups(task: EntryTask, skipped: Set<number>): ReviewGroup[] {
  const conflicts = new Set(task.conflicts?.map(c => c.draft))
  const groups = new Map<string, ReviewGroup>()
  for (const d of task.drafts) {
    if (d.state !== 'blocked' || d.target) continue
    const rows = d.rows.filter(n => n > 0 && !skipped.has(n))
    const peers = repeat.exec(d.note ?? '')?.[1]
    if (peers && rows.length && !conflicts.has(d.id) && peers.split(', ').some(n => d.rows.includes(+n))) {
      const key = 'model-' + peers
      const group = groups.get(key)
      if (group) {
        group.drafts.push(d)
        group.rows.push(...rows)
      } else {
        groups.set(key, { key, drafts: [d], rows, action: 'separate', issue: '厂号重复',
          proposal: '分别建档，厂号待校正', effect: '各款保留自己的图片、规格和报价。原厂号仅作记录，入库后可校正。', button: '确认不同款，通过复核' })
      }
    } else {
      const plan = solution(d, conflicts.has(d.id))
      if (plan.action === 'category' && d.note?.includes('同款品类冲突')) plan.rows = rows
      groups.set(d.id, { key: d.id, drafts: [d], ...plan })
    }
  }
  return [...groups.values()]
}

export function specChange(action: Action, structure?: string): Partial<EntrySpec> | undefined {
  switch (action) {
    case 'separate': return { pendingModel: true, missingModel: false }
    case 'missing': return { missingModel: true, pendingModel: false }
    case 'independent': return { missingModel: true, pendingModel: false, rowAction: 'independent' }
    case 'mm': return { unit: 'mm' }
    case 'shared': return { sharedPrice: true }
    case 'omit': return { omitQuote: true }
    case 'structure': return { structure: structure?.trim() }
  }
}
