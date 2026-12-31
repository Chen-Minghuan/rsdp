import { pdf } from '@/api/pdfEntry'
import type { SupplementSource, SupplementTarget } from '@/types/entryTask'
import type { Page, Task } from '@/types/pdfEntry'
import { decodeVisual, readVisual, type VisualFeature } from '@/utils/bookVisual'
import { scanImages } from '@/utils/bookVisualMatch'
import { createSupplementMatcher, pdfSupplementSources, type ModelHint } from '@/utils/supplementMatch'

export interface IncomingPhoto {
  title: string
  src: string
  original: string
  source: SupplementSource
  hash?: string
  model?: ModelHint
  wholePage?: boolean
}

export const photoFormats = ['image/jpeg', 'image/png', 'image/gif', 'image/bmp']
export const coverUrl = (id: string) => '/api/v1/images/' + encodeURIComponent(id)
export const failureText = (e: unknown) => e instanceof Error ? e.message : '读取失败，请重试'

/** 局域网 HTTP 可能没有 Web Crypto，最终去重仍由服务端负责。 */
async function fingerprint(file: File) {
  if (!globalThis.crypto?.subtle) return
  const bytes = await crypto.subtle.digest('SHA-256', await file.arrayBuffer())
  return Array.from(new Uint8Array(bytes), n => n.toString(16).padStart(2, '0')).join('')
}

export async function localPhoto(file: File, signal: AbortSignal) {
  if (!photoFormats.includes(file.type)) throw new Error('仅支持 JPG、PNG、GIF、BMP 图片和 PDF 画册')
  if (file.size > 10 * 1024 * 1024) throw new Error('单张图片不能超过 10 MB')
  const src = URL.createObjectURL(file)
  try {
    const feature = await decodeVisual(src, signal)
    const hash = await fingerprint(file)
    return { photo: { title: file.name, source: file, src, original: src, hash }, feature }
  } catch {
    URL.revokeObjectURL(src)
    throw new Error('无法读取，请检查图片是否损坏')
  }
}

export function releasePhoto({ source, src }: Pick<IncomingPhoto, 'source' | 'src'>) {
  if (!('pdfTask' in source)) URL.revokeObjectURL(src)
}

/** 已有主图只在第一次比对时读取，后续追加文件时按最新主图 ID 复用。 */
export async function prepareMatcher(
  targets: SupplementTarget[], cache: Map<string, VisualFeature>, signal: AbortSignal, progress: (text: string) => void,
) {
  const ids = new Set(targets.flatMap(t => t.imageId && !cache.has(t.imageId) ? [t.imageId] : []))
  let count = 0
  await scanImages([...ids], signal, async id => {
    const feature = await readVisual(coverUrl(id), signal)
    if (feature) cache.set(id, feature)
    progress('正在比对商品主图 ' + ++count + ' / ' + ids.size)
  })
  const samples = new Map<string, VisualFeature>()
  for (const t of targets) {
    const feature = t.imageId && cache.get(t.imageId)
    if (feature) samples.set(t.target, feature)
  }
  return createSupplementMatcher(targets, samples)
}

function pagePhotos(task: Task, page: Page) {
  return pdfSupplementSources(page).map(({ asset, model, wholePage }, index, list): IncomingPhoto => {
    const original = pdf.image(task, asset.id)
    const position = list.length > 1 ? ' · 图 ' + (index + 1) : ''
    return {
      title: task.book.name + ' · 第 ' + page.number + ' 页' + position,
      original, src: original + '?thumbnail=true', model, wholePage, hash: asset.hash,
      source: { pdfTask: task.task, page: page.number, asset: asset.id },
    }
  })
}

export interface BookQueue {
  task: Task
  pages: number[]
}

export async function uploadBook(file: File, progress: (text: string) => void, signal: AbortSignal): Promise<BookQueue> {
  progress('正在上传 ' + file.name)
  const task = await pdf.upload(file, n => progress('正在上传 ' + file.name + ' · ' + n + '%'), signal)
  return { task, pages: Array.from({ length: task.book.count }, (_, index) => index + 1) }
}

/** 同一画册逐页递增修订号，暂停和页面失败均保留已读图片，重试时先同步服务端进度。 */
export async function readBook(
  queue: BookQueue, resume: boolean, signal: AbortSignal, paused: () => boolean,
  progress: (text: string) => void, accept: (photos: IncomingPhoto[]) => Promise<void>,
) {
  if (resume) queue.task = await pdf.resume(queue.task.task)
  const task = queue.task
  const failed: number[] = []
  try {
    while (queue.pages.length && !signal.aborted && !paused()) {
      const n = queue.pages[0]
      progress('正在匹配 ' + task.book.name + ' · 第 ' + n + ' / ' + task.book.count + ' 页')
      let page = task.book.pages.find(p => p.number === n)
      if (!page || page.failure) {
        page = await pdf.parse(task, n, 0, !!page, signal)
        task.revision++
      }
      if (signal.aborted) break
      if (page.failure) failed.push(n)
      else await accept(pagePhotos(task, page))
      queue.pages.shift()
    }
  } finally {
    queue.pages.unshift(...failed)
  }
  return failed
}
