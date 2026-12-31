import { it, expect } from 'vitest'
import { normal, depthMm, depthComparison, compareBook, similarity, suggestedBook, variantFacts, bookPrices, splitKey, bookTextOptions, occupiedByOthers, bookIdentity, sizeInMaterial } from './entryBook'
import { addPage, candidate, orderedImages } from './pdfEntry'
import type { Draft, Page, Workspace } from '@/types/pdfEntry'
import type { EntryBook, EntryTask } from '@/types/entryTask'

it('目居深度有单位才对照，跳过和无文字层不误报一致', () => {
  const excel = depthMm('2880*1550*670H', 'mm')
  expect(excel).toBe(1550)
  expect(depthMm('W288*D136*H67 cm')).toBe(1360)
  expect(depthComparison(excel, 1360)).toContain('深度差异 · Excel 1550 mm / 画册 1360 mm')
  expect(depthComparison(excel, 1360, true)).toContain('已跳过')
  expect(depthComparison(excel, undefined)).toContain('未比对')
  expect(depthMm('2880×1550×670')).toBeUndefined()
  expect(depthMm('1550×670mm')).toBeUndefined()
})

it('米单位异常的换算提示不能用作相同尺寸的依据', () => {
  const result = compareBook({ dimensions: '2400×800×900m' }, { dimensions: '1800×600×700m' })
  expect(result.same).not.toContain('dimensions')
  expect(result.conflicts).toContain('dimensions')
  expect(compareBook({ dimensions: 'Φ1.2×0.8m' }, { dimensions: 'Φ1200×800mm' }).same).toContain('dimensions')
})

it('嵌入图按页面阅读顺序展示，原始图片引用保持稳定', () => {
  const page = { images: [[.1,.36],[.1,.77],[.1,.67],[.1,.57],[.1,.26],[.1,.46]].map(([x,y],i) =>
    ({ id: String(i), matrix: [...Array(8).fill(0), x, y] })) } as Page
  expect(orderedImages(page).map(a => a.index)).toEqual([4,0,5,3,2,1])
  expect(page.images[4].id).toBe('4')
  page.correction = 180
  expect(orderedImages(page).map(a => a.index)).toEqual([1,2,3,5,0,4])
})

it('材质列中的整格尺寸不参与比对，也不代替尺寸列', () => {
  for (const value of ['2800*1040*780H', '２２７×１３３×６３/８５H', '120 x 80 x 75 cm', '2.6米',
    '2400*1050*760-\n970H', '2300*1200*810\n（此尺寸有误差）', '内尺寸\n950*850*900H\n外展尺寸：\n1180*1050*900H']) {
    expect(sizeInMaterial(value)).toBe(true)
    const result = compareBook({ materialTags: value }, { materialTags: value, dimensions: value })
    expect(result.same).toEqual([])
    expect(result.score).toBe(0)
  }
  expect(sizeInMaterial('橡木 20×40')).toBe(false)
  expect(sizeInMaterial('棉麻 2.6米')).toBe(false)
})

it('按合并列独立核对型号和品名，保留名称内的空格与斜杠', () => {
  for (const text of ['AB-S12 测试沙发', 'ＡＢ－Ｓ１２／测试沙发', 'AB-S12测试沙发', 'AB-S12\n测试沙发', 'AB-S12 \r\n 测试沙发']) {
    expect(bookIdentity(text)).toEqual({ externalCode: 'AB-S12', productName: '测试沙发' })
  }
  expect(bookIdentity('8123 测试凳 圆/方')).toEqual({ externalCode: '8123', productName: '测试凳 圆/方' })
  expect(bookIdentity('AB-1\n测试凳\n第二款').externalCode).toBeNull()
  expect(bookIdentity('系列甲 双人位')).toEqual({ externalCode: null, productName: '系列甲 双人位' })
  expect(bookIdentity('')).toEqual({ externalCode: null, productName: '' })
})

it('短英文开头的品名需要明确的型号边界', () => {
  for (const value of ['AB-C12\nWAVE床', 'AB-C12 \r\n WAVE床', 'AB-C12 WAVE床']) {
    expect(bookIdentity(value)).toEqual({ externalCode: 'AB-C12', productName: 'WAVE床' })
  }
  expect(bookIdentity('AB-C12CC床')).toEqual({ externalCode: null, productName: 'AB-C12CC床' })
})

it('同号异名时即使只剩一款且图片相似也不推荐，保留型号排序和差异提示', () => {
  const sheet = bookIdentity('AB-C12 云朵床')
  const match = compareBook(sheet, { ...sheet, productName: '云朵床高脚款' }, 100)
  expect(match.conflicts).toEqual(['productName'])
  expect(match.score).toBeGreaterThan(0)
  expect(suggestedBook([{ ...match, value: 'other' }])).toBeUndefined()
  expect(compareBook(sheet, { externalCode: 'AB-C12' }).manual).toBe(false)
})

it('合并列同名异号保留冲突，即使图片相似也不推荐', () => {
  const row = bookIdentity('8123 测试凳')
  const match = compareBook(row, { productName: '测试凳', externalCode: 'AB-S12' }, 100)
  expect(match.conflicts).toEqual(['externalCode'])
  expect(suggestedBook([{ ...match, value: 'other' }])).toBeUndefined()
})

it('文字对照先过滤报价、组合、配件与其他工作表占用，再取前十二名和规则推荐', () => {
  const ranked = Array.from({ length: 18 }, (_, i) => {
    const d = candidate([], 1)
    d.id = String(i)
    return { d, value: d.id, score: 100 - i, manual: false }
  })
  const variant = (i: number) => ranked[i].d.item.form.variants[0]
  variant(0).quotes.push({ id: 'q', factory: null, configuration: null, material: null, leadDays: null, moq: null, price: 10, locked: false })
  variant(1).bundles = [{ id: 'b', factory: 'f', supply: null, parts: [] }]
  variant(2).parts.push({ quote: 'q', quantity: 1 })
  ranked[3].d.state = 'blocked'
  ranked[4].d.joined = true
  ranked[5].d.joined = true
  ranked[5].d.state = 'failed'
  const saved = { task: 'pdf', revision: 1, rows: { 3: { candidate: '5', sourceRow: 3, checked: true, pictures: {} } } }
  const occupied = occupiedByOthers(ranked.map(o => o.d), saved)
  const options = bookTextOptions(ranked, occupied)
  expect(options.map(o => o.value)).toEqual(ranked.slice(5, 17).map(o => o.value))
  expect(suggestedBook(options)).toBe('5')
  expect(bookTextOptions(ranked.slice(0, 5), occupied)).toEqual([])
  expect(ranked).toHaveLength(18)
})

it('报价对照显示清洗金额，区分清空、停用、跳过和待核实列', () => {
  const raw = { 价格: '2000', 旧价: '1500', 备选: '1800' }
  const roles = { 价格: 'factory', 旧价: 'none', 备选: 'review' } as const
  const prices = bookPrices(roles, raw, (h) => (h === '价格' ? '2300' : null), false)
  expect(prices[0]).toEqual({ header: '价格', original: '2000', current: '2300', state: '含税出厂价' })
  expect(prices.map((p) => p.state)).toEqual(['含税出厂价', '不导入', '待确认'])
  expect(bookPrices(roles, raw, () => null, false)[0]).toMatchObject({
    current: '—',
    state: '含税出厂价 · 空值不建报价',
  })
  expect(bookPrices(roles, raw, () => '2300', true)[0].state).toContain('已停用')
})

it('两本画册的本地组号相同时保留已入库编号，同一候选复用原拆款编号', () => {
  const match = { candidate: 'a', sourceRow: 3, checked: true, pictures: {} }
  const book: EntryBook = { task: 'pdf-a', revision: 1, rows: { '-1': match } }
  const task: EntryTask = {
    id: 'excel',
    fileName: '报价.xlsx',
    revision: 1,
    prices: [],
    form: { book, revision: 0, specifications: {}, settings: { batchId: 'excel', mapping: {} } },
    drafts: [
      { id: 'a', rows: [-1], state: 'done', attempts: 1 },
      { id: 'old', rows: [-2], state: 'excluded', attempts: 1 },
    ],
  }
  expect(splitKey({ task: 'pdf-b', revision: 1, rows: {} }, task, 'b')).toBe(-3)
  task.drafts[0].state = 'failed'
  expect(splitKey({ ...book, rows: {} }, task, 'a')).toBe(-1)
  expect(splitKey(book, undefined, 'b')).toBe(-2)
})

it('跨页灰、灰、白去重并调序后按规格来源取色和材质，优先使用人工修正的字典名称', () => {
  const work: Workspace = { page: 1, handled: [], skipped: [], frames: [] }
  const drafts: Draft[] = []
  const pages = ['灰', '灰', '白'].map(
    (color, i) =>
      ({
        number: i + 1,
        preview: { hash: String(i) },
        text: String(i),
        hints: [
          { model: 'AB01', name: '沙发', color, material: i === 2 ? '皮' : '布', raw: color + (i === 2 ? '皮' : '布') },
        ],
      }) as Page,
  )
  pages.forEach((p) => addPage(drafts, work, p, pages))
  const item = drafts[0].item
  expect(item.form.variants).toHaveLength(2)
  const byPage = new Map(pages.map((p) => [p.number, p]))
  const dict = { color: new Map([['BL', '蓝色']]), material: new Map([['MT', '金属']]) }
  expect(variantFacts(item, byPage, undefined, dict)[1]).toMatchObject({ colorPrimaryName: '白', materialTags: '皮' })
  item.form.variants.reverse()
  const white = item.form.variants[0]
  white.source = '人工补充的来源'
  pages[2].hints.unshift(pages[0].hints[0])
  const facts = () => variantFacts(item, byPage, work.variantHints, dict)
  expect(facts().map((v) => v.colorPrimaryName)).toEqual(['白', '灰'])
  white.color = 'BL'
  white.material = 'MT'
  expect(facts()[0]).toMatchObject({ colorPrimaryName: '蓝色', materialTags: '金属' })
  expect(compareBook({ externalCode: 'AB01', colorPrimaryName: '白' }, facts()[0]).manual).toBe(true)
})

it('保留型号前导零、分款后缀和斜杠', () => {
  expect(normal(' ｐ－０１０ A ')).toBe('P010A')
  for (const other of ['P10A', 'P010B', 'P010/A']) expect(normal(other)).not.toBe('P010A')
})
it('同款尺寸冲突不被同名或相似图抵消', () => {
  const sheet = { externalCode: 'P-03', dimensions: '2400*900*800', sizeUnit: 'mm', colorPrimaryName: '灰' }
  const pdf = { externalCode: 'P03', dimensions: '238×90×80 cm', colorPrimaryName: '红' }
  expect(compareBook(sheet, pdf, 100).conflicts).toEqual(['dimensions', 'colorPrimaryName'])
  expect(compareBook(sheet, { ...pdf, dimensions: '2.4×0.9×0.8米' }).same).toContain('dimensions')
  expect(compareBook(sheet, pdf).score).toBeGreaterThan(compareBook(sheet, { ...pdf, externalCode: 'P03B' }, 100).score)
})
it('单色和缺图不会产生虚假的满分', () => {
  expect(similarity([0, 0], [0, 0])).toBeUndefined()
  expect(similarity([10, -20], [1, -2])).toBe(100)
  expect(similarity([1, 1], [1, -1])).toBe(0)
  expect(compareBook({}, {}).score).toBe(0)
})

it('素格同尺寸 A/B/C 保留分款，圆方混合原行不预选其中一款', () => {
  const sheet = { productName: '素格小柜A款', dimensions: '900*350*850' }
  const item = (value: string) => ({
    value,
    ...compareBook(sheet, { ...sheet, productName: '素格小柜 ' + value + '款' }, 99),
  })
  expect(suggestedBook([item('A'), item('B')])).toBe('A')
  expect(suggestedBook([item('B')])).toBeUndefined()
  expect(suggestedBook([item('A'), item('A')])).toBeUndefined()
  const stool = compareBook({ productName: '绳编沙漏凳（圆+方）' }, { productName: '绳编沙漏凳（圆）' }, 100)
  expect(stool.manual).toBe(true)
})

it('伟豪同规格不同编号、同编号异色和仅凭图片均不预选', () => {
  const a = { externalCode: '27NLM001', productName: '升降主管台', colorPrimaryName: '梨木+天使白' }
  expect(compareBook(a, { ...a, externalCode: '27NHS001' }, 100).manual).toBe(true)
  expect(compareBook(a, { ...a, colorPrimaryName: '皇室柚木+高级灰' }, 100).manual).toBe(true)
  expect(compareBook(a, { ...a, externalCode: '２７ＮＬＭ－００１' }).manual).toBe(false)
  expect(compareBook({}, {}, 100).manual).toBe(true)
})
