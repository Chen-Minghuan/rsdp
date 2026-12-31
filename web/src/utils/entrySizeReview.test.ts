import { describe, expect, it } from 'vitest'
import { diameterChoices, diameterReview, sizeReviewHint, sizeReviewPreview } from './entrySizeReview'

describe('清单尺寸对照', () => {
  it('米单位异常时提示核实原文，保留正常的米和毫米换算', () => {
    const raw = '2076*463*394m'
    expect(sizeReviewPreview(raw, undefined, '尺寸').warning).toContain('100 米')
    expect(sizeReviewHint(raw, '按米换算后成品尺寸达到 100 米')).toContain('本行尺寸')
    expect(sizeReviewPreview(raw + 'm', undefined, '尺寸').preview).toBe('2076 × 463 × 394 mm')
    expect(sizeReviewPreview('2.076*0.463*0.394m', undefined, '尺寸').preview).toBe('2076 × 463 × 394 mm')
  })
  const raw = '大：D900*H31                       小：D500*H470 '
  it('按原件档位和数值展示，清洗丢掉标签后仍能对照，大件的价格不推荐给小件', () => {
    const r = diameterReview(raw, 'D900*H31        D500*H470', ['大：2580'], 'mm')
    expect(r.choices.map(v => v.formatted)).toEqual(['Φ900×31'])
    expect(r.tip).toContain('「大」')
    expect(r.tip).toContain('H31')
    expect(r.tip).toContain('31 mm')
    expect(diameterReview(raw, 'Φ900×315', ['大：2580']).choices).toEqual([])
    expect(diameterReview(raw, raw, ['大：2580', '小：1580']).choices).toHaveLength(2)
    expect(diameterReview(raw, raw, ['2680/套']).tip).toBe('')
  })
  it('完整三维、辅助尺寸、带说明的行不给出丢字的直径填入选项', () => {
    for (const s of ['W900*D500*H470', 'D500×H470 含脚轮', '座高 D500*H470', '包装 D500*H470']) {
      expect(diameterChoices(s)).toEqual([])
    }
    expect(diameterChoices('Ｄ９０．５＊Ｈ３１ｃｍ')[0].formatted).toBe('Φ90.5×31cm')
    expect(sizeReviewHint(raw, '')).toContain('深度')
    expect(sizeReviewHint('870*810/750*810/420H', '请区分成品宽深高与座高')).toContain('（座高420）')
  })
  it('预览仅用于核对完整的主体尺寸，显式单位冲突、残缺和非整毫米不显示成功', () => {
    expect(sizeReviewPreview('Φ50×47\nΦ90×31', 'cm', '尺寸')).toEqual({ preview: 'Φ500 × 470 mm、Φ900 × 310 mm' })
    expect(sizeReviewPreview('1500*750*740', undefined, '尺寸（MM)')).toEqual({ preview: '1500 × 750 × 740 mm' })
    expect(sizeReviewPreview('Φ90×31cm', 'mm', '').warning).toContain('不一致')
    expect(sizeReviewPreview('Φ50×47\nD900*H31', 'mm', '').warning).toBeTruthy()
    expect(sizeReviewPreview('50×47', undefined, '尺寸').warning).toContain('单位')
    expect(sizeReviewPreview('50×47.2', 'mm', '尺寸').warning).toContain('整毫米')
  })
})
