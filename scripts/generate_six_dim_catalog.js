// Generate the reviewed dictionary supplement. Published Flyway scripts are immutable.
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8').replace(/\r\n/g, '\n');
const seedFile = 'database/schema/zz_seed.sql';
const resetFile = 'database/ops/reset_db.sql';
const runtimeFile = 'server/src/main/resources/dictionary/six_dim_catalog.sql';
const begin = '-- BEGIN REVIEWED SIX DIM CATALOG';
const end = '-- END REVIEWED SIX DIM CATALOG';
const review = read('docs/08-roadmap/RSDP-全品类字典补全-评审稿.md');
const office = read('docs/08-roadmap/OF-办公家具六维词表与俯视图映射-评审稿.md');
const base = read(seedFile).split(begin)[0];
const quote = value => "'" + value.replaceAll("'", "''") + "'";
const json = value => quote(JSON.stringify(value)) + '::jsonb';
const dims = ['A', 'B', 'C', 'D', 'F'];
const splitTerms = value => value.split('、').map(v => v.trim()).filter(Boolean);
const pending = new Set(['STORAGE_BENCH','LIFT_TOP_COFFEE_TABLE','TRAY_SIDE_TABLE','GATELEG_DINING_TABLE',
  'FOLDING_BAR_STOOL','BAR_BENCH','SPLIT_ADJUSTABLE_BASE','FOLD_OUT_CABINET_DESK','PORTABLE_LIGHT',
  'CHEVAL_MIRROR','STAIR_RUNNER']);
const byType = new Map([...base.matchAll(/^\('([A-Z][A-Z_0-9]+)', '[^']+', '([A-Z]{2})', '([A-Z]{2})'(?:, NULL|, '[A-Z_]+')?, '\[/gm)]
  .map(match => [match[1], match[3]]));
const roomDefaults = { FS:'LIVING_ROOM', SF:'LIVING_ROOM', TB:'LIVING_ROOM', FC:'LIVING_ROOM',
  DT:'DINING_ROOM', BS:'BAR', BD:'BEDROOM', MT:'BEDROOM', DK:'STUDY_ROOM', OF:'OFFICE_STAFF' };
const types = new Map();
const values = new Map();
const profiles = [];
const descriptions = [];
const legacy = new Map([...base.matchAll(/^\('six_dim_([ABCDF])', '([^']+)', '([^']+)', '([A-Z]{2})'/gm)]
  .map(match => [[match[4], match[1], match[3].replace(/\s+/g, '')].join('/'), match[2]]));
const avoid = new Set(['双人长凳','套几分体轮廓','拖床打开形态','双工位对坐','左/右梯','左单扶','右单扶',
  '端腿固定或随扩展机构移动，具体前后位置按型号核对','脚轮与叠放兼容','衣柜门内翻出','全展开','满铺',
  '声学配置按型号证据','门锁和开放格可同时记录','四分之一转向','倾角']);
const canonical = {
  '鞍形座':'马鞍座', '理线槽盒':'理线槽', '柜体落地底座':'箱式落地', '脚轮底座':'滚轮底座',
  '一字落地':'直线', '一字形':'直线', '长方形':'矩形', 'L形转角':'L形', 'L转角':'L形', '恒亮/可调光':'调光'
};
function keyOf(category, dim, term) {
  return [category, dim, term.replace(/\s+/g, '')].join('/');
}
function addValue(category, dim, raw, guidance) {
  if (!raw || avoid.has(raw)) return null;
  const term = canonical[raw] || canonical[raw.replace(/\s+/g, '')] || raw.replace(/\s+/g, '');
  const exact = legacy.get(keyOf(category, dim, raw)) || legacy.get(keyOf(category, dim, term));
  if (exact) return exact;
  const type = 'six_dim_' + dim;
  const code = category + '-' + term;
  const id = type + '/' + code;
  if (code.length > 32) throw new Error('Dictionary code too long: ' + code);
  if (!values.has(id)) values.set(id, {type, code, name: term, parent: category, aliases:new Set(), notes:new Set()});
  const row = values.get(id);
  if (raw !== term) row.aliases.add(raw);
  row.notes.add(guidance);
  return code;
}
function addType(code, name, category, aliases, description) {
  if (byType.has(code)) return;
  types.set(code, [code, name, category, aliases, description]);
  byType.set(code, category);
}
for (const section of review.split(/^### /m)) {
  const category = section.match(/^([A-Z]{2}) /)?.[1];
  if (!category) continue;
  for (const [, code, name, aliases, description] of section.matchAll(/^\| \x60([A-Z_0-9]+)\x60 \| (.*?) \| (.*?) \| (.*?) \|$/gm)) {
    addType(code, name, category, splitTerms(aliases), description);
  }
  if (category === 'OF') continue;
  for (const [, dim, title, definition, candidates] of section.matchAll(/^\| \*\*([A-F]) ([^*]+)\*\* \| ([^|]+) \| [^|]+ \| ([^|]+) \|$/gm)) {
    descriptions.push([category, dim, title.replace('候选',''), definition]);
    if (dim === 'E') continue;
    const termLists = candidates.split(/。本轮补查\s*/).map(s => s.split('。')[0]);
    for (const term of termLists.flatMap(splitTerms)) addValue(category, dim, term, definition);
  }
}
const ofExtras = [
  ['AUDITORIUM_SEATING','固定礼堂座椅','固定报告厅座椅','按地面或台阶固定的整排列座记录，按项目座位规范确认。'],
  ['COLLABORATION_BOARD','协作白板','办公白板、移动白板','有独立板面和安装或移动支撑，可独立采购。'],
  ['MEDIA_CART','显示设备推车','视讯设备推车、电视支架推车','按实际挂载接口和设备安装范围识别。'],
  ['PLANTER_PARTITION','花箱隔断','移动绿植盒、隔断花箱','独立摆放的花箱型空间分隔件，实际花盆和排水规格单记。'],
  ['DESK_CONVERTER','桌面升降台','桌面坐站工作站、桌面升降架','以桌面为宿主，另记平台高度、安装界面与运动包络。'],
  ['MONITOR_MOUNT','显示器支臂与支架','显示器臂、屏幕支架','单独记录主体、宿主安装、支臂数和屏幕排布。'],
  ['MONITOR_RISER','固定显示器增高架','桌上增高架、显示器增高台','独立定高承托架，记录上下净空及可用承托面。'],
  ['KEYBOARD_TRAY','键盘托与鼠标托','桌下键盘托、鼠标托','独立销售时记录桌下导轨和收起及拉出包络。'],
  ['DEVICE_HOLDER','设备承托附件','桌下主机托、笔记本托、平板托','独立采购的设备承托件，保留设备适配和宿主安装。'],
  ['DESK_POWER_CABLE','桌面供电与理线附件','桌面插座、桌下理线槽、桌装扩展坞','独立销售时保存开孔、锚点及电气规格。']
];
for (const [code, name, aliases, description] of ofExtras) addType(code, name, 'OF', splitTerms(aliases), description);
const officeSections = [...office.matchAll(/^### (\d{2}) (.+)\n([\s\S]*?)(?=^### |^## |$(?![\s\S]))/gm)];
const curated = read('scripts/six_dim_office_profiles.txt').trim().split('\n');
const attachments = {
  DESK_CONVERTER: ['直边平台式、弧口平台式、转角切角式、窄立柱式、悬臂工作站式','单层工作面、双层工作面、低位键盘托、屏幕键盘分离面','独立键盘托、可拆鼠标翼、屏幕接口、可换平台、侧把手、接线件','台面自立底座、桌边夹、穿孔螺栓、X形剪叉、立柱导向、悬臂连杆','垂直升降、前摆升降、弹簧助力、电动升降、档位锁、键盘托独立调节'],
  MONITOR_MOUNT: ['短颈直连式、多节关节折臂式、立柱挂臂式、共用横梁式、多屏框架式、导轨多屏架','接口板、设备托盘、横梁接口头、快拆头','安装板、VESA接口、滑环、扩臂、快拆扣、笔记本托盘','桌边夹、穿孔螺栓、台面配重自立、直接壁装、墙轨挂装、屏风轨挂装、横梁挂装','升降、左右旋转、俯仰、竖屏转向、伸缩、限转、理线、独立调节、联动调节'],
  MONITOR_RISER: ['桥式架、门式双侧架、宽跨长条架、平台柜箱式、阶梯层架式','单层板、双托面、下部置物面、内嵌抽屉顶面','端板、可拆隔板、抽屉导槽、托盘、理线缺口、拼接边','桌面四脚、双侧板、底框一体、脚垫垫高、桌边固定','固定增高、键盘下收纳、抽屉、理线'],
  KEYBOARD_TRAY: ['直条托、前缘弧口托、转角切角托、带鼠标副翼、分体键鼠托','平托面、前缘软垫、独立鼠标面、收纳抽板、边沿挡条','滑轨连接、托板快拆、鼠标侧翼、支臂转接、桌下挡块','桌下导轨螺装、桌边夹、托架悬臂、固定支座','抽拉、高度调节、俯仰、旋转收纳、左右换位'],
  DEVICE_HOLDER: ['吊笼式、竖插槽式、横托盘式、束带托架、双爪夹持、立式托架','设备托面、束带背板、散热孔托板、分节承托、可收放挡片','侧限位、束带、壁轨转接、支臂转接接口、可调夹口','桌底螺装、桌边夹、立柱挂装、墙轨挂装、台面自立底座','承载、旋转、滑出、快拆、宽度调节、厚度调节、理线'],
  DESK_POWER_CABLE: ['低矮桌面条、嵌入翻盖盒、弹出柱盒、桌下横向槽、竖向线链、分体扩展坞','插座面、USB与数据面、铰接盖、开放托面、带孔盖板','桌面开孔、垫片、尾缆出口、铰接连接、外置适配器、底座转接','台面自立底座、桌边夹、桌面嵌装、桌下螺挂、磁吸安装、桌腿安装','供电、充电、数据视频、盖板翻开、弹出、线缆收束、随升降展开']
};

if (officeSections.length !== 39 || curated.length !== 39 || descriptions.length !== 84) throw Error('Review coverage mismatch');
for (let i = 0; i < curated.length; i++) {
  const [code, linked, ...axisValues] = curated[i].split(' | ');
  if (axisValues.length !== dims.length) throw Error('Invalid profile ' + code);
  const [, , name, content] = officeSections[i];
  const definitions = new Map([...content.matchAll(/^- \*\*([A-F]) [^*]+\*\*　(.+)$/gm)].map(match =>
    [match[1], match[2].replaceAll(' **复核**　',' 复核。')]));
  if (definitions.size !== 6) throw Error('Missing description for ' + code);
  const stripRefs = text => text.replace(/ \[[^\]]+\]\[[^\]]+\]/g, '');
  const readLayout = text => [...text.matchAll(/^\*\*(?:2D 图例和布局|本轮 2D 核对|2D 与规格)\*\*　(.+)$/gm)]
    .map(match => stripRefs(match[1])).join(' ');
  for (const type of linked.split(' ')) {
    const category = byType.get(type);
    if (!category) throw Error('Unknown product type ' + type);
    const special = code === 'DESK_ATTACHMENT';
    const section = special ? content.split('候选细分 ' + String.fromCharCode(96) + type + String.fromCharCode(96))[1]?.trimStart()
      .split(/^\*\*[^*]+\*\*　/m)[0] : content;
    if (!section) throw Error('Missing detailed profile for ' + type);
    const layoutNote = special ? stripRefs(section.match(/^- \*\*2D 与规格\*\*　(.+)$/m)?.[1] || '') : readLayout(section);
    if (!layoutNote) throw Error('Missing layout note for ' + type);
    const perType = special ? new Map([...section.matchAll(/^- \*\*([A-F]) [^*]+\*\*　(.+)$/gm)]
      .map(match => [match[1],match[2].replaceAll('**','')])) : definitions;
    if (perType.size !== 6) throw Error('Missing detailed dimensions for ' + type);
    const typed = {};
    for (const [dim, description] of perType) {
      const options = dim === 'E' ? [] : splitTerms((special ? attachments[type] : axisValues)[dims.indexOf(dim)]);
      typed[dim] = { description, ...(dim === 'A' ? {maxSelections: 1} : {}), optionCodes: [...new Set(options.map(term => addValue(category, dim, term,
        name + '。' + description.split(' 复核。')[0])).filter(Boolean))] };
    }
    profiles.push([code, type, special ? types.get(type)[1] : name, typed, layoutNote]);
  }
}
descriptions.push(
  ['OF','A','整体形态','先选二级产品类型，再按主工作面、座面或柜体轮廓选值。旧类别标签保留用于历史筛选。'],
  ['OF','B','主面结构','按二级类型核对实际台面、靠背、门面、屏面与设备主面。'],
  ['OF','C','侧部与连接','按二级类型记录屏风、柜侧、扶手、桌侧附件和部件之间的真实连接。'],
  ['OF','D','支撑与安装','按二级类型记录承重桌脚、底盘、柜体、脚轮、导轨、挂点和固定方式。'],
  ['OF','E','可见材质','分别记录台面、靠背、座面、扶手、屏风、柜门和外露底架的观察值。'],
  ['OF','F','功能与表现','记录实际安装的线盒、屏风附件、锁、头枕、腰靠、脚踏、升降或折叠功能。']
);
const shared = {
  material: 'FINGER_JOINT_WOOD:指接木:指接板|PARTICLE_BOARD:刨花板:颗粒板|MDF:中密度纤维板:密度板|PLYWOOD:胶合板:多层板|COMPOSITE_PANEL:复合面板|CARBON_STEEL:碳钢|STAINLESS_STEEL:不锈钢|ALUMINIUM:铝合金:铝|VENEER:天然木皮:实木贴皮|MELAMINE:三聚氰胺饰面:双饰面|HPL:HPL:高压装饰层压板|COMPACT_HPL:高压紧凑层压板:抗倍特板|PVC_FILM:PVC膜|PET_FILM:PET膜|TEMPERED_GLASS:钢化玻璃|FLUTED_GLASS:长虹玻璃|SINTERED_STONE:烧结石板:岩板|QUARTZ_COMPOSITE:人造石英石:石英石|SOLID_SURFACE:固体面材:人造实体面材|PET_FELT:PET吸声毡:聚酯毛毡',
  fabric: 'COTTON:棉|LINEN:纯亚麻|POLYESTER:聚酯纤维:涤纶|NYLON:尼龙|VISCOSE:黏胶:粘胶|PP:聚丙烯:丙纶|OUTDOOR_ROPE:户外绳编|OUTDOOR_TEXTILE:户外织物|MIXED_FIBRE:混纺',
  scene: 'BAR:酒吧|DINING:餐厅|ENTRYWAY:玄关|KITCHEN:厨房|BATHROOM:卫浴|BALCONY:阳台|OUTDOOR:户外|CHILDREN:儿童房|TRAINING:培训|MEETING:会议|RECEPTION:接待|PANTRY:茶水区',
  room_type: 'ENTRYWAY:玄关|KITCHEN:厨房|BATHROOM:卫浴|BALCONY:阳台|CHILDREN_ROOM:儿童房|OFFICE_TRAINING:培训室|OFFICE_RECEPTION:接待区|OFFICE_PANTRY:茶水区'
};
const rules = new Map(read('scripts/six_dim_catalog/dimensions.tsv').trimEnd().split('\n').slice(1).map(line => {
  const [category,...rules] = line.split('\t');
  if (rules.length !== 6 || rules.some(s => !s.trim())) throw Error('Incomplete rules: ' + category);
  return [category, rules];
}));
const original = new Map([...base.matchAll(/^\('([A-Z]{2})',\s*'([A-F])',\s*'([^']+)',\s*'([^']+)',\s*\d+\)/gm)]
  .map(([,category,dim,label,description]) => [category + dim,[label,description]]));
if (rules.size !== 15 || original.size !== 90) throw Error('Unexpected dimension coverage: ' + original.size);
const revised = descriptions.map(([category,dim,label,previous]) => {
  const rule = rules.get(category)['ABCDEF'.indexOf(dim)];
  return [category,dim,label,rule,previous,...original.get(category + dim)];
});
const sql = [
  require('./build_six_dim_revision')({read,base,values,types,profiles,byType,shared,quote,json,roomDefaults,pending,dims,dimensionRules:rules}),
  'UPDATE six_dim_schema s SET label = revised.label, description = revised.description\n' +
    'FROM (VALUES\n' + revised.map(row => '('+row.map(quote).join(', ')+')').join(',\n') +
    '\n) revised(category_code, dim_key, label, description, previous, base_label, base_description)\n' +
    'WHERE s.category_code = revised.category_code AND s.dim_key = revised.dim_key\n' +
    '  AND s.created_at = s.updated_at AND ((s.label,s.description)=(revised.label,revised.previous)\n' +
    '    OR (s.label,s.description)=(revised.base_label,revised.base_description))\n' +
    '  AND (s.label,s.description) IS DISTINCT FROM (revised.label,revised.description);\n'
].join('\n');
const check = process.argv.includes('--check');
function put(file, expected) {
  if (check) {
    if (read(file) !== expected) throw new Error('Dictionary seed drift: ' + file);
  } else fs.writeFileSync(path.join(root,file), expected);
}
for (const file of [seedFile,resetFile]) {
  const existing = read(file);
  const planned = existing.split(begin)[0].trimEnd() + '\n\n' + begin + '\n' + sql + end + '\n';
  if (!check) {
    const raw = fs.readFileSync(path.join(root,file),'utf8');
    fs.writeFileSync(path.join(root,file),raw.includes('\r\n') ? planned.replaceAll('\n','\r\n') : planned);
  } else put(file,planned);
}
if (!check) fs.mkdirSync(path.dirname(path.join(root,runtimeFile)),{recursive:true});
put(runtimeFile,sql);
console.log('Dictionary: ' + values.size + ' original facet options, ' + types.size + ' supplemental types, ' +
  (profiles.length + 1) + ' specialized links plus type_scopes.tsv, ' + descriptions.length + ' dimension definitions.');
