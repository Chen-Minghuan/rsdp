/** 按十进制原文计算显示差额，避免在确认时再次引入浮点误差。 */
export function displayDelta(raw: string, display: string) {
  const shown = display.replace(/[¥￥,元\s]/g, '')
  if (![raw, shown].every(x => /^-?\d+(?:\.\d+)?$/.test(x))) return '无法直接比较'
  const scale = Math.max(...[raw, shown].map(x => x.split('.')[1]?.length ?? 0))
  const scaled = (x: string) => {
    const [n, part = ''] = x.split('.')
    return BigInt(n + part.padEnd(scale, '0'))
  }
  const delta = scaled(shown) - scaled(raw)
  const s = String(delta < 0n ? -delta : delta).padStart(scale + 1, '0')
  return (delta < 0n ? '-' : '+') + (scale ? s.slice(0, -scale) + '.' + s.slice(-scale) : s)
}

export function canAcceptPrice(value: string) {
  return /^\d+(?:\.\d{1,2})?$/.test(value) && /[1-9]/.test(value)
}
