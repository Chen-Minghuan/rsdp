const test = require('node:test')
const assert = require('node:assert/strict')
const { read,routes,branches,transform,frontSide,bounds,relation,installation,margin,nominate } = require('./top_view_review')
const cases = read('placement-cases')
const outlineFor = type => read('placement-outlines').find(x=>x.类型码===type).A维原码
const product = {style:'s',variant:'v',width:2800,depth:1650,unit:'mm',version:2,config:'left'}
const host = {id:'H', state:'installed', unit:'mm'}
const child = {host:'H', state:'installed', unit:'mm'}

test('17 项补证逐条对应原分组，不用跨型号资料决定解除互斥', () => {
  const pairs = read('entry-pairs').filter(r => /^(DK|LT)-/.test(r.词二) && ['待判','补证后复审'].includes(r.原分组))
  const evidence = read('placement-pair-sources')
  const key = r => [r.原分组,r.词二].join('/')
  assert.equal(pairs.length,17)
  assert.deepEqual(evidence.map(key).sort(),pairs.map(key).sort())
  for (const item of evidence) {
    assert.match(item.来源,/^https:\/\//)
    assert.ok(item.仍缺判断依据 && item.本轮结论.startsWith('保留互斥'))
  }
})

test('逐类参考与结构清单分离，外部资料和本机图均不自动取得精确图许可', () => {
  const refs = read('placement-references')
  const inventory = read('placement-inventory')
  assert.equal(refs.length,15)
  assert.deepEqual(new Set(refs.map(r=>r.大类)),new Set(routes.map(r=>r.大类)))
  for (const ref of refs) {
    assert.ok(routes.some(r=>r.类型码===ref.类型码 && r.大类===ref.大类))
    assert.ok(Object.values(ref).every(v=>v.trim()))
    assert.match(ref.许可,/未/)
  }
  assert.equal(inventory.length,236)
  assert.equal(inventory.filter(x=>x.研究任务.includes('族算例')).length,41)
  assert.equal(inventory.filter(x=>x.研究任务.includes('分支对照')).length,35)
  assert.ok(inventory.every(x=>x.精确图许可==='未确认' && x.复用前提 && x.还要取得))
})

test('类型、分支和数字算例逐码核对，待启用类型不参与', () => {
  assert.equal(routes.length,236)
  const scopes = read('entry-type-scopes')
  const keys = rows => [...new Set(rows)].sort()
  assert.deepEqual(keys(routes.map(r => r.大类 + '/' + r.类型码)),
    keys(scopes.filter(s => s.状态 === 'active').map(s => s.一级 + '/' + s.二级类型)))
  assert.equal(new Set(routes.map(r => r.类型码 + '/' + r.候选族)).size,236)
  assert.equal(scopes.filter(s => s.状态 === 'pending').length,11)
  assert.equal(new Set(branches.map(b => b.类型码)).size,33)
  assert.equal(branches.length,35)
  const types = new Set(read('geometry-samples').map(r=>r.类型码))
  assert.equal(types.size,16)
  assert.equal(new Set(routes.filter(r=>!types.has(r.类型码)).map(r=>r.类型码)).size,185)
  for (const b of branches) {
    const category = routes.find(r => r.类型码 === b.类型码).大类
    const input = {...product, category, type:b.类型码, outline:outlineFor(b.类型码)}
    assert.equal(nominate(input).family,b.首列对照族)
    const signal = {...input, tags:[b.试验原码], outline:b.维度==='A' ? b.试验原码 : input.outline}
    assert.equal(nominate({...signal,proof:[b.单凭此项不够]}).source,'review')
    assert.equal(nominate({...signal,proof:[b.还需满足的条件]}).family,b.另一候选族)
  }
})

test('41 族余量复算，负值不放行，每一项缺失均留空', () => {
  const samples = read('geometry-cases')
  assert.equal(samples.length,41)
  assert.deepEqual(new Set(samples.map(s=>s.候选族)),new Set(routes.map(r=>r.候选族)))
  for (const row of samples) {
    const parts = row['减项参数（按出现顺序）'].split(',').map(Number)
    for (const mode of ['正例','反例']) {
      const result = margin(row,Number(row[mode+'可用量']),parts)
      assert.ok(Math.abs(result - Number(row[mode+'余量'])) < 1e-8, row.候选族)
      assert.equal(result > 0,mode === '正例')
    }
    assert.equal(margin(row,null,parts),null)
    for (const i of parts.keys()) assert.equal(margin(row,+row.正例可用量,parts.with(i,null)),null)
  }
})

test('每类独立核对候选、投影、四方向、锚点、少量超界及缺失坐标', () => {
  assert.deepEqual(new Set(cases.map(c=>c.大类)),new Set(routes.map(r=>r.大类)))
  for (const row of cases) {
    const parts = JSON.parse(row.局部实体盒mm)
    const [width,depth] = row.预期投影宽深.split(',').map(Number)
    const input = {...product,category:row.大类,type:row.类型码,outline:outlineFor(row.类型码),width,depth}
    assert.equal(nominate(input).family,row.族,row.大类)
    assert.equal(nominate({...input,unit:null}).source,'review')
    assert.equal(nominate({...input,outline:null}).source,'review')
    const anchor = [31,-28], world = [4100,3000]
    for (const deg of [0,90,180,270]) {
      assert.deepEqual(transform(anchor,anchor,world,deg),world)
      const [x,y,X,Y] = bounds(parts,anchor,world,deg)
      assert.deepEqual([X-x,Y-y],deg%180 ? [depth,width] : [width,depth])
    }
    for (const [i,box] of parts.entries()) {
      for (const k of box.keys()) assert.equal(bounds(parts.with(i,box.with(k,null))),null)
    }
    const [x,y,X] = bounds(parts)
    const edge = parts.find(box => box[3]===X)
    assert.ok(x < X && y <= edge[1])
    const wall = [X,edge[1],edge[2],X+50,edge[4],edge[5]]
    assert.equal(relation(edge,wall),'touch')
    assert.equal(relation(edge,wall.with(0,X-1)),'intersect')
  }
})

test('地毯承托、茶几与偏心吊灯分层，检查灯的实体下沿和顶面锚点', () => {
  const rug = [0,0,0,1800,1500,18], table = [300,400,18,1400,1000,450]
  const lamp = [500,500,1700,900,900,2700]
  assert.equal(installation({...host,box:rug},{...child,mount:'seat',box:table}),'fit')
  assert.equal(relation(table,lamp),'apart')
  assert.equal(relation(table,lamp.with(2,449)),'intersect')
  assert.equal(relation(table,lamp.with(2,null)),'unknown')
  const ceiling = {...host,box:[0,0,2700,3200,3000,2800]}
  const hanging = {...child,mount:'hang',pin:[400,800],box:lamp}
  assert.equal(installation(ceiling,hanging),'fit')
  assert.equal(installation(ceiling,{...hanging,pin:[-10,800]}),'conflict')
})

test('床围、夹灯、帘轨、墙镜不能借用错误宿主或未知安装状态', () => {
  const pairs = [
    [[0,0,120,1500,2000,300],{mount:'seat',box:[0,0,300,1500,2000,500]},[3,1501]],
    [[0,0,720,1200,600,750],{mount:'clamp',min:15,max:40,bite:55,clear:60,box:[200,600,750,240,660,950]},[2,751]],
    [[0,0,2450,1800,100,2490],{mount:'track',profile:'I',stack:350,opening:1450,box:[0,20,40,1800,70,2450]},[5,2451]],
    [[0,0,0,3600,100,2800],{mount:'wall',box:[20,100,800,820,150,1600]},[1,101]]
  ]
  for (const [box,fixture,[i,v]] of pairs) {
    const h = {...host,box,profile:'I'}, c = {...child,...fixture}
    assert.equal(installation(h,c),'fit')
    assert.equal(installation(h,{...c,box:c.box.with(i,v)}),'conflict')
    for (const change of [{host:'other'},{state:null},{unit:null},{box:c.box.with(2,null)}]) {
      assert.equal(installation(h,{...c,...change}),'unknown')
    }
    if (c.mount==='track') assert.equal(installation(h,{...c,stack:351}),'conflict')
    if (c.mount==='clamp') assert.equal(installation(h,{...c,clear:54}),'conflict')
  }
})

test('左右与门扇中途扫掠、操作净空分别验证', () => {
  assert.equal(frontSide('left','seated'),'right')
  assert.equal(frontSide('left','front'),'left')
  assert.equal(frontSide('right',null),null)
  const wing = [0,900,0,900,1650,440]
  const column = [300,1100,0,500,1300,2300]
  assert.equal(relation(wing,column),'intersect')
  assert.deepEqual(transform([0,900],[1400,0],[1400,0],0,true),[2800,900])
  assert.equal(relation([1900,900,0,2800,1650,440],column),'apart')
  // 90° 无厚度扇绕原点从 +x 转向 +y。第一象限内检验最近点，轴高范围重合。
  const sweep = (x,y,radius) => ![x,y,radius].every(Number.isFinite) ? 'unknown'
    : Math.hypot(x,y) < radius ? 'hit' : 'outside'
  assert.equal(sweep(300,300,520),'hit')
  assert.equal(sweep(500,500,520),'outside')
  assert.equal(sweep(300,300,null),'unknown')
  const stool = [200,620,0,420,760,400]
  assert.equal(relation([0,0,0,520,520,1700],stool),'apart')
  assert.equal(relation([0,520,0,520,900,1700],stool),'intersect')
})

test('人工例外、默认、无证据和失效，换报价保形，换规格复核', () => {
  const input = {...product, category:'SF',type:'SECTIONAL_SOFA',outline:'SF-L形'}
  const fallback = {confirmed:true,style:'s',variants:['v'],family:'S6',type:input.type,version:2,config:'left'}
  const override = {...fallback,variant:'v',family:'S8'}
  assert.equal(nominate({...input,fallback}).source,'style')
  const fixed = {...input,fallback,override}
  assert.deepEqual(nominate(fixed),{source:'variant',family:'S8'})
  assert.deepEqual(nominate({...fixed,quote:'q2'}),nominate(fixed))
  for (const delta of [{variant:'v2'},{config:'right'},{category:'TB'},{version:3},{style:'other'},
    {override:{...override,confirmed:false}},{override:{...override,version:1}}]) {
    assert.equal(nominate({...fixed,...delta}).source,'review')
  }
  assert.equal(nominate({...input,type:'UNKNOWN'}).source,'review')
  const multi = branches.filter(b => b.类型码 === input.type)
  assert.equal(nominate({...input,outline:'SF-圆弧扇段',tags:multi.map(b=>b.试验原码),proof:multi.map(b=>b.还需满足的条件)}).source,'review')
  const sofa = { ...product,category:'SF',type:'STRAIGHT_SOFA',outline:'SF-一字型',depth:850 }
  assert.equal(nominate({...sofa,unit:null}).source,'review')
  assert.deepEqual([850,1880].map(width => {
    assert.equal(nominate({...sofa,width}).family,'S5')
    return 1800-width
  }),[950,-80])
})
