import { createPinia, setActivePinia } from 'pinia'
import { describe, expect, it } from 'vitest'
import type { FilterChoices, ProductFilters } from '@/types/productFilters'
import { useProductListQueryStore } from '@/stores/productListQuery'
import { changeCategory, copyProductFilters, emptyProductFilters, productFilterParams, productFilterTags } from './productFilters'

const choices: FilterChoices = {
  category: [{ label: '床', value: 'BD' }], style: [], level: [], scene: [], material: []
}
const tags = (f: ProductFilters, canUpdate = true) => productFilterTags(f, choices, [],
  key => ({ label: key, options: [{ label: '真皮', value: 'material:LE' }] }), canUpdate)

describe('商品列表筛选', () => {
  it('移除标签后重新打开抽屉，编辑草稿不会修改已应用的数组', () => {
    setActivePinia(createPinia())
    const query = useProductListQueryStore()
    query.filters.categoryCode = 'BD'
    query.filters.styleCode = 'MC'
    query.filters.createdRange = [123, 456]
    query.filters.dims.B = ['BD-软包']
    const style = tags(query.filters).find(tag => tag.key === 'styleCode')!
    query.filters = { ...query.filters, ...style.clear }
    const draft = copyProductFilters(query.filters)
    draft.dims.B.length = 0
    draft.createdRange![0] = 0
    expect(draft.styleCode).toBeNull()
    expect(query.filters.dims.B).toEqual(['BD-软包'])
    expect(query.filters.createdRange).toEqual([123, 456])
  })

  it('切换品类清除旧类型和六维条件，不影响价格、风格和来源', () => {
    const f = emptyProductFilters()
    f.categoryCode = 'BD'
    f.productTypeCode = 'BD-1'
    f.sixDimMatch = 'any'
    f.dims.B = ['BD-软包']
    f.dims.E = ['material:LE']
    f.sourceChannel = 'ROOMVIP_EXCEL'
    f.priceMin = 0
    f.styleCode = 'MC'
    expect(changeCategory(f, 'BD')).toBe(f)
    const next = changeCategory(f, 'SF')
    expect(next).toEqual({ ...emptyProductFilters(), categoryCode: 'SF', priceMin: 0, styleCode: 'MC', sourceChannel: 'ROOMVIP_EXCEL' })
    expect(f.dims.B).toEqual(['BD-软包'])
    const cleared = { ...f, ...tags(f).find(t => t.key === 'categoryCode')!.clear }
    expect(cleared).toEqual({ ...next, categoryCode: null })
  })

  it('应用组合条件时保留零价、无主图、日期范围、双编码与各维度匹配方式', () => {
    const f = emptyProductFilters()
    f.priceMin = 0
    f.priceMax = 3000
    f.supplierCode = ' A019 '
    f.rspuCode = ' BD-TBD '
    f.hasPrimaryImage = 'false'
    f.createdRange = [new Date(2026, 11, 2).getTime(), new Date(2026, 11, 20).getTime()]
    f.dims.A = ['BD-直线', 'BD-弧形']
    f.dims.E = ['material:LE']
    f.sixDimMatch = 'any'
    f.pendingClassification = true
    expect(productFilterParams(f, false)).toMatchObject({
      priceMin: 0, priceMax: 3000, supplierCode: 'A019', rspuCode: 'BD-TBD', hasPrimaryImage: false,
      createdFrom: '2026-12-02', createdTo: '2026-12-20', pendingClassification: true,
      dimA: 'BD-直线,BD-弧形', dimE: 'material:LE', sixDimMatch: 'any'
    })
    expect(tags(f).map(t => t.text)).toEqual(expect.arrayContaining(['E · 真皮', '无主图', '待归类']))
    const cleared = { ...f, ...tags(f).find(t => t.key === 'A')!.clear }
    expect(cleared.dims.A).toEqual([])
    expect(cleared.dims.E).toEqual(['material:LE'])
  })

  it('识别条件仅对可编辑用户生效，清空某一标签不影响其他条件', () => {
    const f = { ...emptyProductFilters(), aiStatus: 'pending', sourceChannel: 'ROOMVIP_EXCEL' }
    expect(tags(f, false).map(t => t.text)).toEqual(['来源 · 主库 Excel 导入'])
    expect(productFilterParams(f, false).aiStatus).toBeUndefined()
    expect(productFilterParams(f, true).aiStatus).toBe('pending')
    expect(tags(f)).toHaveLength(2)
    expect(tags(f).find(t => t.key === 'aiStatus')!.clear).toEqual({ aiStatus: null })
  })

  it('跨页面保留录入来源，清空筛选与重新进入录入批次分别处理', () => {
    setActivePinia(createPinia())
    const query = useProductListQueryStore()
    query.filters.sourceChannel = 'ROOMVIP_EXCEL'
    query.entryBatch = 'entry-1'
    query.imageSearchId = 'image-1'
    query.sort = 'price_desc'
    query.size = 100
    query.statusTab = 'warehouse'
    expect(useProductListQueryStore().filters.sourceChannel).toBe('ROOMVIP_EXCEL')
    query.clearFilters()
    expect(query.entryBatch).toBeUndefined()
    expect(query.imageSearchId).toBeUndefined()
    expect(tags(query.filters)).toEqual([])
    expect(query.sort).toBe('price_desc')
    query.keyword = '中古风沙发'
    query.page = 2
    query.reset()
    expect(query).toMatchObject({ keyword: '', page: 1, sort: 'newest', size: 100, statusTab: 'warehouse' })
  })
})
