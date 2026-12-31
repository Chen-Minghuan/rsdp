import { SIX_DIM_KEYS } from '@/composables/useSixDimCatalog'
import type { DictItem, SixDimSchemaData } from '@/types/dict'
import type { ProductAiRow } from '@/types/productAi'
import { aiFields, automaticLabels, eligibleFor, verdictOptions } from './productAi'
import { dictLabel, dimensionLabel } from './productDetail'

/** 单项可直接进入确认。历史建议仍须勾选，六维不能跳过二级类型。 */
export function canFillSingleField(row: ProductAiRow) {
  const keys = row.missingFields
  return eligibleFor(row, 'fill') && !row.historical && keys?.length === 1
    && !(row.fillType && SIX_DIM_KEYS.some(key => key === keys[0]))
}

/** 补充区使用服务端筛选后的可提交值。抽检用的 fieldSuggestions 可能包含已停用的编码。 */
export function productAiSuggestions(row: ProductAiRow, dims: SixDimSchemaData['dims'], dicts: Record<string, DictItem[]>) {
  const name = (key: string) => dims[key]?.label || aiFields[key] || key
  const value = (key: string) => {
    switch (key) {
      case 'type': return row.typeName || row.typeCode
      case 'style': return dictLabel(dicts.style, row.styleCode, row.style)
      case 'color': return dictLabel(dicts.color, row.color)
      case 'material':
      case 'fabric':
      case 'scene': return row[key]?.map(code => dictLabel(dicts[key], code)).join('、')
      default: return row.tags?.[key]?.map(code => dimensionLabel(key, code, dicts)).join('、')
    }
  }
  const field = (key: string) => {
    const verdict = row.verdicts?.[key]
    const notes = [
      row.inferredDimensions?.includes(key) && '推测',
      row.ambiguousDimensions?.includes(key) && '有备选',
      verdictOptions.find(option => option.value === verdict)?.label
    ].filter(Boolean)
    const tone = verdict && verdict !== 'correct' ? 'failure' : verdict && notes.length === 1 ? 'saved' : 'warning'
    return { key, name: name(key), value: value(key) || '无法判断', note: notes.join(' · '), tone }
  }
  const missing = new Set(row.missingFields)
  const other = [
    ...(row.fillType ? ['type'] : []), ...(row.fillStyle ? ['style'] : []), ...SIX_DIM_KEYS,
    ...(row.canAdopt ? ['color', 'material', 'fabric', 'scene'].filter(key => value(key)) : [])
  ].filter(key => !missing.has(key))
  const automatic = automaticLabels(row)
  const allAutomatic = SIX_DIM_KEYS.every(key => automatic.includes(key))
  const written = allAutomatic
    ? ['六维特征', ...automatic.filter(key => !SIX_DIM_KEYS.some(axis => axis === key))]
    : automatic.map(name)
  const retained = [!row.fillType && '二级品类', !row.fillStyle && '风格'].filter(Boolean)
  return {
    suggested: [...missing].map(field),
    other: other.map(field),
    written: written.join('、'),
    retained: retained.join('、'),
    fold: allAutomatic && !!row.saved && !row.historical && !row.fillType && !row.fillStyle
      && !SIX_DIM_KEYS.some(key => row.verdicts?.[key] && row.verdicts[key] !== 'correct')
  }
}
