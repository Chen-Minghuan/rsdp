import { afterEach, expect, it, vi } from 'vitest'
import type { Page, Task, Draft, Workspace } from '@/types/pdfEntry'
import { explainPhoto } from './bookPhoto'

vi.mock('@/api/pdfEntry', () => ({
  pdf: { image: (_: Task, id: string) => id },
}))

function example() {
  const page = {
    number: 25,
    hints: [
      { model: 'B1101', image: 1 },
      { model: 'Ｂ-1102', image: 0 },
    ],
    images: [{ id: 'black' }, { id: 'white' }, { id: 'wood' }],
    preview: { id: 'page' },
  } as Page
  const draft = { item: { model: 'B1102', key: 6, pages: [25] } } as Draft
  const work = { frames: [], references: {} } as unknown as Workspace
  const task = { book: { workspace: work } } as Task
  return { page, draft, task, work }
}

afterEach(() => vi.unstubAllGlobals())

function images() {
  let src = ''
  const decode = vi.fn(async (id: string) => {
    if (id === 'failed') throw new Error('图片不可读')
  })
  vi.stubGlobal(
    'Image',
    class {
      naturalWidth = 250
      naturalHeight = 100
      src = ''
      decode() {
        return decode(this.src)
      }
      removeAttribute() {
        this.src = ''
      }
    },
  )
  const ctx = {
    fillRect() {},
    drawImage(img: HTMLImageElement) {
      src = img.src
    },
    getImageData(_: number, __: number, w: number, h: number) {
      const data = new Uint8ClampedArray(w * h * 4).fill(255)
      const padding = src === 'excel' ? 6 : 2
      const light = src === 'wood' ? 168 : src === 'flat' ? 255 : src === 'white' ? 215 : 30
      // 深色台面有细碎亮纹，缩略图将其抹平。模拟点采样刚好落在亮纹上的情况。
      const stripes = Array.from({ length: 16 }, (_, i) => padding + Math.floor(((i + 0.5) * (w - 2 * padding)) / 16))
      for (let y = padding; y < h - padding; y++) {
        for (let x = padding; x < w - padding; x++) {
          const k = 4 * (y * w + x)
          data.fill(src === 'marble' && stripes.includes(x) ? 100 : light, k, k + 3)
        }
      }
      return { data }
    },
  }
  vi.stubGlobal('document', {
    createElement: () => ({ getContext: () => ctx }),
  })
  return decode
}

it('没有表格原图时只给出唯一型号邻图，同页异款共用邻图时不猜测', async () => {
  const { page, draft, task } = example()
  expect((await explainPhoto(task, draft, page)).suggestion?.asset).toBe(page.images[0])
  page.hints[0].image = 0
  expect((await explainPhoto(task, draft, page)).suggestion).toBeUndefined()
  page.hints[0].model = 'B1102'
  expect((await explainPhoto(task, draft, page)).suggestion).toBeUndefined()
})

it('多款目录里 B1105 没有邻图，高清台面亮纹与 Excel 缩略图的采样差异不应漏配', async () => {
  images()
  const { page, draft, task } = example()
  page.hints[1] = { ...page.hints[1], model: 'B1105', image: null }
  draft.item.model = 'B1105'
  page.images[0].id = 'marble'
  const result = await explainPhoto(task, draft, page, 'excel')
  expect(result.suggestion?.asset).toBe(page.images[0])
  expect(result.reason).toBe('与 Excel 首图相似')
})

it('说明缺图、图片冲突、差异过大和多图相似，保留人工判断', async () => {
  images()
  const { page, draft, task } = example()
  page.hints[1].image = null
  expect((await explainPhoto(task, draft, page)).reason).toContain('缺少 Excel 首图')
  expect((await explainPhoto(task, draft, { ...page, images: [] }, 'excel')).reason).toContain('原页裁剪')
  expect((await explainPhoto(task, draft, page, 'failed')).reason).toContain('加载失败')
  expect((await explainPhoto(task, draft, page, 'flat')).reason).toContain('主体不清晰')
  page.hints[1].image = 1
  expect((await explainPhoto(task, draft, page, 'excel')).reason).toContain('其他款')
  page.hints[1].image = 2
  expect((await explainPhoto(task, draft, page, 'excel')).reason).toContain('最相似的图不同')
  expect((await explainPhoto(task, draft, page, 'white')).reason).toContain('差异较大')
  page.hints[1].image = 0
  page.images.push({ ...page.images[0], id: 'second' })
  expect((await explainPhoto(task, draft, page, 'excel')).reason).toContain('多张相似')
})

it('忽略留白和画册排列顺序，邻图缺失时用首图比对，切换时复用本页特征', async () => {
  const decode = images()
  const { page, draft, task } = example()
  page.hints[1].image = null
  page.images.reverse()
  expect((await explainPhoto(task, draft, page, 'excel')).suggestion?.asset).toBe(page.images[2])
  page.hints[1].image = 2
  expect((await explainPhoto(task, draft, page, 'excel')).suggestion?.asset).toBe(page.images[2])
  expect(decode.mock.calls.filter(([id]) => id === 'black')).toHaveLength(1)
})

it('型号邻图与实物不同、候选过近、颜色不同、空白和加载失败都保留手选', async () => {
  images()
  const { page, draft, task } = example()
  page.hints[1].image = 2
  expect((await explainPhoto(task, draft, page, 'excel')).suggestion).toBeUndefined()
  page.hints[1].image = 0
  for (const src of ['white', 'flat', 'failed']) {
    expect((await explainPhoto(task, draft, page, src)).suggestion).toBeUndefined()
  }
  page.images.push({ ...page.images[0], id: 'near-black' })
  expect((await explainPhoto(task, draft, page, 'excel')).suggestion).toBeUndefined()
})

it('缺少邻图时，其他型号占用了相似图也不能推荐次选', async () => {
  images()
  const { page, draft, task } = example()
  page.hints[1].image = null
  page.hints[0].image = 0
  page.images.push({ ...page.images[0], id: 'near-black' })
  expect((await explainPhoto(task, draft, page, 'excel')).suggestion).toBeUndefined()
})

it('同页缺少明确邻图时只展示最接近的两张参考图，不能作为自动推荐', async () => {
  images()
  const { page, draft, task } = example()
  page.hints[1].image = null
  page.images.push({ ...page.images[0], id: 'near-black' })
  const result = await explainPhoto(task, draft, page, 'excel')
  expect(result.suggestion).toBeUndefined()
  expect(result.alternatives?.map((p) => p.id)).toEqual(['black', 'near-black'])
  page.hints[0].image = 0
  expect((await explainPhoto(task, draft, page, 'excel')).alternatives).toBeUndefined()
})

it('异款已经引用或裁剪的原图、其他页面和已取消请求不推荐', async () => {
  const decode = images()
  const { page, draft, task, work } = example()
  work.references = { 5: [{ page: 25, image: 0 }] }
  expect((await explainPhoto(task, draft, page, 'excel')).suggestion).toBeUndefined()
  work.references = {}
  work.frames.push({
    owner: 5,
    page: 25,
    source: 'black',
  } as Workspace['frames'][number])
  expect((await explainPhoto(task, draft, page, 'excel')).suggestion).toBeUndefined()
  work.frames = []
  expect((await explainPhoto(task, draft, page, 'excel', AbortSignal.abort())).suggestion).toBeUndefined()
  expect((await explainPhoto(task, draft, { ...page, number: 24 }, 'excel')).suggestion).toBeUndefined()
  expect(decode).not.toHaveBeenCalled()
  const controller = new AbortController()
  const pending = explainPhoto(task, draft, page, 'excel', controller.signal)
  controller.abort()
  expect((await pending).suggestion).toBeUndefined()
  expect(decode).toHaveBeenCalledTimes(1)
})
