import guidance from '@/config/sixDimGuidance.json'
import type { DictItem, SixDimTypeProfile } from '@/types/dict'
import { sixDimValues } from './sixDimLabels'

const terms = new Map(Object.entries(guidance.terms))
const types = new Map(Object.entries(guidance.types))

/** 仅对表单实际选中的标准码即时提醒。历史别名由服务端结合当前字典核对。 */
export function configurationReview(
  category: string | null | undefined,
  type: string | null | undefined,
  tags: Record<string, string | string[]>,
  dicts: Record<string, DictItem[]>
) {
  const bases = sixDimValues(tags.D)
  if (category === 'DK' && bases.includes('DK-板式落地侧板') && sixDimValues(tags.C).includes('DK-无明显侧件')) {
    return '同时选了无明显侧件和板式落地侧板。请核对该规格的侧板是否落地承重。'
  }
  if (category === 'OF' && bases.includes('OF-三脚') && bases.includes('OF-五星滚轮')) {
    return '同时选了三脚和五星滚轮。请核对底架支脚数，分别确认不同版本的轮组。'
  }
  if (category === 'FC' && type && type !== 'MOBILE_CART') {
    const selected = ['A', 'F'].flatMap(dim => sixDimValues(tags[dim]).flatMap(code => {
      if (!cartTerms.has(code)) return []
      if (code === 'FC-柜式' && equipmentCabinets.has(type)) return []
      const item = dicts[dim]?.find(d => d.dictCode === code && d.status !== 'disabled')
      const review = terms.get(dim + ':' + code)
      return item && review && item.dictName === review.name && item.remark?.trim() === review.base
        ? [item.dictName] : []
    }))
    if (selected.length) return '「' + selected.join('、') + '」的释义涉及设备推车。请核对当前柜体的实际部件和用途。'
  }
  return ''
}

const cartTerms = new Set(['FC-柜式', 'FC-升降', 'FC-旋转', 'FC-收纳', 'FC-可拆托盘'])
const equipmentCabinets = new Set(['TV_STAND', 'APPLIANCE_TALL_UNIT', 'MODULAR_STORAGE_SYSTEM'])

/** 仅对当前字典原文提供录入提示。保留人工维护的释义，不修改入库值和模型提示。 */
export function entryTermHint(key: string, item: DictItem) {
  const review = terms.get(key)
  const current = item.remark?.trim() || null
  if (review && review.name === item.dictName && review.base === current) return review.hint
  return current
}

export function entryTypeHint(type: string | undefined | null, profiles: SixDimTypeProfile[]) {
  const review = type && types.get(type)
  if (!review) return
  const profile = profiles.find(p => p.code === review.profile)
  if (profile?.dims[review.dim]?.description === review.base) return review
}

/** 只收录实际返回且已启用的选项。材质与面料始终以带来源的编码区分。 */
export function entryTermIndex(dicts: Record<string, DictItem[]>) {
  const index = new Map<string, { label: string; hint: string | null }>()
  for (const [dim, items] of Object.entries(dicts)) {
    for (const item of items) {
      if (item.status === 'disabled') continue
      const key = `${dim}:${item.dictCode}`
      const source = dim === 'material' ? ' · 材质' : dim === 'fabric' ? ' · 面料' : ''
      if (source || terms.has(key) || item.remark?.trim()) {
        index.set(key, { label: item.dictName + source, hint: entryTermHint(key, item) })
      }
    }
  }
  return index
}

/** 使用当前可选项过滤，避免改类型后仍显示旧选项的解释。 */
export function selectedTermNotes(
  index: ReturnType<typeof entryTermIndex>, dim: string, selected: string[], options: { value: string }[]
) {
  const allowed = new Set(options.map(option => option.value))
  return selected.flatMap(value => {
    if (!allowed.has(value)) return []
    const item = index.get(dim === 'E' ? value : dim + ':' + value)
    return item?.hint ? [item.label + '　' + item.hint] : []
  })
}
