// Run at the repository root with clean dictionary snapshots from check_six_dim_entry.js --sql.
// node scripts/render_structure_catalog.js baseline.json first-round.json current.json
const fs = require('node:fs');
const audit = require('./audit_structure_catalog');
const dir = 'test-results/structure/', src = 'scripts/six_dim_catalog/';
const [baseline, prior, current] = process.argv.slice(2).map(file=>JSON.parse(fs.readFileSync(file,'utf8').replace(/^\uFEFF/,'')));
const readRows = data=>data.trimEnd().split(/\r?\n/).slice(1).map(r=>r.split('\t'));
const rows = file=>readRows(fs.readFileSync(src+file+'.tsv','utf8'));
const { dict, profiles } = current;
const original = new Map(baseline.dict.map(t=>[t.dictType+t.dictCode,t]));
const preceding = new Map(prior.dict.map(t=>[t.dictType+t.dictCode,t]));
const matrix = readRows(audit(baseline,current));
const delta = readRows(audit(prior,current));
const categories = {FS:'座椅',BS:'吧椅',SF:'沙发',DT:'餐桌',TB:'茶几',BD:'床',FC:'柜类',DK:'书桌',OF:'办公家具',MT:'床垫',PD:'屏风隔断',LT:'灯具',MR:'镜子',RG:'地毯',CW:'窗帘窗饰'};
const labels = {A:'整体形态',B:'主面结构',C:'侧部与连接',D:'支撑与安装',E:'可见材质',F:'功能与表现'};
const dims = Object.fromEntries(rows('dimensions').map(([key,...values])=>
  [key,Object.fromEntries(Object.keys(labels).map((d,i)=>[d,values[i]]))]));
const pending = new Map(rows('types').map(([id,alias,note])=>[id,note]));
const types = matrix.map(([c,name,id,status,n,a,b,t,d,e,f,add,flag,cut])=>({
  c,name,id,pending:status==='pending',count:'A '+a+'　B '+b+'　C '+t+'　D '+d+'　E '+e+'　F '+f,
  add,cut:cut==='—'?'':cut,flag:flag==='—'?'':flag,
  note:status==='pending'?pending.get(id):profiles.filter(p=>p.product_type_code===id).map(p=>p.layout_note).join(' ')
}));
const guidance = require('../web/src/config/sixDimGuidance.json').terms;
const terms = dict.filter(x=>x.status==='active').map(({parentCode,dictType:kind,dictName:name,dictCode:code,remark,aliases})=>{
  const d = kind.startsWith('six_dim_')?kind.slice(-1):'E';
  const first = original.get(kind+code), last = preceding.get(kind+code);
  const key = (d==='E'?kind:d)+':'+code;
  const change = !last?'本轮新增':last.remark!==remark?'本轮修订':!first?'首轮新增':first.remark!==remark?'首轮修订':'';
  return {
    c:parentCode||(kind==='material'?'材质':'面料'),name,code:d==='E'?key:code,d,change,
    aliases:JSON.parse(aliases||'[]').join('、'),
    hint:(guidance[key]?.name===name && guidance[key]?.base===remark ? guidance[key].hint:remark)||'参照对应型号的用料说明。',
    ids:[...new Set(profiles.filter(p=>p.dims[d].optionCodes.includes(code)).map(p=>p.product_type_code))].sort()
  };
}).sort((a,b)=>Number(b.change.startsWith('本轮'))-Number(a.change.startsWith('本轮')) ||
  Number(!!b.change)-Number(!!a.change)||Object.keys(categories).indexOf(a.c)-Object.keys(categories).indexOf(b.c)||
  a.d.localeCompare(b.d)||a.code.localeCompare(b.code,'zh-CN'));
const examples = rows('daily_scenarios').map(([title,id,tags,check,alternate])=>{
  const {c,name} = types.find(t=>t.id===id);
  const options = tags.split(' ').map(k=>k[0]+' '+terms.find(t=>t.d===k[0] && t.code===c+k.slice(1)).name).join('、');
  return {c,name,id,title,options,check,alternate};
});
const count = col=>delta.reduce((n,r)=>n+(r[col]==='—'?0:r[col].split('、').length),0);
const page = fs.readFileSync(src+'catalog.html','utf8')
  .replace('NEW_COUNT',terms.filter(t=>t.change==='本轮新增').length)
  .replace('ADD_COUNT',count(11)).replace('CUT_COUNT',count(13))
  .replace('DATA_HERE',()=>JSON.stringify({terms,types,categories,dims,labels,examples}).replaceAll('<','\\u003c'));
fs.mkdirSync(dir,{recursive:true});
fs.writeFileSync(dir+'catalog.html',page);
