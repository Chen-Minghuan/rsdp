import { pdf } from '@/api/pdfEntry'
import { single } from '@/api/singleEntry'
import type { Task } from '@/types/pdfEntry'
import type { Facts } from '@/utils/entryBook'
import { readVisual, visualScore, type VisualFeature } from '@/utils/bookVisual'
import { scanImages, visualIndex, type VisualHit } from '@/utils/bookVisualMatch'
import { getRailImage } from './bookThumbnails'
import type { ReviewRow } from './useBookQueue'

/** 自动扫描和按首图排序共用当前画册的缩略特征，保存草稿和补读页面时只读取新图。 */
export function createBookIndex() {
  let current: string | undefined
  let features = new Map<string, VisualFeature>()
  return (task: Task, signal: AbortSignal) => {
    if (current !== task.task) {
      current = task.task
      features = new Map()
    }
    return visualIndex(task, (asset) => pdf.image(task, asset.id) + '?thumbnail=true', signal, features)
  }
}

/** 先读列表实际展示的商品图。共图只解码一次，无可用首图时无需加载画册。 */
export async function scanBook(
  task: Task,
  rows: ReviewRow[],
  facts: Map<number, Facts>,
  signal: AbortSignal,
  index: ReturnType<typeof createBookIndex>,
) {
  const hits = new Map<number, VisualHit | null>()
  const samples = new Map<number, VisualFeature>()
  const shared = new Map<string, Promise<VisualFeature | undefined>>()
  await scanImages(rows, signal, async ({ value, thumbnail }) => {
    if (!thumbnail) return
    const src = await getRailImage(thumbnail).catch(() => '')
    if (!src || signal.aborted) return
    if (!shared.has(src)) shared.set(src, readVisual(src, signal))
    const sample = await shared.get(src)
    if (sample) samples.set(value, sample)
  })
  if (samples.size && !signal.aborted) {
    const { match } = await index(task, signal)
    for (const [n, sample] of samples) {
      if (signal.aborted) break
      const hit = match(sample, facts.get(n)?.externalCode)
      if (hit !== undefined) hits.set(n, hit)
    }
  }
  return hits
}

/** 手动排序也使用画册商品图。没有可提取原图时，可对比已存的裁剪图。 */
export async function rankBook(
  task: Task,
  src: string,
  signal: AbortSignal,
  index: ReturnType<typeof createBookIndex>,
) {
  const sample = await readVisual(src, signal)
  if (!sample) return {}
  const scores = (await index(task, signal)).rank(sample)
  await scanImages(task.drafts, signal, async (draft) => {
    if (draft.target || draft.item.excluded || scores[draft.id] != null) return
    const picture = draft.item.form.pictures[0]
    if (!picture) return
    const other = await readVisual(single.image(picture.id), signal)
    if (other) scores[draft.id] = Math.round(visualScore(sample, other))
  })
  return scores
}
