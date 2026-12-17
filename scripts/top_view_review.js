// P1.8 离线试算。只接受已核实的部件投影和安装条件，不写图库、主档或画布。
const fs = require('node:fs')
const path = require('node:path')
const directory = path.resolve(__dirname, '../docs/08-roadmap/assets/p18a')

function read(name) {
  const lines = fs.readFileSync(path.join(directory, name + '.tsv'), 'utf8').trimEnd().split(/\r?\n/)
  const keys = lines.shift().split('\t')
  return lines.map(line => {
    const cells = line.split('\t')
    if (cells.length !== keys.length) throw Error('列数异常 ' + name)
    return Object.fromEntries(keys.map((k, i) => [k, cells[i]]))
  })
}

const routes = read('geometry-routes')
const branches = read('geometry-branches')
// 仅为本轮观察过的输入列出 A 维依据。未覆盖的形态保留类型级列表。
const outlines = new Map(read('placement-outlines').map(r => [r.类型码, r.A维原码]))
const dimensions = (...sizes) => sizes.every(n => Number.isFinite(n) && n > 0)

// 单位 mm。x 向观察者右，y 向观察者，z 向上。锚点可以在轮廓外。
function transform([x, y], anchor, location, degrees, mirror = false) {
  if (![x,y,...anchor,...location].every(Number.isFinite) || ![0,90,180,270].includes(degrees)) {
    throw Error('坐标或角度未核实')
  }
  const dx = (x - anchor[0]) * (mirror ? -1 : 1)
  const dy = y - anchor[1]
  const [u,v] = [[dx,dy],[-dy,dx],[-dx,-dy],[dy,-dx]][degrees / 90]
  return [location[0] + u, location[1] + v]
}

function frontSide(side, view) {
  if (!['left','right'].includes(side)) return null
  if (view === 'front') return side
  if (view === 'seated') return side === 'left' ? 'right' : 'left'
  return null
}

function validBox(box) {
  return Array.isArray(box) && box.length === 6 && box.every(Number.isFinite)
    && [0,1,2].every(i => box[i] < box[i+3])
}

function bounds(parts, anchor = [0,0], position = [0,0], degrees = 0, mirror = false) {
  if (!parts?.length || !parts.every(validBox)) return null
  const points = parts.flatMap(([x,y,,X,Y]) => [[x,y],[x,Y],[X,y],[X,Y]])
    .map(pt => transform(pt, anchor, position, degrees, mirror))
  const xs = points.map(p => p[0]), ys = points.map(p => p[1])
  return [Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys)]
}

// 各层均由已知长方体并集表达。对弧、斜边等不能直接把外包矩形当精确形体。
function relation(a, b) {
  if (!validBox(a) || !validBox(b)) return 'unknown'
  const overlap = [0,1,2].map(i => Math.min(a[i+3], b[i+3]) - Math.max(a[i], b[i]))
  return overlap.some(d => d < 0) ? 'apart' : overlap.includes(0) ? 'touch' : 'intersect'
}

function installation(host, part) {
  if (!host?.id || !part || part.host !== host.id || !part.state || part.state !== host.state
      || !validBox(host.box) || !validBox(part.box) || host.unit !== 'mm' || part.unit !== 'mm') return 'unknown'
  const [x,y,z,X,Y,Z] = host.box
  const [u,v,w,U,V,W] = part.box
  switch (part.mount) {
    case 'seat': // 实际承托面或床围内空，z 上沿为承托标高
      return w === Z && u >= x && U <= X && v >= y && V <= Y ? 'fit' : 'conflict'
    case 'clamp': {
      const {min, max, bite, clear} = part
      if (!dimensions(min,max,bite,clear) || min > max) return 'unknown'
      return u >= x && U <= X && v === Y && w === Z && Z-z >= min && Z-z <= max && bite <= clear
        && bite <= Y-y ? 'fit' : 'conflict'
    }
    case 'track': // 单根沿 x 水平的直轨
      if (!dimensions(part.stack, part.opening) || !part.profile || !host.profile) return 'unknown'
      return host.profile === part.profile && W === z && u >= x && U <= X && v >= y && V <= Y
        && part.stack + part.opening <= X-x ? 'fit' : 'conflict'
    case 'hang':
      if (!Array.isArray(part.pin) || part.pin.length !== 2 || !part.pin.every(Number.isFinite)) return 'unknown'
      return W === z && part.pin[0] >= x && part.pin[0] <= X && part.pin[1] >= y && part.pin[1] <= Y
        ? 'fit' : 'conflict'
    case 'wall':
      return v === Y && u >= x && U <= X && w >= z && W <= Z ? 'fit' : 'conflict'
    default: return 'unknown'
  }
}

// 试算一项净距。不同族使用不同的实测分量，缺项不能按零处理。
function margin(row, available, parts) {
  if (parts.length !== row['减项参数（按出现顺序）'].split(',').length || !dimensions(available, ...parts)) return null
  let used = parts.reduce((a,b) => a + b, 0)
  switch (row.候选族) {
    case 'B1': case 'S2': case 'C3': case 'W2': case 'P1': case 'A3':
      used = Math.max(...parts)
      break
    case 'S8': case 'T4':
      if (parts[2] >= Math.min(parts[0], parts[1])) return null
      used -= 2 * parts[2]
      break
    case 'P2':
      if (parts[1] > 90) return null
      used = parts[0] * Math.sin(parts[1] * Math.PI / 180)
      break
    case 'R2':
      if (!Number.isInteger(parts[1])) return null
      used = parts[0] * parts[1] + parts[2]
      break
  }
  return available - used
}

// 只取候选，不据此授予摆放许可。人工确认的 ID 与当前规格、配置、版本逐一比对。
function nominate(input) {
  const {category, type, variant, style, outline, tags = [], proof = [], override, fallback} = input
  const options = routes.filter(r => r.大类 === category && r.类型码 === type).map(r => r.候选族)
  const review = (reason, candidates = options) => ({source:'review', reason, candidates})
  if (!style || !variant || input.unit !== 'mm' || !dimensions(input.width,input.depth)) {
    return review('确认款式、变体、单位和成品宽深')
  }
  const manual = override ?? fallback
  if (manual) {
    if (!manual.confirmed || !manual.version || manual.version !== input.version || manual.style !== style
        || manual.type !== type || !options.includes(manual.family) || !manual.config || manual.config !== input.config
        || (override ? manual.variant !== variant
          : !Array.isArray(manual.variants) || !manual.variants.includes(variant))) {
      return review('人工绑定失效或范围不符')
    }
    return {source:override ? 'variant' : 'style', family:manual.family}
  }
  if (!options.length || !outline) return review('近似占位，缺类型或轮廓')
  if (!Array.isArray(tags) || !Array.isArray(proof)) return review('六维或取证信息格式不符')
  const alternatives = branches.filter(b => b.类型码 === type)
  const signals = alternatives.filter(b => b.维度 === 'A' ? b.试验原码 === outline : tags.includes(b.试验原码))
  const verified = signals.filter(b => proof.includes(b.还需满足的条件))
  if (signals.length !== verified.length || verified.length > 1) return review('分支冲突或缺结构依据')
  if (outlines.get(type) !== outline && !verified.some(b => b.维度 === 'A')) {
    return review('轮廓超出本轮核对范围')
  }
  const family = verified[0]?.另一候选族 ?? (alternatives.length ? alternatives[0].首列对照族 : options[0])
  if (!options.includes(family)) return review('候选不在当前范围')
  return {source:'candidate', family}
}

// 一行对应一条适用关系，避免将同一类型的库存数按候选族重复累加。
function inventory() {
  const samples = new Map(read('geometry-samples').map(row => [row.类型码,row]))
  const reference = new Map(read('placement-references').map(row => [row.类型码,row]))
  const baseline = read('geometry-cases')
  const rows = [['大类','类型码','候选族','研究任务','主档覆盖','同类型参考（非绑定）','复用前提','改分支或拆分条件','还要取得','精确图许可']]
  for (const route of routes) {
    const { 大类:category, 类型码:type, 候选族:family } = route
    const trial = baseline.some(b => b.类型码 === type && b.候选族 === family)
    const branch = branches.find(b => b.类型码 === type && b.另一候选族 === family)
    const actions = [trial && '族算例', branch && '分支对照'].filter(Boolean)
    const ref = reference.get(type)
    const rule = branch ? branch.还需满足的条件 + '；排除' + branch.单凭此项不够 : route['分支取证条件（评审建议）']
    const needed = [route.类型专属输入,route.依配置追加,route.状态核对].join('、')
    rows.push([category,type,family,actions.join('、') || '同族核查', samples.has(type) ? '有' : '无',
      ref?.资料对象 ?? '待收', route.族级最低输入,rule,needed,'未确认'])
  }
  return rows.map(row => row.join('\t')).join('\n') + '\n'
}

if (require.main === module) {
  const file = path.join(directory,'placement-inventory.tsv')
  if (process.argv[2] === '--check') {
    if (fs.readFileSync(file,'utf8').replaceAll('\r\n','\n') !== inventory()) throw Error('缺口表与依据不一致')
  } else if (process.argv[2] === '--write') fs.writeFileSync(file,inventory())
  else process.stdout.write(inventory())
}

module.exports = {read, routes, branches, transform, frontSide, bounds, relation, installation, margin, nominate, inventory}
