import { expect, it } from 'vitest'
import type { ProductAiRow } from '@/types/productAi'
import { canFillSingleField, productAiSuggestions } from './productAiSuggestions'

const row: ProductAiRow = {
  rspuId: 'p', name: '装饰桌', code: 'TB-TBD-0108', imageId: 'img', suggestionTaskId: 'task',
  recognize: true, vectorize: true, progress: 100, visionReady: true, current: true,
  saved: true, automaticDimensions: ['A', 'B', 'C', 'D', 'E', 'F'],
  tags: { A: ['TB-长条形'], E: ['material:VENEER', 'material:WO'] },
  inferredDimensions: ['E'], ambiguousDimensions: ['C', 'E'],
  fieldSaves: {
    scene: { mode: 'automatic', at: '1', value: ['LIVING'] },
    color: { mode: 'automatic', at: '1', value: '焦糖棕' }
  },
  missingFields: ['material'], material: ['VENEER', 'WO'],
  fieldSuggestions: { material: ['VENEER', 'WO', 'OLD'], scene: ['LIVING'] }
}
const dims = { A: { label: '整体形态', description: '' }, E: { label: '可见材质', description: '' } }
const dicts = {
  A: [{ dictCode: 'TB-长条形', dictName: '长条形' }],
  material: [{ dictCode: 'VENEER', dictName: '天然木皮' }, { dictCode: 'WO', dictName: '实木' }],
  scene: [{ dictCode: 'LIVING', dictName: '客厅' }]
}

it('只补服务端允许的材质，折叠完整的自动写入记录并保留推测与备选', () => {
  const view = productAiSuggestions(row, dims, dicts)
  expect(view.suggested).toMatchObject([{ name: '材质', value: '天然木皮、实木' }])
  expect(view).toMatchObject({ written: '六维特征、场景、主色', retained: '二级品类、风格', fold: true })
  expect(view.other[0]).toMatchObject({ name: '整体形态', value: '长条形' })
  expect(view.other[4]).toMatchObject({ name: '可见材质', value: '天然木皮 · 材质、实木 · 材质', note: '推测 · 有备选' })
})

it('历史建议、抽检判错和部分写入时直接展示明细，排除人工改动', () => {
  expect(productAiSuggestions({ ...row, historical: true }, dims, dicts).fold).toBe(false)
  const rejected = productAiSuggestions({ ...row, verdicts: { A: 'incorrect' } }, dims, dicts)
  expect(rejected.fold).toBe(false)
  expect(rejected.other[0]).toMatchObject({ note: '错误', tone: 'failure' })
  const partial = productAiSuggestions({
    ...row, automaticDimensions: ['A'], fieldEdits: { scene: { at: '2', kind: 'cleared' } }
  }, dims, dicts)
  expect(partial).toMatchObject({ written: '整体形态、主色', fold: false })
})

it('多项建议按字段显示，不重复列出可勾选维度，未知编码原样显示', () => {
  const view = productAiSuggestions({
    ...row, saved: false, automaticDimensions: [], fillType: true, fillStyle: true,
    typeName: '玄关台', style: '极简', color: '焦糖棕', scene: ['LIVING', 'OLD'],
    missingFields: ['type', 'style', 'A', 'scene', 'color']
  }, dims, dicts)
  expect(view.retained).toBe('')
  expect(view.suggested.map(field => field.value)).toEqual(['玄关台', '极简', '长条形', '客厅、OLD', '焦糖棕'])
  expect(view.other.map(field => field.key)).toEqual(['B', 'C', 'D', 'E', 'F'])
  expect(productAiSuggestions(row, {}, {}).other[0].value).toBe('TB-长条形')
})

it('单项直接进入确认仍受历史状态、任务资格和二级类型约束', () => {
  expect(canFillSingleField(row)).toBe(true)
  for (const change of [
    { historical: true }, { running: true }, { autoPending: true }, { imageId: undefined },
    { suggestionTaskId: undefined }, { missingFields: [] }, { missingFields: ['material', 'scene'] },
    { fillType: true, missingFields: ['A'] }
  ]) {
    expect(canFillSingleField({ ...row, ...change })).toBe(false)
  }
})
