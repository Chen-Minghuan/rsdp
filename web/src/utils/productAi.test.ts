import { expect, it } from 'vitest'
import type { ProductAiRow } from '@/types/productAi'
import { aiLabel, eligibleFor } from './productAi'

const job: ProductAiRow = {
  name: '单椅', rspuId: 'p1', code: 'FS-01', imageId: 'img1', progress: 100,
  recognize: true, vectorize: true, current: true, visionReady: true, canAdopt: true
}

it('识别成功仍提示复核，不补跑有效建议', () => {
  expect(aiLabel(job)).toContain('待复核')
  expect(eligibleFor(job, 'missing')).toBe(false)
  expect(eligibleFor(job, 'adopt')).toBe(true)
  expect(eligibleFor({ ...job, failed: true }, 'retry')).toBe(true)
  expect(eligibleFor({ ...job, failed: true, historical: true, retryable: false }, 'retry')).toBe(false)
  expect(eligibleFor({ ...job, current: false, canAdopt: false }, 'missing')).toBe(true)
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
