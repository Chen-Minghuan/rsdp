import { expect, it, vi } from 'vitest'
import type { Draft, Frame, Page, Task, Workspace } from '@/types/pdfEntry'
import { applyBookPlans, prepareBookPicture, type PhotoPlan } from './bookAdoption'
import { fullBox, type GalleryRole } from './bookGallery'
import type { RelatedPhoto } from './bookRelated'
import { candidate, frame } from './pdfEntry'

const asset = (id: string) => ({ id, hash: 'hash-' + id, width: 1200, height: 800 })

function page(number: number, ...ids: string[]): Page {
  return {
    number,
    images: ids.map(asset),
    preview: asset('page' + number),
    thumbnail: asset('thumb' + number),
    rotation: 0,
    correction: 0,
    text: '',
    hints: [],
    sampled: [],
    failure: null,
  }
}

function photo(page: number, id: string, role: GalleryRole): RelatedPhoto {
  return { page, asset: asset(id), role, auto: role !== 'scene', reason: '' }
}

function setup() {
  const work: Workspace = {
    page: 25,
    handled: [22, 23, 25],
    skipped: [],
    frames: [],
    declinedPhotos: { other: { 8: 'prior' } },
  }
  const desk = candidate([], 25)
  desk.id = 'table'
  const cabinet = candidate([desk], 23)
  cabinet.id = 'cabinet'
  const task: Task = {
    task: 'book',
    revision: 7,
    running: null,
    drafts: [desk, cabinet],
    book: {
      count: 29,
      name: 'AB2',
      workspace: work,
      pages: [page(25, 'table'), page(23, 'front', 'closeup'), page(22, 'room')],
    },
  }
  const plans = new Map<number, PhotoPlan>([
    [8, { candidate: desk.id, photos: [photo(25, 'table', 'style')] }],
    [
      52,
      {
        candidate: cabinet.id,
        photos: [photo(23, 'front', 'style'), photo(23, 'closeup', 'detail'), photo(22, 'room', 'scene')],
      },
    ],
  ])
  const crop = vi.fn(async (_task: Task, f: Frame) => ({ id: 'pic-' + f.source, hash: 'hash-' + f.source }))
  const save = vi.fn(
    async (t: Task, drafts: Draft[], workspace: Workspace): Promise<Task> => ({
      ...t,
      revision: t.revision + 1,
      drafts,
      book: { ...t.book, workspace },
    }),
  )
  const alive = vi.fn(() => true)
  const progress = vi.fn()
  const apply = (declined: Record<number, string> = {}) =>
    applyBookPlans(task, plans, 'sheet', declined, { crop, save }, alive, progress)
  return { task, work, desk, cabinet, plans, apply, save, crop, progress, alive }
}

it('跨行采纳只保存一次，保留现有主图、实际来源页和用户调整的用途', async () => {
  const { task, cabinet, apply, crop, save, progress } = setup()
  const existing = { id: 'existing', role: 'style', primary: true, targets: [] }
  cabinet.item.form.pictures.push(existing)
  const original = structuredClone(task)
  const { saved, matches } = await apply()
  expect(crop).toHaveBeenCalledTimes(4)
  expect(save).toHaveBeenCalledTimes(1)
  expect(save.mock.calls[0][0]).toBe(task)
  expect(progress.mock.calls).toEqual([
    [1, 4],
    [2, 4],
    [3, 4],
    [4, 4],
  ])
  expect(saved.revision).toBe(8)
  expect(saved.drafts[1].item.pages).toEqual([23, 22])
  expect(saved.drafts[1].item.form.pictures[0]).toEqual(existing)
  expect(saved.book.workspace!.frames.map((f) => [f.owner, f.page, f.source])).toEqual([
    [1, 25, 'table'],
    [2, 23, 'front'],
    [2, 23, 'closeup'],
    [2, 22, 'room'],
  ])
  expect(matches[8]).toEqual({
    candidate: 'table',
    sourceRow: 8,
    checked: true,
    pictures: { 'pic-table': { role: 'style', primary: false, targets: [] } },
  })
  expect(matches[52]).toEqual({
    candidate: 'cabinet',
    sourceRow: 52,
    checked: true,
    pictures: {
      'pic-front': { role: 'style', primary: false, targets: [] },
      'pic-closeup': { role: 'detail', primary: false, targets: [52] },
      'pic-room': { role: 'scene', primary: false, targets: [52] },
    },
  })
  expect(task).toEqual(original)
})

it('同一商品已有完整原图时仅复用已保存图片，不重复裁图或改写画册', async () => {
  const { task, desk, plans, work, apply, crop, save } = setup()
  plans.delete(52)
  desk.item.form.pictures.push({ id: 'stored', role: 'detail', primary: false, targets: [] })
  work.frames.push({ ...frame(25, 'table', fullBox), owner: desk.item.key, picture: 'stored' })
  const { saved, matches } = await apply()
  expect(saved).toBe(task)
  expect(matches[8].pictures.stored).toEqual({ role: 'style', targets: [], primary: false })
  expect(desk.item.form.pictures[0].role).toBe('detail')
  expect(crop).not.toHaveBeenCalled()
  expect(save).not.toHaveBeenCalled()
})

it('预选后指定同一整图或重复选框复用已保存结果，不将局部框和整图混同', async () => {
  const { plans, apply, crop } = setup()
  plans.delete(52)
  const { saved } = await apply()
  const work = saved.book.workspace!
  const draft = saved.drafts[0]
  const use = (box: Frame['box']) => {
    const f = frame(25, 'table', box)
    return prepareBookPicture(draft, work, f, 'style', 8, () => crop(saved, f))
  }
  expect(await use({ ...fullBox })).toEqual({ id: 'pic-table', added: false })
  expect(crop).toHaveBeenCalledTimes(1)
  const part = { ...fullBox, width: 0.5 }
  crop.mockResolvedValueOnce({ id: 'part', hash: 'half' })
  expect(await use(part)).toEqual({ id: 'part', added: true })
  expect(await use({ ...part })).toEqual({ id: 'part', added: false })
  expect(crop).toHaveBeenCalledTimes(2)
  expect(work.frames).toHaveLength(2)
})

it('拒绝默认补图即使没有采纳项也单独记在当前批次，恢复时保留其他表的拒绝记录', async () => {
  const { plans, work, apply, save, crop } = setup()
  plans.clear()
  const declined = { 8: 'table' }
  const { saved, matches } = await apply(declined)
  expect(saved.book.workspace!.declinedPhotos).toEqual({ other: { 8: 'prior' }, sheet: declined })
  expect(matches).toEqual({})
  expect(crop).not.toHaveBeenCalled()
  work.declinedPhotos!.sheet = declined
  await apply(declined)
  expect(save).toHaveBeenCalledTimes(1)
  const restored = await apply()
  expect(restored.saved.book.workspace!.declinedPhotos).toEqual({ other: { 8: 'prior' } })
  expect(save).toHaveBeenCalledTimes(2)
})

it('已入库、已排除、有独立组合报价、重复使用的画册款均不能提交整批选图', async () => {
  for (const change of [
    (d: Draft) => (d.target = 'rspu'),
    (d: Draft) => (d.item.excluded = '跳过'),
    (d: Draft) => d.item.form.variants[0].parts.push({ quote: 'independent', quantity: 1 }),
    (d: Draft) => (d.state = 'running'),
  ]) {
    const { desk, apply, save, crop } = setup()
    change(desk)
    await expect(apply()).rejects.toThrow('第 8 行')
    expect(save).not.toHaveBeenCalled()
    expect(crop).not.toHaveBeenCalled()
  }
  const { plans, apply, save } = setup()
  plans.set(52, plans.get(8)!)
  await expect(apply()).rejects.toThrow('第 52 行')
  expect(save).not.toHaveBeenCalled()
})

it('来源已变、跳过页及同一候选的重复内容都中止保存', async () => {
  for (const change of ['hash', 'page', 'duplicate']) {
    const { task, plans, work, apply, save, crop } = setup()
    if (change === 'hash') plans.get(52)!.photos[0].asset.hash = 'old'
    if (change === 'page') work.skipped.push(22)
    if (change === 'duplicate') crop.mockImplementation(async (_task, f) => ({ id: 'pic-' + f.source, hash: 'same' }))
    const original = structuredClone(task)
    await expect(apply()).rejects.toThrow('第 52 行')
    expect(save).not.toHaveBeenCalled()
    expect(task).toEqual(original)
  }
})

it('图片准备中途失败或切换任务时不提交部分结果，保存失败也不修改原工作区', async () => {
  for (const failure of ['crop', 'cancel', 'save', 'task']) {
    const { task, apply, save, crop, alive } = setup()
    const original = structuredClone(task)
    if (failure === 'crop') crop.mockRejectedValueOnce(new Error('图片读取失败'))
    if (failure === 'cancel')
      crop.mockImplementationOnce(async () => {
        alive.mockReturnValue(false)
        return { id: 'temp', hash: 'hash' }
      })
    if (failure === 'save') save.mockRejectedValueOnce(new Error('保存失败'))
    if (failure === 'task') save.mockResolvedValueOnce({ ...task, task: 'another' })
    await expect(apply()).rejects.toThrow()
    expect(save).toHaveBeenCalledTimes(failure === 'crop' || failure === 'cancel' ? 0 : 1)
    expect(task).toEqual(original)
  }
})
