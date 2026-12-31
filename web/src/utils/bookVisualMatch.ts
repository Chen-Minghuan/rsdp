import type { Asset, Draft, Task } from '@/types/pdfEntry'
import { readablePages } from './bookGallery'
import { readVisual, visualScore, visualThreshold, type VisualFeature } from './bookVisual'
import { normal } from './entryBook'
import { angledOriginal, isPageBackground, orderedImages } from './pdfEntry'

type Hit = { candidate: string; page: number; asset: Asset; score: number }
export type VisualHit = Hit & { photos: Hit[] }
type Source = { page: number; asset: Asset; owners: Draft[] }
type Sample = { sources: Source[]; owners: Draft[]; feature: VisualFeature }

// 在比图前只排除无效来源。目录可能一款多图，不能按图片和标题的数组下标直接配对。
function sources(task: Task): Source[] {
  const byPage = new Map<number, Draft[]>()
  for (const d of task.drafts) {
    for (const n of d.item.pages) {
      if (!byPage.has(n)) byPage.set(n, [])
      byPage.get(n)!.push(d)
    }
  }
  const frames = new Map<string, Set<number>>()
  for (const f of task.book.workspace?.frames ?? []) {
    if (f.owner == null) continue
    const key = f.page + ':' + f.source
    if (!frames.has(key)) frames.set(key, new Set())
    frames.get(key)!.add(f.owner)
  }
  return readablePages(task).flatMap((page) => {
    const drafts = byPage.get(page.number) ?? []
    if (!drafts.length) return []
    const ordered = orderedImages(page)
    return ordered.flatMap(({ asset, index }, position) => {
      if (angledOriginal(asset) || isPageBackground(page, asset) ||
        asset.id === page.preview.id || asset.id === page.thumbnail?.id) return []
      const owner = frames.get(page.number + ':' + asset.id)
      const refs = drafts.filter((d) =>
        task.book.workspace?.references?.[d.item.key]?.some((r) => r.page === page.number && r.image === index),
      )
      const hint =
        page.hints.find((h) => h.image === index) ??
        (ordered.length === page.hints.length ? page.hints[position] : undefined)
      const marked = hint?.model ? drafts.filter((d) => normal(d.item.model) === normal(hint.model)) : []
      const owners = owner
        ? drafts.filter((d) => owner.has(d.item.key))
        : refs.length
          ? refs
          : marked.length
            ? marked
            : drafts
      return [{ asset, page: page.number, owners }]
    })
  })
}

/** 只有同一张目录图无法确定来源时，才用完整型号或系列号消歧。 */
function ownerOf(owners: Draft[], code: string) {
  if (owners.length === 1) return owners[0]
  if (!code) return
  const exact = owners.filter((d) => normal(d.item.model) === code)
  if (exact.length === 1) return exact[0]
  const series = owners.filter((d) => {
    const model = normal(d.item.model)
    return model.length >= 4 && code.startsWith(model)
  })
  if (series.length === 1) return series[0]
}

/** 并发数限制同时解码的图片数量。同一素材在一次扫描中只取一次。 */
export async function scanImages<T>(items: T[], signal: AbortSignal, run: (item: T) => Promise<void>) {
  let next = 0
  async function worker() {
    while (!signal.aborted && next < items.length) await run(items[next++])
  }
  await Promise.all(Array.from({ length: Math.min(4, items.length) }, worker))
}

/** 同一画册只保存缩略特征，原图仍在最终选图时按需读取。 */
export async function visualIndex(
  task: Task,
  src: (asset: Asset) => string,
  signal: AbortSignal,
  features: Map<string, VisualFeature>,
) {
  // PDF 内相同内容复用素材 ID。按图打分，保留每次出现的页码和归属供型号消歧。
  const unique = new Map<string, Source[]>()
  for (const source of sources(task)) {
    const key = source.asset.hash || source.asset.id
    if (!unique.has(key)) unique.set(key, [])
    unique.get(key)!.push(source)
  }
  await scanImages([...unique], signal, async ([key, occurrences]) => {
    if (features.has(key)) return
    const feature = await readVisual(src(occurrences[0].asset), signal)
    if (feature) features.set(key, feature)
  })
  const samples: Sample[] = []
  for (const [key, occurrences] of unique) {
    const feature = features.get(key)
    if (!feature) continue
    const owners = [...new Set(occurrences.flatMap(s => s.owners))]
    samples.push({ sources: occurrences, owners, feature })
  }
  // 合并单元格的多行共用一次排序，型号只在图片达标后用来定位目录中的来源。
  const ranked = new WeakMap<VisualFeature, { sample: Sample; score: number }[]>()
  // 未命中时可沿用文字规则。不同款的不同图片过于接近时返回 null，要求人工核对。
  function match(feature: VisualFeature, model?: string | null): VisualHit | null | undefined {
    const code = normal(model)
    if (!ranked.has(feature)) {
      const found = []
      for (const sample of samples) {
        const score = visualScore(feature, sample.feature)
        if (score >= visualThreshold) found.push({ sample, score })
      }
      ranked.set(
        feature,
        found.sort((a, b) => b.score - a.score),
      )
    }
    const photos: Hit[] = []
    for (const { sample, score } of ranked.get(feature)!) {
      const owner = ownerOf(sample.owners, code)
      const best = photos[0]
      if (!owner || owner.target || owner.item.excluded) {
        if (!best || best.score - score < 2) return null
        continue
      }
      if (best && owner.id !== best.candidate) {
        if (best.score - score < 2) return null
        continue
      }
      // 同一目录页可能展示多个尺寸。每页只取最接近的一张，跨页保留不同原图。
      const source = sample.sources.find(s => s.owners.includes(owner))
      if (source && !photos.some(p => p.page === source.page))
        photos.push({ candidate: owner.id, page: source.page, asset: source.asset, score })
    }
    if (photos.length) return { ...photos[0], photos }
  }
  // 人工排序同样取候选中最接近的单张原图，低于自动采纳线的也可供比较。
  function rank(feature: VisualFeature) {
    const scores: Record<string, number> = {}
    for (const { owners, feature: other } of samples) {
      const score = Math.round(visualScore(feature, other))
      for (const d of owners) scores[d.id] = Math.max(scores[d.id] ?? 0, score)
    }
    return scores
  }
  return { match, rank }
}
