import { expect, it } from 'vitest'
import { addPage, adjust, candidate, frame, mergeDrafts, problems, splitVariant } from './pdfEntry'
import type { Draft, Hint, Page, Workspace } from '@/types/pdfEntry'

function setup() {
  const drafts: Draft[] = [],
    work: Workspace = { frames: [], page: 1, handled: [], skipped: [] },
    pages: Page[] = []
  return {
    drafts,
    work,
    parse(n: number, hash: string, ...hints: Partial<Hint>[]) {
      const p = {
        number: n,
        preview: { hash },
        text: hash,
        hints: hints.map((h) => ({ name: '茶几', raw: '尺寸 90x60x50', ...h })),
      } as Page
      pages.push(p)
      addPage(drafts, work, p, pages)
    },
  }
}
it('跨页同款按明确型号及品名归集，异色保留规格，重复页与重试不叠加', () => {
  const { parse, drafts } = setup()
  parse(1, 'a', { model: 'T-88', color: '灰' })
  parse(2, 'b', { model: 'T-88', color: '白' })
  parse(3, 'a', { model: 'T-88', color: '灰' })
  parse(2, 'b', { model: 'T-88', color: '白' })
  expect(drafts).toHaveLength(1)
  expect(drafts[0].item.pages).toEqual([1, 2])
  expect(drafts[0].item.form.variants.map((v) => v.name)).toEqual(['灰', '白'])
})
it('不凭图合并，已确认与未确认候选分开', () => {
  const { parse, drafts } = setup()
  parse(1, 'a', { model: 'T-88' }, { model: 'T-88' })
  drafts[0].item.verified = true
  drafts[1].target = 'done'
  parse(2, 'b', { model: 'T-88' }, { model: null })
  expect(drafts).toHaveLength(4)
  expect(problems(drafts[2], drafts)[0].text).toContain('重复')
  expect(problems(drafts[3], drafts)[0].text).toContain('缺失')
})
it('拆分后的规格只携带自己的来源与尺寸，组合引用不允许静默拆分', () => {
  const { parse, drafts } = setup()
  parse(1, 'a', { model: 'T-88', size: '90x60x50', unit: '厘米' }, { model: 'T-99', size: '600x300x500', unit: 'mm' })
  const [a, b] = drafts
  const second = b.item.form.variants[0]
  second.direction = '左'
  mergeDrafts(a, b, [])
  const merged = a.item.form.variants[1]
  expect(merged).not.toBe(second)
  merged.parts.push({ quote: 'q', quantity: 1 })
  expect(() => splitVariant(drafts, a, 1)).toThrow()
  merged.parts = []
  splitVariant(drafts, a, 1)
  expect(a.item.form.variants[0]).toMatchObject({ direction: null, unit: 'cm' })
  expect(drafts[2].item.form.variants[0]).toMatchObject({ direction: '左', size: '600x300x500' })
  expect(drafts[2].item.form.pictures).toEqual([])
})
it('缩放后移动和反向拉伸只作用于当前框', () => {
  const b = { x: 0.25, y: 0.25, width: 0.5, height: 0.5 }
  const f = frame(1, 'one', b),
    other = frame(1, 'one', b)
  f.box = adjust(f.box, 200 / 400, -200 / 400, 'move')
  expect(f.box).toEqual({ x: 0.5, y: 0, width: 0.5, height: 0.5 })
  expect(adjust(b, -1, -1, 'nw')).toEqual({ x: 0, y: 0, width: 0.75, height: 0.75 })
  expect(other.box).toEqual(b)
})
it('没有明确单位时只保留尺寸证据', () => {
  expect(candidate([], 1, { size: '90x60x50', raw: '90x60x50' } as Hint).item.form.variants[0].size).toBeNull()
})
