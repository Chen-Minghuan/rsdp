import { expect, it } from 'vitest'
import { sourceOptions, addSubjects, selectWhole, pendingCrop, preferredOriginal, outputSize, sameBox, addPage, refreshPageReferences, adjust, candidate, frame, mergeDrafts, problems, splitVariant } from './pdfEntry'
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
it('旧草稿重解析只更新该页邻图提示，保留人工选图与其他页的提示', () => {
  const { parse, drafts, work } = setup()
  parse(1, 'a', { model: 'M-100', image: 0, raw: 'M-100' }, { model: 'M-10', image: 0, raw: 'M-10' })
  parse(2, 'b', { model: 'M-10', image: 2, raw: 'M-10' })
  const item = drafts[1].item
  item.form.pictures.push({ id: 'kept', role: 'style', targets: [], primary: true })
  const page = { number: 1, images: [{ id: 'a' }, { id: 'b' }], hints: [
    { model: 'M-100', image: 0, raw: 'M-100' }, { model: 'M-10', image: 1, raw: 'M-10' },
  ] } as Page
  refreshPageReferences(drafts, work, page)
  expect(work.references?.[item.key]).toEqual([{ page: 1, image: 1 }, { page: 2, image: 2 }])
  page.hints[1].image = null
  refreshPageReferences(drafts, work, page)
  expect(work.references?.[item.key]).toEqual([{ page: 2, image: 2 }])
  expect(item.form.pictures.map(p => p.id)).toEqual(['kept'])
  expect(drafts).toHaveLength(2)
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

it('单款独立图优先，多款、多图和整页扫描保留页图', () => {
  const original = { id: 'a', width: 1200, height: 600, matrix: [600, 0, 0, 300, 0, 0, 1200, 600, .5, .4] }
  const page = { preview: { id: 'b' }, hints: [], bounds: [0, 0, 900, 600], images: [original] } as unknown as Page
  expect(preferredOriginal(page)?.id).toBe('a')
  const angled = { ...page, images: [{ ...page.images[0], matrix: [600, 10, -5, 300, 0, 0, 1200, 600, .5, .4] }] }
  expect(preferredOriginal(angled)).toBeUndefined()
  expect(sourceOptions(angled)[1].label).toContain('与排版角度不同')
  expect(preferredOriginal({ ...page, hints: [{}, {}] as Hint[] })).toBeUndefined()
  expect(preferredOriginal({ ...page, bounds: [0, 0, 600, 300] })).toBeUndefined()
  expect(preferredOriginal({ ...page, images: [...page.images, ...page.images] })).toBeUndefined()
  const a = { x: .29, y: .1, width: .3, height: .2 }
  expect(outputSize(a, 100, 400)).toBe('30 × 80')
  expect(sameBox(a, { ...a, x: .29 + 1e-12 })).toBe(true)
})

it('定位重放保留已调整的框，整图选择按页与来源去重', () => {
  const { work } = setup()
  const s = { label: '椅', box: { x: .1, y: .1, width: .5, height: .5 } }
  addSubjects(work, 'original', [s, s])
  work.frames[0].box = { ...s.box, y: .2 }
  expect(addSubjects(work, 'original', [s])).toBe('')
  expect(work.frames[0].box.y).toBe(.2)
  expect(selectWhole(work, 'original')).toBe(selectWhole(work, 'original'))
  work.page++
  selectWhole(work, 'original')
  expect(work.frames).toHaveLength(3)
})

it('已归属整图不阻塞其他商品，共用素材时调整只影响对应商品', () => {
  const { work } = setup()
  work.active = 1
  const first = selectWhole(work, 'original')
  Object.assign(work.frames[0], { owner: 1, picture: 'shared' })
  work.active = 2
  const second = selectWhole(work, 'original')
  expect(second).not.toBe(first)
  expect(selectWhole(work, 'original')).toBe(second)
  expect(work.frames[1].owner).toBeUndefined()
  Object.assign(work.frames[1], { owner: 2, picture: 'shared', changed: true })
  const draft = (key: number) => ({ item: { key, form: { pictures: [{ id: 'shared' }] } } } as Draft)
  expect(pendingCrop(work.frames, draft(1))).toBeUndefined()
  expect(pendingCrop(work.frames, draft(2))?.id).toBe(second)
  work.active = 1
  expect(selectWhole(work, 'original')).toBe(first)
  expect(selectWhole(work, 'original', null)).not.toBe(first)
})
