const side = 96
const cells = 16
export type VisualFeature = {
  ratio: number
  pixels: Float32Array
  subject?: { min: Uint8ClampedArray; max: Uint8ClampedArray; contrast: number }
}
export const visualThreshold = 88

/** 白底或浅灰棚拍提取主体。场景和深色背景只比较完整画面。 */
function bounds(data: Uint8ClampedArray) {
  const light = new Uint8Array(side * side)
  const edge: number[] = []
  let darkest = 255,
    lightest = 0
  for (let i = 0; i < light.length; i++) {
    const k = 4 * i
    const value = (data[k] + data[k + 1] + data[k + 2]) / 3
    light[i] = value
    darkest = Math.min(value, darkest)
    lightest = Math.max(value, lightest)
    if (i < side || i >= side * (side - 1) || i % side === 0 || i % side === side - 1) edge.push(value)
  }
  edge.sort((a, b) => a - b)
  const background = edge[edge.length / 2]
  if (lightest - darkest < 28) return
  if (background < 205 || edge[Math.floor(edge.length / 4)] < 180)
    return { left: 0, top: 0, w: side, h: side, full: true }
  const threshold = background - 24
  let left = side,
    top = side,
    right = -1,
    bottom = -1,
    count = 0
  for (let i = 0; i < light.length; i++) {
    if (light[i] >= threshold) continue
    const x = i % side,
      y = Math.floor(i / side)
    count++
    left = Math.min(left, x)
    right = Math.max(right, x)
    top = Math.min(top, y)
    bottom = Math.max(bottom, y)
  }
  const w = right + 1 - left,
    h = bottom + 1 - top
  if (count < side * side * 0.025 || Math.min(w, h) < cells) return
  return { left, top, w, h, full: false }
}

// 在每张图上只计算一次四邻格的同色通道范围，容许缩放、角度造成的一格偏移。
function neighborhood(pixels: Float32Array) {
  const min = new Uint8ClampedArray(pixels.length)
  const max = new Uint8ClampedArray(pixels.length)
  const stride = 3 * cells
  let sum = 0,
    squares = 0
  for (let i = 0; i < pixels.length; i++) {
    const value = Math.min(pixels[i], 220)
    const left = i % stride < 3 ? value : pixels[i - 3]
    const right = i % stride >= stride - 3 ? value : pixels[i + 3]
    const up = pixels[i - stride] ?? value
    const down = pixels[i + stride] ?? value
    min[i] = Math.floor(Math.min(value, left, right, up, down))
    max[i] = Math.ceil(Math.min(220, Math.max(value, left, right, up, down)))
    sum += value
    squares += value * value
  }
  const contrast = Math.sqrt(Math.max(0, squares / pixels.length - (sum / pixels.length) ** 2))
  return { min, max, contrast }
}

function feature(img: HTMLImageElement): VisualFeature | undefined {
  if (Math.min(img.naturalWidth, img.naturalHeight) < cells) return
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = side
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  if (!ctx) return
  ctx.imageSmoothingQuality = 'high'
  ctx.fillStyle = '#fff'
  ctx.fillRect(0, 0, side, side)
  ctx.drawImage(img, 0, 0, side, side)
  const data = ctx.getImageData(0, 0, side, side).data
  const box = bounds(data)
  if (!box) return
  const { left, top, w, h } = box
  // 按主体相对坐标取整格均值，减少裁边、缩放与细纹造成的差异。
  const pixels = new Float32Array(cells * cells * 3)
  let index = 0
  for (let y = 0; y < cells; y++) {
    const y0 = top + Math.floor((y * h) / cells)
    const y1 = top + Math.floor(((y + 1) * h) / cells)
    for (let x = 0; x < cells; x++) {
      const x0 = left + Math.floor((x * w) / cells)
      const x1 = left + Math.floor(((x + 1) * w) / cells)
      let r = 0,
        g = 0,
        b = 0
      for (let row = y0; row < y1; row++) {
        for (let col = x0; col < x1; col++) {
          const k = 4 * (row * side + col)
          r += data[k]
          g += data[k + 1]
          b += data[k + 2]
        }
      }
      const count = (x1 - x0) * (y1 - y0)
      pixels[index++] = r / count
      pixels[index++] = g / count
      pixels[index++] = b / count
    }
  }
  const ratio = (img.naturalWidth * w) / (img.naturalHeight * h)
  if (!box.full) return { pixels, ratio, subject: neighborhood(pixels) }
  // 整图缩小后仍应有足够的明暗结构，排除近纯色色板和孤立噪点。
  let total = 0,
    squares = 0
  for (let i = 0; i < pixels.length; i += 3) {
    const light = (pixels[i] + pixels[i + 1] + pixels[i + 2]) / 3
    total += light
    squares += light * light
  }
  const count = cells * cells
  if (squares / count - (total / count) ** 2 >= 8 ** 2) return { pixels, ratio }
}

/** 单款核对需要区分文件读取失败与图片没有主体。 */
export async function decodeVisual(src: string, signal?: AbortSignal): Promise<VisualFeature | undefined> {
  if (!src || signal?.aborted) return
  const img = new Image()
  const abort = () => img.removeAttribute('src')
  signal?.addEventListener('abort', abort, { once: true })
  try {
    img.src = src
    await img.decode()
    if (!signal?.aborted) return feature(img)
  } finally {
    signal?.removeEventListener('abort', abort)
  }
}

/** 全册扫描时跳过单张坏图、取消的请求或主体不清晰的图片。 */
export async function readVisual(src: string, signal?: AbortSignal): Promise<VisualFeature | undefined> {
  try {
    return await decodeVisual(src, signal)
  } catch {
    return undefined
  }
}

/** 比较主体轮廓与色彩，保留原始宽高比。返回 0–100 的相似度。 */
export function visualScore(a: VisualFeature, b: VisualFeature) {
  const ratio = Math.abs(Math.log(a.ratio / b.ratio))
  const n = a.pixels.length
  let direct = 0,
    nearby = 0
  if (!a.subject || !b.subject) {
    if (a.subject || b.subject) return 0
    for (let i = 0; i < n; i++) direct += (a.pixels[i] - b.pixels[i]) ** 2
    return Math.max(0, 100 - Math.sqrt(direct / n) - 80 * ratio)
  }
  // 让浅灰背景与白底等价。两张图都要能解释对方的轮廓，避免一侧缺腿或多出大块细节。
  for (let i = 0; i < n; i++) {
    const x = Math.min(220, a.pixels[i])
    const y = Math.min(220, b.pixels[i])
    const dx = Math.max(0, x - b.subject.max[i], b.subject.min[i] - x)
    const dy = Math.max(0, y - a.subject.max[i], a.subject.min[i] - y)
    const diff = (dx + dy) / 2
    direct += Math.abs(x - y)
    nearby += diff * 0.9 + (diff > 20 ? 25 : 0)
  }
  // 低对比产品也要能区分相近木色。保留原位误差，防止局部纹理掩盖主体差异。
  const scale = Math.max(22, Math.min(a.subject.contrast, b.subject.contrast)) + 10
  const penalty = (75 * Math.max(nearby + direct * 0.05, direct * 0.25)) / (n * scale)
  return Math.max(0, 100 - penalty - 24 * ratio)
}
