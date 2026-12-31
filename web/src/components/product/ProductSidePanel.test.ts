import { createSSRApp, h } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { NMessageProvider } from 'naive-ui'
import { expect, it } from 'vitest'
import type { ProductDetail } from '@/types/product'
import { imageRemovalNote } from '@/utils/productDetail'
import ProductSidePanel from './ProductSidePanel.vue'

const main = { imageId: 'main', imageType: 'white_bg', primary: true, storageUrl: '', storagePath: '', variantId: 'v1' }
const side = { ...main, imageId: 'side', variantId: undefined, primary: false }

function render(images: ProductDetail['images'], canEdit: boolean, imageBindings?: ProductDetail['imageBindings']) {
  const detail = { images, imageBindings, rspu: { rspuId: 'RSPU-test' } } as ProductDetail
  const app = createSSRApp({
    render: () => h(NMessageProvider, null, {
      default: () => h(ProductSidePanel, { detail, variants: [], canEdit })
    })
  })
  app.provide('@css-render/vue3-ssr', { styles: [], ids: new Set<string>() })
  return renderToString(app)
}

it('只读相册保留预览，空相册可上传，报价专属图片不显示删除', async () => {
  const view = await render([main], false)
  expect(view).toContain('/api/v1/images/main')
  expect(view).not.toMatch(/type="file"|删除当前图片/)
  const empty = await render([], true)
  expect(empty).toContain('上传图片')
  expect(empty).toContain('accept="image/jpeg,image/png,image/gif,image/bmp"')
  expect(empty).not.toContain('删除当前图片')
  expect(await render([{ ...side, rskuId: 'RSKU-1' }], true)).not.toContain('删除当前图片')
  expect(await render([main], true)).toContain('删除当前图片')
})

it('删除前按图片去重关联规格，区分主图、普通图片和最后一张', () => {
  const images = [main, side]
  const imageBindings = ['v1', 'v2', 'v2'].map(variantId => ({ imageId: 'main', variantId, role: 'scene', primary: false }))
  expect(imageRemovalNote({ images, imageBindings }, 0)).toMatch(/主图.*2 个规格.*另选主图/)
  expect(imageRemovalNote({ images, imageBindings }, 1)).toBe('删除第 2 张图片？')
  expect(imageRemovalNote({ images: [main] }, 0)).toMatch(/1 个规格.*没有图片/)
})

it('以正式绑定为准，画廊和删除提示均不重复计算旧规格', async () => {
  const images = [main, side]
  const imageBindings = ['v2', 'v3'].map(variantId => ({ imageId: 'main', variantId, role: 'variant', primary: false }))
  expect(imageRemovalNote({ images, imageBindings }, 0)).toContain('2 个规格')
  expect(await render(images, true, imageBindings)).toContain('关联 2 个规格')
  const whole = [{ imageId: 'main', role: 'style', primary: true }]
  expect(imageRemovalNote({ images, imageBindings: whole }, 0)).not.toContain('个规格')
})
