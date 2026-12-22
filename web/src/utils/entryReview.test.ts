import { describe, it, expect } from 'vitest'
import { reviewCertainty, reviewDraft, reviewChanges, reviewTags, reviewSizes } from './entryReview'
import type { RspuVariant } from '@/types/variant'

describe('录入核对的变更范围', () => {
  it('逐维判断只描述本次合法建议，旧任务和主档值不参与推断', () => {
    const task = { confidence: 'high', sixDimTags: { C: ['旧标签'] }, sixDimSuggestions: { A: ['一字型'], B: ['高背'] } }
    expect(reviewCertainty(task)).toEqual({})
    expect(reviewCertainty({ ...task, sixDimCertainty: {
      A: 'clear', B: 'inferred', C: 'unknown', D: 'clear', X: 'unknown'
    } })).toEqual({ A: 'clear', B: 'inferred', C: 'unknown' })
  })

  const master = {
    productName: '单人沙发', productTypeCode: 'SINGLE', updatedAt: '2026-12-14T12:00:01.001234',
    sixDimTags: { A: ['SF-一字型'], E: ['fabric:LE', 'material:WOOD'] }
  }

  it('批量复核单品预填主选，兼容多选值，已有标注和备选保持不变', () => {
    const recommendation = { suggestedType: 'SOFA', sixDimSuggestions: { A: ['SF-圆弧'], D: ['粗柱腿'], E: ['木', '石'] },
      sixDimCertainty: { A: 'clear', D: 'inferred', E: 'clear' }, sixDimAlternatives: { D: ['四直腿'] } }
    const blank = { ...master, productTypeCode: '', sixDimTags: {} }
    expect(reviewDraft(blank, { ...recommendation, sixDimCertainty: { D: 'unknown' } }).tags.D).toEqual([])
    expect(reviewDraft(blank, { ...recommendation, sixDimCertainty: {} }).tags.E).toEqual([])
    const draft = reviewDraft(blank, recommendation)
    expect(draft.productTypeCode).toBe('SOFA')
    expect(draft.tags.E).toEqual(['木', '石'])
    expect(draft.tags.D).toEqual(['粗柱腿'])
    draft.tags.D.push('脚轮')
    expect(recommendation.sixDimSuggestions.D).toEqual(['粗柱腿'])
    const saved = reviewDraft(master, recommendation)
    expect(saved.productTypeCode).toBe('SINGLE')
    expect(saved.tags.A).toEqual(master.sixDimTags.A)
  })

  it('只查看、调整标签顺序或撤销修改都不写入', () => {
    const draft = reviewDraft(master)
    draft.tags.E.reverse()
    expect(reviewChanges(master, draft)).toBeNull()
    expect(master.sixDimTags.E).toEqual(['fabric:LE', 'material:WOOD'])
  })

  it('保存改名、清空类型与单维清空，不回传尺寸、状态或其他维度', () => {
    const draft = reviewDraft(master)
    draft.productName = ' 休闲沙发 '
    draft.productTypeCode = ''
    draft.tags.A = []
    expect(reviewChanges(master, draft)).toEqual({
      productName: '休闲沙发', productTypeCode: '', sixDimTagChanges: { A: [] }, expectedUpdatedAt: master.updatedAt
    })
  })

  it('兼容旧单值任务和缺失结果，丢弃不可展示的值', () => {
    expect(reviewTags({ A: 'FS-直线', B: [null, '弧形', 3], X: 'extra' })).toEqual({
      A: ['FS-直线'], B: ['弧形'], C: [], D: [], E: [], F: []
    })
    expect(reviewTags(null).E).toEqual([])
  })
})

describe('规格对照', () => {
  const a = { status: 'active', variantId: 'a', sizeText: '740×820×920mm' } as RspuVariant
  const b = { status: 'active', variantId: 'b', dimensions: '{"w":560,"d":580,"h":780}' } as RspuVariant
  const ocr = { dimensions: { w: 560, d: 580, h: 780 } }

  it('多变体未绑定时不给主图猜尺寸，已停用变体不参与选择', () => {
    expect(reviewSizes([a, b], undefined, null).variant).toBe('')
    expect(reviewSizes([a, b], undefined, null).warnings.join()).toContain('多个')
    expect(reviewSizes([a, { ...b, status: 'inactive' }], undefined, null).variant).toBe(a.sizeText)
    expect(reviewSizes([a], 'b', null).warnings.join()).toContain('不可用')
  })

  it('优先对照绑定变体，并区分 OCR 与主档差异', () => {
    expect(reviewSizes([a, b], 'b', '560 * 580 * 780 毫米', ocr).warnings).toEqual([])
    expect(reviewSizes([a, b], 'a', a.sizeText, ocr).warnings.join()).toContain('图片尺寸')
    expect(reviewSizes([a, b], 'b', a.sizeText, ocr).warnings).toEqual(['变体尺寸与主档规格表述不同。'])
  })
  it('不丢弃高度区间，提醒核对不同的读数', () => {
    const r = reviewSizes([{ ...a, sizeText: '560×580×780-860mm' }], 'a', null, ocr)
    expect(r.variant).toContain('780-860')
    expect(r.warnings).toHaveLength(1)
  })
})
