import { createSSRApp } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { expect, it, vi } from 'vitest'
import { materialChoices, productMaterials } from '@/utils/productMaterials'
import BasicInfoTab from './BasicInfoTab.vue'
import ProductMaterialField from './ProductMaterialField.vue'

vi.mock('@/api/dict', () => ({
  getSixDimSchema: async () => ({ categoryCode: 'SF', categoryName: '沙发', dims: {} }),
  listAllDicts: async () => [], listDicts: async () => [],
  listProductTypes: async () => [], listProductTypeProfiles: async () => []
}))

const materialOptions = [
  { dictCode: 'MT', dictName: '金属', status: 'active' },
  { dictCode: 'OLD', dictName: '已停用', status: 'disabled' }
]
const options = materialChoices(materialOptions)
const description = '材质说明 · 橡木饰面\r\n钢架底座\r\n面料 · 头层牛皮\n靠背为亚麻\n说明 · 运费另计'

it('材质列完整保留多行说明，排除无关列和重复的旧标签', () => {
  const text = description + '\n布料（可选） · 棉麻\n皮质 · 纳帕皮\nMain Material · Steel\n型号 · A100'
  expect(options).toEqual([{ value: 'MT', label: '金属' }])
  expect(productMaterials(['mt', '橡木饰面\r\n钢架底座', 'OLD'], options, text)).toEqual({
    codes: ['MT'], source: '橡木饰面\n钢架底座\n头层牛皮\n靠背为亚麻\n棉麻\n纳帕皮\nSteel\nOLD'
  })
})

it('商品详情同时列出标准材质和原文', async () => {
  const app = createSSRApp(BasicInfoTab, {
    detail: { rspu: { categoryCode: 'SF', materialTags: ['MT'], description } },
    materialOptions, styleOptions: [], fabricOptions: [], sceneOptions: [], colorOptions: [], priceBandOptions: []
  })
  const html = await renderToString(app)
  expect(html).toContain('产品材质')
  expect(html).toContain('金属')
  expect(html).toContain('材质原文')
  expect(html).toContain('橡木饰面\n钢架底座\n头层牛皮\n靠背为亚麻')
  expect(html).not.toContain('运费另计')
})

it('仅有导入说明时，编辑栏在补标签前后都展示原文', async () => {
  for (const modelValue of [[], ['MT']]) {
    const app = createSSRApp(ProductMaterialField, { modelValue, initial: [], description, options })
    app.provide('@css-render/vue3-ssr', { styles: [], ids: new Set<string>() })
    const html = await renderToString(app)
    expect(html).toContain('材质原文')
    expect(html).toContain('橡木饰面\n钢架底座\n头层牛皮\n靠背为亚麻')
    expect(html).not.toContain('运费另计')
  }
})
