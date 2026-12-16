export interface Point { x: number; y: number }

/** 将显示区域中的拖拽位置约束到图片内部，支持指针移出后松开。 */
export function imagePoint(event: Point, rect: Pick<DOMRect, 'left' | 'top' | 'width' | 'height'>): Point {
  const clamp = (v: number) => Math.max(0, Math.min(1, v))
  return { x: clamp((event.x - rect.left) / rect.width), y: clamp((event.y - rect.top) / rect.height) }
}

/** 用两个端点换算像素，确保反向框选和贴边框选也与预览一致。 */
export function subjectRect(a: Point, b: Point, width: number, height: number) {
  const x = Math.round(Math.min(a.x, b.x) * width)
  const y = Math.round(Math.min(a.y, b.y) * height)
  return {
    x, y,
    width: Math.round(Math.max(a.x, b.x) * width) - x,
    height: Math.round(Math.max(a.y, b.y) * height) - y
  }
}

/** 用浏览器呈现的同一图片生成主体，避免相机方向信息造成预览与实际框选错位。 */
export async function renderSubject(image: HTMLImageElement, a: Point, b: Point): Promise<File> {
  const { x, y, width, height } = subjectRect(a, b, image.naturalWidth, image.naturalHeight)
  if (!width || !height) throw new Error('请拖动框选完整商品')
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const ctx = canvas.getContext('2d')
  if (!ctx) throw new Error('无法创建预览，请尝试缩小原图')
  ctx.fillStyle = '#fff'
  ctx.fillRect(0, 0, width, height)
  ctx.drawImage(image, x, y, width, height, 0, 0, width, height)
  const jpeg = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.94))
  if (!jpeg || jpeg.size > 10 * 1024 * 1024) throw new Error('无法生成 10 MB 以内的主体图，请缩小范围')
  return new File([jpeg], '首图选区.jpg', { type: 'image/jpeg' })
}
