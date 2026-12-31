import { describe, expect, it } from 'vitest'
import type { SupplementTarget } from '@/types/entryTask'
import type { Asset, Hint, Page } from '@/types/pdfEntry'
import { createSupplementMatcher, pdfSupplementSources } from './supplementMatch'

const desk: SupplementTarget = {
  draft: 'row-1', target: 'desk', name: '书桌', models: ['B1104', 'AB-01'], code: 'CT-MC-0001',
  imageId: 'd1', hashes: ['saved', 'shared'],
}
const table: SupplementTarget = {
  draft: 'row-2', target: 'table', name: '餐桌', models: ['B110401'], code: 'CT-MC-0002',
  imageId: 'd2', hashes: ['shared'],
}
const feature = (v: number) => ({ ratio: 1, pixels: new Float32Array([v, v + 22, v + 46]) })

describe('已入库商品图片识别', () => {
  const match = createSupplementMatcher([desk, table], new Map([['desk', feature(30)], ['table', feature(110)]]))

  it('文件名按完整型号或款式编码定位，兼容全角、空格和大小写', () => {
    for (const filename of ['书桌＿ｂ１１０４_2.JPG', 'ab - 01细节.jpeg', 'CT-MC-0001-正面.png']) {
      expect(match({ filename })).toMatchObject({ target: 'desk', confident: true })
    }
    expect(match({ filename: 'B110401.gif' })).toMatchObject({ target: 'table', confident: true })
    expect(match({ filename: 'B110401.bmp' })).toMatchObject({ target: 'table', confident: true })
    expect(match({ model: ' b1104 ', feature: feature(29) })).toMatchObject({ target: 'desk', confident: true })
  })

  it('拒绝局部型号、不同尾号及同一文件名出现多款', () => {
    for (const filename of ['XB1104.jpg', 'B1104-02.png', 'B1104.03.jpg', 'B1104A.png', 'B110402.jpg', 'B1104_B110401.jpg']) {
      expect(match({ filename }).target).toBeUndefined()
    }
  })

  it('同一商品多个草稿不产生歧义，不同商品重号时交给人工选择', () => {
    const again = { ...desk, draft: 'row-3' }
    expect(createSupplementMatcher([desk, again], new Map())({ model: 'AB-01' }).target).toBe('desk')
    const duplicate = createSupplementMatcher([desk, { ...table, models: ['ab-01'] }], new Map())
    expect(duplicate({ model: 'AB-01' }).target).toBeUndefined()
  })

  it('无型号时只推荐本批唯一高度相似的主图，图文冲突或未知画册型号不勾选', () => {
    expect(match({ filename: '实拍.png', feature: feature(35) })).toMatchObject({ target: 'desk', confident: true })
    expect(match({ filename: 'B1104.png', feature: feature(110) }).target).toBeUndefined()
    expect(match({ model: 'B1105', feature: feature(110) }).target).toBeUndefined()
    expect(match({ feature: feature(80) }).target).toBeUndefined()
    const outside = createSupplementMatcher([desk], new Map([['other', feature(30)]]))
    expect(outside({ feature: feature(30) }).target).toBeUndefined()
  })

  it('主图几乎相同或跨过阈值但两款分数过于接近都不预选', () => {
    const near = createSupplementMatcher([desk, table], new Map([['desk', feature(30)], ['table', feature(31)]]))
    expect(near({ feature: feature(30) }).target).toBeUndefined()
    expect(near({ feature: feature(18) }).target).toBeUndefined()
  })

  it('精确重复优先于相似度，跨款共图可手动决定', () => {
    expect(match({ hash: 'saved', feature: feature(110) })).toMatchObject({ target: 'desk', duplicate: true })
    expect(match({ hash: 'shared', model: 'B110401' })).toMatchObject({ target: 'table', duplicate: true })
    const shared = match({ hash: 'shared' })
    expect(shared.duplicate).toBe(true)
    expect(shared.target).toBeUndefined()
    const different = match({ hash: 'saved', model: 'B110401' })
    expect(different.duplicate).toBeFalsy()
    expect(different.confident).toBeFalsy()
  })
})

function image(id: string, x = 0.5): Asset {
  return { id, hash: id, width: 600, height: 400, matrix: [150, 0, 0, 120, 0, 0, 600, 400, x, 0.4] }
}
function hint(model: string, image: number | null): Hint {
  return { model, image, name: null, raw: model, material: null, color: null, size: null, unit: null }
}
function page(images: Asset[], hints: Hint[]): Page {
  return {
    number: 3, rotation: 0, correction: 0, preview: image('page'), thumbnail: image('thumb'),
    text: '', images, hints, failure: null, sampled: [],
  }
}

describe('画册中的配对来源', () => {
  const left = image('left', 0.2), right = image('right', 0.8)
  it('按阅读顺序显示，仍按原始下标对应型号，跳过缩略图和页面图', () => {
    const p = page([right, left, image('thumb'), image('page')], [hint('B1104', 0), hint('B110401', 1)])
    expect(pdfSupplementSources(p)).toEqual([{ asset: left, model: 'B110401' }, { asset: right, model: 'B1104' }])
  })

  it('同图多处绘制按内容去重，互相冲突的型号不能靠出现顺序决定', () => {
    const p = page([left, { ...left, id: 'copy' }], [hint('B1104', 0), hint('B110401', 1)])
    const sources = pdfSupplementSources(p)
    expect(sources).toHaveLength(1)
    const match = createSupplementMatcher([desk, table], new Map([['desk', feature(30)]]))
    expect(match({ ...sources[0], feature: feature(30) }).target).toBeUndefined()
    p.hints[1] = hint('AB-01', 1)
    expect(match(pdfSupplementSources(p)[0])).toMatchObject({ target: 'desk', confident: true })
  })

  it('整页位图即使被旋转或标了型号，也必须人工配对，普通单图仍可自动识别', () => {
    const scan = { ...left, matrix: [0, -400, 600, 0, 0, 400, 600, 400, 0.5, 0.5] }
    const p = { ...page([scan, right], [hint('B1104', 0), hint('B110401', 1)]), bounds: [0, 0, 600, 400] }
    const sources = pdfSupplementSources(p)
    expect(sources).toContainEqual({ asset: scan, wholePage: true })
    expect(sources).toContainEqual({ asset: right, model: 'B110401' })
  })

  it('没有明确位置时只允许单图单型号配对', () => {
    const hints = [hint('B1104', null)]
    expect(pdfSupplementSources(page([right], hints))[0].model).toBe('B1104')
    expect(pdfSupplementSources(page([left, right], [...hints, hint('B110401', null)])).every(s => !s.model)).toBe(true)
  })

  it('解析失败不提供图片，没有可用内嵌图时整页留给人工选择', () => {
    const p = page([], [hint('B1104', null)])
    expect(pdfSupplementSources(p)).toEqual([{ asset: p.preview, wholePage: true }])
    expect(pdfSupplementSources({ ...p, failure: '读取失败' })).toEqual([])
  })
})
