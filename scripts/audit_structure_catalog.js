// Compare isolated pre-supplement and final snapshots from check_six_dim_entry.js --sql.
// Only dictionary data is read. Output is a review matrix, one row per secondary type.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const read = file => fs.readFileSync(file,'utf8').replace(/^\uFEFF/,'');
const rows = file => read(path.join(__dirname,'six_dim_catalog',file+'.tsv')).trimEnd()
  .split(/\r?\n/).slice(1).map(line => line.split('\t'));
const sort = (a,b) => a < b ? -1 : a > b ? 1 : 0;
const id = d => d.dictType + '/' + d.dictCode;
const profile = p => p.profile_code + '/' + p.product_type_code;
const axes = [...'ABCDF'];
function index(values, key) {
  const map = new Map(values.map(row => [key(row),row]));
  assert.equal(map.size,values.length,'Duplicate snapshot row');
  return map;
}
const historical = new Set('办公椅 职员桌 屏风工位 文件柜 会议桌 班台 主管桌 培训折叠桌 洽谈桌 升降桌 其他'
  .split(' ').map(label => 'six_dim_A/OF-'+label).concat([...'BCDF'].map(dim => 'six_dim_'+dim+'/OF-其他')));

function audit(before, after) {
  const old = index(before.dict,id), dict = index(after.dict,id);
  const types = index(after.types,t=>t.typeCode);
  const prior = index(before.profiles,profile), current = index(after.profiles,profile);
  assert.deepEqual(types,index(before.types,t=>t.typeCode),'Secondary types or status changed');
  assert.deepEqual(new Set(prior.keys()),new Set(current.keys()),'Profile keys changed');
  const group = new Map(rows('structure_groups'));
  const expected = new Map();
  const inserted = new Set();
  const firstRound = !old.has('six_dim_B/FS-张拉靠背');
  const limits = new Map(rows('scope_limits').map(([key,types])=>[key,new Set(types.split(' '))]));
  const batches = [
    ...(firstRound ? rows('structures') : []),
    ...rows('daily_links').map(([key,targets])=>[key,null,null,null,targets]),
    ...rows('daily_structures')
  ];
  for (const [key,aliases,evidence,boundary,targets] of batches) {
    const code = key.slice(0,3)+key.slice(5), dim = key[3];
    const k = 'six_dim_'+dim+'/'+code, term = dict.get(k);
    assert(term && term.status==='active',k);
    if (aliases) {
      assert(!old.has(k),k);
      assert.equal(term.remark,evidence+'。'+boundary,k);
      assert.deepEqual(JSON.parse(term.aliases),aliases.split('、'),k);
      inserted.add(k);
    }
    for (const name of targets.split(' ')) {
      for (let ref of (group.get(name) ?? name).split(' ')) {
        if (!ref.includes('/')) ref += '/'+ref;
        assert(current.has(ref),ref);
        if (!expected.has(ref)) expected.set(ref,{});
        (expected.get(ref)[dim] ??= []).push(code);
      }
    }
  }
  let revised = 0;
  for (const [key,d] of old) {
    const now = dict.get(key);
    assert(now,key);
    if (now.remark !== d.remark) {
      assert(d.dictType.startsWith('six_dim_') && now.remark,key);
      revised++;
    }
    const aliases = key==='six_dim_A/BD-异形造型床' ? '["汽车床","城堡床"]' : d.aliases;
    assert.deepEqual({...now,remark:d.remark},{...d,aliases},'Existing identity, status or aliases changed: '+key);
  }
  assert.equal(dict.size-old.size,inserted.size);
  const active = new Set(), seen = new Set(), reference = new Set();
  for (const [key,d] of dict) {
    if (d.status!=='active' || !d.dictType.startsWith('six_dim_')) continue;
    active.add(key);
    assert(d.remark?.trim() && d.dictCode.startsWith(d.parentCode+'-'),key);
    const aliases = JSON.parse(d.aliases || '[]');
    assert(aliases.length || ['异形/其他','其他'].includes(d.dictName),key);
    for (const word of new Set([d.dictName,...aliases])) {
      const k = [d.dictType,d.parentCode,word.replace(/\s+/g,'').toLowerCase()].join('/');
      assert(!seen.has(k),'Duplicate alias '+k);
      seen.add(k);
    }
  }
  for (const [ref,p] of current) {
    const prev = prior.get(ref), want = structuredClone(prev);
    const type = types.get(p.product_type_code);
    assert.equal(type?.status,'active',ref);
    assert(p.layout_note?.trim() && p.dims.E.description?.trim(),ref);
    assert.deepEqual(p.dims.E.optionCodes,[],ref);
    for (const dim of axes) {
      const extra = expected.get(ref)?.[dim] ?? [];
      const options = want.dims[dim].optionCodes;
      want.dims[dim].optionCodes = options.filter(code=>{
        const keep = limits.get(code.slice(0,3)+dim+'-'+code.slice(3));
        return !keep || keep.has(p.product_type_code);
      }).concat(extra);
      const {description,optionCodes} = p.dims[dim];
      assert(description?.trim() && optionCodes.length && new Set(optionCodes).size===optionCodes.length,ref+'/'+dim);
      for (const code of optionCodes) {
        const key = 'six_dim_'+dim+'/'+code;
        assert(active.has(key) && dict.get(key).parentCode===type.schemaCategoryCode,ref+'/'+key);
        reference.add(key);
      }
    }
    assert.deepEqual(p,want,'Unexpected scope or profile edit: '+ref);
  }
  assert.deepEqual(new Set([...active].filter(k=>!reference.has(k))),historical);
  const covered = new Set(), pending = new Set();
  const examples = rows('daily_scenarios');
  for (const [name,type,selected,evidence,alternative] of examples) {
    const category = types.get(type)?.schemaCategoryCode;
    assert(name && evidence && types.get(type)?.status==='active',type);
    covered.add(category);
    if (alternative!=='-') {
      assert.equal(types.get(alternative)?.status,'pending',alternative);
      assert.equal(types.get(alternative).schemaCategoryCode,category,alternative);
      pending.add(alternative);
    }
    const scopes = after.profiles.filter(p=>p.product_type_code===type);
    for (const item of selected.split(' ')) {
      assert(scopes.some(p=>p.dims[item[0]].optionCodes.includes(category+item.slice(1))),name+'/'+item);
    }
  }
  assert.deepEqual(covered,new Set([...types.values()].map(t=>t.schemaCategoryCode)));
  assert.deepEqual(pending,new Set([...types.keys()].filter(t=>types.get(t).status==='pending')));
  const matrix = [['品类','二级类型','类型码','状态','词表组数','A','B','C','D','E来源','F','新增结构选项','上轮34类核实结果','移出本类型的旧选项']];
  const codes = (list,dim) => new Set(list.flatMap(p=>p.dims[dim].optionCodes));
  let links=0,added=0,removed=0,retained=0;
  for (const t of [...types.values()].sort((a,b)=>sort(a.schemaCategoryCode+a.typeCode,b.schemaCategoryCode+b.typeCode))) {
    const scopes = after.profiles.filter(p=>p.product_type_code===t.typeCode)
      .sort((a,b)=>sort(a.profile_code,b.profile_code));
    const base = scopes.map(p=>prior.get(profile(p)));
    const count = {}, changes = [], flags = [], cuts = [];
    const row=[t.schemaCategoryCode,t.typeName,t.typeCode,t.status,scopes.length];
    if (t.status==='pending') {
      assert.equal(scopes.length,0,t.typeCode);
      matrix.push([...row,...Array(9).fill('—')]);
      continue;
    }
    assert(scopes.length,t.typeCode);
    for (const dim of axes) {
      const all = codes(scopes,dim), prev = codes(base,dim);
      count[dim] = prev.size+'→'+all.size;
      links += all.size;
      for (const code of all) {
        if (!prev.has(code)) changes.push(dim+' '+code.slice(3));
      }
      for (const code of prev) {
        if (!all.has(code)) cuts.push(dim+' '+code.slice(3));
        if (code==='FC-升降' && t.typeCode!=='MOBILE_CART') flags.push('移出推车设备架升降。按挂杆、吊篮、电视或厨电托板的实际动作选词。');
        if (code==='RG-块毯胶背' && t.typeCode!=='CARPET_TILE') flags.push('移出块毯胶背。单张按背面结构判断，独立垫层按自身构造记录。');
        if (code==='MR-翻镜门') {
          if (all.has(code)) retained++;
          flags.push(all.has(code) ? '保留翻镜门。须见镜面绕铰轴开启并遮蔽墙后空间。带柜腔的储物镜柜归柜类。'
            : '移出翻镜门。按实际调角支架、折翼或拼片连接记录。');
        }
        if (code==='DT-连体坐板' && t.typeCode!=='PICNIC_TABLE_SET') flags.push('移出连体坐板。共架产品按连体桌椅登记，独立凳另录。');
      }
    }
    if (firstRound) assert(changes.length,t.typeCode+' has no supplement');
    added += changes.length;
    removed += cuts.length;
    matrix.push([...row,count.A,count.B,count.C,count.D,'材质 / 面料',count.F,changes.join('、')||'—',flags.join('')||'—',cuts.join('、')||'—']);
  }
  const reviewed = matrix.slice(1).filter(r=>r.at(-2)!=='—').length;
  assert.equal(reviewed,34);
  assert.equal(retained,2);
  console.error(JSON.stringify({types:matrix.length-1,profiles:current.size,active:active.size,scoped:reference.size,
    newTerms:inserted.size,revised,links,added,removed,reviewed,retained,examples:examples.length}));
  return matrix.map(r=>r.join('\t')).join('\n')+'\n';
}

if (require.main===module) {
  const [from,to] = process.argv.slice(2);
  assert(from && to,'Usage: node scripts/audit_structure_catalog.js before.json after.json');
  process.stdout.write(audit(JSON.parse(read(from)),JSON.parse(read(to))));
}
module.exports = audit;
