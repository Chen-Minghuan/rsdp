import { expect, it } from 'vitest'
import { formatOrderPrice, formatProductPrice, formatProjectAmount, formatQuotePrice, formatTime } from './format'

it('时间展示保留接口传入的日期和时分', () => {
  expect(formatTime('2026-12-22T23:59:12Z')).toBe('2026-12-22 23:59')
  expect(formatTime()).toBe('-')
})

it('订单、汇总、商品列表和报价沿用各自的金额格式', () => {
  expect(formatOrderPrice(1250)).toBe('¥1,250.00')
  expect(formatProjectAmount(1250)).toBe('¥1,250')
  expect(formatProductPrice(1250)).toBe('¥ 1250.00')
  expect(formatQuotePrice(1250)).toBe('¥1250.00')
  expect(formatProjectAmount(null)).toBe('¥0')
  expect(formatOrderPrice()).toBe('-')
  expect(formatProductPrice()).toBe('-')
  expect(formatQuotePrice(Number.NaN)).toBe('-')
})
