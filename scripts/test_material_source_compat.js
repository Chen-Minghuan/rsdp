// Run from the repository root. This test uses only an isolated disposable PostgreSQL container.
const fs = require('node:fs');
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const { randomUUID } = require('node:crypto');
const password = randomUUID();
const run = (args, input) => execFileSync('docker', args, {
  encoding: 'utf8', input, stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true,
  maxBuffer: 16 * 1024 * 1024, env: { ...process.env, POSTGRES_PASSWORD: password }
}).trim();
const id = run([
  'run', '-d', '--rm', '--network', 'none', '--tmpfs', '/var/lib/postgresql/data:rw,size=256m',
  '-e', 'POSTGRES_PASSWORD', 'pgvector/pgvector:pg16'
]);
assert.match(id, /^[0-9a-f]{64}$/);
try {
  const exec = (...args) => run(['exec', id, ...args]);
  exec('sh', '-ec', 'for n in $(seq 1 50); do pg_isready -h 127.0.0.1 -U postgres && exit 0; sleep 0.5; done; exit 1');
  const sql = (script, ...args) => run([
    'exec', '-i', id, 'psql', '-X', '-qAt', '-U', 'postgres', '-v', 'ON_ERROR_STOP=1', ...args
  ], script);
  run(['cp', 'database/schema', id + ':/tmp/schema']);
  exec('sh', '-ec', 'for f in /tmp/schema/*.sql; do psql -X -q -v ON_ERROR_STOP=1 -U postgres -f "$f"; done');
  const restore = fs.readFileSync('database/ops/restore_material_sources.sql', 'utf8');
  const apply = (codes = 'FABRIC,MESH,PB,PLASTIC') => sql(restore, '-v', 'restore_material_codes=' + codes);

  const summary = () => sql(`SELECT count(*), count(*) FILTER (WHERE status='active'),
      (SELECT count(*) FROM audit_log WHERE table_name='category_dict' AND action='CREATE'
       AND record_id IN ('material:MESH','material:FABRIC','material:PB','material:PLASTIC'))
    FROM category_dict WHERE dict_type='material' AND dict_code IN ('MESH','FABRIC','PB','PLASTIC');`);
  const rejects = (codes, reason) => {
    const before = summary();
    assert.throws(() => apply(codes), error => error.stderr?.includes(reason));
    assert.equal(summary(), before);
  };

  assert.match(sql(restore), /missing_codes FABRIC,MESH,PB,PLASTIC/);
  assert.equal(summary(), '0|0|0');
  rejects('FABRIC,PLASTIC', 'code set changed');

  // A failure writing audit rows must also roll back every dictionary insert.
  sql("ALTER TABLE audit_log ADD CONSTRAINT test_no_material CHECK (record_id <> 'material:MESH')");
  rejects(undefined, 'test_no_material');
  sql('ALTER TABLE audit_log DROP CONSTRAINT test_no_material');
  apply();
  assert.equal(summary(), '4|4|4');
  apply();
  assert.equal(summary(), '4|4|4');

  // Restore the empty fixture inside this disposable container for the partial-install cases.
  sql(`DELETE FROM category_dict WHERE dict_type='material' AND dict_code IN ('MESH','FABRIC','PB','PLASTIC');
       DELETE FROM audit_log WHERE table_name='category_dict' AND record_id LIKE 'material:%';`);
  // A custom English name, an existing alias or a disabled code must stop the whole operation.
  sql("UPDATE category_dict SET dict_name_en='Plastic' WHERE dict_type='material' AND dict_code='PL'");
  rejects(undefined, 'dictionary conflict');
  sql("UPDATE category_dict SET dict_name_en=NULL WHERE dict_type='material' AND dict_code='PL'");
  sql(`UPDATE category_dict SET aliases='["MESH"]' WHERE dict_type='fabric' AND dict_code='WB'`);
  rejects(undefined, 'dictionary conflict');
  sql(`UPDATE category_dict SET aliases='["网眼布","透气网布"]' WHERE dict_type='fabric' AND dict_code='WB'`);
  sql("INSERT INTO dict_alias(dict_type, alias_name, dict_code) VALUES ('material','布艺','LI')");
  rejects(undefined, 'dictionary conflict');
  sql("DELETE FROM dict_alias WHERE dict_type='material' AND alias_name='布艺'");
  sql(`INSERT INTO category_dict(dict_type,dict_code,dict_name,sort_order,remark,status)
       VALUES ('material','PB','人造板/板式覆膜',500,'自定义备注','disabled')`);
  rejects(undefined, 'dictionary conflict');
  sql("UPDATE category_dict SET status='active', dict_name='其他名称' WHERE dict_type='material' AND dict_code='PB'");
  rejects(undefined, 'dictionary conflict');
  sql("UPDATE category_dict SET dict_name='人造板/板式覆膜' WHERE dict_type='material' AND dict_code='PB'");
  rejects(undefined, 'code set changed');
  assert.match(sql(restore), /missing_codes FABRIC,MESH,PLASTIC/);
  apply('FABRIC,MESH,PLASTIC');
  assert.equal(summary(), '4|4|3');
  assert.equal(sql("SELECT sort_order,remark FROM category_dict WHERE dict_type='material' AND dict_code='PB'"), '500|自定义备注');
  assert.equal(sql("SELECT count(*) FROM category_dict WHERE dict_name='网布' AND status='active'"), '2');
  apply('FABRIC,MESH,PLASTIC');
  assert.equal(summary(), '4|4|3');
  console.log('Material source compatibility checks passed.');
} finally {
  run(['stop', '--time', '2', id]);
}
