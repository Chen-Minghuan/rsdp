import type { Draft, Page, Rect, Task, Workspace } from '@/types/pdfEntry'
import { normal } from './entryBook'
import { angledOriginal, orderedImages, sameBox } from './pdfEntry'

export type GalleryRole = 'scene' | 'detail' | 'style'
export const fullBox = { x: 0, y: 0, width: 1, height: 1 }

export function readablePages(task: Task) {
  const skipped = new Set(task.book.workspace?.skipped)
  return task.book.pages
    .filter((p) => !p.failure && p.preview && !skipped.has(p.number))
    .sort((a, b) => a.number - b.number)
}

/** 只有无型号的相邻页可以作为浏览提示，不能据此关联或推断图片用途。 */
export function galleryPages(pages: Page[], draft: Draft) {
  const owned = new Set(draft.item.pages)
  const model = normal(draft.item.model)
  const related = new Set<number>()
  for (const p of pages) {
    if (!owned.has(p.number)) continue
    const codes = new Set(p.hints.map((h) => normal(h.model)).filter(Boolean))
    if (model && codes.size === 1 && codes.has(model)) {
      related.add(p.number - 1)
      related.add(p.number + 1)
    }
  }
  return pages.filter((p) => owned.has(p.number) || (related.has(p.number) && !p.hints.some((h) => h.model || h.name)))
}

export function galleryAssets(p: Page) {
  const originals = orderedImages(p).filter(({ asset }) => !angledOriginal(asset))
  // 同一行商品说明经常一边是全高特写，一边是半页单品。按左右位置展示。
  if (originals.length === 2) originals.sort((a, b) => a.x - b.x)
  const seen = new Set<string>()
  const items = []
  for (const { asset, x, index } of originals) {
    if (seen.has(asset.id)) continue
    seen.add(asset.id)
    const label =
      originals.length === 1
        ? '原图'
        : originals.length === 2 && originals[0].x < 0.5 && originals[1].x > 0.5 && originals[1].x <= 1
          ? x < 0.5
            ? '左图'
            : '右图'
          : '原图 ' + (index + 1)
    items.push({ asset, label })
  }
  return items.length ? items : [{ asset: p.preview, label: '整页' }]
}

export function savedOriginal(t: Task, draft: Draft, page: number, source: string) {
  return savedFrame(t.book.workspace, draft, page, source, fullBox)
}

/** 只复用该候选仍持有、来源与裁剪框完全相同的图。 */
export function savedFrame(work: Workspace | null, draft: Draft, page: number, source: string, box: Rect) {
  return work?.frames.find(
    (f) =>
      f.owner === draft.item.key &&
      f.page === page &&
      f.source === source &&
      !f.changed &&
      sameBox(f.box, box) &&
      draft.item.form.pictures.some((p) => p.id === f.picture),
  )?.picture
}
