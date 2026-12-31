import type { EntryPicture, EntrySpec } from '@/types/entryTask'
import type { PreviewDataGroup, PreviewRowImage } from '@/types/product'
import { cachedRowImages, getBookRowImages } from './rowImages'

export function evidenceOnly(choice?: EntryPicture) {
  return !!choice && choice.role !== 'style' && !choice.targets.length
}

export function pictureChoice(specs: Record<number, EntrySpec>, rows: Iterable<number>, hash?: string | null) {
  if (!hash) return
  for (const n of rows) {
    const decision = specs[n]?.pictures?.[hash]
    if (decision) return { n, decision }
  }
}

/** 本行优先，其次使用整款或原表图片所在行的覆盖图。 */
export function overrideRow(overrides: Record<number, string[]>, group?: PreviewDataGroup, row?: number) {
  if (group?.variantModelPrefix && row != null) return overrides[row]?.length ? row : undefined
  return [row, group?.representativeRowIndex, group?.imageRowIndex].find(n => n && overrides[n]?.length)
}

/** 覆盖图只有临时键。存在排除决定时，按与入库相同的内容哈希过滤，暂不展示待核实的图片。 */
export function visibleOverrides(batch: string, row: number, keys: string[], excluded?: Set<string>) {
  if (!keys.length || !batch || !excluded?.size) return keys
  const images = cachedRowImages(batch, row)
  if (!images) {
    void getBookRowImages(batch, row).catch(() => {})
    return []
  }
  return keys.filter(key => {
    const hash = images.find(i => i.imageKey === key)?.contentHash
    return hash && !excluded.has(hash)
  })
}

export function excludedHashes(specs: Record<number, EntrySpec>, rows: number[]) {
  return new Set(rows.flatMap(n => Object.entries(specs[n]?.pictures ?? {})
    .filter(([, choice]) => evidenceOnly(choice)).map(([hash]) => hash)))
}

/** 清洗和入库核对共用。只将当前规格实际会采用的色板归入细节图。 */
export function splitRowPhotos(
  originals: PreviewRowImage[], specs: Record<number, EntrySpec>, rows: number[], row: number,
  showSwatches = true,
) {
  const images: PreviewRowImage[] = []
  const swatches: PreviewRowImage[] = []
  const seen = new Set<string>()
  for (const image of originals) {
    const choice = pictureChoice(specs, rows, image.contentHash)?.decision
    if (evidenceOnly(choice)) continue
    if (showSwatches && image.swatch && (!choice || choice.role === 'detail')) {
      if (choice && !choice.targets.includes(row)) continue
      const key = image.contentHash || image.imageKey
      if (!seen.has(key)) swatches.push(image)
      seen.add(key)
    } else {
      images.push(image)
    }
  }
  return { images, swatches }
}

/** 只按当前商品的图片决定展示结果。同一张原图可被其他型号独立采用或排除。 */
export function cleanPhotos(
  group: PreviewDataGroup,
  overrides: Record<number, string[]>,
  specs: Record<number, EntrySpec>,
  batch = '',
  row?: number,
) {
  const perRow = group.variantModelPrefix && row != null
  const owner = perRow ? row : group.representativeRowIndex
  const customRow = overrideRow(overrides, group, row) ?? owner
  const keys = overrides[customRow] ?? []
  const imageRow = perRow ? row : group.imageRowIndex || owner
  const rows = group.variants.map(v => v.rowIndex)
  const excluded = excludedHashes(specs, rows)
  const custom = visibleOverrides(batch, customRow, keys, excluded)
  // 带独立厂号的规格在核对页直接使用本行原图，代表行的图片只用于左侧清单。
  const images = keys.length || perRow ? [] : (group.images ?? []).filter(img => !img.contentHash || !excluded.has(img.contentHash))
  const hasPhoto = !!(custom.length || images.length)
  const usesStyle = !group.variantModelPrefix && hasPhoto && group.variants.some(v =>
    !v.images?.some(image => !image.swatch && (!image.contentHash || !excluded.has(image.contentHash))) && !overrides[v.rowIndex]?.length)
  return {
    images,
    custom,
    customRow,
    overridden: !!keys.length,
    hasPhoto,
    usesStyle,
    imageRow,
    sharedFromRow: custom.length ? undefined : images[0]?.sharedFromRow,
  }
}
