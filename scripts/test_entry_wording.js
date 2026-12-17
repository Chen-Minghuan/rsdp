// Isolated wording rehearsal only. Inputs are local, the target is always a new offline container.
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const root = path.join(__dirname, '..');
const guidance = require('../web/src/config/sixDimGuidance.json');
const [snapshot, output] = process.argv.slice(2);
assert(snapshot && output, 'Usage: node scripts/test_entry_wording.js catalog.json trial.json');
const local = JSON.parse(fs.readFileSync(snapshot, 'utf8').replace(/^\uFEFF/, ''));
const file = path.join(root, 'docs/08-roadmap/assets/p18a/entry-decisions.tsv');
const terms = fs.readFileSync(file, 'utf8').trimEnd().split(/\r?\n/).slice(1)
  .map(line => line.split('\t')).filter(row => row[0] === '补充释义')
  .map(([, key, name, base, hint]) => {
    assert.deepEqual(guidance.terms[key], { name, base, hint }, key);
    const [dim, code] = key.split(':');
    return { dict_type: 'six_dim_' + dim, dict_code: code, name, base, hint };
  });
assert.equal(terms.length, 27);
const env = { ...process.env, POSTGRES_PASSWORD: randomUUID() };
const run = (args, input) => execFileSync('docker', args, {
  input, encoding: 'utf8', timeout: 90000, maxBuffer: 32 * 1024 * 1024, env,
  stdio: ['pipe', 'pipe', 'pipe']
}).trim();
const id = run(['run', '-d', '--rm', '--pull=never', '--network', 'none', '--tmpfs',
  '/var/lib/postgresql/data:rw,size=256m', '-e', 'POSTGRES_PASSWORD', 'pgvector/pgvector:pg16']);
assert.match(id, /^[0-9a-f]{64}$/);
const sql = input => run(['exec', '-i', id, 'psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres'], input);
const catalogQuery = execFileSync(process.execPath, [path.join(__dirname, 'check_six_dim_entry.js'), '--sql'], { encoding: 'utf8' });
const key = item => item.dictType + ':' + item.dictCode;
try {
  run(['exec', id, 'sh', '-ec', 'for n in $(seq 1 60); do pg_isready -h 127.0.0.1 -U postgres && exit 0; sleep 0.5; done; exit 1']);
  run(['cp', path.join(root, 'database/schema'), id + ':/tmp/schema']);
  run(['exec', id, 'sh', '-ec', 'for f in /tmp/schema/*.sql; do psql -X -q -v ON_ERROR_STOP=1 -U postgres -f "$f"; done']);
  const seeded = JSON.parse(sql(catalogQuery));
  const original = new Map(seeded.dict.map(row => [key(row), row]));
  const current = new Map(local.dict.map(row => [key(row), row]));
  for (const term of terms) {
    const k = term.dict_type + ':' + term.dict_code;
    const row = original.get(k);
    assert.equal(row?.dictName, term.name, k);
    assert.equal(row.remark, term.base, k);
    assert.equal(row.status, 'active', k);
    assert.notEqual(term.base, term.hint);
    assert.deepEqual(current.get(k), row, 'Check local customization: ' + k);
  }

  // Only the disposable schema is used. Match the entire pre/post row including aliases and status.
  const data = Buffer.from(JSON.stringify(terms)).toString('hex');
  sql("CREATE TABLE review AS SELECT d.dict_type,d.dict_code,to_jsonb(d) AS old_row," +
    "to_jsonb(d)||jsonb_build_object('remark',t.hint) AS new_row FROM category_dict d JOIN " +
    "jsonb_to_recordset(convert_from(decode('" + data + "','hex'),'UTF8')::jsonb) " +
    "AS t(dict_type text,dict_code text,name text,base text,hint text) USING(dict_type,dict_code) " +
    "WHERE d.dict_name=t.name AND d.remark=t.base AND d.status='active';" +
    'ALTER TABLE review ADD PRIMARY KEY(dict_type,dict_code);');
  const change = (from, to) => 'WITH changed AS (UPDATE category_dict d SET remark=r.' + to +
    "->>'remark' FROM review r WHERE (d.dict_type,d.dict_code)=(r.dict_type,r.dict_code) AND to_jsonb(d)=r." +
    from + ' RETURNING 1) SELECT count(*) FROM changed;';
  const apply = change('old_row','new_row'), undo = change('new_row','old_row');
  assert.equal(sql('SELECT count(*) FROM review;'), '27');
  const fixture = n => '(SELECT dict_type,dict_code FROM review ORDER BY dict_type,dict_code OFFSET ' + n + ' LIMIT 1)';
  const alter = (n, expr) => 'UPDATE category_dict SET ' + expr + ' WHERE (dict_type,dict_code)=' + fixture(n) + ';';
  assert.equal(sql('BEGIN;' + alter(0, "dict_name='定制名称'") + alter(1, "aliases='[\"保留别名\"]'") +
    alter(2, "remark='人工说明'") + alter(3, "status='disabled'") +
    'DELETE FROM category_dict WHERE (dict_type,dict_code)=' + fixture(4) + ';' +
    apply + apply + undo + 'ROLLBACK;'), '22\n0\n22');
  assert.equal(sql(apply + apply), '27\n0');
  const trial = JSON.parse(sql(catalogQuery));
  const targets = new Map(terms.map(t => [t.dict_type + ':' + t.dict_code, t.hint]));
  assert.equal(trial.dict.length, original.size);
  for (const row of trial.dict) {
    const old = original.get(key(row));
    assert.deepEqual(row, targets.has(key(row)) ? { ...old, remark: targets.get(key(row)) } : old);
  }
  assert.equal(sql('BEGIN;' + alter(0, "remark='后续人工修改'") + undo +
    "SELECT count(*) FROM category_dict WHERE remark='后续人工修改';ROLLBACK;"), '26\n1');
  assert.equal(sql(undo + undo), '27\n0');
  const restored = JSON.parse(sql(catalogQuery));
  assert.deepEqual(new Map(restored.dict.map(row => [key(row), row])), original);
  fs.writeFileSync(output, JSON.stringify(trial), { flag: 'wx' });
  console.log('PASS 27 remarks only, repeat 0, protected 5, post-edit preserved, restored 27');
} finally {
  run(['stop', '--time', '2', id]);
}
