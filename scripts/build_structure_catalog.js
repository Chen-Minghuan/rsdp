// Only extend profiles that still match the last published defaults, including their descriptions.
// Expand explicit profile groups after the original "*" lists, so new terms never leak through them.
const assert = require('node:assert/strict');

module.exports = function buildStructures(context) {
  return buildBatch(context, false) + '\n' + buildBatch(context, true);
};

function buildBatch({load, index, quote, json, register, byType, byScope, used, definitions, reserved}, daily) {
  const groups = index(load('structure_groups','group profiles'), row => row[0]);
  const snapshot = index(load(daily ? 'profiles_20261229' : 'profiles_20261228','profile type checksum'), row => row[0] + '/' + row[1]);
  const additions = new Map(), removals = new Map(), terms = [], assigned = new Set();
  assert.deepEqual(new Set(snapshot.keys()), definitions, 'Unexpected pre-extension profile list');
  if (daily) {
    // Limit only existing links. Each retained type must already offer the option.
    const limits = index(load('scope_limits','key keep reason'), row=>row[0]);
    for (const [key, types, reason] of limits.values()) {
      const keep = new Set(types.split(' '));
      const prior = [...byScope].filter(([,scope])=>scope.has(key));
      assert(reason && keep.size < prior.length && keep.size === types.split(' ').length, key);
      for (const type of keep) assert(byScope.get(type)?.has(key), key + '/' + type);
      for (const [type, scope] of prior) {
        if (keep.has(type)) continue;
        scope.delete(key);
        if (!removals.has(type)) removals.set(type,{});
        (removals.get(type)[key[3]] ??= []).push(key.slice(0,3)+key.slice(5));
      }
    }
    for (const [id,[,type]] of snapshot) if (removals.has(type)) additions.set(id,{});
  }
  const attach = (key,targets) => {
    const category = key.slice(0,2), dim = key[3], code = category + '-' + key.slice(5);
    for (const group of targets.split(' ')) {
      if (groups.has(group)) assigned.add(group);
      for (const ref of (groups.get(group)?.[1] ?? group).split(' ')) {
        const id = ref.includes('/') ? ref : ref + '/' + ref;
        const target = snapshot.get(id);
        assert(target && byType.get(target[1]) === category, key + ' -> ' + id);
        const scope = byScope.get(target[1]);
        assert(scope && !scope.has(key), 'Invalid or duplicate link ' + key + ' -> ' + id);
        scope.add(key);
        used.add(key);
        if (!additions.has(id)) additions.set(id,{});
        const axes = additions.get(id);
        (axes[dim] ??= []).push(code);
      }
    }
  };
  if (daily) {
    for (const [key,targets] of load('daily_links','key targets')) {
      assert(used.has(key), 'Unknown existing term ' + key);
      attach(key,targets);
    }
  }
  for (const [key, words, evidence, boundary, targets] of load(daily ? 'daily_structures' : 'structures','key aliases evidence boundary groups')) {
    const category = key.slice(0,2), dim = key[3], name = key.slice(5);
    const code = category + '-' + name;
    const aliases = words.split('、');
    assert(/^[A-Z]{2}-[ABCDF]-[^、\s]+$/.test(key) && code.length <= 32 && !reserved.has(key),key);
    assert(words && aliases.every(w => w && w.trim() === w) && new Set([name,...aliases]).size === aliases.length+1,key);
    assert(evidence && evidence.length <= 36 && !/[。；]/.test(evidence) && boundary.endsWith('。'),key);
    const feature = evidence + '。' + boundary;
    register(key,name,aliases,feature);
    reserved.add(key);
    terms.push([quote('six_dim_' + dim),quote(code),quote(name),quote(category),(daily ? 5000 : 4000)+terms.length,
      quote(JSON.stringify(aliases)),quote(feature)]);
    attach(key,targets);
  }
  if (!daily) assert.equal(assigned.size,groups.size,'Unused structure group');
  const plan = [...additions].map(([id,axes]) => {
    const [profile,type,hash] = snapshot.get(id);
    assert(/^[0-9a-f]{32}$/.test(hash),id);
    const row = [quote(profile),quote(type),quote(hash),json(axes)];
    if (daily) row.push(json(removals.get(type) ?? {}));
    return row;
  });
  const rows = data => data.map(r => '(' + r.join(', ') + ')').join(',\n');
  console.log('Structure supplement: ' + terms.length + ' terms, ' + plan.length + ' profiles.');
  const label = daily ? 'DAILY STRUCTURES' : 'STRUCTURE SUPPLEMENT';
  // A custom dictionary may still use a newly specific term as an alias of a broad label.
  // Leave that mapping and the affected profiles alone until the local alias is resolved.
  const incoming = daily ? `
SELECT n.* FROM (VALUES
${rows(terms)}
) n(t,code,name,parent,sort_order,aliases,remark)
WHERE NOT EXISTS (
  SELECT 1 FROM category_dict d
  WHERE d.dict_type=n.t AND d.parent_code=n.parent AND d.status='active' AND d.dict_code<>n.code
    AND EXISTS (
      SELECT 1 FROM jsonb_array_elements_text(n.aliases::jsonb || to_jsonb(n.name)) w(word)
      WHERE lower(w.word)=lower(d.dict_name) OR jsonb_exists(
        CASE WHEN pg_input_is_valid(d.aliases,'jsonb') THEN d.aliases::jsonb ELSE '[]'::jsonb END,w.word)
    )
)` : ' VALUES\n' + rows(terms);
  const patch = daily ? `SELECT jsonb_object_agg(a.dim, jsonb_set(a.value, '{optionCodes}',
    ((a.value->'optionCodes') - ARRAY(SELECT jsonb_array_elements_text(p.remove_codes->a.dim)))
      || coalesce(p.extra->a.dim, '[]'::jsonb)))
  FROM jsonb_each(d.dims) a(dim,value)
  WHERE jsonb_exists(p.extra,a.dim) OR jsonb_exists(p.remove_codes,a.dim)` : `SELECT jsonb_object_agg(a.dim, jsonb_set(d.dims->a.dim, '{optionCodes}',
    (d.dims->a.dim->'optionCodes') || a.codes))
  FROM jsonb_each(p.extra) a(dim,codes)`;
  return `-- BEGIN ${label}
INSERT INTO category_dict (dict_type,dict_code,dict_name,parent_code,sort_order,aliases,remark)${incoming}
ON CONFLICT DO NOTHING;

WITH additions(profile, product, previous_hash, extra${daily ? ', remove_codes' : ''}) AS (VALUES
${rows(plan)}
)
UPDATE knowledge_six_dim_profile d SET dims = d.dims || (
  ${patch}
)
FROM additions p
WHERE d.profile_code=p.profile AND d.product_type_code=p.product
  AND md5(jsonb_build_array(d.profile_name,d.dims,d.layout_note)::text)=p.previous_hash
  AND NOT EXISTS (
    SELECT 1 FROM jsonb_each(p.extra) a(dim,codes)
    CROSS JOIN LATERAL jsonb_array_elements_text(a.codes) t(code)
    WHERE NOT EXISTS (SELECT 1 FROM category_dict c
      WHERE c.dict_type='six_dim_'||a.dim AND c.dict_code=t.code AND c.status='active'
        AND c.parent_code=left(t.code,2) AND c.dict_name=substr(t.code,4))
  );
-- END ${label}
`;
}
