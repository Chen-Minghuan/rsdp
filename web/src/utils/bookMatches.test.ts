import { expect, it } from 'vitest'
import { matchSheet } from './bookMatches'
import type { Facts } from './entryBook'

const facts = {
  externalCode: 'B1102',
  productName: '咖啡桌',
  dimensions: '1300*680*370mm',
  materialTags: '实木多层板',
}
const row = { row: 4, facts }
const item = {
  id: 'pdf-6',
  variants: [{ externalCode: 'Ｂ-１１０２', productName: '咖啡桌' }],
}

it('多行同品名不同尾号只提示核对规格，完整型号匹配优先，不改写原值', () => {
  const family = ['B110401', 'B110402'].map((externalCode, i) => ({
    row: i + 6,
    facts: { externalCode, productName: '咖啡桌' },
  }))
  const overview = { id: 'overview', variants: [{ externalCode: 'B1104', productName: '咖啡桌' }] }
  const detail = { id: 'full', variants: [family[1].facts] }
  const results = matchSheet(family, [overview, detail])
  expect(results.get(6)).toMatchObject({ kind: 'review', suggestion: 'overview', series: 'B1104' })
  expect(results.get(7)).toMatchObject({ kind: 'exact', suggestion: 'full' })
  expect(family[0].facts.externalCode).toBe('B110401')
  expect(matchSheet([family[0]], [overview]).get(6)?.suggestion).toBeUndefined()
  for (const candidates of [
    [overview, { ...overview, id: 'duplicate' }],
    [{ ...overview, unavailable: true }],
    [{ ...overview, variants: [{ ...overview.variants[0], productName: '角几' }] }],
  ])
    expect(matchSheet(family, candidates).get(6)?.suggestion).toBeUndefined()
})

it('第 25 页只读到型号和品名，优先列出唯一同号款，保留各组原顺序', () => {
  const rows = Array.from({ length: 46 }, (_, i) => ({
    row: i + 3,
    facts: { ...facts, externalCode: 'B' + (1101 + i) },
  }))
  const items = Array.from({ length: 16 }, (_, i) => ({
    id: 'draft-' + i,
    variants: [{ ...item.variants[0], externalCode: 'B' + (1102 + i) }],
  }))
  const conflict = {
    id: 'conflict',
    variants: [{ ...items[1].variants[0], materialTags: '岩板' }],
  }
  const matches = matchSheet(rows, [item, conflict, ...items.slice(2)])
  expect(matches.size).toBe(46)
  expect(matches.get(4)).toMatchObject({ kind: 'exact', suggestion: 'pdf-6' })
  expect(matches.get(3)).toMatchObject({ kind: 'none' })
  expect([...matches.keys()]).toEqual([
    4,
    ...rows.slice(3, 17).map((r) => r.row),
    5,
    3,
    ...rows.slice(17).map((r) => r.row),
  ])
})

it('同号的报价行、画册款或多个规格均不快捷确认，已占用款不能掩盖重号', () => {
  const repeated = matchSheet([row, { row: 7, facts: item.variants[0] }], [item])
  for (const match of [
    ...repeated.values(),
    matchSheet([row], [item, { ...item, id: 'other', unavailable: true }]).get(4),
    matchSheet(
      [row],
      [
        {
          ...item,
          variants: [facts, { ...facts, dimensions: '900*600*370mm' }],
        },
      ],
    ).get(4),
    matchSheet([row], [{ ...item, unavailable: true }]).get(4),
    matchSheet([{ ...row, combined: true }], [item]).get(4),
  ]) {
    expect(match?.kind).toBe('review')
    expect(match?.suggestion).toBeUndefined()
  }
})

it('按原有单位规则核对，直接指出规格差异', () => {
  const compare = (change: Facts) => matchSheet([row], [{ ...item, variants: [{ ...facts, ...change }] }]).get(4)
  expect(compare({ dimensions: '130 × 68 × 37 cm' })?.kind).toBe('exact')
  expect(compare({ dimensions: '120 × 68 × 37 cm', materialTags: '大理石' })).toMatchObject({
    kind: 'review',
    suggestion: item.id,
    reason: '尺寸、材质不同',
  })
  expect(compare({ productName: '边桌' })?.suggestion).toBeUndefined()
})

it('规格缺少有效单位、原文明示单位与本行冲突时均不能当成毫米自动采纳', () => {
  const compare = (sheet: Facts, book: Facts = facts) =>
    matchSheet([{ row: 4, facts: { ...facts, ...sheet } }], [{ ...item, variants: [book] }]).get(4)
  const raw = { dimensions: '1300×680×370' }
  expect(compare(raw)?.kind).toBe('review')
  expect(compare(raw, { ...facts, ...raw })?.kind).toBe('review')
  expect(compare({ sizeUnit: 'cm' })?.kind).toBe('review')
  expect(compare({ sizeUnit: 'cm' }, item.variants[0])?.kind).toBe('review')
  expect(compare({ sizeHeader: '尺寸(cm)' })?.kind).toBe('exact')
  expect(compare({ dimensions: 'W130*D68*H37', sizeHeader: '尺寸(cm)' })?.kind).toBe('exact')
  expect(compare({ dimensions: '1.3×0.68×0.37', sizeHeader: '尺寸(cm)', sizeUnit: 'm' })?.kind).toBe('exact')
})

it('材质误填尺寸时仍可对照同号款，提醒核实原文', () => {
  const misplaced = { ...facts, materialTags: '1300*680*370mm' }
  for (const [sheet, book] of [
    [misplaced, facts],
    [facts, misplaced],
  ]) {
    const match = matchSheet([{ row: 4, facts: sheet }], [{ ...item, variants: [book] }]).get(4)
    expect(match).toEqual({ kind: 'review', suggestion: item.id, reason: '材质栏疑似填入尺寸' })
  }
})

it('同号异色、圆方分款或同名异号不预选，前导零有意义', () => {
  for (const [left, right] of [
    [{ colorPrimaryName: '米白' }, { colorPrimaryName: '深灰' }],
    [{ productName: '茶几（圆）' }, { productName: '茶几（方）' }],
    [{ externalCode: 'B01102' }, { externalCode: 'B1102' }],
  ]) {
    const match = matchSheet(
      [{ row: 4, facts: { ...facts, ...left } }],
      [{ ...item, variants: [{ ...facts, ...right }] }],
    ).get(4)
    expect(match?.kind).not.toBe('exact')
    expect(match?.suggestion).toBeUndefined()
  }
})

it('缺型号只提示唯一同名款，多款同名和空白数据不预选', () => {
  const nameOnly = { row: 4, facts: { productName: '咖啡桌' } }
  expect(matchSheet([nameOnly], [item]).get(4)).toMatchObject({
    kind: 'review',
    suggestion: item.id,
  })
  expect(matchSheet([row], [{ id: 'other', variants: [nameOnly.facts] }]).get(4)?.kind).toBe('review')
  expect(matchSheet([nameOnly], [item, { ...item, id: 'other' }]).get(4)?.suggestion).toBeUndefined()
  expect(matchSheet([{ row: 4, facts: {} }], [{ id: 'other', variants: [{}] }]).get(4)?.kind).toBe('none')
})
