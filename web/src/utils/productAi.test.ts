import { expect, it } from 'vitest'
import type { ProductAiRow } from '@/types/productAi'
import { aiEstimate, aiLabel, aiRatio, automaticLabels, currentTagAdvice, eligibleFor } from './productAi'
import type { ProductDetail } from '@/types/product'

const job: ProductAiRow = {
  name: '单椅', rspuId: 'p1', code: 'FS-01', imageId: 'img1', progress: 100,
  recognize: true, vectorize: true, current: true, visionReady: true, canAdopt: true
}

it('仅人工模式提示复核，智能批次保留真实的缺项统计', () => {
  expect(aiLabel({ ...job, mode: 'smart', pendingDimensions: ['E'] })).toBe('缺 1 维')
  expect(aiLabel(job)).toContain('待复核')
  expect(eligibleFor(job, 'missing')).toBe(false)
  expect(eligibleFor(job, 'adopt')).toBe(true)
  expect(eligibleFor({ ...job, failed: true }, 'retry')).toBe(true)
  expect(eligibleFor({ ...job, failed: true, historical: true, retryable: false }, 'retry')).toBe(false)
  expect(eligibleFor({ ...job, current: false, canAdopt: false }, 'missing')).toBe(true)
})

it('备选只出现在同商品、同分类、同版主图的有效详情中', () => {
  const detail = { rspu: { rspuId: 'p1', categoryCode: 'FS' }, images: [{ primary: true, imageId: 'img1', contentRevision: 3 }] } as ProductDetail
  const row = { ...job, revision: 3, category: 'FS', alternatives: { E: ['material:WO'] } }
  expect(currentTagAdvice(row, detail)?.alternatives).toEqual(row.alternatives)
  for (const change of [{ historical: true }, { reviewBlocked: true }, { autoPending: true }, { running: true },
    { revision: 4 }, { category: 'FC' }, { imageId: 'new' }, { rspuId: 'p2' }, { current: false }]) {
    expect(currentTagAdvice({ ...row, ...change }, detail)).toBeUndefined()
  }
})

it('在途和无图禁用操作，已保存与智能采纳分别展示', () => {
  for (const action of ['missing', 'retry', 'recognize', 'adopt'] as const) {
    expect(eligibleFor({ ...job, running: true }, action)).toBe(false)
    expect(eligibleFor({ ...job, imageId: undefined }, action)).toBe(false)
  }
  const saved = { ...job, saved: true, canAdopt: false }
  expect(aiLabel(saved)).toBe('六维已保存')
  expect(aiLabel({ ...saved, automatic: true })).toContain('智能采纳')
})

it('区分部分智能采纳、人工补齐和全部智能采纳', () => {
  const row = { ...job, canAdopt: false, automatic: true, automaticDimensions: ['A', 'B', 'C', 'D'], pendingDimensions: ['E', 'F'] }
  expect(aiLabel(row)).toBe('已自动保存 4 维 · 待复核 2 维')
  expect(aiLabel({ ...row, saved: true, pendingDimensions: [] })).toBe('六维已保存')
  expect(aiLabel({ ...row, saved: true, automaticDimensions: [...row.automaticDimensions, 'E', 'F'] })).toBe('六维已智能采纳')
})

it('六维已齐也能看到自动写入的场景，不混入人工采纳或已更改的项目', () => {
  const row: ProductAiRow = { ...job, saved: true, automaticDimensions: [], fieldSaves: {
    scene: { mode: 'automatic', at: '1', value: ['BEDROOM'] },
    fabric: { mode: 'manual', at: '1', value: ['LI'] },
    color: { mode: 'automatic', at: '1', value: '原木色' }
  } }
  expect(automaticLabels(row)).toEqual(['场景', '主色'])
  expect(automaticLabels({ ...row, automaticDimensions: ['C'], fieldEdits: { color: { kind: 'edited', at: '2' } } })).toEqual(['C', '场景'])
  expect(automaticLabels({ ...row, missingFields: ['scene'] })).toEqual(['主色'])
})

it('仅补缺向量或用户选中的空项，不触发新识别', () => {
  const row = { ...job, suggestionTaskId: 'S', missingFields: ['D'], vectorReady: false }
  expect(eligibleFor(row, 'vector')).toBe(true)
  expect(eligibleFor({ ...row, vectorReady: true }, 'vector')).toBe(false)
  expect(eligibleFor(row, 'fill')).toBe(true)
  expect(eligibleFor({ ...row, autoPending: true }, 'fill')).toBe(false)
  expect(eligibleFor({ ...row, missingFields: [] }, 'fill')).toBe(false)
  expect(aiEstimate('fill', [row]).cost).toBe(0)
})

it('二级分类、视觉和仅重试向量独立预估，未知用量不能当零', () => {
  expect(aiEstimate('missing', [{ ...job, fillType: true, chatEstimate: 0.12 }])).toEqual({ chats: 2, vectors: 0, cost: 0.24 })
  expect(aiEstimate('retry', [{ ...job, retryVector: true }])).toEqual({ chats: 0, vectors: 1, cost: null })
  expect(aiEstimate('vector', [{ ...job, vectorEstimate: 0.004 }]).cost).toBe(0.004)
  expect(aiRatio(0, 0)).toBe('—')
  expect(aiRatio(1, 3)).toBe('33.3%')
})

it('后续清空和人工改值独立展示，不推断识别判错', async () => {
  const { reviewFields } = await import('./productAi')
  const fields = reviewFields({
    fieldSuggestions: { color: ['米白'], material: ['ST'] },
    fieldSaves: { color: { value: '米白', mode: 'manual', at: '1' } },
    fieldEdits: { color: { kind: 'cleared', at: '2' }, material: { kind: 'edited', value: ['MT'], at: '3' } },
  } as unknown as import('@/types/productAi').ProductAiRow)
  expect(fields[0]).toMatchObject({ name: '主色', saved: '人工确认保存 米白', edited: '后续人工清空' })
  expect(fields[1].edited).toBe('人工改为 MT')
})
