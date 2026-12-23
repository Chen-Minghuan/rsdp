// 生成管理端下载的工作簿。默认从项目根目录运行，兼容原 Python 入口。
import { Workbook, SpreadsheetFile, FileBlob } from '@oai/artifact-tool'
import { readFile, mkdir, mkdtemp, copyFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import assert from 'node:assert/strict'

const root = process.argv[2] || process.cwd()
const source = join(root, 'scripts/product_import_template')
const destination = process.argv[3] || join(root, 'web/public/templates')
const book = Workbook.create({ defaultFont: 'Microsoft YaHei' })
const pine = '#234D45', dark = '#173D37', sage = '#DBEBE4', mint = '#F1F7F4'
const ink = '#243F39', muted = '#4C665E', cream = '#FCF7EC', sand = '#F6E7CC'
const ochre = '#865218', brick = '#993F2F', peach = '#FBEAE4', white = '#FFFFFF'
const rule = { color: '#D7E3DC', style: 'thin' }
const end = 3003

// 只读取字典种子中的编码、名称、排序三元组，排除别名增补记录。
const sql = await readFile(join(root, 'database/schema/zz_seed.sql'), 'utf8')
function dict(type) {
  const pattern = /\('([a-z_]+)',\s*'([^']+)',\s*'([^']+)',\s*(\d+)[,)]/g
  const records = [...sql.matchAll(pattern)].filter(m => m[1] === type)
  records.sort((a, b) => Number(a[4]) - Number(b[4]))
  assert.ok(records.length && new Set(records.map(m => m[2])).size === records.length, type)
  return records.map(m => [m[2], m[3]])
}
const categories = dict('category'), levels = dict('factory_level'), grades = dict('grade')
const styles = dict('style'), materials = dict('material'), tiers = dict('material_grade')
const choices = rows => rows.map(([code]) => code)

// 真表头放在第 3 行。EasyExcel 展开合并格后会重复标题，前两行避开表头关键词。
// 说明放在括号中，清洗后仍可按标准列名、材质档名映射。
const fields = [
  ['产品图片', 160, '建议', '插入浮动图片，整张放在本行 A 列内。原图宽、高均至少 200 像素，清洗时核对主图。'],
  ['型号', 123, '建议', '填工厂原型号，保留前导零。同款多规格连续排列并重复填写型号，方便归组和查重。'],
  ['品名', 136, '建议', '同款各行使用同一个品名。把形态或方向等差异写在规格/模块列。'],
  ['品类', 109, '入库必填', '选品类码或填写中文名。单一品类可用页面默认值补空，混合品类须逐件确认。'],
  ['产品等级', 115, '入库必填', '填 S、A、B 或 C。未填时须在页面选择默认产品等级。请按工厂可供应的等级填写。'],
  ['产品尺寸（mm）', 165, '建议', '按宽×深×高填写。圆桌可填 Φ直径×高，如 Φ1500×760 mm。不同尺寸请分行。'],
  ['材质', 195, '建议', '填原表材料或工艺。多项用英文逗号分开，首项宜为主要材质。'],
  ['含税出厂价（元）', 152, '报价时必填', '填每件含税出厂金额。多档报价可在右侧插列，分别命名为“含税出厂价-A级布”“含税出厂价-半皮”等。'],
  ['交期（天）', 106, '选填', '按天填整数。留空时由系统按工厂交期规则处理。'],
  ['风格', 92, '选填', '可用风格码或名称。办公家具还可用职级码。拿不准时留空。'],
  ['主色', 103, '选填', '按原表填写主色，如原木色、复古黑。'],
  ['规格/模块', 212, '选填', '填写结构、饰面或模块。同款各行可用不同的配置，品名保持一致。'],
  ['材质码', 104, '选填', '填写规格的基础材质码。材质原文填 G 列。'],
  ['场景', 151, '选填', '填适用空间。多个空间用英文逗号分开。'],
  ['数量（件）', 101, '选填', '填该规格的件数，用正整数。起订量请在页面的 MOQ 栏填写。'],
  ['保修年限（年）', 132, '选填', '填 0 至 100 的整数。未知时留空，0 表示保修期为零年。'],
  ['产品说明', 285, '选填', '描述同款共有的外观、结构和配置。需要独立报价的规格请拆行。']
]
// 2026-12-23 本地目录快照。首项是原图对应的款式展示码，不写入工厂型号列。
// 型号取供应商原编码中的型号行。只有 H 列为演示金额，禁止将工厂底价带入公开文件。
const examples = [
  ['FS-TBD-0391', 'MJ-CY22', '甜甜圈餐椅', 'FS', 'A', '430×430×880 mm', '北美进口白蜡木+布艺', 680, 30, 'CR', '原木色', null, null, null, null, null, null],
  ['FS-TBD-0377', 'MJ-CY08', '树杈椅', 'FS', 'A', '530×580×750 mm', '北美进口白蜡木+布艺', 550.5, 30, 'MC', '黑色', null, null, null, null, null, null],
  ['DT-TBD-0052', 'MJ-CZ27', '卡尔餐桌', 'DT', 'A', '1600×800×760 mm', '黑胡桃木皮饰面+内嵌洞石岩板', 2800, 30, 'IL', '图样色', '黑胡桃木皮饰面+内嵌洞石岩板', null, null, null, null, null],
  ['DT-TBD-0052', 'MJ-CZ27', '卡尔餐桌', 'DT', 'A', '1800×900×760 mm', '黑胡桃木皮饰面+内嵌洞石岩板', 3100, 30, 'IL', '图样色', '黑胡桃木皮饰面+内嵌洞石岩板', null, null, null, null, null],
  ['DT-TBD-0052', 'MJ-CZ27', '卡尔餐桌', 'DT', 'A', '2000×900×760 mm', '黑胡桃木皮饰面+内嵌洞石岩板', 3400, 30, 'IL', '图样色', '黑胡桃木皮饰面+内嵌洞石岩板', null, null, null, null, null],
  ['DT-TBD-0066', 'MJ-CZ02', '飞碟餐桌', 'DT', 'A', 'Φ1500×760 mm', '黑胡桃木皮+爱尔兰绿天然奢石', 4300, 35, 'IL', '图样色', '黑胡桃木皮+爱尔兰绿天然奢石', null, null, null, null, null],
  ['DT-TBD-0066', 'MJ-CZ02', '飞碟餐桌', 'DT', 'A', 'Φ1800×760 mm', '黑胡桃木皮+爱尔兰绿天然奢石', 4900, 35, 'IL', '图样色', '黑胡桃木皮+爱尔兰绿天然奢石', null, null, null, null, null],
  ['FS-TBD-0381', 'MJ-CY12', '丹麦PW餐椅', 'FS', 'A', '610×570×740 mm', '北美进口白蜡木+印尼真藤', 750, 30, 'MC', '复古黑', null, null, null, null, null, null]
]
for (const row of examples) {
  assert.equal(row.length, fields.length)
  for (const [idx, list] of [[3, categories], [4, levels], [9, styles]]) {
    assert.ok(choices(list).includes(row[idx]), row[idx])
  }
}

const font = (color = ink, bold = false, size = 10) => ({ name: 'Microsoft YaHei', color, bold, size })
const cell = (sheet, addr, value) => { sheet.getRange(addr).values = [[value]] }
const widths = (sheet, values) => values.forEach((n, i) => { sheet.getCell(0, i).format.columnWidthPx = n })
const high = (sheet, row, n) => { sheet.getCell(row - 1, 0).format.rowHeightPx = n }
function band(sheet, range, value, fill, color, size = 10, align = 'left') {
  const r = sheet.getRange(range)
  if (range.includes(':')) r.merge()
  r.values = [[align === 'left' ? '   ' + value : value]]
  r.format = { fill, font: font(color, true, size), horizontalAlignment: align, verticalAlignment: 'center' }
}
function header(range, fill = pine) {
  range.format = { fill, font: font(white, true), horizontalAlignment: 'center', verticalAlignment: 'center',
    wrapText: true, borders: { insideVertical: { color: white, style: 'thin' } } }
}
function validate(sheet, col, spec, message, strict = true) {
  sheet.getRange(col + '4:' + col + end).dataValidation = {
    rule: spec, ignoreBlanks: true,
    errorAlert: { show: strict, style: 'stop', title: '请核对填写格式', message }
  }
}

async function dataSheet(sample) {
  const s = book.worksheets.add(sample ? '带图示例' : '产品数据')
  s.showGridLines = false
  s.tabColor = sample ? '#C08E4A' : pine
  widths(s, fields.map(f => f[1]))
  high(s, 1, 48)
  high(s, 2, 31)
  high(s, 3, 48)
  band(s, 'A1:C1', sample ? 'RSDP    家具录入示例' : 'RSDP    家具产品录入', dark, white, 15)
  band(s, 'D1:G1', sample ? '已录入商品，仅供参考。正式录入请填「产品数据」。' : '从第 4 行开始填写。请先看「带图示例」。', dark, '#E2EFE9')
  band(s, 'H1:I1', sample ? '本页金额均为演示价' : '每件含税金额以元计', dark, '#F6D7A3', 11, 'center')
  band(s, 'J1:L1', '每批文件归属同一家工厂', dark, white, 10, 'center')
  band(s, 'M1:Q1', sample ? '空白项表示原档案未提供。' : '可选项见「字典参考」。', dark, '#E2EFE9')
  band(s, 'A2:C2', sample ? '01    5 款商品，共 8 行' : '01    商品信息建议填全', sage, pine)
  band(s, 'D2:E2', '* 入库必填，可在页面补齐', peach, brick, 10, 'center')
  band(s, 'F2:G2', '02    同款不同大小或形态分行填', sage, pine)
  band(s, 'H2', sample ? '演示金额（元）' : '报价时必填', sand, ochre, 10, 'center')
  band(s, 'I2', '交付', sage, pine, 10, 'center')
  band(s, 'J2:N2', '03    款式与配置', sage, pine)
  band(s, 'O2:Q2', '04    补充信息', sage, pine)
  s.getRange('A3:Q3').values = [fields.map(([title,,need]) => need === '入库必填' ? title + '\n（*必填）' : title)]
  const last = sample ? 3 + examples.length : 33
  const table = s.tables.add('A3:Q' + last, true, sample ? 'ExampleProducts' : 'ProductInput')
  table.showFilterButton = true
  table.showBandedRows = false
  header(s.getRange('A3:Q3'))
  header(s.getRange('D3:E3'), brick)
  header(s.getRange('H3'), ochre)
  s.getRange('A4:Q' + last).format = {
    font: font(), verticalAlignment: 'center', horizontalAlignment: 'center', wrapText: true,
    borders: { insideHorizontal: rule, bottom: rule, insideVertical: { color: '#E5ECE7', style: 'thin' } }
  }
  for (let r = 4; r <= last; r++) {
    high(s, r, sample ? 110 : 92)
    s.getRange('A' + r + ':Q' + r).format.fill = r % 2 ? mint : white
    if (!sample) s.getRange('D' + r + ':E' + r).format.fill = r % 2 ? '#FCF1EC' : '#FFF8F4'
    s.getRange('H' + r).format.fill = r % 2 ? '#FAF1DF' : cream
  }
  s.getRange('B4:C' + last).format.font = font(pine, true)
  s.getRange('B4:B' + last).setNumberFormat('@')
  s.getRange('F4:F' + last).setNumberFormat('@')
  s.getRange('H4:H' + last).setNumberFormat('#,##0.00')
  s.getRange('H4:H' + last).format.font = font(ochre, true)
  s.getRange('I4:I' + last).setNumberFormat('0')
  s.getRange('O4:P' + last).setNumberFormat('0')
  for (const cols of ['H4:I','O4:P']) s.getRange(cols + last).format.horizontalAlignment = 'right'
  for (const cols of ['G4:G','L4:L','Q4:Q']) s.getRange(cols + last).format.horizontalAlignment = 'left'
  s.freezePanes.freezeRows(3)
  s.freezePanes.freezeColumns(3)
  if (sample) {
    s.getRange('A4:A' + last).format.fill = white
    s.getRange('B4:Q' + last).values = examples.map(row => row.slice(1))
    for (const [i, [code]] of examples.entries()) {
      // PNG 原件直接入表。只调整在工作表中的显示尺寸，保留比例且不跨行。
      const blob = await readFile(join(source, code + '.png'))
      const w = blob.readUInt32BE(16), h = blob.readUInt32BE(20)
      assert.ok(Math.min(w, h) >= 200, code)
      const scale = Math.min(140 / w, 96 / h)
      const widthPx = Math.round(w * scale), heightPx = Math.round(h * scale)
      s.images.add({ blob, contentType: 'image/png', anchor: {
        from: { row: i + 3, col: 0, rowOffsetPx: (110 - heightPx) / 2, colOffsetPx: (160 - widthPx) / 2 },
        extent: { widthPx, heightPx }
      } })
    }
    return
  }
  for (const [col, rows] of [['D', categories], ['E', levels], ['J', [...styles, ...grades]], ['M', materials]]) {
    validate(s, col, { type: 'list', values: choices(rows) }, '请从下拉列表中选择编码。', col === 'E')
  }
  validate(s, 'H', { type: 'decimal', operator: 'greaterThan', formula1: 0 }, '请输入一个大于 0 的金额，没有报价时留空。')
  s.getRange('H4:H' + end).conditionalFormats.addCustom(
    '=IF(COUNTA(H4)=0,FALSE,IFERROR(OR(H4<=0,ROUND(H4,2)<>H4),TRUE))',
    { fill: '#FFCEBE', font: { bold: true, color: brick } })
  validate(s, 'I', { type: 'whole', operator: 'greaterThanOrEqual', formula1: 0 }, '交期请填非负整数。')
  validate(s, 'O', { type: 'whole', operator: 'greaterThan', formula1: 0 }, '件数请填正整数。')
  validate(s, 'P', { type: 'whole', operator: 'between', formula1: 0, formula2: 100 }, '保修年限请填 0 至 100 的整数。')
  s.getRange('D4:E' + end).conditionalFormats.addCustom(
    '=AND(COUNTA($B4:$Q4)>0,LEN(TRIM(D4))=0)', { fill: '#FFC9B8' })
}

function reference(name, title, subtitle, sizes, last) {
  const s = book.worksheets.add(name)
  s.showGridLines = false
  const edge = String.fromCharCode(65 + sizes.length)
  widths(s, [14, ...sizes])
  s.getRange('A1').format.columnWidth = 2
  s.getRange('B2:' + edge + last).format = { font: font(), verticalAlignment: 'center' }
  for (const [i, h] of [12, 41, 27, 9].entries()) high(s, i + 1, h)
  cell(s, 'B2', title)
  s.getRange('B2').format.font = font(pine, true, 14)
  s.getRange('B2:' + edge + '2').format.borders = { bottom: rule }
  cell(s, 'B3', name)
  s.getRange('B3').format.font = font(muted, true)
  cell(s, 'C3', subtitle)
  s.getRange('C3').format.font = font(muted)
  return s
}

function guideSheet() {
  const s = reference('填写说明', '家具产品录入指南', '从「产品数据」第 4 行开始填写。上传时只选这张表，其余工作表可保留。', [202, 125, 735], 29)
  const guide = [
    ['在页面确认', '所属工厂', '一个工作簿对应一家工厂。选择有权限的有效工厂，再确认导入方式和字段映射。'],
    ['* 入库必填', '品类、产品等级', '单一品类要选默认品类。混合品类至少选两个候选，逐件确认。等级留空时，请选默认产品等级。'],
    ['录报价时必填', '含税出厂价', '只建档可跳过报价。报价时每个规格至少填一档正数金额，最多两位小数。示例金额仅作演示。'],
    ['插图与核对', '图片归属', '插入 JPG 或 PNG，选择“浮于单元格上方”。清洗时核对图片归属、同款分组、尺寸和各档单价。']
  ]
  s.getRange('B5:D8').values = guide
  for (const [i, [bg, fg]] of [[sage, pine], [peach, brick], [sand, ochre], [sage, pine]].entries()) {
    const r = 5 + i
    high(s, r, 49)
    const row = s.getRange('B' + r + ':D' + r)
    row.format = { fill: i % 2 ? white : mint, verticalAlignment: 'center', wrapText: true, borders: { bottom: rule } }
    s.getRange('B' + r).format = { fill: bg, font: font(fg, true), verticalAlignment: 'center', horizontalAlignment: 'center' }
    s.getRange('C' + r).format = { font: font(pine, true), verticalAlignment: 'center', horizontalAlignment: 'center' }
  }
  high(s, 9, 13)
  band(s, 'B10:D10', '逐列填写说明      每表最多 3,000 行，整批文件合计不超过 200 MB。', sage, pine)
  high(s, 10, 34)
  high(s, 11, 7)
  s.getRange('B12:D12').values = [['对应列', '填写要求', '填写方法']]
  header(s.getRange('B12:D12'))
  high(s, 12, 34)
  fields.forEach(([label,,need,description], i) => {
    const r = i + 13
    high(s, r, 39)
    const row = s.getRange('B' + r + ':D' + r)
    row.values = [[String.fromCharCode(65 + i) + '    ' + label, need, description]]
    row.format = { fill: i % 2 ? mint : white, wrapText: true, verticalAlignment: 'center', font: font() }
    s.getRange('B' + r).format.font = font(pine, true)
    const [fill, fg] = need === '入库必填' ? [peach, brick] : need === '报价时必填' ? [sand, ochre] : [i % 2 ? mint : white, muted]
    s.getRange('C' + r).format = { font: font(fg, true), fill, horizontalAlignment: 'center', verticalAlignment: 'center' }
  })
}

function dictionarySheet() {
  const s = reference('字典参考', '产品编码速查', '下拉框使用编码。实际可选项以录入页面的最新字典为准。', [154, 171, 15, 107, 175, 15, 118, 240], 35)
  function block(c, r, title, records) {
    const d = String.fromCharCode(c.charCodeAt(0) + 1)
    band(s, c + r + ':' + d + r, title, pine, white)
    high(s, r, 32)
    records.forEach(([code, name], i) => {
      const n = r + i + 1
      high(s, n, 28)
      const row = s.getRange(c + n + ':' + d + n)
      row.values = [[code, name]]
      row.format = { fill: i % 2 ? mint : white, font: font(), verticalAlignment: 'center' }
      s.getRange(c + n).format = { font: font(pine, true), horizontalAlignment: 'center', verticalAlignment: 'center' }
    })
  }
  block('B', 5, 'D 列    产品品类', categories)
  block('E', 5, 'J 列    家居风格', styles)
  block('H', 5, 'M 列    基础材质', materials)
  high(s, 25, 13)
  block('B', 26, 'E 列    产品等级', levels)
  block('E', 26, 'J 列    办公职级', grades)
  block('H', 26, '多档报价时的列名示例', tiers.map(([, name]) => [name, '含税出厂价-' + name]))
}

await dataSheet(false)
await dataSheet(true)
guideSheet()
dictionarySheet()
book.worksheets.setActiveWorksheet('产品数据')
book.recalculate()
// 校验通过才替换下载文件，导出工具的检查报告不进入静态目录。
const temp = await mkdtemp(join(tmpdir(), 'rsdp-import-'))
try {
  const file = join(temp, 'template.xlsx')
  await (await SpreadsheetFile.exportXlsx(book)).save(file)
  const saved = await SpreadsheetFile.importXlsx(await FileBlob.load(file))
  assert.deepEqual(saved.worksheets.items.map(s => s.name), ['产品数据', '带图示例', '填写说明', '字典参考'])
  const [input, sample] = saved.worksheets.items
  assert.deepEqual(input.getRange('A3:Q3').values, sample.getRange('A3:Q3').values)
  assert.ok(input.getRange('A4:Q33').values.flat().every(v => v == null || v === ''))
  assert.equal(input.images.items.length, 0)
  assert.equal(sample.images.items.length, examples.length)
  assert.deepEqual(sample.getRange('B4:Q' + (examples.length + 3)).values, examples.map(row => row.slice(1)))
  await mkdir(destination, { recursive: true })
  const output = join(destination, '产品导入标准模板.xlsx')
  await copyFile(file, output)
  console.log(output)
} finally {
  await rm(temp, { recursive: true, force: true })
}
