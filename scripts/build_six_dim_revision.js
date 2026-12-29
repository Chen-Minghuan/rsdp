// The original review yields the previous defaults. Only the curated tables supply new content.
const { createHash } = require('node:crypto');
const assert = require('node:assert/strict');

function patch(table, keys, fields, extra, data, edits, guard) {
  // A single statement handles both clean installs and upgrades. Never upsert over manual edits.
  const columns = [...keys, ...fields];
  const modified = edits.map(key => 'd.' + key).join(', ');
  const desired = edits.map(key => 'p.' + key).join(', ');
  return [
    'WITH plan(' + [...columns, ...extra].join(', ') + ') AS (VALUES',
    data.map(row => '(' + row.join(', ') + ')').join(',\n'),
    '), corrected AS (',
    '  UPDATE ' + table + ' d SET ' + edits.map(key => key + ' = p.' + key).join(', '),
    '  FROM plan p WHERE ' + keys.map(key => 'd.' + key + ' = p.' + key).join(' AND '),
    '    AND ' + guard,
    '    AND (' + modified + ') IS DISTINCT FROM (' + desired + ')',
    ')',
    'INSERT INTO ' + table + ' (' + columns.join(', ') + ')',
    'SELECT ' + columns.join(', ') + ' FROM plan ON CONFLICT DO NOTHING;\n'
  ].join('\n');
}

module.exports = function build({ read, base, values, types, profiles, byType, shared, quote, json, roomDefaults, pending, dims, dimensionRules }) {
  const load = (file, header) => {
    const [first, ...rows] = read('scripts/six_dim_catalog/' + file + '.tsv').trimEnd().split('\n');
    assert.equal(first, header.replaceAll(' ', '\t'), file);
    return rows.map((line,i) => {
      const parts = line.split('\t');
      assert.equal(parts.length, first.split('\t').length, file + ':' + (i+2));
      assert(parts.every(p => p === p.trim()), line);
      return parts;
    });
  };
  function index(rows, fn) {
    const map = new Map(rows.map(r => [fn(r),r]));
    assert.equal(map.size, rows.length, 'Duplicate key');
    return map;
  }
  const split = s => s ? s.split('、') : [];
  const serialize = s => quote(JSON.stringify(split(s)));
  const sql = ['-- Generated from scripts/six_dim_catalog by generate_six_dim_catalog.js.\n'];
  const entries = index(load('entries','key name aliases use feature'), r => r[0]);
  const previous = index([...values.values()], r => r.parent + '-' + r.type.at(-1) + '-' + r.name);
  for (const key of previous.keys()) assert(entries.has(key), 'Missing previous code ' + key);
  const edits = index(load('legacy','key previous aliases'), r => r[0]);
  const options = new Set(), meanings = new Map(), features = new Map(), anchors = new Map();
  const normalize = s => s.replace(/\s+/g,'').toLowerCase();
  const refinements = index(load('refinements','key name aliases feature'),r=>r[0]);
  const corrections = [];
  function unique(map, token, key) {
    assert(!map.has(token), 'Collision ' + token + ' on ' + map.get(token) + ' and ' + key);
    map.set(token, key);
  }
  function register(key, name, aliases, feature) {
    const change = refinements.get(key);
    if (change) {
      const [,label,words,description] = change;
      const disabled = label === '-';
      corrections.push([quote('six_dim_'+key[3]),quote(key.slice(0,3)+key.slice(5)),
        quote(name),json(aliases),quote(feature),quote(disabled ? name : label),serialize(words),
        quote(description),quote(disabled ? 'disabled' : 'active')]);
      refinements.delete(key);
      if (disabled) return;
      name = label;
      aliases = split(words);
      feature = description;
    }
    assert(name && (aliases.length || !entries.has(key)) && feature && aliases.every(Boolean), 'Incomplete ' + key);
    assert(!/复核。|本轮补查|^从正常使用姿态|^先选二级/.test(feature), key);
    const scope = key.slice(0,5);
    for (const term of new Set([name, ...aliases])) unique(meanings, scope + normalize(term), key);
    unique(features, scope + normalize(feature.slice(0,20)), key);
    if (entries.has(key)) {
      const anchor = feature.split(/[。；\n]/)[0];
      assert(anchor.length <= 36, 'Put the distinguishing feature first: ' + key);
      unique(anchors, scope + normalize(anchor), key);
    }
    options.add(key);
  }
  const oldRows = [...base.matchAll(/^\('six_dim_([ABCDF])', '([^']+)', '([^']+)', '([A-Z]{2})', \d+, (?:'(.*?)'|NULL), '(.*?)'\)/gm)];
  assert.equal(oldRows.length,710);
  const aliasChanges = [];
  for (const [,dim,code,name,category,aliases,feature] of oldRows) {
    const key = category + '-' + dim + '-' + code.slice(3);
    const change = edits.get(key);
    if (change) {
      assert.equal(aliases,change[1],key);
      aliasChanges.push([quote('six_dim_' + dim),quote(code),quote(aliases),serialize(change[2])]);
    }
    register(key,name,change ? split(change[2]) : JSON.parse(aliases ?? "[]"),feature);
  }
  for (const [key,old,aliases] of edits.values()) {
    if (key.startsWith('material-')) aliasChanges.push([quote('material'),quote(key.slice(9)),quote(old),serialize(aliases)]);
  }
  assert.equal(aliasChanges.length,edits.size);
  sql.push('UPDATE category_dict d SET aliases = p.aliases FROM (VALUES\n' +
    aliasChanges.map(r => '(' + r.join(', ') + ')').join(',\n') +
    '\n) p(t,c,previous,aliases) WHERE d.dict_type=p.t AND d.dict_code=p.c AND d.aliases=p.previous AND p.previous<>p.aliases;\n');
  const grouped = [];
  for (const [key,name,aliases,use,feature] of entries.values()) {
    const old = previous.get(key);
    const code = key.slice(0,3) + key.slice(5);
    assert(/^[A-Z]{2}-[ABCDF]-.+/.test(key) && code.length<=32 && name && feature && use,key);
    if (use === 'active') {
      register(key,name,split(aliases),feature);
      assert.equal(new Set([name,...split(aliases)].map(normalize)).size,split(aliases).length+1,key);
    }
    grouped.push([quote('six_dim_' + key[3]),quote(code),quote(name),quote(key.slice(0,2)),
      1000+grouped.length,serialize(aliases),quote(feature),quote(use==='active'?'active':'disabled'),
      old ? quote(old.name) : 'NULL',old ? quote(JSON.stringify([...old.aliases])) : 'NULL',
      old ? quote(createHash('md5').update([...old.notes].join('\n')).digest('hex')) : 'NULL']);
  }
  for (const [key,name,,target] of entries.values()) {
    if (target === '-' || target === 'active') continue;
    const to = meanings.get(key.slice(0,5) + normalize(target));
    assert(to && to === meanings.get(key.slice(0,5) + normalize(name)), 'Invalid merge ' + key);
  }
  const other = index(load('shared','type code aliases feature'), r => r[0] + '/' + r[1]);
  for (const [type,list] of Object.entries(shared)) {
    list.split('|').forEach((raw,i) => {
      const [code,name,...old] = raw.split(':');
      const key = type + '/' + code;
      const [,,aliases,feature] = other.get(key);
      assert(feature && aliases,key);
      grouped.push([quote(type),quote(code),quote(name),'NULL',1000+i,serialize(aliases),quote(feature),
        quote('active'),quote(name),quote(JSON.stringify(old)),'NULL']);
      other.delete(key);
    });
  }
  assert.equal(other.size,0);
  sql.push(patch('category_dict',['dict_type','dict_code'],
    ['dict_name','parent_code','sort_order','aliases','remark','status'],['previous_name','previous_aliases','previous_hash'],
    grouped,['dict_name','aliases','remark','status'],
    "d.status='active' AND d.parent_code IS NOT DISTINCT FROM p.parent_code AND d.dict_name=p.previous_name\n" +
    "    AND d.aliases=p.previous_aliases AND md5(replace(d.remark,chr(13),'')) IS NOT DISTINCT FROM p.previous_hash"));
  // P1 corrections follow the original seed so an upgrade has the same defaults as a clean install.
  sql.push('-- BEGIN SIX DIM REFINEMENTS');
  sql.push('UPDATE category_dict d SET dict_name=p.n,aliases=p.a,remark=p.r,status=p.s FROM (VALUES\n' +
    corrections.map(row=>'('+row.join(', ')+')').join(',\n') +
    "\n) p(t,c,old_name,old_aliases,old_note,n,a,r,s) WHERE d.dict_type=p.t AND d.dict_code=p.c\n" +
    " AND d.parent_code=left(p.c,2) AND d.status='active' AND d.dict_name=p.old_name\n" +
    " AND coalesce(d.aliases::jsonb,'[]'::jsonb)=p.old_aliases AND d.remark=p.old_note;\n");
  const newTerms = [...refinements.values()].map(([key,name,words,feature],i)=>{
    assert(/^[A-Z]{2}-[ABCDF]-.+/.test(key) && key.slice(5)===name && words && feature,key);
    refinements.delete(key);
    register(key,name,split(words),feature);
    return [quote('six_dim_'+key[3]),quote(key.slice(0,3)+name),quote(name),quote(key.slice(0,2)),
      3000+i,serialize(words),quote(feature),quote('active')];
  });
  sql.push('INSERT INTO category_dict (dict_type,dict_code,dict_name,parent_code,sort_order,aliases,remark,status) VALUES\n' +
    newTerms.map(row=>'('+row.join(', ')+')').join(',\n') + '\nON CONFLICT DO NOTHING;\n');
  // Resolve collisions with older secondary types without altering their codes, parents or status.
  const adjusted = new Map([
    ['BENCH',['长凳','床尾凳','长条凳']],
    ['BAR_STOOL',['高凳','吧台凳']],
    ['VANITY_MIRROR',['化妆镜','妆镜']]
  ]);
  const typeWords = new Map(), oldTypes = [];
  function registerType(code,name,category,aliases) {
    for (const term of [name,...aliases]) unique(typeWords,category+'/'+normalize(term),code);
  }
  for (const [,code,name,category,raw] of base.matchAll(/^\('([A-Z][A-Z_0-9]+)', '([^']+)', '[A-Z]{2}', '([A-Z]{2})'(?:, NULL|, '[A-Z_]+')?, '(\[.*?\])'::jsonb/gm)) {
    const aliases = JSON.parse(raw);
    const changed = adjusted.get(code);
    registerType(code,name,category,changed ?? aliases);
    if (changed) oldTypes.push([quote(code),quote(name),json(aliases),json(changed)]);
  }
  assert.equal(oldTypes.length,adjusted.size);
  sql.push('UPDATE knowledge_product_type d SET aliases = p.aliases FROM (VALUES\n' +
    oldTypes.map(r => '(' + r.join(', ') + ')').join(',\n') +
    '\n) p(c,n,previous,aliases) WHERE d.type_code=p.c AND d.type_name=p.n AND d.aliases=p.previous AND p.previous<>p.aliases;\n');
  const secondary = index(load('types','code aliases description'), r => r[0]);
  assert.equal(secondary.size,types.size);
  sql.push(patch('knowledge_product_type',['type_code'],
    ['type_name','business_category_code','schema_category_code','aliases','room_tags','description','sort_order','status','knowledge_version'],
    ['previous_aliases','previous_description'],
    [...types.values()].map(([code,name,category,old,description],i) => {
      const [,aliases,feature] = secondary.get(code);
      assert(aliases && feature,code);
      registerType(code,name,category,split(aliases));
      return [quote(code),quote(name),quote(category),quote(category),json(split(aliases)),
        json(roomDefaults[category] ? [roomDefaults[category]] : []),quote(feature),1000+i,
        quote(pending.has(code)?'pending':'active'),quote('2026.12'),json(old),quote(description)];
    }),['aliases','description'],
    'd.type_name=p.type_name AND d.schema_category_code=p.schema_category_code AND d.business_category_code=p.business_category_code\n' +
    '    AND d.aliases=p.previous_aliases AND d.description=p.previous_description'));
  const aliases = load('type_aliases','type previous aliases').map(([type,old,next])=>{
    const category=byType.get(type);
    for (const alias of split(next)) {
      const key=category+'/'+normalize(alias);
      assert(!typeWords.has(key)||typeWords.get(key)===type,alias);
      typeWords.set(key,type);
    }
    return [quote(type),json(split(old)),json(split(next))];
  });
  sql.push('UPDATE knowledge_product_type d SET aliases=p.a FROM (VALUES\n'+
    aliases.map(row=>'('+row.join(', ')+')').join(',\n')+
    "\n) p(t,old_aliases,a) WHERE d.type_code=p.t AND d.status='active' AND d.aliases=p.old_aliases;\n");
  registerType('TRAINING_CHAIR','培训椅','OF',['教学椅','培训座椅']);
  byType.set('TRAINING_CHAIR','OF');
  sql.push(`INSERT INTO knowledge_product_type
    (type_code,type_name,business_category_code,schema_category_code,aliases,room_tags,description,sort_order,status,knowledge_version)
    VALUES ('TRAINING_CHAIR','培训椅','OF','OF','["教学椅","培训座椅"]'::jsonb,'[]'::jsonb,
    '用于培训或课堂的独立座椅。写字板、座下储物及排联按实装记录，不因带轮就判为培训椅。',1300,'active','2026.12')
    ON CONFLICT DO NOTHING;\n`);
  const scoped = index(load('profiles','profile type name outlineRule A B C D F layout'),r => r[0] + '/' + r[1]);
  const rules = index(load('guidance','profiles B C D F').flatMap(([ids,...rules]) =>
    ids.split(' ').map(id => [id,...rules])), r => r[0]);
  assert.equal(scoped.size,profiles.length+1);
  const p0 = index(load('profiles_p0','profile type checksum'),r=>r[0]+'/'+r[1]);
  function checksumFor(code,type) {
    if (type==='TRAINING_CHAIR') return 'NULL';
    const key=code+'/'+type;
    const hash=p0.get(key)?.[2];
    assert(/^[a-f0-9]{32}$/.test(hash),key);
    p0.delete(key);
    return quote(hash);
  }
  // PostgreSQL md5(jsonb_build_array(profile_name,dims,layout_note)::text) of the
  // previous reviewed defaults. Match the whole row to protect local edits.
  const reviewed = index(load('profiles_20261212','profile type checksum'),r => r[0] + '/' + r[1]);
  assert.equal(reviewed.size,profiles.length);
  const used = new Set();
  const byScope = new Map();
  function codesFor(type, dim, list) {
    const prefix = byType.get(type) + '-' + dim + '-';
    const keys = list === '*' ? [...options].filter(key => key.startsWith(prefix))
      : split(list).map(suffix => prefix + suffix);
    assert(keys.length && new Set(keys).size === keys.length, type + '/' + dim);
    if (!byScope.has(type)) byScope.set(type,new Set());
    for (const key of keys) {
      assert(options.has(key), 'Unknown or inactive ' + key + ' in ' + type);
      used.add(key);
      byScope.get(type).add(key);
    }
    return keys.map(key => key.slice(0,3) + key.slice(5));
  }
  const plans = [...profiles,['GUEST_CHAIR','TRAINING_CHAIR',null,null,null]].map(([code,type,oldName,axes,note]) => {
      const [,,name,outline,...lists] = scoped.get(code + '/' + type);
      const layout = lists.pop();
      assert(layout, type);
      const [,b,c,d,f] = rules.get(code + '/' + type) ?? rules.get(code === 'DESK_ATTACHMENT' ? type : code);
      const descriptions = [outline,b,c,d,f];
      const checksum = reviewed.get(code + '/' + type)?.[2];
      assert(type==='TRAINING_CHAIR'||/^[a-f0-9]{32}$/.test(checksum),type);
      const revised = {E:{description:'按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。',optionCodes:[]}};
      dims.forEach((dim,i) => {
        const codes = codesFor(type,dim,lists[i]);
        assert(descriptions[i],type + '/' + dim);
        revised[dim] = {description:descriptions[i],...(dim==='A'?{maxSelections:1}:{}),optionCodes:codes};
      });
      return [quote(code),quote(type),quote(name),json(revised),quote(layout),
        oldName ? quote(oldName) : 'NULL',json(axes),note ? quote(note) : 'NULL',
        checksum ? quote(checksum) : 'NULL',checksumFor(code,type)];
    });
  sql.push(patch('knowledge_six_dim_profile',['profile_code','product_type_code'],['profile_name','dims','layout_note'],
    ['previous_name','previous_dims','previous_note','previous_hash','p0_hash'], plans,['profile_name','dims','layout_note'],
    '((d.profile_name=p.previous_name AND d.dims=p.previous_dims AND d.layout_note=p.previous_note)\n' +
    '      OR md5(jsonb_build_array(d.profile_name,d.dims,d.layout_note)::text) IN (p.previous_hash,p.p0_hash))'));

  // Formerly category-wide types retain multi-select and category instructions.
  // "*" expands within one dimension only. Do not widen a site's custom profiles.
  const definitions = new Set(scoped.keys());
  const defaults = load('type_scopes','type name A B C D F layout').map(([type,name,...lists]) => {
    definitions.add(type+'/'+type);
    const layout = lists.pop();
    assert(name && layout && !byScope.has(type) && !pending.has(type) && byType.has(type),type);
    const guidance = dimensionRules.get(byType.get(type));
    const axes = Object.fromEntries([...'ABCDEF'].map((dim,i) => [dim,{
      description:guidance[i],optionCodes:dim === 'E' ? [] : codesFor(type,dim,lists[dims.indexOf(dim)])
    }]));
    return [quote(type),quote(name),json(axes),quote(layout),checksumFor(type,type)];
  });
  assert.equal(p0.size,0);
  sql.push('WITH plan(t,n,axes,note,previous_hash) AS (VALUES\n' +
    defaults.map(row => '(' + row.join(', ') + ')').join(',\n') +
    '\n), corrected AS (UPDATE knowledge_six_dim_profile d SET dims=p.axes,profile_name=p.n,layout_note=p.note FROM plan p\n' +
    ' WHERE d.product_type_code=p.t AND d.profile_code=p.t AND md5(jsonb_build_array(d.profile_name,d.dims,d.layout_note)::text)=p.previous_hash\n' +
    ' AND (d.dims,d.profile_name,d.layout_note) IS DISTINCT FROM (p.axes,p.n,p.note))\n' +
    'INSERT INTO knowledge_six_dim_profile (profile_code,product_type_code,profile_name,dims,layout_note)\n' +
    'SELECT p.t,p.t,p.n,p.axes,p.note FROM plan p WHERE NOT EXISTS (SELECT 1 FROM knowledge_six_dim_profile d WHERE d.product_type_code=p.t)\n' +
    'ON CONFLICT DO NOTHING;\n');
  assert.deepEqual(new Set(byScope.keys()),new Set([...byType.keys()].filter(t=>!pending.has(t))));
  const disabled = entries.size + oldRows.length + newTerms.length - options.size;
  sql.push(require('./build_structure_catalog')({
    load, index, quote, json, register, byType, byScope, used, definitions,
    reserved: new Set([...entries.keys(), ...oldRows.map(([,dim,code])=>code.slice(0,3)+dim+'-'+code.slice(3)), ...options])
  }));
  const unused = [...options].filter(k=>!used.has(k) &&
    !(k.startsWith('OF-A-') && !entries.has(k)) && !/^OF-[BCDF]-其他$/.test(k));
  assert.deepEqual(unused,[],'Unassigned options: ' + unused.join(', '));
  require('./check_six_dim_scopes')(byScope,byType);
  console.log('Scoped types: ' + byScope.size + ', profiles: ' + (plans.length + defaults.length));
  console.log('Reviewed: ' + options.size + ' active, ' +
    disabled + ' retained as disabled, ' + newTerms.length + ' P1 additions.');
  return sql.join('\n');
};
