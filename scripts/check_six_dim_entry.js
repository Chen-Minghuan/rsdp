// Read-only audit. Print the snapshot query with --sql, then pass its single JSON row on stdin.
// No product, supplier or price data is required.
const fs = require('node:fs');
const assert = require('node:assert/strict');
const guidance = require('../web/src/config/sixDimGuidance.json');

if (process.argv[2] === '--sql') {
  console.log(`
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SELECT json_build_object(
  'dict', (SELECT json_agg(json_build_object(
    'dictType', dict_type, 'dictCode', dict_code, 'dictName', dict_name,
    'dictNameEn', dict_name_en, 'parentCode', parent_code, 'aliases', aliases,
    'status', status, 'remark', remark)) FROM category_dict
    WHERE dict_type IN ('material','fabric','six_dim_A','six_dim_B','six_dim_C','six_dim_D','six_dim_F')),
  'types', (SELECT json_agg(json_build_object(
    'typeCode', type_code, 'typeName', type_name, 'schemaCategoryCode', schema_category_code, 'status', status))
    FROM knowledge_product_type),
  'profiles', (SELECT json_agg(p) FROM knowledge_six_dim_profile p)
);
ROLLBACK;`);
  process.exit(0);
}

const { dict, types, profiles } = JSON.parse(fs.readFileSync(process.argv[2] || 0, 'utf8').replace(/^\uFEFF/, ''));
const active = types.filter(t => t.status === 'active');
const byType = new Map(active.map(t => [t.typeCode, t.schemaCategoryCode]));
const scopes = new Map();
const options = new Map();
const materials = new Map();
const axes = ['A', 'B', 'C', 'D', 'F'];
for (const row of dict) {
  if (row.status !== 'active') continue;
  const source = ['material','fabric'].includes(row.dictType);
  if (!source && !row.dictType.startsWith('six_dim_')) continue;
  const key = (source ? row.dictType : row.dictType.slice(8)) + ':' + row.dictCode;
  assert(!options.has(key), 'Duplicate dictionary key ' + key);
  options.set(key, row);
  if (source) {
    for (const raw of [row.dictCode, row.dictName, row.dictNameEn, ...JSON.parse(row.aliases || '[]')]) {
      if (!raw) continue;
      if (!materials.has(raw)) materials.set(raw, new Set());
      materials.get(raw).add(row.dictType);
    }
  }
}

// Compare the union, not the last profile. Pending types must not silently become entry options.
for (const p of profiles) {
  const type = p.product_type_code;
  assert(byType.has(type), 'Profile without active type ' + type);
  if (!scopes.has(type)) scopes.set(type, new Set());
  for (const dim of axes) {
    const codes = p.dims[dim]?.optionCodes;
    assert(Array.isArray(codes), type + '/' + dim);
    for (const code of codes) {
      const key = dim + ':' + code;
      assert.equal(options.get(key)?.parentCode, byType.get(type), type + '/' + key);
      scopes.get(type).add(key);
    }
  }
}

const missing = [], customized = [];
for (const [key, review] of Object.entries(guidance.terms)) {
  const row = options.get(key);
  if (!row) missing.push(key);
  else if (row.dictName !== review.name || ![review.base, review.hint].includes(row.remark || null)) {
    customized.push(key);
  }
}
for (const [type, review] of Object.entries(guidance.types)) {
  const profile = profiles.find(p => p.product_type_code === type && p.profile_code === review.profile);
  if (!profile?.dims[review.dim]) missing.push(type);
  else if (profile.dims[review.dim].description !== review.base) customized.push(type);
}

const categoryCounts = {};
for (const [type, category] of byType) {
  const counts = categoryCounts[category] ??= { types: 0, options: 0 };
  counts.types++;
  counts.options += scopes.get(type)?.size ?? 0;
}
// Check the reviewed sample codes against the current type union. Never infer a code from a title.
const sampleFile = require.resolve('../docs/08-roadmap/assets/p18a/entry-samples.tsv');
const sampleRows = fs.readFileSync(sampleFile, 'utf8').trimEnd().split(/\r?\n/).slice(1);
const covered = new Set();
for (const line of sampleRows) {
  const [category, type, sample, source, raw, review] = line.split('\t');
  assert(sample && source && review, 'Incomplete sample ' + type);
  assert.equal(byType.get(type), category, type);
  const tags = JSON.parse(raw);
  assert(Object.keys(tags).length, 'Empty sample ' + sample);
  for (const [dim, codes] of Object.entries(tags)) {
    assert(Array.isArray(codes) && codes.length, sample + '/' + dim);
    for (const code of codes) {
      const key = dim === 'E' ? code : dim + ':' + code;
      const allowed = dim === 'E' ? /^(material|fabric):/.test(key) && options.has(key) : scopes.get(type)?.has(key);
      assert(allowed, sample + '/' + key);
    }
  }
  covered.add(category);
}
const uncovered = Object.keys(categoryCounts).filter(category => !covered.has(category));
const sources = [...options.keys()].filter(k => /^(material|fabric):/.test(k));
console.log(JSON.stringify({
  active: active.length, pending: types.filter(t => t.status === 'pending').length,
  profiles: profiles.length, associations: [...scopes.values()].reduce((n, s) => n + s.size, 0),
  categoryCounts, samples: sampleRows.length, uncovered,
  withoutProfile: active.filter(t => !scopes.has(t.typeCode)).map(t => t.typeCode).sort(),
  materialAndFabric: sources.length,
  sharedInputs: [...materials].filter(([, set]) => set.size > 1).map(([raw]) => raw).sort(),
  missing, customized
}, null, 2));
