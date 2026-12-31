import { metreWarning, sizeHint, sourceUnit } from './entryDisplay'
import type { EntryBook, EntryTask } from '@/types/entryTask'
import type { Candidate, Draft, Hint, Page, Workspace } from '@/types/pdfEntry'
import type { PriceColumnImportMode } from '@/types/product'

export const fields = {
  externalCode: '型号',
  productName: '品名',
  dimensions: '尺寸',
  materialTags: '材质',
  colorPrimaryName: '颜色',
}
export type Field = keyof typeof fields
export type Facts = Partial<Record<Field, string | null>> & { sizeUnit?: string; sizeHeader?: string }

/** 转表后尺寸偶尔落入材质列。只提示复核，不推断单位或改写单元格。 */
const sizeTriple = /^\d{2,4}[x×*]\d{2,4}[x×*]\d{2,4}(?:[/-]\d{2,4})?(?:H|mm|cm)?$/i
export function sizeInMaterial(value?: string | null) {
  const text = (value || '').normalize('NFKC').replace(/\s+/g, '')
  if (/^\d{1,2}(?:\.\d{1,2})?米$/.test(text)) return true
  if (text.startsWith('内尺寸')) {
    const parts = text.replace(/^内尺寸:?/, '').split(/外展尺寸:?/)
    return parts.length === 2 && parts.every(part => sizeTriple.test(part))
  }
  return sizeTriple.test(text.replace(/\(此尺寸有误差\)$/, ''))
}

/** 只提取标签所在行，空型号不能消费下一行品名。 */
export function labelledIdentity(raw?: string | null) {
  const code = raw?.match(/^[^\S\r\n]*(?:厂家|产品)?型号[^\S\r\n]*[:：][^\S\r\n]*([^\s,，;；]*)/m)
  if (!code) return
  const name = raw?.match(/^[^\S\r\n]*(?:品名|产品名称)[^\S\r\n]*[:：][^\S\r\n]*([^\r\n]+)/m)
  return { externalCode: code[1] || null, productName: name?.[1].trim() || null }
}

/** 联合对照只拆有明确型号前缀的复合列。编辑时仍保留同一原始单元格。 */
export function bookIdentity(raw?: string | null): Facts {
  const labelled = labelledIdentity(raw)
  if (labelled) return labelled
  const value = (raw ?? '').normalize('NFKC').trim()
    .replace(/^([a-zA-Z0-9][a-zA-Z0-9_-]{1,30})[ \t]*(?:\r\n?|\n)[ \t]*([A-Za-z]{0,16}\p{Script=Han}.*)$/u, '$1 $2')
  if (/[\r\n]/.test(value)) return { externalCode: null, productName: value }
  const prefix = value.match(/^[A-Za-z]{1,5}-[A-Za-z]{1,5}\d{1,5}(?=\p{Script=Han})/u)
  let index = prefix?.[0].length ?? -1
  if (!prefix) {
    // 与 ExcelRowFields 的分隔顺序一致，保留品名内的斜杠与空格。
    for (const separator of [' ', '/', '\\', '|', '、']) {
      index = value.indexOf(separator)
      if (index > 0 && index < value.length - 1) break
    }
  }
  if (index > 0) {
    const code = value.slice(0, index).trim()
    const name = value.slice(index + (prefix ? 0 : 1)).trim()
    if (/^(?=.*\d)[a-zA-Z0-9][a-zA-Z0-9_-]{1,30}$/.test(code) && /^[A-Za-z]{0,16}\p{Script=Han}/u.test(name))
      return { externalCode: code, productName: name }
  }
  return { externalCode: null, productName: value }
}

/** 每个报价列都展示原始值、清洗当前值和本次用途。清空后不得回退到原表金额。 */
export function bookPrices(
  roles: Record<string, PriceColumnImportMode | 'review'>,
  raw: Record<string, string | null>,
  current: (header: string) => string | null,
  omitted: boolean,
) {
  return Object.entries(roles).map(([header, role]) => {
    const value = current(header)?.trim() || ''
    const usage = { factory: '含税出厂价', sales: '销售价（不导入）', review: '待确认', none: '不导入' }[role]
    const state =
      role !== 'factory' ? usage : omitted ? '含税出厂价 · 已停用' : value ? usage : '含税出厂价 · 空值不建报价'
    return { header, original: raw[header] || '—', current: value || '—', state }
  })
}

/** 拆款键只在工作簿内分配。保留保存过的分组，避免跨画册复用成功或已重试的账本记录。 */
export function splitKey(book: EntryBook, task: EntryTask | undefined, candidate: string) {
  const saved = task?.form.book
  const used = new Set([...Object.keys(book.rows).map(Number), ...(task?.drafts.flatMap((d) => d.rows) || [])])
  if (saved?.task === book.task) {
    const old = Object.entries(saved.rows).find(([key, m]) => +key < 0 && m.candidate === candidate)
    if (old && !book.rows[+old[0]]) return +old[0]
  }
  let key = -1
  while (used.has(key)) key--
  return key
}

/** 目录的下一行可能已是下一组标题。只读同一型号所在首行的「系列 · 品名 | 英文」。 */
function catalogName(h: Hint | undefined, item: Candidate) {
  const saved = item.form.productName
  if (!h?.model || h.model !== item.model || item.verified || saved !== h.name) return saved
  const line = h.raw?.trim().split(/[\r\n]/, 1)[0]
  const title = line?.match(/^(\S+)\s+[^·|｜]{1,24}·\s*([\p{Script=Han}]{2,12})\s*[|｜]\s*[a-z]/iu)
  if (!title || normal(title[1]) !== normal(item.model)) return saved
  return !saved || !line.includes(saved) ? title[2] : saved
}

/** 规格去重、排序或拆分后仍按规格 ID 找到原页。旧草稿仅在原始来源可唯一定位时采用提示。 */
export function variantFacts(
  item: Candidate,
  pages: Map<number, Page>,
  origins: Workspace['variantHints'],
  dict: { color: Map<string, string>; material: Map<string, string> },
): Facts[] {
  const f = item.form
  return f.variants.map((v) => {
    const origin = origins?.[v.id]
    const page = origin?.page ?? Number(v.source?.match(/^PDF P(\d+)\b/)?.[1])
    const hints = item.pages.includes(page) ? pages.get(page)?.hints || [] : []
    const raw = (h: Hint) => h.raw?.slice(0, 240) || ''
    // 旋转后重解析可能改变同页提示顺序，先核对原文再使用页内序号。
    const indexed = origin && hints[origin.index]
    const matches =
      origin && indexed && raw(indexed) === origin.raw
        ? [indexed]
        : hints.filter((h) =>
            origin ? raw(h) === origin.raw : v.source === 'PDF P' + page + (h.raw ? ' · ' + raw(h) : ''),
          )
    const h = matches.length === 1 ? matches[0] : undefined
    const single = f.variants.length === 1
    return {
      externalCode: item.model,
      productName: catalogName(h, item),
      dimensions: v.size ? v.size + (v.unit || '') : h?.size ? h.size + (h.unit || '') : null,
      materialTags: v.material
        ? dict.material.get(v.material) || v.material
        : (single && f.materialTags.map((m) => dict.material.get(m) || m).join('、')) || h?.material || null,
      colorPrimaryName: v.color
        ? dict.color.get(v.color) || v.color
        : (single && f.colorPrimaryName) || h?.color || null,
    }
  })
}

/** 只从有明确单位的三维主体提取深度。二轴或缺单位时保留未比对状态。 */
export function depthMm(value?: string | null, unit?: string) {
  const normalized = sizeHint(value || '', unit)
  const match = normalized.match(/^\d+ × (\d+) × \d+ mm$/)
  return match && Number(match[1]) > 0 ? Number(match[1]) : undefined
}

export function depthComparison(excel?: number, book?: number, skipped = false) {
  if (skipped) return '未比对 · 已跳过本行'
  if (!excel || !book) return '未比对 · 缺少有单位的三维或画册深度'
  return (excel === book ? '深度一致' : '深度差异') + ' · Excel ' + excel + ' mm / 画册 ' + book + ' mm'
}

export function normal(value?: string | null) {
  return (value || '')
    .normalize('NFKC')
    .toUpperCase()
    .replace(/[\s‐‑–—_-]/g, '')
}

/** 保留可编辑的原文。行选单位优先于表头，正文自带单位与行选冲突时不作等值判定。 */
export function bookSize({ dimensions, sizeUnit, sizeHeader }: Facts) {
  const raw = dimensions?.trim().normalize('NFKC').replace(/✕/g, '×')
  if (!raw) return {}
  const explicit = sourceUnit(raw)
  if (sizeUnit && explicit && sizeUnit !== explicit)
    return { conflict: true, note: '原文与本行所选单位 ' + sizeUnit + ' 冲突' }
  const unit = explicit || sizeUnit || sourceUnit(sizeHeader || '')
  if (!unit || !['mm', 'cm', 'm'].includes(unit)) return { note: '单位未明确' }
  const value = sizeHint(raw, unit)
  if (value === metreWarning) return { conflict: true, note: metreWarning }
  if (!/^Φ?\d+(?: × \d+){1,2} mm$/.test(value) || /座高|坐高|扶手高/.test(raw)) return { note: '请核对完整尺寸' }
  return { value, note: explicit ? '' : (sizeUnit ? '本行单位 ' : '表头单位 ') + unit }
}

/** 比较用于排序，始终由操作员决定关联、选图及字段取舍。 */
export function compareBook(sheet: Facts, pdf: Facts, similarity?: number) {
  const edition = (value?: string | null) => normal(value).match(/([A-Z]{1,2})款$|[（(]([圆方])[）)]$/)?.[0]
  const leftEdition = edition(sheet.productName),
    rightEdition = edition(pdf.productName)
  const differentEdition = !!leftEdition && !!rightEdition && leftEdition !== rightEdition
  const same: Field[] = [],
    conflicts: Field[] = []
  let score = 0
  for (const key of Object.keys(fields) as Field[]) {
    const a = sheet[key]?.trim(),
      b = pdf[key]?.trim()
    const measure = key === 'dimensions' ? bookSize(sheet) : undefined
    if (measure?.conflict) {
      conflicts.push(key)
      continue
    }
    if (!a || !b) continue
    if (key === 'materialTags' && (sizeInMaterial(a) || sizeInMaterial(b))) continue
    const left = measure ? measure.value : normal(a)
    const right = key === 'dimensions' ? bookSize(pdf).value : normal(b)
    if (left && left === right) {
      same.push(key)
      score += { externalCode: 80, productName: 20, dimensions: 15, materialTags: 4, colorPrimaryName: 4 }[key]
    } else {
      conflicts.push(key)
      if (key === 'externalCode') score -= 40
      if (key === 'productName' && left && right && Math.min(left.length, right.length) >= 3 &&
        (left.includes(right) || right.includes(left))) score += 10
    }
  }
  if (similarity != null && similarity >= 85) score += Math.round((similarity - 80) * 1.5)
  if (differentEdition) score -= 50
  const manual =
    differentEdition ||
    conflicts.includes('externalCode') ||
    // 同一画册可能重复使用型号。缺少同名款时，不能把同号的另一款列为唯一建议。
    conflicts.includes('productName') ||
    conflicts.includes('colorPrimaryName') ||
    !(same.includes('externalCode') || same.includes('productName'))
  return { same, conflicts, score, similarity, manual }
}

/** 即使仅预览也不为并列、异色和分款冲突替用户挑选图片。 */
export function suggestedBook(items: { value: string; score: number; manual: boolean }[]) {
  const first = items[0]
  return first && !first.manual && first.score > 0 && first.score !== items[1]?.score ? first.value : undefined
}

export function hasBookQuotes(draft: Draft) {
  return draft.item.form.variants.some(v => v.quotes.length || v.bundles?.length || v.parts.length)
}

/** 取载入时其他工作表已占用的候选，当前工作表解除自己的关联后仍可对照。 */
export function occupiedByOthers(drafts: Draft[], saved?: EntryBook) {
  const own = new Set(Object.values(saved?.rows ?? {}).map(m => m.candidate))
  return new Set(drafts.filter(d => d.joined && !own.has(d.id)).map(d => d.id))
}

/** 本地手工核对保留全部候选，只有文字对照需要先排除不可外发的草稿。 */
export function bookTextOptions<T extends { d: Draft }>(ranked: T[], occupied: Set<string>) {
  return ranked.filter(({ d }) => d.id && !d.target && !d.item.excluded &&
    (d.state === 'ready' || d.state === 'failed') && !occupied.has(d.id) && !hasBookQuotes(d)).slice(0, 12)
}

/** 仅在浏览器内比较小图的水平亮度梯度，纯色图不产生匹配分。 */
export async function fingerprint(src: string) {
  const img = new Image()
  img.src = src
  await img.decode()
  const canvas = document.createElement('canvas')
  canvas.width = 9
  canvas.height = 8
  const ctx = canvas.getContext('2d')!
  ctx.fillStyle = '#fff'
  ctx.fillRect(0, 0, 9, 8)
  ctx.drawImage(img, 0, 0, 9, 8)
  const data = ctx.getImageData(0, 0, 9, 8).data
  const luminance = (i: number) => data[4 * i] * 0.299 + data[4 * i + 1] * 0.587 + data[4 * i + 2] * 0.114
  return Array.from({ length: 64 }, (_, i) => {
    const j = i + Math.floor(i / 8)
    return luminance(j + 1) - luminance(j)
  })
}

export function similarity(a: number[], b: number[]) {
  const scale = Math.hypot(...a) * Math.hypot(...b)
  if (!scale || a.length !== b.length) return
  return Math.round(100 * Math.max(0, a.reduce((sum, v, i) => sum + v * b[i], 0) / scale))
}
