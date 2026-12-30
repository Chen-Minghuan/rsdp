import { describe, expect, it } from 'vitest'
import type { Draft, Hint, Page, Task } from '@/types/pdfEntry'
import { candidate, frame } from './pdfEntry'
import { fullBox, galleryAssets, galleryPages, readablePages, savedOriginal } from './bookGallery'
import { variantFacts } from './entryBook'

function page(number: number, model?: string): Page {
  const preview = { id: 'page-' + number, hash: 'hash-' + number, width: 1024, height: 768 }
  return {
    number,
    text: '',
    hints: [{ model: model ?? null, name: model ? '装饰柜' : null } as Hint],
    rotation: 0,
    correction: 0,
    thumbnail: preview,
    sampled: [],
    preview,
    images: [],
    failure: null,
  }
}
function setup() {
  const p = page(23, 'B5302')
  const draft = candidate([], 23, p.hints[0])
  const task: Task = {
    task: 'book',
    running: null,
    revision: 1,
    drafts: [draft],
    book: {
      name: 'AB',
      count: 29,
      pages: [p, page(22), page(21), page(24, 'B5304')],
      workspace: { page: 23, handled: [21, 22, 23, 24], skipped: [], frames: [] },
    },
  }
  return { task, draft, p }
}

describe('画册补充原图', () => {
  it('相邻无标注页只参与展示，已标其他商品、跳过、失败页均不自动带入', () => {
    const { task, draft } = setup()
    const shown = () => galleryPages(readablePages(task), draft).map((p) => p.number)
    expect(shown()).toEqual([22, 23])
    expect(draft.item.pages).toEqual([23])
    task.book.workspace!.skipped.push(22)
    expect(shown()).toEqual([23])
    task.book.workspace!.skipped = []
    task.book.pages[1].failure = 'failed'
    expect(shown()).toEqual([23])
  })

  it('多款目录不带入邻页，无原图可退回整页，原图按左右展示并去重', () => {
    const { task, draft, p } = setup()
    p.hints.push({ model: 'B5303' } as Hint)
    expect(galleryPages(readablePages(task), draft)).toEqual([p])
    expect(galleryAssets(p)[0].asset).toBe(p.preview)
    const photo = (id: string, x: number) => ({
      id,
      matrix: [1, 0, 0, 1, 0, 0, 1, 1, x, x < 0.5 ? 0.7 : 0.5],
      width: 800,
      height: 600,
      hash: id,
    })
    p.images = [photo('detail', 0.76), photo('product', 0.24)]
    expect(galleryAssets(p).map((c) => [c.asset.id, c.label])).toEqual([
      ['product', '左图'],
      ['detail', '右图'],
    ])
    p.images.push(p.images[1])
    expect(galleryAssets(p)).toHaveLength(2)
  })

  it('重选仅复用本款同来源整图，不能跨商品或误用旧裁剪', () => {
    const { task, draft } = setup()
    const f = { ...frame(22, 'scene', { ...fullBox }), owner: draft.item.key, picture: 'saved' }
    task.book.workspace!.frames.push(f)
    const find = () => savedOriginal(task, draft, 22, 'scene')
    expect(find()).toBeUndefined()
    draft.item.form.pictures.push({ id: 'saved', role: 'scene', targets: [], primary: false })
    expect(find()).toBe('saved')
    expect(savedOriginal(task, candidate([draft], 22), 22, 'scene')).toBeUndefined()
    f.box.width = 0.6
    expect(find()).toBeUndefined()
  })
})

it('目录取型号同一行的明确品名，避免把下一行的分组标题当成角几的品名，保留手改值', () => {
  const p = page(25, 'B1205')
  const h = p.hints[0]
  h.raw = 'B1205 囤立 · 角几 | SILO\r\n电视柜'
  h.name = '电视柜'
  const d: Draft = candidate([], 25, h)
  const get = () =>
    variantFacts(d.item, new Map([[25, p]]), undefined, { color: new Map(), material: new Map() })[0].productName
  expect(get()).toBe('角几')
  expect(d.item.form.productName).toBe('电视柜')
  d.item.form.productName = '特制边柜'
  expect(get()).toBe('特制边柜')
})
