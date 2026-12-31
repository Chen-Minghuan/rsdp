/** 只用于展示，原始列名与映射值仍按服务器约定提交。 */
export function displayField(field: string, label?: string) {
  if (field === 'materialTags') return '材质说明'
  if (field === 'materialCode') return '规格用料（材质码）'
  if (field === 'variantDisplayName') return '规格名 / 模块'
  if (field === 'externalCode,productName') return '型号与品名'
  return label?.split(/[（(][a-zA-Z]/)[0].trim() || field
}

export function rowNumbers(rows: number[]) {
  const values = [...new Set(rows)].sort((a, b) => a - b)
  const parts: string[] = []
  for (let i = 0; i < values.length; i++) {
    const start = values[i]
    while (values[i + 1] === values[i] + 1) i++
    parts.push(values[i] === start ? String(start) : start + '–' + values[i])
  }
  return parts.join('、')
}

export function unitConflict(note?: string) {
  if (!note) return []
  const matches = note.split('、').map(s => /^第\s*(\d+)\s*行按表头厘米换算后尺寸异常，建议核实本段是否为毫米$/.exec(s.trim()))
  return matches.every(Boolean) ? matches.map(m => Number(m![1])) : []
}

export function sourceUnit(text: string) {
  const match = text.match(/毫米|厘米|米|(?<![a-z])(?:mm|cm|m)(?![a-z])/i)?.[0].toLowerCase()
  return match === '毫米' ? 'mm' : match === '厘米' ? 'cm' : match === '米' ? 'm' : match
}

export const metreWarning = '按米换算后尺寸达到 100 米，请核实原文中的 m 是否应为 mm'

// 仅对单一规格提供换算预览，复合尺寸交由后端拆解。
export function sizeHint(raw: string, unit?: string) {
  const body = raw.normalize('NFKC').replace(/\(\s*(?:座高|坐高|扶手高)\s*[:：]?\s*\d+(?:\.\d+)?\s*(?:mm|cm|m|毫米|厘米|米)?\s*\)/gi, '')
    .replace(/(?:W\s*(\d+(?:\.\d+)?)\s*[*×x]\s*D|L\s*(\d+(?:\.\d+)?)\s*[*×x]\s*W)\s*(\d+(?:\.\d+)?)\s*[*×x]\s*H\s*(\d+(?:\.\d+)?)/gi, '$1$2×$3×$4')
  const m = body.trim().match(/^(直径|[ΦφØ])?\s*(\d+(?:\.\d+)?(?:\s*[×xX*]\s*\d+(?:\.\d+)?){1,2})\s*H?\s*(mm|cm|m|毫米|厘米|米)?$/i)
  const resolved = sourceUnit(m?.[3] ?? '') || unit
  if (!m || !resolved) return ''
  const factor = resolved === 'cm' ? 10 : resolved === 'm' ? 1000 : 1
  const values = m[2].split(/[×xX*]/).map(n => Number(n) * factor)
  if (resolved === 'm' && values.some(v => v >= 100_000)) return metreWarning
  if (values.some(v => Math.abs(Math.round(v) - v) > 1e-8)) return '非整毫米，请核实'
  return (m[1] ? 'Φ' : '') + values.map(Math.round).join(' × ') + ' mm'
}
