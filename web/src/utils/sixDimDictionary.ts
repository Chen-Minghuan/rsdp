import type { DictItem } from '@/types/dict'

const legacyOfficeCategoryCodes = new Set([
  'OF-办公椅', 'OF-职员桌', 'OF-屏风工位', 'OF-文件柜', 'OF-会议桌', 'OF-班台',
  'OF-主管桌', 'OF-培训折叠桌', 'OF-洽谈桌', 'OF-升降桌', 'OF-其他'
])

export function isLegacyOfficeCategoryTag(item: DictItem, dimKey: string): boolean {
  return dimKey === 'A' && item.parentCode === 'OF' && legacyOfficeCategoryCodes.has(item.dictCode)
}

/** Retired labels remain searchable, never offered as new product selections. */
export function sixDimChoices(items: DictItem[], category: string, dim: string, forEntry: boolean) {
  return items.filter(item => item.parentCode === category &&
    (!forEntry || (item.status !== 'disabled' && !isLegacyOfficeCategoryTag(item, dim))))
    .map(item => ({
      value: item.dictCode,
      label: item.status === 'disabled' || isLegacyOfficeCategoryTag(item, dim)
        ? item.dictName + '（历史）' : item.dictName,
      aliases: item.aliases
    }))
}

export function matchSixDimOption(input: string, option: { [key: string]: unknown }): boolean {
  const normalize = (value: unknown) => String(value ?? '').toLowerCase().replace(/\s+/g, '')
  const keyword = normalize(input)
  const aliases = Array.isArray(option.aliases) ? option.aliases : []
  return [option.label, option.value, ...aliases].some(text => normalize(text).includes(keyword))
}

export function filterSixDimItems(
  items: DictItem[],
  categoryCode: string | null,
  dimKey: string,
  history: boolean,
  scopedCodes?: ReadonlySet<string>,
  includeDisabled = false
): DictItem[] {
  return items.filter(item =>
    (!categoryCode || item.parentCode === categoryCode) &&
    (history || includeDisabled || item.status !== 'disabled') &&
    isLegacyOfficeCategoryTag(item, dimKey) === history &&
    (!scopedCodes || scopedCodes.has(item.dictCode))
  )
}
