import { getExcelAiPreviewImageUrl } from '@/api/product'
import { excludedHashes, overrideRow, visibleOverrides } from './cleanPhotos'
import { getBookRowImages } from './rowImages'
import type { EntrySpec } from '@/types/entryTask'
import type { PreviewDataGroup, PreviewDataRow, PreviewRowImage } from '@/types/product'

export type BookThumbnail = { src: string } | { batch: string; row: number; key?: string }

/** 同款跨行时只借用商品图，不能把其他行的色板或已排除的原图当商品图。 */
export function bookThumbnails(
  batch: string,
  rows: PreviewDataRow[],
  groups: Map<number, PreviewDataGroup>,
  overrides: Record<number, string[]>,
  specs: Record<number, EntrySpec>,
) {
  const result = new Map<number, BookThumbnail>()
  const excluded = new Map<number, Set<string>>()
  for (const r of rows) {
    const n = r.rowIndex
    const group = groups.get(n)
    const owner = group?.representativeRowIndex ?? n
    if (!excluded.has(owner)) excluded.set(owner, excludedHashes(specs, group?.variants.map(v => v.rowIndex) ?? [n]))
    const hidden = excluded.get(owner)!
    const customRow = overrideRow(overrides, group, n)
    if (customRow && batch) {
      const [custom] = visibleOverrides(batch, customRow, overrides[customRow], hidden)
      if (custom) result.set(n, { src: getExcelAiPreviewImageUrl(batch, custom) })
      continue
    }
    const allowed = (i: PreviewRowImage) => !i.contentHash || !hidden.has(i.contentHash)
    const own = r.images?.find((i) => i.primaryCandidate && allowed(i))
    if (!own && group?.variantModelPrefix) continue
    const image = own || group?.images?.find(allowed)
    if (image?.thumbnailBase64) result.set(n, { src: image.thumbnailBase64 })
    else if (batch && image) result.set(n, { batch, row: own ? n : group?.imageRowIndex || owner, key: image.imageKey })
    else if (batch && group?.imageRowIndex && !group.images?.length && !hidden.size) {
      // 兼容仅保留来源行的旧预览。
      result.set(n, { batch, row: group.imageRowIndex })
    }
  }
  return result
}

export async function getRailImage(image: BookThumbnail) {
  if ('src' in image) return image.src
  const images = await getBookRowImages(image.batch, image.row)
  const match = image.key ? images.find((i) => i.imageKey === image.key) : images.find(i => i.primaryCandidate)
  return match?.thumbnailBase64 || ''
}
