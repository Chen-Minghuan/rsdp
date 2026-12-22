/**
 * 轻量解析图上尺寸标注原文（如 "4200×3800" / "4.2m*3.8m"）：两数 × 分隔，前两段数字，
 * 小于 100 视为米制换算 mm（沿用后端 Dimensions 简化语义）；解析失败返回 null（该行跳过对照）。
 */
export function parseDimensionTextMm(text: string | null): { w: number; d: number } | null {
  if (!text) return null
  const m = text.match(/(\d+(?:\.\d+)?)\s*(?:m(?![a-z])|mm|毫米)?\s*[×xX*]\s*(\d+(?:\.\d+)?)/)
  if (!m) return null
  let w = parseFloat(m[1])
  let d = parseFloat(m[2])
  if (w < 100) w *= 1000
  if (d < 100) d *= 1000
  return w > 0 && d > 0 ? { w, d } : null
}
