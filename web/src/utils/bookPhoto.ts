import { pdf } from '@/api/pdfEntry'
import type { Asset, Draft, Page, Task } from '@/types/pdfEntry'
import { normal } from './entryBook'
import { angledOriginal } from './pdfEntry'

const side = 96
const cells = 16
type Feature = { ratio: number; pixels: number[] }
type Suggestion = { asset: Asset; reason: string }
type PhotoResult = { suggestion?: Suggestion; alternatives?: Asset[]; reason: string }
// 仅随当前画册缓存缩小后的特征，不持有图片或原始数据。
const cache = new WeakMap<Asset, Feature | null>()

function feature(img: HTMLImageElement): Feature | undefined {
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = side
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  if (!ctx) return
  ctx.imageSmoothingQuality = 'high'
  ctx.fillStyle = '#fff'
  ctx.fillRect(0, 0, side, side)
  ctx.drawImage(img, 0, 0, side, side)
  const data = ctx.getImageData(0, 0, side, side).data
  let left = side,
    top = side,
    right = -1,
    bottom = -1
  let darkest = 255,
    lightest = 0
  // 表格缩略图与画册图留白不同。先在白底上定位主体，再按相对坐标采样。
  for (let i = 0; i < side * side; i++) {
    const k = 4 * i
    const light = (data[k] + data[k + 1] + data[k + 2]) / 3
    darkest = Math.min(darkest, light)
    lightest = Math.max(lightest, light)
    if (light > 237) continue
    const x = i % side,
      y = Math.floor(i / side)
    left = Math.min(left, x)
    top = Math.min(top, y)
    right = Math.max(right, x)
    bottom = Math.max(bottom, y)
  }
  const w = right + 1 - left,
    h = bottom + 1 - top
  if (lightest - darkest < 28 || Math.min(w, h) < cells) return
  // 整格取均值，避免边缘刚好落在单个采样点上，让缩略图和高清图的轮廓出现假差异。
  const pixels: number[] = []
  for (let y = 0; y < cells; y++) {
    const y0 = top + Math.floor((y * h) / cells)
    const y1 = top + Math.floor(((y + 1) * h) / cells)
    for (let x = 0; x < cells; x++) {
      const x0 = left + Math.floor((x * w) / cells)
      const x1 = left + Math.floor(((x + 1) * w) / cells)
      let r = 0,
        g = 0,
        b = 0
      for (let row = y0; row < y1; row++) {
        for (let col = x0; col < x1; col++) {
          const k = 4 * (row * side + col)
          r += data[k]
          g += data[k + 1]
          b += data[k + 2]
        }
      }
      const count = (x1 - x0) * (y1 - y0)
      pixels.push(r / count, g / count, b / count)
    }
  }
  return { pixels, ratio: (img.naturalWidth * w) / (img.naturalHeight * h) }
}

function distance(a: Feature, b: Feature) {
  let color = 0,
    shape = 0
  for (let i = 0; i < a.pixels.length; i++) {
    const x = a.pixels[i],
      y = b.pixels[i]
    color += Math.abs(x - y) / 255
    shape += Math.abs(Math.max(0, x - 205) - Math.max(0, y - 205)) / 50
  }
  return (color + shape * 0.5) / a.pixels.length + Math.abs(Math.log(a.ratio / b.ratio)) * 0.25
}

async function read(src: string, signal?: AbortSignal) {
  const img = new Image()
  const abort = () => img.removeAttribute('src')
  signal?.addEventListener('abort', abort, { once: true })
  try {
    img.src = src
    await img.decode()
    if (!signal?.aborted) return feature(img)
  } finally {
    signal?.removeEventListener('abort', abort)
  }
}

function recommended(asset: Asset, reason: string): PhotoResult {
  return { suggestion: { asset, reason }, reason }
}

/** 只推荐本页原图，型号和图片分开判断，说明为何需要人工选图。 */
export async function explainPhoto(
  task: Task,
  draft: Draft,
  page: Page,
  excelSrc?: string,
  signal?: AbortSignal,
): Promise<PhotoResult> {
  const { item } = draft
  const cancelled = { reason: '已取消图片比对' }
  if (signal?.aborted) return cancelled
  if (page.failure) return { reason: '画册页读取失败，请重新解析该页' }
  if (!item.pages.includes(page.number)) return { reason: '本页不在该款来源中，请手动核对图片' }
  const model = normal(item.model)
  const hints = page.hints.filter((h) => model && normal(h.model) === model)
  if (hints.length > 1) return { reason: '本页有多处相同型号，请按规格选图' }
  const hint = hints[0]
  const near = hint?.image == null ? undefined : page.images[hint.image]
  const blocked = new Set<string>()
  for (const h of page.hints) {
    if (h !== hint && h.image != null) blocked.add(page.images[h.image]?.id)
  }
  const work = task.book.workspace
  for (const [key, refs] of Object.entries(work?.references ?? {})) {
    if (+key === item.key) continue
    for (const ref of refs) if (ref.page === page.number) blocked.add(page.images[ref.image]?.id)
  }
  for (const f of work?.frames ?? []) {
    if (f.owner != null && f.owner !== item.key) blocked.add(f.source)
  }
  // 没有明确邻图时仍把异款图纳入相似度对照，避免把次相似的空闲图误当成首选。
  const assets = [...new Map(page.images.map((a) => [a.id, a])).values()].filter(
    (a) =>
      a.id !== page.preview?.id && a.id !== page.thumbnail?.id && !angledOriginal(a) && (!near || !blocked.has(a.id)),
  )
  const occupied = { reason: '对应图片已关联其他款或靠近其他型号，请核对原页' }
  if (near && blocked.has(near.id)) return occupied
  if (!assets.length || (near && !assets.some((a) => a.id === near.id)))
    return { reason: '未提取到可直接使用的单品图，请从原页裁剪' }
  if (assets.every((a) => blocked.has(a.id))) return occupied
  if (!excelSrc) {
    if (near && (page.hints.length === 1 || page.images.length > 1))
      return recommended(near, '按画册型号位置推荐，请核对图片')
    return { reason: '缺少 Excel 首图，画册位置也无法确定对应图，请手动选图' }
  }
  try {
    const sample = await read(excelSrc, signal)
    if (signal?.aborted) return cancelled
    if (!sample) return { reason: 'Excel 首图主体不清晰，请手动核对画册图片' }
    const ranked: { asset: Asset; diff: number }[] = []
    // 每页最多 32 张图，限制同时解码的原图数，切换商品时终止后续请求。
    for (let i = 0; i < assets.length; i += 3) {
      if (signal?.aborted) return cancelled
      await Promise.all(
        assets.slice(i, i + 3).map(async (asset) => {
          if (!cache.has(asset)) {
            const value = await read(pdf.image(task, asset.id), signal)
            if (!signal?.aborted) cache.set(asset, value ?? null)
          }
          const value = cache.get(asset)
          if (value) ranked.push({ asset, diff: distance(sample, value) })
        }),
      )
    }
    const [first, second] = ranked.sort((a, b) => a.diff - b.diff)
    if (signal?.aborted) return cancelled
    if (!first) return { reason: '画册图片主体不清晰，请查看原页' }
    if (blocked.has(first.asset.id)) return occupied
    if (near && near.id !== first.asset.id) return { reason: '型号旁的图片和最相似的图不同，请核对原页' }
    const distant = first.diff > (near ? 0.18 : 0.1)
    const ambiguous = second && second.diff - first.diff < 0.05
    if (distant || ambiguous) {
      // 目录中的视角差异、同款不同尺寸会影响分数。只展示接近的参考图，不进入自动采纳。
      const alternatives =
        hint && !near && page.hints.length > 1
          ? ranked
              .slice(0, 2)
              .filter(({ asset, diff }) => !blocked.has(asset.id) && diff <= 0.25 && diff - first.diff < 0.05)
              .map(({ asset }) => asset)
          : []
      return {
        alternatives,
        reason: distant ? '本页图片与 Excel 首图差异较大，请手动选图' : '有多张相似图片，请核对颜色和规格后选图',
      }
    }
    return recommended(first.asset, near ? '型号位置与 Excel 图片相符' : '与 Excel 首图相似')
  } catch {
    // 图片不可用时保留手工选图，不用另一张图代替。
    return signal?.aborted ? cancelled : { reason: '图片加载失败，请重试或从原页选图' }
  }
}
