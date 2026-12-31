import type { SupplementPhoto, SupplementTarget } from '@/types/entryTask'
import type { Asset, Page } from '@/types/pdfEntry'
import { visualScore, visualThreshold, type VisualFeature } from './bookVisual'
import { factoryNumberKey } from './entryMediaReview'
import { angledOriginal, isPageBackground, orderedImages } from './pdfEntry'

export type ModelHint = string | string[] | null
type Input = { feature?: VisualFeature; filename?: string; model?: ModelHint; hash?: string }
type Match = { target?: string; reason: string; duplicate?: boolean; confident?: boolean; unidentified?: boolean }
type Source = { asset: Asset; model?: ModelHint; wholePage?: boolean }

// 非型号文字、空格、下划线可以分隔文件名。保留型号中的连字符和小数点，避免 B1104 命中 B1104-02。
function includesCode(stem: string, code: string) {
  for (let i = stem.indexOf(code); i >= 0; i = stem.indexOf(code, i + code.length)) {
    if (!/[A-Z0-9][.-]?$/.test(stem.slice(0, i)) && !/^[.-]?[A-Z0-9]/.test(stem.slice(i + code.length)))
      return true
  }
  return false
}

/** 仅对本批可编辑的商品比图。按商品合并多条来源，保留不同商品间的重号与共图歧义。 */
export function createSupplementMatcher(targets: SupplementTarget[], samples: Map<string, VisualFeature>) {
  const codes = new Map<string, Set<string>>()
  const hashes = new Map<string, Set<string>>()
  const products = new Set(targets.map((item) => item.target))
  function index(map: Map<string, Set<string>>, key: string, target: string) {
    if (!key) return
    if (!map.has(key)) map.set(key, new Set())
    map.get(key)!.add(target)
  }
  for (const item of targets) {
    for (const value of [item.code, ...item.models]) index(codes, factoryNumberKey(value), item.target)
    for (const hash of item.hashes) index(hashes, hash, item.target)
  }

  return ({ feature, filename, model, hash }: Input): Match => {
    const hints = (Array.isArray(model) ? model : [model]).map(factoryNumberKey).filter(Boolean)
    const unknown = hints.some(hint => !codes.has(hint))
    const found = new Set<string>()
    for (const hint of hints) for (const id of codes.get(hint) ?? []) found.add(id)
    if (filename) {
      const stem = factoryNumberKey(filename).replace(/\.(?:JPE?G|PNG|GIF|BMP)$/, '')
      for (const [code, ids] of codes) {
        if (/\d/.test(code) && includesCode(stem, code)) for (const id of ids) found.add(id)
      }
    }
    const [named] = found
    const existing = hash && hashes.get(hash)
    if (existing) {
      if (found.size > 1 || (named && !existing.has(named)) || unknown)
        return { reason: '其他商品已有此图，请核对' }
      const target = named || (existing.size === 1 ? [...existing][0] : undefined)
      return { target, duplicate: true, reason: '商品已有此图' }
    }
    if (unknown) return { reason: '画册型号未全部匹配，请核对' }
    if (found.size > 1) return { reason: '型号对应多款商品，请核对' }

    let best = 0, second = 0, closest = ''
    if (feature) {
      for (const target of products) {
        const sample = samples.get(target)
        if (!sample) continue
        const score = visualScore(feature, sample)
        if (score > best) {
          second = best
          best = score
          closest = target
        } else second = Math.max(second, score)
      }
    }
    if (best >= visualThreshold) {
      if (best - second < 2) return { reason: '多款主图相似，请核对' }
      if (named && named !== closest) return { reason: '型号与主图不符，请核对' }
      return { target: closest, confident: true, reason: named ? '型号和主图相符' : '主图相似度 ' + Math.round(best) + '%' }
    }
    if (named) return { target: named, confident: true, reason: hints.length ? '画册型号一致' : '文件名与型号或编码一致' }
    return { reason: '未找到匹配商品，请手动选择', unidentified: true }
  }
}

/** 重复来源可以补齐未知型号。出现相反证据时撤销自动配对，保留手选和已保存的结果。 */
export function mergeSupplementMatch(previous: SupplementPhoto, match: Match, wholePage?: boolean) {
  if (wholePage) previous.wholePage = true
  if (previous.manual || previous.result === 'saved' || (previous.result === 'duplicate' && match.duplicate)) return
  const conflict = !match.duplicate && !match.target && !match.unidentified
  const different = previous.target && match.target && previous.target !== match.target
  if (conflict || different || (previous.wholePage && !previous.result)) {
    previous.result = undefined
    previous.target = undefined
    previous.reason = previous.wholePage ? '整页预览，请手动配对' : different ? '同图对应不同型号，请核对' : match.reason
    previous.unidentified = false
    previous.checked = false
  } else if (previous.unidentified && !previous.target && match.confident && match.target) {
    previous.target = match.target
    previous.reason = match.reason
    previous.checked = true
  }
}

/** 有些实拍图在画册中只改变了分辨率。仅从另一来源的明确配对推荐，不用推荐结果继续推断。 */
export function relatedSuggestions(rows: SupplementPhoto[], features: Map<number, VisualFeature>) {
  const samples = rows.filter(p => p.target && (p.checked || p.result === 'saved') && !p.wholePage && features.has(p.key))
  const uploads = samples.filter(p => !('pdfTask' in p.source))
  const book = samples.filter(p => 'pdfTask' in p.source)
  const related = new Map<number, string>()
  for (const row of rows) {
    if (!row.unidentified || row.manual || row.target || row.wholePage || row.result) continue
    const feature = features.get(row.key)
    if (!feature) continue
    const candidates = new Set<string>()
    for (const sample of 'pdfTask' in row.source ? uploads : book) {
      if (visualScore(feature, features.get(sample.key)!) >= visualThreshold) candidates.add(sample.target!)
      if (candidates.size > 1) break
    }
    if (candidates.size === 1) related.set(row.key, [...candidates][0])
  }
  return related
}

/** 按阅读顺序展示原图。型号提示引用的是原始下标，不能用排序后的序号猜测归属。 */
export function pdfSupplementSources(page: Page): Source[] {
  if (page.failure || !page.preview) return []
  const originals = new Map<string, Asset>()
  const backgrounds = new Set<string>()
  for (const { asset } of orderedImages(page)) {
    if (angledOriginal(asset) || asset.id === page.preview.id || asset.id === page.thumbnail?.id) continue
    const key = asset.hash || asset.id
    if (isPageBackground(page, asset)) backgrounds.add(key)
    if (!originals.has(key)) originals.set(key, asset)
  }
  if (!originals.size) return [{ asset: page.preview, wholePage: true }]
  return [...originals].map(([key, asset]) => {
    if (backgrounds.has(key)) return { asset, wholePage: true }
    const models = new Set<string>()
    for (const hint of page.hints) {
      if (hint.image == null) {
        if (page.images.length !== 1 || page.hints.length !== 1) continue
      } else {
        const image = page.images[hint.image]
        if (!image || (image.hash || image.id) !== key) continue
      }
      const code = factoryNumberKey(hint.model)
      if (code) models.add(code)
    }
    // 多个厂号可能是同款不同规格。保留每条提示，让匹配器按商品归属判断是否冲突。
    const values = [...models]
    return { asset, model: values.length > 1 ? values : values[0] ?? null }
  })
}
