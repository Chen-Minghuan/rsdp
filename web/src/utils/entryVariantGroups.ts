import type { EntryComponent, EntryDraft, EntrySpec } from '@/types/entryTask'
import type { PreviewDataGroup } from '@/types/product'
import type { useExcelImportStore } from '@/stores/excelImport'
import { entryIdentity } from './entryIdentity'

/** 入库清单只展示一个款名。编辑时同步本款仍参与复核的规格，保留已拆出行及普通模块行的名称。 */
export function reviewNameRows(rows: number[], groups: ReadonlyMap<number, PreviewDataGroup>) {
  const group = groups.get(rows[0])
  return group?.variantModelPrefix ? rows.filter(n => groups.get(n) === group) : rows.slice(0, 1)
}

/** 仅对服务端识别的变体组应用拆款选择。重建代表行与图片，避免取用已拆出行的厂号或图片。 */
export function entryVariantGroups(
  excel: ReturnType<typeof useExcelImportStore>,
  specs: Record<number, EntrySpec>,
  references: Record<number, EntryComponent>,
  drafts: EntryDraft[] = [],
) {
  const groups = excel.previewGroups
  if (!groups.some(g => g.variantModelPrefix)) return groups
  const sources = new Map(excel.previewData.map(r => [r.rowIndex, r]))
  const fixed = new Map(drafts
    .filter(d => d.state === 'done' || (d.rows.length === 1 && d.attempts > 0))
    .flatMap(d => d.rows.map(n => [n, d.id] as const)))
  return groups.flatMap(group => {
    const prefix = group.variantModelPrefix
    if (!prefix) return [group]
    const parts = new Map<number | string, PreviewDataGroup['variants']>()
    for (const item of group.variants) {
      const n = item.rowIndex
      const spec = specs[n]
      const separate = references[n] || spec?.rowAction || spec?.pendingModel || spec?.missingModel ||
        (spec?.kind && spec.kind !== 'single')
      const key = fixed.get(n) ?? (separate ? n : 'shared')
      const members = parts.get(key) ?? []
      members.push(item)
      parts.set(key, members)
    }
    // 用户可能在清洗或核对时修正厂号，已不满足原组条件时不再用原主型号命名。
    const shared = parts.get('shared') ?? []
    const identities = shared.map(v => entryIdentity(excel, sources.get(v.rowIndex)))
    const codes = identities.map(item => item.externalCode ?? '')
    const names = new Set(identities.map(item => item.productName?.trim() ?? ''))
    if (names.size > 1 || names.has('') || new Set(codes).size !== codes.length ||
      codes.some(c => !c.startsWith(prefix) || !/^\d{2}$/.test(c.slice(prefix.length)))) {
      parts.delete('shared')
      for (const item of shared) parts.set(item.rowIndex, [item])
    }
    if (parts.size < 2) return [group]
    return [...parts.values()].map(variants => {
      const owner = variants[0].rowIndex
      const source = sources.get(owner)
      const imageRow = variants.map(v => sources.get(v.rowIndex)).find(r => r?.images.some(i => i.primaryCandidate))
      return {
        ...group, variants, representativeRowIndex: owner,
        externalCode: entryIdentity(excel, source).externalCode ?? '',
        productRawValues: source?.rawValues ?? {},
        images: imageRow?.images.filter(i => i.primaryCandidate) ?? [],
        imageRowIndex: imageRow?.rowIndex ?? owner, overrideImageAssetIds: source?.overrideImageAssetIds,
      }
    })
  })
}
