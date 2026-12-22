import type { Draft, Frame, Hint, Page, Rect, Workspace } from '@/types/pdfEntry'
import { blank, newId, issues } from './singleEntry'

export function candidate(drafts: Draft[], page: number, hint?: Hint): Draft {
  const form = blank()
  form.productName = hint?.name || null
  form.colorPrimaryName = hint?.color || null
  const v = form.variants[0]
  v.name = hint?.color || hint?.name || '默认规格'
  v.source = 'PDF P' + page + (hint?.raw ? ' · ' + hint.raw.slice(0, 240) : '')
  const unit = hint?.unit
  if (unit && hint?.size) {
    v.size = hint.size
    v.unit = ({ 毫米: 'mm', 厘米: 'cm', 米: 'm' } as Record<string, string>)[unit] || unit.toLowerCase()
  }
  const key = 1 + Math.max(0, ...drafts.map((d) => d.item.key))
  return {
    id: '',
    target: null,
    state: 'ready',
    note: null,
    item: { key, model: hint?.model || null, verified: false, pages: [page], form, excluded: null },
  }
}
export function addPage(drafts: Draft[], work: Workspace, p: Page, pages: Page[]) {
  if (p.failure || work.handled.includes(p.number)) return
  work.handled.push(p.number)
  if (
    pages.some(
      (other) =>
        other.number !== p.number &&
        work.handled.includes(other.number) &&
        other.preview?.hash === p.preview.hash &&
        other.text === p.text,
    )
  )
    return
  for (const [index, hint] of p.hints.entries()) {
    const next = candidate(drafts, p.number, hint)
    const v = next.item.form.variants[0]
    const match =
      hint.model &&
      hint.name &&
      drafts.find(
        (d) =>
          !d.target &&
          !d.item.excluded &&
          !d.item.verified &&
          d.item.model === hint.model &&
          d.item.form.productName === hint.name &&
          !d.item.pages.includes(p.number),
      )
    let retained = true
    if (match) {
      const item = match.item
      item.pages.push(p.number)
      retained = !item.form.variants.some(
        (old) =>
          old.size === v.size &&
          old.unit === v.unit &&
          old.name === v.name &&
          (!hint.material || old.source?.includes(hint.material)),
      )
      if (retained) item.form.variants.push(v)
    } else drafts.push(next)
    if (retained) {
      const origins = (work.variantHints ??= {})
      origins[v.id] = { page: p.number, index, raw: hint.raw?.slice(0, 240) || '' }
    }
    if (hint.image != null) {
      const key = (match || next).item.key
      const refs = (work.references ??= {})
      const entries = (refs[key] ??= [])
      entries.push({ page: p.number, image: hint.image })
    }
  }
}
export function mergeDrafts(into: Draft, other: Draft, frames: Frame[]) {
  if (into === other || into.target || other.target || other.item.excluded || into.item.excluded) return
  const a = into.item,
    b = other.item
  a.pages = [...new Set([...a.pages, ...b.pages])]
  a.form.variants.push(...JSON.parse(JSON.stringify(b.form.variants)))
  for (const p of b.form.pictures) {
    if (!a.form.pictures.some((old) => old.id === p.id))
      a.form.pictures.push({ ...p, targets: [...p.targets], primary: p.primary && !!p.targets.length })
  }
  for (const f of frames) if (f.owner === b.key) f.owner = a.key
  a.verified = false
  b.excluded = '已合入 #' + a.key
}
export function splitVariant(drafts: Draft[], from: Draft, index: number) {
  const item = from.item,
    v = item.form.variants[index]
  if (
    from.target ||
    !v ||
    item.form.variants.length < 2 ||
    item.form.variants.some((x) => x.parts.length || x.bundles?.length)
  )
    throw new Error('请先核对组合引用或改用新增商品')
  const next = candidate(drafts, item.pages[0])
  next.item.pages = [...item.pages]
  next.item.form.variants = [v]
  item.form.variants.splice(index, 1)
  item.verified = false
  // 共享图和主图的归属需要人工确认，不复制到新款。
  item.form.pictures = item.form.pictures.filter((p) => {
    if (!p.targets.includes(v.id)) return true
    p.targets = p.targets.filter((id) => id !== v.id)
    return !!p.targets.length
  })
  drafts.push(next)
  return next.item.key
}
export function problems(d: Draft, drafts: Draft[]) {
  const item = d.item,
    result = issues(item.form, false)
  if (!item.verified) {
    const repeated = drafts.some((other) => other !== d && !other.item.excluded && other.item.model === item.model)
    result.unshift({
      id: 'model',
      text: (!item.model ? '型号缺失' : repeated ? '型号重复' : '型号及图文归属') + '，请核实',
    })
  }
  return result
}
export const clamp = (v: number, max = 1) => Math.max(0, Math.min(max, v))
export function adjust(box: Rect, dx: number, dy: number, mode: string): Rect {
  if (mode === 'move') return { ...box, x: clamp(box.x + dx, 1 - box.width), y: clamp(box.y + dy, 1 - box.height) }
  const x = mode.includes('w') ? box.x + box.width : box.x,
    y = mode.includes('n') ? box.y + box.height : box.y
  const endX = clamp((mode.includes('w') ? box.x : box.x + box.width) + dx)
  const endY = clamp((mode.includes('n') ? box.y : box.y + box.height) + dy)
  return { x: Math.min(x, endX), y: Math.min(y, endY), width: Math.abs(x - endX), height: Math.abs(y - endY) }
}
export function frame(page: number, source: string, box: Rect): Frame {
  return { page, source, box, id: newId(), version: 0, label: '手动框选' }
}

export function draftTitle(d: Draft) {
  return (
    '#' +
    d.item.key +
    ' ' +
    (d.item.model || '待核型号') +
    ' · ' +
    (d.item.form.productName || '未命名') +
    (d.target ? ' ✓' : d.item.excluded ? '（取消）' : d.note ? '（失败）' : '')
  )
}
