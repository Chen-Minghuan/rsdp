import { it, expect } from 'vitest'
import { canAcceptPrice, displayDelta } from './entryPrices'

it('金额差额按十进制核对，不舍入原值', () => {
  expect(displayDelta('1234.85', '￥1,235')).toBe('+0.15')
  expect(displayDelta('98765432101234.33', '98765432101234')).toBe('-0.33')
  expect(canAcceptPrice('123.456')).toBe(false)
  expect(canAcceptPrice('0')).toBe(false)
  expect(canAcceptPrice('-45')).toBe(false)
  expect(canAcceptPrice('1234.85')).toBe(true)
})
