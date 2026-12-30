import { it, expect } from 'vitest'
import { productMaterials, selectMaterialCodes } from './productMaterials'
import {
  uploadPictures,
  movePicture,
  copyProduct,
  newProductMaterials,
  applyAdvice,
  blank,
  differences,
  issues,
  protect,
  variant
} from './singleEntry'

it('复制规格使用独立标识，不携带原报价、组合和图片', () => {
  const a = blank()
  const b = blank()
  a.variants[0].parts.push({ quote: 'q', quantity: 2 })
  const copy = variant(a.variants[0])
  expect(copy.parts).toEqual([])
  expect(new Set([copy.id, a.variants[0].id, b.variants[0].id]).size).toBe(3)
  a.pictures.push({ id: 'first', role: 'variant', targets: [a.variants[0].id], primary: true })
  expect(b.pictures).toEqual([])
})

it('识别只补空项，保留人工清空、已有值与不同品类', () => {
  const f = blank()
  protect(f, 'positioningLabel')
  protect(f, 'sixDimTags/A')
  f.colorPrimaryName = '米色'
  applyAdvice(f, {
    categoryCode: 'FS',
    suggestedStyle: 'MC',
    suggestedType: 'TYPE',
    colorPrimaryName: '蓝色',
    sixDimSuggestions: { A: ['旧值'], B: ['新值'] }, sixDimCertainty: { A: 'clear', B: 'inferred' }
  })
  expect(f.positioningLabel).toBeNull()
  expect(f.sixDimTags).toEqual({ B: ['新值'] })
  expect(f.productTypeCode).toBe('TYPE')
  expect(f.colorPrimaryName).toBe('米色')
  applyAdvice(f, { categoryCode: 'OF', sixDimSuggestions: { C: ['不应填入'] } })
  expect(f.sixDimTags.C).toBeUndefined()
})

it('未知、缺依据、占位主色不进入表单或建议摘要，保留推测提示', () => {
  for (const colorPrimaryName of ['unknown', ' N/A ', '未知', '/', '待识别', '无法判断']) {
    const f = blank()
    const preview = applyAdvice(f, { categoryCode: 'FS', colorPrimaryName,
      sixDimSuggestions: { A: ['未核实'], B: ['漏评'], C: ['有扶手'], D: ['木腿'] },
      sixDimCertainty: { A: 'unknown', C: 'clear', D: 'inferred' } })
    expect(f.sixDimTags).toEqual({ C: ['有扶手'], D: ['木腿'] })
    expect(f.colorPrimaryName).toBeNull()
    expect(preview).toEqual(['FS', '有扶手', '木腿（推测）'])
  }
})

it('空编辑无差异，补图和改价分开呈现', () => {
  const f = blank()
  f.variants[0].quotes.push({
    id: 'q',
    price: 120,
    factory: 'A',
    configuration: null,
    locked: false,
    material: 'MT',
    moq: 1,
    leadDays: 2
  })
  const saved = structuredClone(f)
  expect(differences(saved, f)).toEqual([])
  f.pictures.push({ id: 'picture', role: 'style', primary: true, targets: [] })
  expect(differences(saved, f)).toEqual([expect.stringContaining('主图')])
  f.pictures = []
  f.variants[0].quotes[0].price = 240
  expect(differences(saved, f)).toEqual([expect.stringContaining('120 → 240')])
})

it('实际组合只接受同厂模块', () => {
  const f = blank()
  f.variants[0].kind = 'module'
  f.variants[0].quotes.push({
    id: 'q',
    price: 120,
    factory: 'A',
    configuration: null,
    locked: false,
    material: 'MT',
    moq: 1,
    leadDays: 2
  })
  const set = variant()
  set.kind = 'bundle'
  set.assemblyFactory = 'B'
  set.parts = [{ quote: 'q', quantity: 1 }]
  f.variants.push(set)
  const mixed = () => issues(f, false).some((p) => p.text.includes('同厂'))
  expect(mixed()).toBe(true)
  set.assemblyFactory = 'A'
  expect(mixed()).toBe(false)
})

it('复制整款隔离标签、报价和图片', () => {
  const f = blank()
  f.materialTags.push('a')
  f.pictures.push({ id: 'a', role: 'style', targets: [], primary: true })
  const copy = copyProduct(f, [{ value: 'a', label: '实木' }])
  copy.materialTags.push('b')
  expect(f.materialTags).toEqual(['a'])
  expect(copy.pictures).toEqual([])
  expect(copy.variants[0].id).not.toBe(f.variants[0].id)
})

it('复制历史自由文后，选择标签再撤回只保留材质说明，草稿重开也不会丢失', () => {
  const f = blank()
  const raw = '头层牛皮\n靠背为亚麻'
  f.materialTags = [raw]
  f.description = '型号 · 原商品型号'
  const options = [{ value: 'MT', label: '金属' }]
  const copy = copyProduct(f, options)
  const opened = [...copy.materialTags]
  expect(opened).toEqual([])
  expect(copy.description).toBe('材质原文 · ' + raw)
  copy.materialTags = selectMaterialCodes(opened, ['MT'], options)
  expect(productMaterials(copy.materialTags, options, copy.description)).toEqual({ codes: ['MT'], source: raw })
  copy.materialTags = selectMaterialCodes(opened, [], options)
  expect(newProductMaterials(copy, options)).toEqual({ materialTags: [], description: '材质原文 · ' + raw })
  expect(f.materialTags).toEqual([raw])
  expect(f.description).toBe('型号 · 原商品型号')
})

it('复制含标准标签和原表说明的商品或续办旧草稿，只携带有效码和去重的材质原文', () => {
  const f = blank()
  f.materialTags = ['mt', 'MT', '棉麻', 'OLD']
  f.description = '面料 · 棉麻\n靠背为亚麻\n说明 · 另计运费'
  const options = [{ value: 'MT', label: '金属' }]
  const expected = { materialTags: ['MT'], description: '材质原文 · 棉麻\n靠背为亚麻\nOLD' }
  expect(newProductMaterials(f, options)).toEqual(expected)
  expect(copyProduct(f, options)).toMatchObject(expected)
})

it('排序按资源移动全部适用规格，主图及业务绑定不变', () => {
  const f = blank()
  f.pictures = ['a:1', 'a:2', 'b:3'].map((id, i) => ({ id, primary: i === 0, targets: [String(i)], role: 'variant' }))
  const before = structuredClone(f)
  movePicture(f, 0, 2)
  expect(f.pictures.map((p) => p.id)).toEqual(['b:3', 'a:1', 'a:2'])
  expect(differences(before, f)).toEqual([expect.stringContaining('图片排序')])
  movePicture(f, 2, 0)
  expect(f).toEqual(before)
})
it('规格状态及组合数量独立对比，复制不携带组合', () => {
  const f = blank()
  const v = f.variants[0]
  v.id = 'old'
  v.bundles = [{ id: 'group', supply: null, factory: 'A', parts: [{ quote: 'abc', quantity: 1 }] }]
  const before = structuredClone(f)
  v.status = 'inactive'
  v.bundles[0].parts[0].quantity = 2
  expect(differences(before, f)).toEqual([expect.stringContaining('启用 → 停用'), expect.stringContaining('×2')])
  expect(copyProduct(f, []).variants[0]).toMatchObject({ status: 'active', bundles: [] })
})

it('单张超限、损坏不影响后续图片，重试只请求可重试项', async () => {
  const files = ['甲', '超限', '乙', '丙'].map(
    (name, i) => ({ name, type: 'image/png', size: i === 1 ? 10485761 : 80 }) as File
  )
  const posted: string[] = []
  const failed = await uploadPictures(files, async (file) => {
    posted.push(file.name)
    if (file.name === '乙') throw new Error('读取失败')
  })
  expect(posted).toEqual(['甲', '乙', '丙'])
  expect(failed.map((x) => x.retry)).toEqual([false, true])
  await uploadPictures(
    failed.filter((x) => x.retry).map((x) => x.file),
    async (file) => {
      posted.push(file.name)
    }
  )
  expect(posted).toEqual(['甲', '乙', '丙', '乙'])
})
it('切换账号或商品取消队列，不继续提交余图', async () => {
  const ctl = new AbortController()
  const files = ['甲', '乙'].map((name) => ({ name, type: 'image/png', size: 80 }) as File)
  let calls = 0
  await uploadPictures(
    files,
    async () => {
      calls++
      ctl.abort()
    },
    ctl.signal
  )
  expect(calls).toBe(1)
})

it('授权失效后停止上传队列', async () => {
  const files = ['甲', '乙'].map((name) => ({ name, type: 'image/png', size: 80 }) as File)
  let calls = 0
  await expect(
    uploadPictures(files, async () => {
      calls++
      throw Object.assign(new Error('无权限'), { status: 403 })
    })
  ).rejects.toThrow('无权限')
  expect(calls).toBe(1)
})

it('仅补生成封面向量属于独立操作，取消后可直接退出', () => {
  const before = blank()
  before.pictures.push({ id: 'cover', role: 'style', targets: [], primary: true })
  const form = structuredClone(before)
  form.vectorize = true
  expect(differences(before, form)).toEqual([expect.stringContaining('补齐封面检索向量')])
  form.vectorize = false
  expect(differences(before, form)).toEqual([])
})

it('工厂等级限制覆盖无报价建档与改级，不拦截历史档案的其他修改', () => {
  const form = blank()
  form.productLevel = 'B'
  const blocked = (editing: boolean, original?: string) =>
    issues(form, editing, ['A'], original).some((p) => p.text.includes('归属工厂'))
  expect(blocked(false)).toBe(true)
  expect(blocked(true, 'A')).toBe(true)
  expect(blocked(true, 'B')).toBe(false)
  form.productLevel = 'A'
  expect(blocked(false)).toBe(false)
})

it('保修年限清空在确认摘要中显示原值和空值', () => {
  const form = blank()
  form.warrantyYears = 3
  expect(differences(form, { ...form, warrantyYears: null })).toEqual([expect.stringContaining('3 → 空')])
})
