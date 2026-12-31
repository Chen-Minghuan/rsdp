import { metreWarning, sizeHint, sourceUnit } from './entryDisplay'

// D 也可能指深度。只提取完整、有明确轴标的原文供人工选择，不推断直径、单位或缺失的数字。
const pair = /([大中小](?:号|件)?\s*[:：]?\s*)?D\s*(\d+(?:\.\d+)?)\s*[×*x]\s*H\s*(\d+(?:\.\d+)?)(?:\s*(mm|cm|m|毫米|厘米|米))?/gi
export function diameterChoices(source: string) {
  const text = source.normalize('NFKC')
  if (text.replace(pair, '').replace(/[\s;,，、/]/g, '')) return []
  return [...text.matchAll(pair)].map(([, label, d, h, unit]) => ({
    label: label?.trim().replace(/:$/, '') || '',
    diameter: d, height: h, formatted: 'Φ' + d + '×' + h + (unit || '')
  }))
}

/** 只在原件尺寸和报价都明确写了同一档位时缩小候选，不从金额或尺寸大小猜档位。 */
export function diameterReview(raw: string, current: string, rawPrices: string[], unit?: string) {
  const originals = diameterChoices(raw)
  const prices = rawPrices.map(s => /^([大中小](?:件|号)?)\s*[:：]\s*[￥¥]?\s*\d+(?:\.\d+)?$/.exec(s.trim())?.[1])
  const label = prices.every(p => p === prices[0]) ? prices[0] : undefined
  const priced = label && originals.find(p => p.label === label)
  const parts = diameterChoices(current)
  const choices = parts.map(part => {
    const matches = originals.filter(p => p.formatted === part.formatted)
    return !part.label && matches.length === 1 ? matches[0] : part
  })
  if (!priced) return { choices, tip: '' }
  const heightUnit = sourceUnit(priced.formatted) || unit
  const height = heightUnit ? '按当前单位是 ' + priced.height + ' ' + heightUnit + '，请核实高度' : '请核实高度和单位'
  return {
    choices: choices.filter(p => p.label === label),
    tip: '原表报价只标了「' + label + '」。H' + priced.height + ' ' + height + '。'
      + '若 D 是直径，只填这组尺寸。若 D 是深度，请补齐宽度。'
  }
}

export function sizeReviewHint(source: string, note: string) {
  if (note.includes('按米换算后成品尺寸')) return metreWarning + '。确认后在本行尺寸中修改，其他规格保持原单位。'
  const parts = diameterChoices(source)
  if (parts.length) {
    const first = parts[0]
    const other = parts.find(p => p.height.length !== first.height.length)
    const check = other ? '请核实 H' + first.height + ' 和 H' + other.height + ' 的数值与单位。' : '请核实高度和单位。'
    return (parts.length > 1 ? '这格有 ' + parts.length + ' 组 D × H。' : '这格写的是 D × H。')
      + check + '若 D 表示直径，选择与报价对应的尺寸。若 D 表示深度，请补齐宽度。'
  }
  if (/单位冲突|单位与规格/.test(note)) return '尺寸文字和所选单位不一致。核对原件后，统一文字中的单位与本行单位。'
  if (/座高|坐高/.test(note)) return '把成品宽、深、高写在前面，座高加括号单列，例如 870×810×750（座高420）。'
  if (/多宽度/.test(note)) return '不同宽度可能对应不同报价。请填写本行报价对应的完整尺寸，其余规格另行核价。'
  if (/拆装/.test(note)) return '把成品尺寸和装箱说明分行，核对单位。若原件只写了包装信息，可在下方补充独立规格名。'
  if (/精度/.test(note)) return '换算后不足整毫米。请核实小数点和原始单位，不要直接四舍五入。'
  return '按宽 × 深 × 高填写，例如 1200×700×360。圆形用 Φ直径 × 高。多种可选规格每行一组，另核对报价。'
}

/** 仅展示明确尺寸的换算，不把局部解析结果视为整行通过。 */
export function sizeReviewPreview(value: string, choice: string | undefined, header: string) {
  const lines = value.split(/[\n；;，、]+/).map(s => s.trim()).filter(Boolean)
  if (!lines.length) return { warning: '尚未填写尺寸，请对照原表核实。' }
  if (choice && lines.some(s => sourceUnit(s) && sourceUnit(s) !== choice)) {
    return { warning: '尺寸文字与所选单位不一致，请检查单位。' }
  }
  const unit = choice || sourceUnit(header)
  if (!unit && lines.some(s => !sourceUnit(s))) return { warning: '原表未注明单位，请选择本行单位。' }
  const sizes = lines.map(s => sizeHint(s, unit))
  if (sizes.includes(metreWarning)) return { warning: metreWarning }
  if (sizes.some(s => !s)) return { warning: '暂不能完整预览，请对照原文修改后复核。' }
  if (sizes.some(s => s.includes('非整毫米'))) return { warning: '换算后不是整毫米，请核实数值和单位。' }
  return { preview: sizes.join('、') }
}
