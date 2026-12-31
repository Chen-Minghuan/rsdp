import type { Asset, Draft, Frame, Task, Workspace } from '@/types/pdfEntry'
import type { BookMatch } from '@/types/entryTask'
import type { RelatedPhoto } from './bookRelated'
import { hasBookQuotes } from './entryBook'
import { frame } from './pdfEntry'
import { fullBox, readablePages, savedFrame, type GalleryRole } from './bookGallery'

export interface PhotoPlan {
  candidate: string
  photos: RelatedPhoto[]
  photosOnly?: boolean
}

type Source = {
  crop: (task: Task, f: Frame) => Promise<Pick<Asset, 'hash' | 'id'>>
  save: (task: Task, drafts: Draft[], work: Workspace) => Promise<Task>
}

/** 在待保存的副本中处理自动选图、手选原图和裁剪，保留既有用途和主图。 */
export async function prepareBookPicture(
  draft: Draft,
  work: Workspace,
  f: Frame,
  role: GalleryRole,
  row: number,
  crop: () => ReturnType<Source['crop']>,
) {
  const existing = savedFrame(work, draft, f.page, f.source, f.box)
  if (existing) return { id: existing, added: false }
  const { id, hash } = await crop()
  const item = draft.item
  const pictures = item.form.pictures
  if (
    pictures.some((p) => p.id === id) ||
    work.frames.some((old) => old.owner === item.key && old.hash === hash && pictures.some((p) => p.id === old.picture))
  )
    throw Error('第 ' + row + ' 行已有相同图片，请取消重复选图')
  if (!item.pages.includes(f.page)) item.pages.push(f.page)
  pictures.push({ id, role, primary: false, targets: [] })
  item.verified = false
  work.frames.push({ ...f, owner: item.key, hash, picture: id, version: f.version + 1, changed: false })
  return { id, added: true }
}

/** 所有选图在同一个画册版本上准备，整批成功才更新 Excel 关联。 */
export async function applyBookPlans(
  t: Task,
  plans: Map<number, PhotoPlan>,
  batch: string,
  dismissed: Record<number, string>,
  source: Source,
  alive: () => boolean,
  progress: (done: number, total: number) => void,
) {
  const pages = new Map(readablePages(t).map((p) => [p.number, p]))
  const copy: Draft[] = JSON.parse(JSON.stringify(t.drafts))
  const candidates = new Map(copy.map((d) => [d.id, d]))
  const work: Workspace = JSON.parse(
    JSON.stringify(t.book.workspace || { page: 1, handled: [], skipped: [], frames: [] }),
  )
  const matches: Record<number, BookMatch> = {}
  let dirty = false
  const prior = work.declinedPhotos?.[batch] || {}
  if (JSON.stringify(prior) !== JSON.stringify(dismissed)) {
    work.declinedPhotos ??= {}
    if (Object.keys(dismissed).length) work.declinedPhotos[batch] = { ...dismissed }
    else delete work.declinedPhotos[batch]
    dirty = true
  }
  const claimed = new Map<string, boolean>()
  const total = [...plans.values()].reduce((sum, p) => sum + p.photos.length, 0)
  let done = 0
  for (const [row, plan] of plans) {
    if (!plan.photos.length) continue
    const d = candidates.get(plan.candidate)
    if (
      !d ||
      d.target ||
      d.item.excluded ||
      !['ready', 'failed'].includes(d.state) ||
      hasBookQuotes(d) ||
      (claimed.has(d.id) && !(plan.photosOnly && claimed.get(d.id))) ||
      row <= 0
    )
      throw Error('第 ' + row + ' 行的画册归属已变化，请重新核对')
    claimed.set(d.id, !!plan.photosOnly)
    const pictures: BookMatch['pictures'] = {}
    for (const photo of plan.photos) {
      const { asset, page, role } = photo
      const p = pages.get(page)
      if (!alive() || !p || ![p.preview, ...p.images].some((a) => a.id === asset.id && a.hash === asset.hash))
        throw Error('第 ' + row + ' 行的图片来源已变化，请重新核对')
      const f = frame(page, asset.id, { ...fullBox })
      const { id, added } = await prepareBookPicture(d, work, f, role, row, () => source.crop(t, f))
      if (!alive()) throw Error('画册已变化，请重新打开')
      if (added) dirty = true
      if (pictures[id]) throw Error('第 ' + row + ' 行重复选图，请重新核对')
      pictures[id] = { role, primary: false, targets: role === 'style' ? [] : [row] }
      progress(++done, total)
    }
    matches[row] = { candidate: d.id, sourceRow: row, pictures, checked: true }
    if (plan.photosOnly) matches[row].photosOnly = true
  }
  if (!alive()) throw Error('画册已变化，请重新打开')
  const saved = dirty ? await source.save(t, copy, work) : t
  if (!alive() || saved.task !== t.task || saved.running) throw Error('画册已变化，请重新打开')
  return { matches, saved }
}
