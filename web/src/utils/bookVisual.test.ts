import { afterEach, expect, it, vi } from 'vitest'
import { readVisual, visualScore, visualThreshold } from './bookVisual'

type Picture = {
  width?: number
  height?: number
  color: (x: number, y: number) => number | [number, number, number]
}

function images(pictures: Record<string, Picture>) {
  const decode = vi.fn(async (src: string) => {
    if (!pictures[src]) throw Error('坏图')
  })
  const remove = vi.fn()
  vi.stubGlobal(
    'Image',
    class {
      src = ''
      get naturalWidth() { return pictures[this.src].width ?? 180 }
      get naturalHeight() { return pictures[this.src].height ?? 100 }
      decode() { return decode(this.src) }
      removeAttribute = remove
    },
  )
  vi.stubGlobal('document', {
    createElement() {
      let pic: Picture
      return {
        getContext: () => ({
          fillRect() {},
          drawImage(image: HTMLImageElement) { pic = pictures[image.src] },
          getImageData(_: number, __: number, w: number, h: number) {
            const data = new Uint8ClampedArray(w * h * 4).fill(255)
            for (let y = 0; y < h; y++) {
              for (let x = 0; x < w; x++) {
                const c = pic.color((x + 0.5) / w, (y + 0.5) / h)
                data.set(typeof c === 'number' ? [c, c, c] : c, 4 * (y * w + x))
              }
            }
            return { data }
          },
        }),
      }
    },
  })
  return { decode, remove }
}

// 两款黑色桌面、浅木色桌脚的桌子，只有桌腿数量和位置明显不同。
function table(padding: number, bg: number, double = false): Picture {
  return {
    color(x, y) {
      x = (x - padding) / (1 - 2 * padding)
      y = (y - padding) / (1 - 2 * padding)
      if (x < 0 || x >= 1 || y < 0 || y >= 1) return bg
      if (y < 0.2) return 52
      const center = Math.abs(x - 0.5)
      const leg = double ? Math.abs(center - 0.24) < 0.095 : center < 0.18
      if (!leg) return bg
      return y < 0.62 ? 44 : [205, 191, 170]
    },
  }
}

afterEach(() => vi.unstubAllGlobals())

it('白底紧裁首图与留白较多的灰底单品照相符，忽略分辨率和轻微比例差异', async () => {
  images({
    sheet: { ...table(0.01, 255), width: 120, height: 69 },
    pdf: { ...table(0.23, 228), width: 2304, height: 1280 },
    other: table(0.15, 235, true),
  })
  const sheet = (await readVisual('sheet'))!
  const pdf = (await readVisual('pdf'))!
  const other = (await readVisual('other'))!
  expect(visualScore(sheet, sheet)).toBe(100)
  expect(visualScore(sheet, pdf)).toBeGreaterThanOrEqual(visualThreshold)
  expect(visualScore(pdf, sheet)).toBeCloseTo(visualScore(sheet, pdf))
  expect(visualScore(sheet, other)).toBeLessThan(visualThreshold)
  expect(visualScore(other, pdf)).toBeLessThan(visualThreshold)
})

it('相同轮廓仍区分不同色款和明显不同的主体比例', async () => {
  const red: Picture = {
    color: (x, y) => x > 0.1 && x < 0.9 && y > 0.1 && y < 0.9 ? [185, 45, 32] : 255,
  }
  const blue: Picture = { color: (x, y) => red.color(x, y) === 255 ? 255 : [32, 45, 185] }
  images({ red, blue, narrow: { ...red, width: 80 } })
  const a = (await readVisual('red'))!
  expect(visualScore(a, (await readVisual('blue'))!)).toBeLessThan(visualThreshold)
  expect(visualScore(a, (await readVisual('narrow'))!)).toBeLessThan(visualThreshold)
})

it('相邻格颜色相同但纹理方向不同，仍能区分横纹和竖纹', async () => {
  const stripes = (x: number, y: number) => {
    if (x < 1 / 6 || x >= 5 / 6 || y < 1 / 6 || y >= 5 / 6) return 255
    return Math.floor(x * 24) % 2 ? 32 : 192
  }
  images({ vertical: { color: stripes }, horizontal: { color: (x, y) => stripes(y, x) } })
  const a = (await readVisual('vertical'))!
  expect(visualScore(a, (await readVisual('horizontal'))!)).toBeLessThan(visualThreshold)
})

it('完整场景只能与近乎一致的整图匹配，不能靠背景匹配单品或另一场景', async () => {
  const room = (wall: number): Picture => ({
    color: (x, y) => y > 0.7 ? 150 : x < 0.4 ? wall : 68,
  })
  images({ room: room(190), copy: room(188), other: room(85), desk: table(0.15, 240) })
  const a = (await readVisual('room'))!
  expect(visualScore(a, (await readVisual('copy'))!)).toBeGreaterThanOrEqual(visualThreshold)
  expect(visualScore(a, (await readVisual('other'))!)).toBeLessThan(visualThreshold)
  expect(visualScore(a, (await readVisual('desk'))!)).toBeLessThan(visualThreshold)
})

it('空图、色板、过小图、孤立噪点和读取失败不进入比对', async () => {
  images({
    blank: { color: () => 255 },
    solid: { color: () => [80, 40, 20] },
    tiny: { ...table(0.05, 255), width: 8 },
    noise: { color: (x, y) => x < 0.02 && y < 0.02 ? 0 : 255 },
  })
  for (const key of ['blank', 'solid', 'tiny', 'noise', 'failed', '']) expect(await readVisual(key)).toBeUndefined()
})

it('扫描被取消时不再发起读取，已开始解码的图片也不返回特征', async () => {
  const { decode, remove } = images({ sheet: table(0.1, 255) })
  expect(await readVisual('sheet', AbortSignal.abort())).toBeUndefined()
  const controller = new AbortController()
  const result = readVisual('sheet', controller.signal)
  controller.abort()
  expect(await result).toBeUndefined()
  expect(decode).toHaveBeenCalledTimes(1)
  expect(remove).toHaveBeenCalledWith('src')
})
