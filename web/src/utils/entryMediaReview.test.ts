import { describe, expect, it } from 'vitest'
import type { EntryMediaJob } from '@/types/entryTask'
import type { ProductDetail } from '@/types/product'
import { armlessDiningCorrection, needsArmCheck } from './seatEvidence'
import { factoryNumberKey, mediaPlan, quickReviewIssue, sameMediaAdvice } from './entryMediaReview'

const tags: Record<string, string[]> = {
  A: ['FS-外露骨架形'], B: ['FS-连体座背'], D: ['FS-实木腿'], E: ['material:LE', 'material:WO'], F: ['FS-局部软包']
}
function options(key: string) {
  return (key === 'C' ? ['FS-扶手', 'FS-木面扶手', 'FS-无扶手'] : tags[key]).map(value => ({ value, label: value }))
}
const job: EntryMediaJob = {
  name: '餐椅', code: 'FS-TBD-0428', category: 'FS', imageId: 'cover', revision: 4, current: true,
  draft: 'd5', taskId: 'task', suggestionTaskId: 'task', rspuId: 'chair', status: 'done', progress: 100,
  recognize: true, vectorize: true, visionReady: true, reviewReason: '有部分建议待复核', tags,
  typeCode: 'ARMCHAIR', styleCode: 'MC', fillStyle: true,
  missingFields: ['type', 'style', ...Object.keys(tags), 'material'], unknownDimensions: ['C'], inferredDimensions: ['E']
}
function product(saved: Record<string, string[]> = {}) {
  return {
    rspu: { rspuId: 'chair', categoryCode: 'FS', productName: '餐椅', updatedAt: 'stamp', sixDimTags: saved },
    images: [{ imageId: 'cover', primary: true, contentRevision: 4 }]
  } as ProductDetail
}

describe('入库后主图复核', () => {
  it('类型猜测不能替代侧部证据，明确确认无扶手餐椅后保留五项建议', () => {
    expect(quickReviewIssue(job, product())).toBe('')
    const initial = mediaPlan(job, product(), options)
    expect(initial.ready).toBe(false)
    expect(initial.patch?.productTypeCode).toBeUndefined()
    expect(initial.patch?.sixDimTagChanges?.C).toBeUndefined()
    const plan = mediaPlan(job, product(), options, { type: 'DINING_CHAIR', edits: { C: ['FS-无扶手'] }, style: true })
    expect(plan.ready && plan.manual).toBe(true)
    expect(plan.axes.map(a => a.source)).toEqual(['suggested', 'suggested', 'edited', 'suggested', 'inferred', 'suggested'])
    expect(plan.patch).toEqual({
      expectedUpdatedAt: 'stamp', productTypeCode: 'DINING_CHAIR', styleCodes: ['MC'],
      sixDimTagChanges: { ...tags, C: ['FS-无扶手'] }
    })
    expect(mediaPlan(job, product(), options, { edits: {}, style: false }).patch?.styleCodes).toBeUndefined()
  })

  it('异形与泛称都不足以确认扶手，保留明确的具体形态', () => {
    for (const side of ['FS-异形/其他', 'FS-扶手', 'FS-无扶手', 'FS-双侧突出翼']) expect(needsArmCheck([side])).toBe(true)
    expect(needsArmCheck(['FS-固定扶手'])).toBe(false)
    const detail = product({ ...tags, C: ['FS-异形/其他'] })
    detail.rspu.productTypeCode = 'ARMCHAIR'
    expect(armlessDiningCorrection(detail.rspu)).toEqual({
      productTypeCode: 'DINING_CHAIR', sixDimTagChanges: { C: ['FS-无扶手'] }, expectedUpdatedAt: 'stamp'
    })
    expect(armlessDiningCorrection({ ...detail.rspu, productName: '休闲椅' })).toBeUndefined()
    expect(armlessDiningCorrection({ ...detail.rspu, sixDimTags: { C: ['FS-固定扶手'] } })).toBeUndefined()
    expect(detail.rspu.sixDimTags.C).toEqual(['FS-异形/其他'])
  })

  it('已有五项、类型和风格时只写一项，切换选项不能改动原值', () => {
    const detail = product(tags)
    detail.rspu.productTypeCode = 'ARMCHAIR'
    detail.styleCodes = ['IT']
    const plan = mediaPlan({ ...job, missingFields: [] }, detail, options, { edits: { C: ['FS-木面扶手'], A: ['其他'] }, style: true })
    expect(plan.patch).toEqual({ expectedUpdatedAt: 'stamp', sixDimTagChanges: { C: ['FS-木面扶手'] } })
    expect(plan.axes.filter(a => a.source === 'saved')).toHaveLength(5)
    expect(plan.ready).toBe(true)
    expect(detail.rspu.sixDimTags.C).toBeUndefined()
  })

  it('普通餐椅、词表外的选项和人工清空的项不默认推测，必须补选', () => {
    const chair = { ...job, typeCode: 'DINING_CHAIR' }
    expect(mediaPlan(chair, product(), options).ready).toBe(false)
    expect(mediaPlan(chair, product(), options, { edits: { C: ['FS-木面扶手'] }, style: true }).ready).toBe(true)
    expect(mediaPlan(job, product(), k => k === 'C' ? [] : options(k)).ready).toBe(false)
    expect(mediaPlan(job, product(), options, { edits: { C: [] }, style: true }).ready).toBe(false)
    expect(mediaPlan(job, product(), options, { edits: { C: ['停用项'] }, style: true }).ready).toBe(false)
    expect(mediaPlan({ ...job, fieldEdits: { C: { kind: 'cleared', at: 'today' } } }, product(), options).ready).toBe(false)
  })

  it('识别未提供类型时先要求选择，只将用户确认的类型作为人工修改', () => {
    const row = { ...job, typeCode: undefined, missingFields: Object.keys(tags) }
    expect(mediaPlan(row, product(), options).ready).toBe(false)
    expect(mediaPlan(row, product(), options, { type: 'ARMCHAIR', style: false, edits: {} }).ready).toBe(false)
    const plan = mediaPlan(row, product(), options, { type: 'ARMCHAIR', style: false, edits: { C: ['FS-木面扶手'] } })
    expect(plan.ready && plan.manual).toBe(true)
    expect(plan.patch?.productTypeCode).toBe('ARMCHAIR')
    expect(plan.fields).not.toContain('type')
  })

  it('仅以服务端可补项生成采纳列表，保留已有值，不复写人工保护的标签', () => {
    const detail = product({ ...tags, C: ['FS-扶手'], E: [] })
    detail.rspu.productTypeCode = 'ARMCHAIR'
    const plan = mediaPlan({ ...job, missingFields: ['E', 'color'] }, detail, options)
    expect(plan.manual).toBe(false)
    expect(plan.ready).toBe(true)
    expect(plan.fields).toEqual(['E'])
    expect(mediaPlan({ ...job, missingFields: [] }, detail, options).ready).toBe(false)
  })

  it('自动采纳的维度可更正，未改动的维度不重复提交，人工清空继续留空', () => {
    const detail = product({ A: tags.A, B: tags.B, C: ['FS-无扶手'], D: tags.D })
    detail.rspu.productTypeCode = 'DINING_CHAIR'
    const partial = { ...job, automaticDimensions: ['A', 'B', 'C', 'D'], pendingDimensions: ['E'],
      ambiguousDimensions: ['E'], missingFields: ['E'], unknownDimensions: [] }
    const plan = mediaPlan(partial, detail, options)
    expect(plan.axes.map(a => a.source)).toEqual(['automatic', 'automatic', 'automatic', 'automatic', 'ambiguous', 'protected'])
    expect(plan.fields).toEqual(['E'])
    expect(plan.ready).toBe(true)
    const edited = mediaPlan(partial, detail, options, { edits: { C: ['FS-木面扶手'] }, style: false })
    expect(edited.manual).toBe(true)
    expect(edited.patch?.sixDimTagChanges).toEqual({ C: ['FS-木面扶手'], E: tags.E })
    expect(detail.rspu.sixDimTags?.C).toEqual(['FS-无扶手'])
  })

  it('不向历史、模拟、抽检异常或不同主图和品类的商品提供快捷保存', () => {
    for (const flag of [{ current: false }, { historical: true }, { reviewBlocked: true }, { running: true },
      { reviewReason: '抽检判错 C' }, { reviewReason: '标签存在冲突' }, { revision: 5 }, { imageId: 'other' },
      { suggestionTaskId: undefined }, { category: 'SF' }, { rspuId: 'other' }]) {
      expect(quickReviewIssue({ ...job, ...flag }, product())).toBeTruthy()
    }
  })

  it('再次预览必须是相同任务、主图、可补字段和候选值', () => {
    expect(sameMediaAdvice(job, { ...job })).toBe(true)
    expect(sameMediaAdvice(job, undefined)).toBeFalsy()
    for (const change of [{ revision: 5 }, { suggestionTaskId: 'new' }, { taskId: 'new' }, { current: false },
      { missingFields: ['style'] }, { tags: { ...tags, A: ['其他'] } }, { typeCode: 'OTHER' }, { autoPending: true }]) {
      expect(sameMediaAdvice(job, { ...job, ...change })).toBeFalsy()
    }
  })
})

describe('同号商品的校正顺序', () => {
  it('忽略全半角、大小写与连接号空格，保留有意义的分隔符', () => {
    expect(factoryNumberKey(' ｍｊ －  ｃｙ５４ ')).toBe('MJ-CY54')
    expect(factoryNumberKey('mj/cy54')).not.toBe(factoryNumberKey('mj-cy54'))
    expect(factoryNumberKey(null)).toBe('')
  })
})
