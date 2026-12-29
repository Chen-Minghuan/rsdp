import { describe, expect, it } from 'vitest'
import { configurationReview, entryTermHint, entryTermIndex, entryTypeHint, selectedTermNotes } from './sixDimGuidance'
import guidance from '@/config/sixDimGuidance.json'

describe('六维录入核对要点', () => {
  it('设备柜允许柜式轮廓，历史推车升降仍提示核实', () => {
    const dicts = {
      A: [{ dictCode: 'FC-柜式', dictName: '柜式', remark: guidance.terms['A:FC-柜式'].base }],
      F: [{ dictCode: 'FC-升降', dictName: '升降', remark: guidance.terms['F:FC-升降'].base }]
    }
    expect(configurationReview('FC', 'TV_STAND', { A: 'FC-柜式' }, dicts)).toBe('')
    expect(configurationReview('FC', 'TV_STAND', { A: 'FC-柜式', F: 'FC-升降' }, dicts)).toContain('「升降」')
    expect(entryTermHint('F:FC-升降', dicts.F[0])).toContain('电视升降机')
  })
  it('新增结构直接采用服务端释义，过滤已停用和当前类型范围外的选项', () => {
    const item = { dictCode: 'DT-双侧板脚', dictName: '双侧板脚', remark: '核对落地边。' }
    const choices = [{ value: item.dictCode }]
    const selected = [item.dictCode]
    const index = entryTermIndex({ D: [item] })
    expect(selectedTermNotes(index, 'D', selected, choices)).toEqual(['双侧板脚　核对落地边。'])
    expect(selectedTermNotes(index, 'C', selected, choices)).toEqual([])
    expect(selectedTermNotes(index, 'D', selected, [])).toEqual([])
    expect(entryTermIndex({ D: [{ ...item, status: 'disabled' }] }).size).toBe(0)
  })
  it('跨维核对仅针对当前品类和当前选择，清空、换品类或选择正向侧件后解除', () => {
    const tags = { C: 'DK-无明显侧件', D: ['DK-板式落地侧板'] }
    expect(configurationReview('DK', null, tags, {})).toContain('侧板')
    expect(configurationReview('OF', null, tags, {})).toBe('')
    expect(configurationReview('DK', null, { ...tags, D: [] }, {})).toBe('')
    expect(configurationReview('DK', null, { ...tags, C: 'DK-落地侧板' }, {})).toBe('')
    expect(configurationReview('OF', null, { D: ['OF-五星滚轮', 'OF-三脚'] }, {})).toContain('底架')
    expect(configurationReview('OF', null, { D: 'OF-三脚', F: 'OF-移动' }, {})).toBe('')
  })

  it('非推车柜体仅提示未被人工改写的设备专词，旋转鞋架不触发', () => {
    const code = 'FC-旋转'
    const tags = { F: [code, 'FC-旋转鞋架'] }
    const item = { dictCode: code, dictName: '旋转', remark: guidance.terms['F:FC-旋转'].base }
    const dicts = { F: [item] }
    expect(configurationReview('FC', 'WARDROBE', tags, dicts)).toContain('「旋转」')
    expect(configurationReview('FC', 'MOBILE_CART', tags, dicts)).toBe('')
    expect(configurationReview('FC', null, tags, dicts)).toBe('')
    expect(configurationReview('FC', 'WARDROBE', { F: ['FC-旋转鞋架'] }, dicts)).toBe('')
    item.remark = '柜内旋篮'
    expect(configurationReview('FC', 'WARDROBE', tags, dicts)).toBe('')
  })

  it('全部核对文案只匹配原始名称及原始释义，人工改写不回退', () => {
    for (const [key, term] of Object.entries(guidance.terms)) {
      const item = { dictCode: key.split(':')[1], dictName: term.name, remark: term.base ?? undefined }
      expect(entryTermHint(key, item)).toBe(term.hint)
      expect(entryTermHint(key, { ...item, remark: '本地维护说明' })).toBe('本地维护说明')
    }
  })

  it('旧默认值使用已校订提示，改名或人工修改释义后尊重字典', () => {
    const item = { dictCode: 'LT-调光', dictName: '调光', remark: guidance.terms['F:LT-调光'].base }
    expect(entryTermHint('F:LT-调光', item)).toContain('调色')
    expect(entryTermHint('F:LT-调光', { ...item, remark: '人工说明' })).toBe('人工说明')
    expect(entryTermHint('F:LT-调光', { ...item, dictName: '人工名称' })).toBe(item.remark)
    expect(entryTermHint('A:LT-调光', item)).toBe(item.remark)
  })

  it('同名和同码的材质、面料使用各自来源，不凭本机词表生成缺失项', () => {
    const net = { dictCode: 'WB', dictName: '网布' }
    const linen = { dictCode: 'LI', dictName: '亚麻/棉麻' }
    const material = { ...net, dictCode: 'MESH' }
    const entries = entryTermIndex({ material: [material, linen], fabric: [net, linen] })
    expect(entries.get('material:MESH')?.label).toBe('网布 · 材质')
    expect(entries.get('fabric:WB')?.hint).toContain('穿孔塑壳')
    expect(entries.get('material:LI')?.hint).not.toBe(entries.get('fabric:LI')?.hint)
    expect(entryTermIndex({ fabric: [net] }).has('material:MESH')).toBe(false)
    expect(entryTermIndex({ material: [{ ...material, status: 'disabled' }] }).size).toBe(0)
  })

  it('共享配置的类型不继承其他类型的定向提示，人工编辑后不覆盖', () => {
    const { profile, base } = guidance.types.TRAINING_CHAIR
    const rows = [{ code: profile, name: '测试', layoutNote: '', dims: { E: { description: base, optionCodes: [] } } }]
    expect(entryTypeHint('TRAINING_CHAIR', rows)?.hint).toContain('写字板')
    expect(entryTypeHint('GUEST_CHAIR', rows)).toBeUndefined()
    expect(entryTypeHint('TRAINING_CHAIR', [])).toBeUndefined()
    rows[0].dims.E.description = '定制'
    expect(entryTypeHint('TRAINING_CHAIR', rows)).toBeUndefined()
  })
})
