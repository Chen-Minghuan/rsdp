import type { Asset, Draft, Page, Task } from '@/types/pdfEntry'
import { galleryAssets, galleryPages, readablePages, type GalleryRole } from './bookGallery'
import { normal } from './entryBook'
import { preferredOriginal } from './pdfEntry'
import type { VisualHit } from './bookVisualMatch'

export type RelatedPhoto = {
  page: number
  asset: Asset
  role: GalleryRole
  auto: boolean
  reason: string
}

/** 已分配给其他款的原图和同内容副本都不推荐。 */
function occupied(task: Task, draft: Draft, pages: Page[]) {
  const work = task.book.workspace
  const ids = new Set<string>()
  const hashes = new Set<string>()
  const byNumber = new Map(pages.map((p) => [p.number, p]))
  const block = (asset?: Asset) => {
    if (!asset) return
    ids.add(asset.id)
    if (asset.hash) hashes.add(asset.hash)
  }
  for (const [key, refs] of Object.entries(work?.references ?? {})) {
    if (+key === draft.item.key) continue
    for (const r of refs) block(byNumber.get(r.page)?.images[r.image])
  }
  for (const f of work?.frames ?? []) {
    if (f.owner == null || f.owner === draft.item.key) continue
    ids.add(f.source)
    block(byNumber.get(f.page)?.images.find((a) => a.id === f.source))
  }
  const model = normal(draft.item.model)
  for (const p of pages) {
    for (const h of p.hints) if (h.image != null && normal(h.model) !== model) block(p.images[h.image])
  }
  return (a: Asset) => ids.has(a.id) || hashes.has(a.hash)
}

// 单型号介绍页的左右分栏，一侧为横向单品图，另一侧为通高局部图。按排版比例预填，允许人工调整。
function pairedStyle(p: Page, originals: ReturnType<typeof galleryAssets>, matched?: Asset) {
  if (originals.length !== 2 || !p.bounds || p.sampled?.length) return
  const vertical = ((p.rotation || 0) + (p.correction || 0)) % 180 !== 0
  const height = p.bounds[vertical ? 2 : 3]
  const columns = originals.map(({ asset }) => {
    const [x, y, u, v] = asset.matrix ?? []
    const span = vertical ? Math.abs(x) + Math.abs(u) : Math.abs(y) + Math.abs(v)
    const center = asset.matrix?.[vertical ? 9 : 8] ?? -1
    return { asset, ratio: span / height, center }
  })
  const left = columns.some(({ center }) => center > 0 && center < 0.4)
  const right = columns.some(({ center }) => center > 0.6 && center < 1)
  if (!left || !right) return
  const detail = columns.some(({ asset, ratio }) =>
    ratio >= 0.9 && ratio <= 1.1 && (asset.height >= asset.width || !!matched))
  if (detail)
    return columns.find(({ asset, ratio }) => ratio >= 0.25 && ratio <= 0.7 && asset.width > asset.height)?.asset
}

/** 只给出画册侧的相关图及建议用途。整行型号、冲突与已有人工选择由调用方再核实。 */
export function relatedPhotos(
  task: Task,
  draft: Draft,
  suggestion?: Asset,
  alternatives: Asset[] = [],
): RelatedPhoto[] {
  const pages = readablePages(task)
  const blocked = occupied(task, draft, pages)
  const model = normal(draft.item.model)
  const photos: RelatedPhoto[] = []
  for (const p of galleryPages(pages, draft)) {
    const unlabelled = !p.hints.some((h) => h.model || h.name)
    const matches = p.hints.filter((h) => model && normal(h.model) === model)
    if (!unlabelled && matches.length !== 1) continue
    const catalog = p.hints.length > 1
    const originals = galleryAssets(p).filter(({ asset }) => asset.id !== p.preview.id && asset.id !== p.thumbnail?.id)
    if (unlabelled && originals.length !== 1) continue
    const near = matches[0]?.image
    const matched = originals.find(({ asset }) => asset.id === suggestion?.id)?.asset
    const single = originals.length === 1 && preferredOriginal(p)
    const pair = pairedStyle(p, originals, matched)
    const clearPair =
      pair &&
      (!matched || pair === matched) &&
      (near == null || p.images[near]?.id === pair.id) &&
      !originals.some(({ asset }) => blocked(asset))
    for (const { asset } of originals) {
      if (blocked(asset)) continue
      const page = p.number
      if (unlabelled) {
        photos.push({ page, asset, role: 'scene', auto: false, reason: '未标型号，请核对场景' })
      } else if (asset === matched && (near == null || p.images[near]?.id === asset.id)) {
        photos.push({ page, asset, role: 'style', auto: true, reason: '已匹配单品图' })
      } else if (catalog) {
        if (!matched && near == null && alternatives.some((a) => a.id === asset.id))
          photos.push({ page, asset, role: 'style', auto: false, reason: '外观相近，请核对' })
        continue
      } else if (clearPair) {
        const role = asset === pair ? 'style' : asset.width > asset.height ? 'scene' : 'detail'
        photos.push({ page, asset, role, auto: true, reason: '按单款页版式预选' })
      } else if (single && single.id === asset.id) {
        photos.push({ page, asset, role: 'style', auto: true, reason: '本型号唯一单品图' })
      } else {
        photos.push({ page, asset, role: 'style', auto: false, reason: '同型号，请核对用途' })
      }
    }
  }
  const rank = (photo: RelatedPhoto) => (photo.auto ? 0 : 3) + { style: 0, detail: 1, scene: 2 }[photo.role]
  const ids = new Set<string>()
  const hashes = new Set<string>()
  return photos
    .sort((a, b) => rank(a) - rank(b))
    .filter(({ asset }) => {
      if (ids.has(asset.id) || hashes.has(asset.hash)) return false
      ids.add(asset.id)
      if (asset.hash) hashes.add(asset.hash)
      return true
    })
}

/** 仅在命中单品的同一页补选明确配对的另一视图。相邻无标注的场景图仍由人工勾选。 */
export function visualPhotos(task: Task, draft: Draft, hit: VisualHit): RelatedPhoto[] {
  const photos: RelatedPhoto[] = []
  for (const { page, asset } of hit.photos) {
    photos.push({ page, asset, role: 'style', auto: true, reason: '图片匹配' })
    const source = task.book.pages.find(p => p.number === page)
    if (source?.images.length === 2 && source.hints.length === 1)
      photos.push(...relatedPhotos(task, draft, asset).filter(p => p.auto && p.page === page && p.role !== 'style'))
  }
  return photos.filter((p, i) => photos.findIndex(other => other.asset.hash === p.asset.hash) === i)
}
