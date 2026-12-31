import { compareBook, fields, normal, sizeInMaterial, type Facts } from './entryBook'
import type { VisualHit } from './bookVisualMatch'

type SheetRow = { row: number; facts: Facts; combined?: boolean }
type BookItem = { id: string; variants: Facts[]; unavailable?: boolean }
export type BookMatch = {
  kind: 'exact' | 'review' | 'none'
  suggestion?: string
  visual?: VisualHit
  series?: string
  reason: string
}

// 保存唯一候选，null 表示有多款。不能先过滤被占用的同号款，否则另一款会被误判为唯一。
type Index = Map<string, BookItem | null>
function indexItem(index: Index, key: string, item: BookItem) {
  if (key) index.set(key, index.has(key) ? null : item)
}

/** 建立型号、品名的文字候选索引，供图片未命中的行使用。 */
export function matchSheet(rows: SheetRow[], candidates: BookItem[]): Map<number, BookMatch> {
  const codes: Index = new Map()
  const names: Index = new Map()
  const namesWithoutCode: Index = new Map()
  for (const item of candidates) {
    // variantFacts 返回的各规格共用款式型号、品名。
    const facts = item.variants[0]
    if (!item.id || !facts) continue
    const code = normal(facts.externalCode)
    const name = normal(facts.productName)
    indexItem(codes, code, item)
    indexItem(names, name, item)
    if (!code) indexItem(namesWithoutCode, name, item)
  }
  const counts = new Map<string, number>()
  const families = new Map<string, Set<string>>()
  for (const { facts } of rows) {
    const code = normal(facts.externalCode)
    if (code) counts.set(code, (counts.get(code) ?? 0) + 1)
    if (!/^[A-Z]+\d{5,}$/.test(code)) continue
    const key = code.slice(0, -2) + ':' + normal(facts.productName)
    if (!families.has(key)) families.set(key, new Set())
    families.get(key)!.add(code)
  }

  function classify({ facts, combined }: SheetRow): BookMatch {
    const code = normal(facts.externalCode)
    const name = normal(facts.productName)
    const byCode = codes.has(code)
    // 同名且至少两个不同尾号才提示系列关系。保留完整型号，不能自动当作同款或共用报价。
    const base = code.slice(0, -2)
    const family = codes.get(base)
    if (
      !byCode &&
      !combined &&
      name &&
      counts.get(code) === 1 &&
      !counts.has(base) &&
      (families.get(base + ':' + name)?.size ?? 0) > 1 &&
      family?.variants.length === 1 &&
      normal(family.variants[0].productName) === name
    ) {
      if (family.unavailable)
        return { kind: 'review', series: base, reason: '系列 ' + base + ' 已关联或不可用，请核对其他页' }
      const { conflicts } = compareBook(facts, family.variants[0])
      const mismatched = conflicts.some((k) => k !== 'externalCode')
      return {
        kind: 'review',
        series: base,
        suggestion: mismatched ? undefined : family.id,
        reason: '画册仅标 ' + base + '，请核对尾号 ' + code.slice(-2) + ' 的规格' + (mismatched ? '和差异' : ''),
      }
    }
    const item = byCode ? codes.get(code) : (code ? namesWithoutCode : names).get(name)
    if (item === undefined) {
      const reason = code && names.has(name) ? '品名相同，型号不同' : '已读页未找到同款'
      return { kind: 'none', reason }
    }
    if (item === null)
      return {
        kind: 'review',
        reason: byCode ? '画册有多款同型号' : '画册有多款同名',
      }
    if (item.unavailable) return { kind: 'review', reason: '此款暂不可关联' }
    if (combined) return { kind: 'review', reason: '型号和品名在同一格' }
    if (byCode && counts.get(code) !== 1) return { kind: 'review', reason: '报价表有多行同型号' }
    if (item.variants.length > 1) return { kind: 'review', reason: '画册有多种规格' }

    const { same, conflicts, manual } = compareBook(facts, item.variants[0])
    const reason = conflicts.map((key) => fields[key]).join('、') + '不同'
    if (manual)
      return {
        kind: 'review',
        reason: conflicts.length ? reason : '请核对款式',
      }
    const suggestion = item.id
    if (conflicts.length) return { kind: 'review', suggestion, reason }
    if (sizeInMaterial(facts.materialTags) || sizeInMaterial(item.variants[0].materialTags))
      return { kind: 'review', suggestion, reason: '材质栏疑似填入尺寸' }
    if (!byCode) return { kind: 'review', suggestion, reason: '品名相同，缺少型号' }
    if (!/\d/.test(code) || code === name) return { kind: 'review', suggestion, reason: '请核实型号' }
    return {
      kind: 'exact',
      suggestion,
      reason: same.includes('productName') ? '型号、品名一致' : '型号一致',
    }
  }

  const exact = new Map<number, BookMatch>()
  const review = new Map<number, BookMatch>()
  const none = new Map<number, BookMatch>()
  const groups = { exact, review, none }
  for (const row of rows) {
    const match = classify(row)
    groups[match.kind].set(row.row, match)
  }
  return new Map([...exact, ...review, ...none])
}
