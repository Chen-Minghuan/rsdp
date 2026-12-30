import type { DictItem } from '@/types/dict'

export type MaterialOption = { value: string; label: string }

export function materialChoices(items: DictItem[]): MaterialOption[] {
  return items.filter(item => item.status == null || item.status === 'active')
    .map(item => ({ value: item.dictCode, label: item.dictName }))
}

/** Excel 每列以「原表头 · 内容」开头。单元格内的续行保留到下一列。 */
function materialSources(description?: string | null) {
  const sources = new Set<string>()
  let lines: string[] | undefined
  function finish() {
    const text = lines?.join('\n').trim()
    if (text) sources.add(text)
  }
  for (const line of description?.split(/\r\n?|\n/) ?? []) {
    const column = line.indexOf('·')
    const header = column > 0 ? line.slice(0, column).replace(/\s/g, '') : ''
    const material = /材质|材料|面料|布料|皮质|material/i.test(header)
    if (!material && !line.includes(' · ')) {
      lines?.push(line)
      continue
    }
    finish()
    lines = material ? [line.slice(column + 1)] : undefined
  }
  finish()
  return sources
}

/** 旧款的材质列可能同时有字典码和整段工厂说明。只按有效编码回显选中项。 */
export function productMaterials(values: string[] | undefined, options: MaterialOption[], description?: string | null) {
  const active = new Map(options.map(o => [o.value.toUpperCase(), o.value]))
  const codes = new Set<string>()
  const sources = materialSources(description)
  for (const item of values ?? []) {
    const value = item?.trim().replace(/\r\n?/g, '\n')
    if (!value) continue
    const code = active.get(value.toUpperCase())
    if (code) codes.add(code)
    else if (![...sources].some(s => s.includes(value))) sources.add(value)
  }
  return { codes: [...codes], source: [...sources].join('\n') }
}

/** 统一编辑需要完整快照，选回原标签时还原原始数组和顺序，避免产生一次无意的材质变更。 */
export function selectMaterialCodes(original: string[], next: string[], options: MaterialOption[]) {
  const { codes } = productMaterials(original, options)
  return codes.length === next.length && codes.every(code => next.includes(code)) ? [...original] : next
}
