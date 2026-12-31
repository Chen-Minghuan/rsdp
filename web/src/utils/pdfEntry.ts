import type { Asset, Draft, Frame, Hint, Page, Rect, Subject, Workspace } from '@/types/pdfEntry'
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
/** 只在重新解析成功后刷新邻图提示，保留已选素材、人工调整和其他页的提示。 */
export function refreshPageReferences(drafts: Draft[], work: Workspace, page: Page) {
  if (page.failure || !work.handled.includes(page.number)) return
  for (const { item, target } of drafts) {
    if (target || item.excluded || !item.pages.includes(page.number)) continue
    const prior = work.references?.[item.key] ?? []
    const origins = new Set(item.form.variants.map(v => work.variantHints?.[v.id])
      .filter(o => o?.page === page.number && o.raw).map(o => o!.raw))
    const first = prior.findIndex(r => r.page === page.number)
    if (first < 0 && !origins.size) continue
    const images = new Set<number>()
    for (const hint of page.hints) {
      if (hint.image == null || !page.images[hint.image]) continue
      if ((hint.model && hint.model === item.model) || origins.has(hint.raw?.slice(0, 240))) images.add(hint.image)
    }
    const next = prior.filter(r => r.page !== page.number)
    next.splice(first < 0 ? next.length : first, 0, ...Array.from(images, image => ({ page: page.number, image })))
    const refs = (work.references ??= {})
    refs[item.key] = next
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

export function angledOriginal(asset: Asset) {
  const [a, b, c, d] = asset.matrix || []
  return Math.min(Math.abs(a) + Math.abs(d), Math.abs(b) + Math.abs(c)) > .01
}

/** 使用页面中心点和阅读方向排序，保留文件内下标用于引用与裁剪。 */
export function orderedImages(page: Page) {
  const rotation = ((page.rotation || 0) + (page.correction || 0)) % 360
  const mapped = page.images.map((asset, index) => {
    const u = asset.matrix?.[8], v = asset.matrix?.[9]
    if (u == null || v == null) return { asset, index, x: 2, y: 2 }
    const [x, y] = rotation === 90 ? [1 - v, u] : rotation === 180 ? [1 - u, 1 - v] : rotation === 270 ? [v, 1 - u] : [u, v]
    return { asset, index, x, y }
  }).sort((a, b) => a.y - b.y)
  const result: typeof mapped = []
  for (let i = 0; i < mapped.length;) {
    const start = i++
    while (i < mapped.length && mapped[i].y - mapped[start].y <= .025) i++
    result.push(...mapped.slice(start, i).sort((a,b) => a.x - b.x || a.index - b.index))
  }
  return result
}

export function sourceOptions(page: Page) {
  const options = [{ label: '高清页图', value: page.preview.id }]
  orderedImages(page).forEach(({ asset: a, index: i }) => {
    if (options.some(option => option.value === a.id)) return
    const note = angledOriginal(a) ? ' · 与排版角度不同' : ''
    options.push({ label: '原图 ' + (i + 1) + ' · ' + a.width + ' × ' + a.height + note, value: a.id })
  })
  return options
}

function pageAreaRatio(page: Page, asset: Asset) {
  if (!page.bounds || !asset.matrix) return 0
  const [a, b, c, d] = asset.matrix
  const area = page.bounds[2] * page.bounds[3]
  return area > 0 ? Math.abs(a * d - b * c) / area : 0
}

/** 原位图也可能是整页扫描。按 PDF 绘制面积判定，不受旋转和原图像素尺寸影响。 */
export function isPageBackground(page: Page, asset: Asset): boolean {
  return pageAreaRatio(page, asset) >= 0.92
}

// 仅改变预览来源。多款、页底图、图标或重复绘制先展示整页。
export function preferredOriginal(page?: Page) {
  if (!page?.preview || page.hints.length > 1 || !page.bounds || page.sampled?.length) return
  const candidates = page.images.filter((a) => {
    if (!a.matrix || angledOriginal(a) || Math.min(a.width, a.height) < 320 || a.id === page.preview.id) return false
    const cx = a.matrix[8], cy = a.matrix[9]
    return pageAreaRatio(page, a) >= 0.06 && !isPageBackground(page, a) && cx > 0 && cx < 1 && cy > 0 && cy < 1
  })
  if (candidates.length === 1) return candidates[0]
}

export function sameBox(a: Rect, b: Rect) {
  return Math.max(Math.abs(a.x - b.x), Math.abs(a.y - b.y),
    Math.abs(a.width - b.width), Math.abs(a.height - b.height)) < 1e-7
}

export function outputSize(b: Rect, w: number, h: number) {
  const span = (p: number, length: number, n: number) =>
    Math.min(n, Math.ceil((p + length) * n - 1e-9)) - Math.floor(p * n + 1e-9)
  return span(b.x, b.width, w) + ' × ' + span(b.y, b.height, h)
}

export function selectWhole(work: Workspace, source: string, owner: number | null = work.active ?? null) {
  const full = { x: 0, y: 0, width: 1, height: 1 }
  // 多个商品可共用素材，但不能复用另一个商品的归属和调整状态。
  const matches = (f: Frame) => f.page === work.page && f.source === source && sameBox(f.box, full)
  const existing = work.frames.find(f => f.owner === owner && matches(f)) ||
    work.frames.find(f => f.owner == null && matches(f))
  if (existing) return existing.id
  const f = frame(work.page, source, full)
  f.label = '整图'
  work.frames.push(f)
  return f.id
}

export function pendingCrop(frames: Frame[], draft: Draft) {
  const { key, form } = draft.item
  return frames.find(f => f.owner === key && f.changed && f.picture && form.pictures.some(p => p.id === f.picture))
}

export function addSubjects(work: Workspace, source: string, subjects: Subject[]) {
  let selected = ''
  for (const s of subjects) {
    if (work.frames.some(f => f.page === work.page && f.source === source &&
      (sameBox(f.box, s.box) || (f.detectedBox && sameBox(f.detectedBox, s.box))))) continue
    const f = { ...frame(work.page, source, s.box), ...s, detectedBox: { ...s.box } }
    work.frames.push(f)
    selected = f.id
  }
  return selected
}
