import { expect, it } from 'vitest'
import type { Asset, Hint, Page, Task } from '@/types/pdfEntry'
import { fullBox } from './bookGallery'
import { relatedPhotos, visualPhotos } from './bookRelated'
import { candidate, frame } from './pdfEntry'

function asset(id: string, matrix?: number[]): Asset {
  return { id, matrix, hash: 'hash-' + id, width: 1280, height: 800 }
}

function page(number: number, ...models: string[]): Page {
  const hints = models.map((model) => ({ model, name: model ? '装饰柜' : null, image: null }) as Hint)
  return {
    number,
    hints,
    preview: asset('page' + number),
    thumbnail: asset('thumb' + number),
    images: [],
    rotation: 0,
    correction: 0,
    sampled: [],
    failure: null,
    bounds: [0, 0, 960, 540],
    text: '',
  }
}

function setup() {
  const scene = page(22, '')
  scene.images = [asset('scene')]
  const info = page(23, 'B5302')
  // 原文档中的嵌入顺序为特写、单品，展示顺序为左侧单品、右侧特写。
  const detail = asset('detail', [504, 0, 0, 543, 480, -1, 4093, 4409, 0.76, 0.5])
  detail.width = 4093
  detail.height = 4409
  const product = asset('product', [369, 0, 0, 246, 43, 30, 3071, 2047, 0.24, 0.72])
  info.images = [detail, product]
  const other = page(24, 'B5304')
  other.images = [asset('other')]
  const draft = candidate([], 23, info.hints[0])
  const task: Task = {
    task: 'book',
    drafts: [draft],
    revision: 1,
    running: null,
    book: {
      count: 29,
      name: 'AB2',
      pages: [scene, info, other],
      workspace: { page: 23, skipped: [], handled: [22, 23, 24], frames: [] },
    },
  }
  const show = (suggestion?: Asset) => relatedPhotos(task, draft, suggestion)
  return { task, draft, info, scene, product, detail, show }
}

it('同型号单品页按版式预选整款及细节，前页无标注场景只提示，其他型号不混入', () => {
  const { show, draft, product } = setup()
  for (const photos of [show(), show(product)]) {
    expect(photos.map((p) => [p.page, p.asset.id, p.role, p.auto])).toEqual([
      [23, 'product', 'style', true],
      [23, 'detail', 'detail', true],
      [22, 'scene', 'scene', false],
    ])
  }
  expect(draft.item.pages).toEqual([23])
  expect(draft.item.form.pictures).toEqual([])
})

it('命中单款单品图时补选同页通高场景图，不带入相邻页或其他候选已选图', () => {
  const { task, draft, product, detail } = setup()
  detail.width = 4600
  const hit = { asset: product, page: 23, candidate: draft.id, score: 92 }
  const selected = () => visualPhotos(task, draft, { ...hit, photos: [hit] }).map(p => [p.page, p.role])
  expect(selected()).toEqual([[23, 'style'], [23, 'scene']])
  task.book.workspace!.references = { 2: [{ page: 23, image: 0 }] }
  expect(selected()).toEqual([[23, 'style']])
})

it('多款目录只显示唯一比对图，不会展示其他商品或同页整图', () => {
  const { task, draft, show, product } = setup()
  const directory = page(25, 'B1101', 'Ｂ-１１０５', 'B1106')
  const blackTable = asset('blackTable')
  directory.images = [blackTable, asset('other')]
  draft.item.pages = [25]
  draft.item.model = 'B1105'
  task.book.pages.push(directory)
  expect(show()).toEqual([])
  expect(relatedPhotos(task, draft, undefined, [blackTable])).toEqual([
    expect.objectContaining({ asset: blackTable, role: 'style', auto: false }),
  ])
  expect(show(product)).toEqual([])
  expect(show(directory.preview)).toEqual([])
  expect(show(blackTable)).toEqual([expect.objectContaining({ asset: blackTable, role: 'style', auto: true })])
  directory.hints[0].image = 0
  expect(show(blackTable)).toEqual([])
  expect(relatedPhotos(task, draft, undefined, [blackTable])).toEqual([])
  directory.hints[0].image = null
  directory.hints[0].model = 'B1105'
  expect(show(blackTable)).toEqual([])
})

it('排除异款图、其他候选的引用以及被使用图片的同内容副本', () => {
  const { task, show, product, detail, scene } = setup()
  const work = task.book.workspace!
  work.references = { 2: [{ page: 23, image: 0 }] }
  work.frames.push({ ...frame(23, product.id, fullBox), owner: 2 })
  scene.images[0].hash = detail.hash
  expect(show(product)).toEqual([])
})

it('单品页和相邻无标注页的重复图片优先取单品页，跳过与解析失败的页面不参与', () => {
  const { task, scene, info, show, product } = setup()
  scene.images[0].hash = product.hash
  expect(show().map((p) => p.asset.id)).toEqual(['product', 'detail'])
  task.book.workspace!.skipped.push(23)
  expect(show()).toEqual([])
  task.book.workspace!.skipped = []
  info.failure = '解析失败'
  expect(show()).toEqual([])
})

it('等高并排图、两个无标注场景、型号与图片位置冲突都不按版式预选', () => {
  const { info, scene, detail, show } = setup()
  info.hints[0].image = 0
  expect(show().some((p) => p.auto)).toBe(false)
  info.hints[0].image = null
  detail.matrix![3] = 246
  scene.images.push(asset('otherScene'))
  expect(show().map((p) => [p.asset.id, p.auto])).toEqual([
    ['product', false],
    ['detail', false],
  ])
})

it('单型号单图仅在存在明确单品图时预选，不预选整页图', () => {
  const { info, product, show } = setup()
  info.images = [product]
  expect(show().filter((p) => p.auto)).toEqual([expect.objectContaining({ asset: product, role: 'style' })])
  info.images = []
  expect(show(info.preview).some((p) => p.auto)).toBe(false)
})
