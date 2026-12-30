import type { Advice, Form, Variant } from '@/types/singleEntry'
import { reviewSuggestions } from './entryReview'
import { roles } from './entryOptions'
import { productMaterials, type MaterialOption } from './productMaterials'

export const newId = () =>
  'new-' + Array.from(crypto.getRandomValues(new Uint32Array(4)), (n) => n.toString(16).padStart(8, '0')).join('')
export const fresh = (id: string) => id.startsWith('new-')
export function variant(copy?: Variant): Variant {
  return {
    name: '',
    material: null,
    color: null,
    size: null,
    sizeCode: null,
    unit: 'mm',
    source: null,
    kind: 'single',
    structure: null,
    direction: null,
    parameters: null,
    ...copy,
    status: 'active',
    bundles: [],
    id: newId(),
    quotes: [],
    parts: [],
    assemblyFactory: null
  }
}
export function blank(): Form {
  return {
    productName: null,
    categoryCode: null,
    positioningLabel: null,
    productLevel: null,
    colorPrimaryName: null,
    productTypeCode: null,
    sixDimTags: {},
    materialTags: [],
    fabricTags: [],
    sceneTags: [],
    warrantyYears: null,
    variants: [variant()],
    pictures: [],
    protectedFields: [],
    vectorize: false
  }
}

export function protect(f: Form, key: string) {
  if (!f.protectedFields.includes('/' + key)) f.protectedFields.push('/' + key)
}
export function applyAdvice(f: Form, a: Advice) {
  const color = a.colorPrimaryName?.trim()
  const usableColor = color && color.length <= 64 && !/^(?:\/|-|未知|无|不确定|无法判断|待识别|null|unknown|N\/A)$/i.test(color)
  const tags = reviewSuggestions(a)
  const free = (key: string) => !f.protectedFields.includes('/' + key)
  if (!f.categoryCode && free('categoryCode')) f.categoryCode = a.categoryCode
  if (f.categoryCode !== a.categoryCode) return []
  if (a.suggestedStyle && !f.positioningLabel && free('positioningLabel')) f.positioningLabel = a.suggestedStyle
  if (a.suggestedType && !f.productTypeCode && free('productTypeCode')) f.productTypeCode = a.suggestedType
  if (usableColor && !f.colorPrimaryName && free('colorPrimaryName')) f.colorPrimaryName = color
  for (const [key, values] of Object.entries(tags)) {
    if (free('sixDimTags') && free('sixDimTags/' + key) && !f.sixDimTags[key]?.length && values?.length)
      f.sixDimTags[key] = [...values]
  }
  return [a.categoryCode, a.suggestedStyle, a.suggestedType, usableColor ? color : undefined,
    ...Object.entries(tags).flatMap(([axis, values]) =>
      values.map(value => a.sixDimCertainty?.[axis] === 'inferred' ? value + '（推测）' : value)),
    a.sixDimWarning].filter(Boolean)
}

export function issues(form: Form, editing: boolean, allowedLevels?: string[], originalLevel?: string | null) {
  const result: { id: string; text: string }[] = []
  if (!editing && (!form.categoryCode || !form.positioningLabel || !form.productLevel))
    result.push({ id: 'basic', text: '请选择品类、风格或职级、产品等级' })
  if (allowedLevels?.length && (!editing || form.productLevel !== originalLevel) &&
      form.productLevel && !allowedLevels.includes(form.productLevel))
    result.push({ id: 'basic', text: '请选择归属工厂具备的产品等级' })
  const modules = form.variants.filter((v) => v.kind === 'module').flatMap((v) => v.quotes)
  form.variants.forEach((v, i) => {
    const report = (reason: string) => result.push({ id: v.id, text: '规格 ' + (i + 1) + ' · ' + reason })
    for (const b of v.bundles || []) {
      if (!b.supply && !b.parts.length) report('模块计价必须保留明细')
      if (b.parts.some((p) => !p.quote || modules.some((q) => q.id === p.quote && q.factory !== b.factory)))
        report('请重新选择同厂模块')
    }
    if (fresh(v.id) && (!v.name?.trim() || !v.material)) report('请补全名称、主材质')
    if (fresh(v.id) && v.kind !== 'single' && !v.structure?.trim()) report('请填写结构')
    if (fresh(v.id) && v.kind === 'bundle' && !v.parts.length && !v.quotes.length) report('请添加整套报价或组合明细')
    if (
      v.parts.some(
        (p) => !v.assemblyFactory || !modules.some((q) => q.id === p.quote && q.factory === v.assemblyFactory)
      )
    )
      report('请重新选择同厂模块')
    if (v.quotes.some((q) => fresh(q.id) && (!q.factory || !q.material || !q.price || q.price <= 0)))
      report('请补齐工厂、材质和含税出厂价')
  })
  return result
}

const names: Record<string, string> = {
  productName: '名称',
  categoryCode: '品类',
  positioningLabel: '风格 / 职级',
  productLevel: '等级',
  colorPrimaryName: '主色',
  productTypeCode: '二级类型',
  sixDimTags: '六维',
  materialTags: '材质',
  fabricTags: '面料',
  sceneTags: '场景',
  warrantyYears: '保修年限',
  name: '规格名',
  size: '尺寸',
  unit: '单位',
  sizeCode: '尺寸码',
  material: '主材质',
  color: '颜色',
  source: '来源',
  structure: '结构',
  direction: '方向',
  parameters: '绘图参数',
  price: '含税出厂价'
}
function display(value: unknown): string {
  if (Array.isArray(value)) return value.join('、') || '空'
  if (value && typeof value === 'object')
    return (
      Object.entries(value)
        .map(([k, v]) => k + ' ' + display(v))
        .join(' / ') || '空'
    )
  return String(value ?? '') || '空'
}
export function differences(before: Form, form: Form) {
  const lines: string[] = []
  function compare<T extends object>(scope: string, a: T, b: T) {
    for (const k of Object.keys(names)) {
      if (!(k in b)) continue
      const x = display(a[k as keyof T]),
        y = display(b[k as keyof T])
      if (x !== y) lines.push(scope + names[k] + '　' + x + ' → ' + y)
    }
  }
  compare('款式 · ', before, form)
  if (form.vectorize && !before.vectorize) lines.push('补齐封面检索向量 · 已完成或正在处理时跳过')
  for (const v of form.variants) {
    const old = before.variants.find((o) => o.id === v.id)
    if (!old) lines.push('新增规格 · ' + v.name + ' ' + display(v.size) + ' ' + v.material)
    else {
      compare(old.name + ' · ', old, v)
      const state = (s?: string) => (s === 'delete' ? '删除' : s === 'inactive' ? '停用' : '启用')
      if (state(v.status) !== state(old.status))
        lines.push(old.name + ' · ' + state(old.status) + ' → ' + state(v.status))
      for (const b of v.bundles || []) {
        const prev = old.bundles?.find((x) => x.id === b.id)
        if (prev && JSON.stringify(b.parts) !== JSON.stringify(prev.parts)) {
          const parts = (f: Form, items: Variant['parts']) =>
            items
              .map((p) => {
                const owner = f.variants.find((x) => x.quotes.some((q) => q.id === p.quote))
                return [
                  owner?.name,
                  owner?.quotes.find((q) => q.id === p.quote)?.configuration || p.quote.slice(-6),
                  '×' + p.quantity
                ].join(' ')
              })
              .join('、') || '无明细'
          lines.push(v.name + ' · ' + b.factory + ' 组合 · ' + parts(before, prev.parts) + ' → ' + parts(form, b.parts))
        }
      }
    }
    for (const q of v.quotes) {
      const prev = old?.quotes.find((o) => o.id === q.id)
      const prefix = [v.name, q.factory, q.configuration].filter(Boolean).join(' · ') + ' · '
      if (prev) compare(prefix, prev, q)
      else lines.push(prefix + '新增含税报价 ¥' + q.price)
    }
  }
  function picture(f: Form, p: Form['pictures'][number]) {
    return (
      (roles.find((r) => r.value === p.role)?.label || p.role) +
      ' ' +
      p.id.split(':')[0].slice(-8) +
      ' · ' +
      (p.targets.map((id) => f.variants.find((v) => v.id === id)?.name).join('、') || '整款') +
      (p.primary ? '（主图）' : '')
    )
  }
  const same = (a: Form['pictures'][number], b: Form['pictures'][number]) =>
    a.id === b.id && a.role === b.role && a.primary === b.primary && a.targets.join() === b.targets.join()
  for (const p of before.pictures)
    if (!form.pictures.some((o) => same(o, p))) lines.push('解除 · ' + picture(before, p))
  for (const p of form.pictures) if (!before.pictures.some((o) => same(o, p))) lines.push('绑定 · ' + picture(form, p))
  const order = (f: Form) => Array.from(new Set(f.pictures.map((p) => assetKey(p.id))))
  const a = order(before),
    b = order(form)
  if (a.filter((id) => b.includes(id)).join() !== b.filter((id) => a.includes(id)).join())
    lines.push('图片排序 · ' + b.map((id) => id.slice(-6)).join(' → '))
  return lines
}

/** 复制新品和续办旧新品草稿时先分开标签与原文，不携带原款其他说明。 */
export function newProductMaterials(source: Form, options: MaterialOption[]) {
  const { codes, source: text } = productMaterials(source.materialTags, options, source.description)
  return { materialTags: codes, description: text ? '材质原文 · ' + text : undefined }
}

export function copyProduct(source: Form, options: MaterialOption[]): Form {
  const copy: Form = JSON.parse(JSON.stringify(source))
  return {
    ...copy, ...newProductMaterials(copy, options),
    variants: copy.variants.map((v) => variant(v)), pictures: [], vectorize: false
  }
}

export const assetKey = (id: string) => id.split(':')[0]
export function movePicture(f: Form, from: number, to: number) {
  const pics = f.pictures
  if (!pics[from] || !pics[to] || from === to) return
  const group = assetKey(pics[from].id),
    anchor = assetKey(pics[to].id)
  if (group === anchor) return
  const moving = pics.filter((p) => assetKey(p.id) === group)
  const rest = pics.filter((p) => assetKey(p.id) !== group)
  let index = rest.findIndex((p) => assetKey(p.id) === anchor)
  if (from < to) while (index < rest.length && assetKey(rest[index].id) === anchor) index++
  rest.splice(index, 0, ...moving)
  f.pictures = rest
}

/** 按选择顺序上传。失败项留在当前页面，重试不重传成功项。 */
export async function uploadPictures(files: File[], accept: (file: File) => Promise<void>, signal?: AbortSignal) {
  const failed: { file: File; reason: string; retry: boolean }[] = []
  for (const file of files) {
    if (signal?.aborted) break
    if (!file.type.startsWith('image/') || file.size > 10 * 1024 * 1024) {
      failed.push({
        file,
        reason: file.type.startsWith('image/') ? '超过 10 MiB，请选择较小的原图副本' : '请选择图片文件',
        retry: false
      })
      continue
    }
    try {
      await accept(file)
    } catch (e) {
      if (signal?.aborted) break
      const code =
        e instanceof Error ? ('code' in e ? Number(e.code) : 'status' in e ? Number(e.status) : undefined) : undefined
      if (code === 403 || code === 401) throw e
      failed.push({ file, reason: e instanceof Error ? e.message : '上传失败', retry: true })
    }
  }
  return failed
}
