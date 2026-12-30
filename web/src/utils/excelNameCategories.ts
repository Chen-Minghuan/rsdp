import type { DictItem } from '@/types/dict'

/** 只补充家具报价表中语义明确的整词。现场字典已有的品类/别名优先。 */
export const excelCategoryAliases: Record<string, string[]> = {
  茶几: ['咖啡桌', '角几', '角桌', '边几', '装饰桌', '玄关桌', '玄关台', '靠墙窄桌', '窄边桌', '玄关台/窄边桌'],
  '书桌/写字台': ['书桌', '写字台', '写字桌'],
  柜类: ['电视柜', '床头柜', '斗柜', '装饰柜', '餐边柜', '玄关柜', '衣柜', '书柜'],
  餐桌: ['方餐桌', '长餐桌', '圆餐桌']
}

/** 搜索全部启用品类。优先项只用于同级重名消歧，不覆盖更明确的字典名称。 */
export function excelNameCategoryMatcher(categories: DictItem[], preferredCodes: string[]) {
  const preferred = new Set(preferredCodes)
  const names = new Map<string, Set<string>>()
  const aliases = new Map<string, Set<string>>()
  const synonyms = new Map<string, Set<string>>()
  const key = (name: string) => name.normalize('NFKC').trim().toLowerCase()
  function add(index: Map<string, Set<string>>, name: string, code: string) {
    const term = key(name)
    if (!term) return
    if (!index.has(term)) index.set(term, new Set())
    index.get(term)!.add(code)
  }
  for (const { dictName, dictNameEn, dictCode, aliases: terms, status } of categories) {
    if (status && status !== 'active') continue
    add(names, dictName, dictCode)
    if (dictNameEn) add(names, dictNameEn, dictCode)
    for (const name of terms ?? []) add(aliases, name, dictCode)
    if (Object.hasOwn(excelCategoryAliases, dictName)) {
      for (const name of excelCategoryAliases[dictName]) add(synonyms, name, dictCode)
    }
  }
  return (name: string) => {
    const term = key(name)
    const hits = names.get(term) ?? aliases.get(term) ?? synonyms.get(term)
    if (!hits) return
    const choices = hits.size === 1 ? [...hits] : [...hits].filter(code => preferred.has(code))
    return choices.length === 1 ? choices[0] : undefined
  }
}
