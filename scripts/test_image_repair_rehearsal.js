// Synthetic fixtures only. No connection parameter, network, host volume or product files.
const { execFileSync } = require('node:child_process');
const { randomUUID } = require('node:crypto');
const assert = require('node:assert/strict');
const path = require('node:path');

const run = (args, input) => execFileSync('docker', args, {
  input, encoding: 'utf8', stdio: ['pipe', 'pipe', 'pipe'], timeout: 90000,
  env: { ...process.env, POSTGRES_PASSWORD: password }
}).trim();
const password = randomUUID();
const id = run(['run', '-d', '--rm', '--pull=never', '--network', 'none', '--tmpfs',
  '/var/lib/postgresql/data:rw,size=256m', '-e', 'POSTGRES_PASSWORD', 'pgvector/pgvector:pg16']);
assert.match(id, /^[0-9a-f]{64}$/);
const sql = input => run(['exec', '-i', id, 'psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres'], input);
try {
  run(['exec', id, 'sh', '-ec', 'for n in $(seq 1 60); do pg_isready -h 127.0.0.1 -U postgres && exit 0; sleep 0.5; done; exit 1']);
  run(['cp', path.resolve(__dirname, '../database/schema'), id + ':/tmp/schema']);
  run(['exec', id, 'sh', '-ec', 'for f in /tmp/schema/*.sql; do psql -X -q -v ON_ERROR_STOP=1 -U postgres -f "$f"; done']);
  sql(`
    INSERT INTO rspu_master(rspu_id,category_code,category_path,positioning_label)
    VALUES ('mixed','FS','FS','demo'),('missing','FS','FS','demo');
    INSERT INTO image_assets(image_id,rspu_id,image_type,storage_path,is_primary,content_hash)
    SELECT k,'mixed',CASE WHEN k='chair' THEN 'detail' ELSE 'white_bg' END,
           k||'.jpg',k<>'chair',repeat(h,64)
    FROM (VALUES ('keep','a'),('duplicate','a'),('chair','b'),('other','c')) v(k,h);
    INSERT INTO product_image_embedding(image_id,profile_id,source_revision,input_hash,embedding)
    SELECT image_id,'demo',1,content_hash,array_fill(0.1::real,ARRAY[1024])::vector
    FROM image_assets WHERE is_primary;

    CREATE VIEW visible AS
    SELECT i.image_id,i.rspu_id,i.is_primary,e.image_id IS NOT NULL AS searchable
    FROM image_assets i JOIN rspu_master m USING(rspu_id)
    LEFT JOIN product_image_embedding e ON e.image_id=i.image_id AND e.profile_id='demo'
      AND e.source_revision=i.content_revision
    WHERE i.deleted_at IS NULL AND m.deleted_at IS NULL AND m.status='active';
    CREATE VIEW state AS SELECT jsonb_build_array(
      (SELECT jsonb_agg(i ORDER BY image_id) FROM image_assets i),
      (SELECT jsonb_agg(e ORDER BY image_id) FROM product_image_embedding e)) AS snapshot;
    CREATE TABLE baseline AS SELECT * FROM state;
    CREATE FUNCTION log_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
    BEGIN
      INSERT INTO audit_log(table_name,record_id,action,old_value,new_value,operator)
      VALUES ('image_assets',NEW.image_id,TG_OP,to_jsonb(OLD),to_jsonb(NEW),'rehearsal');
      RETURN NEW;
    END $$;
    CREATE TRIGGER fixture_only AFTER INSERT OR UPDATE ON image_assets FOR EACH ROW EXECUTE FUNCTION log_fixture();
  `);
  const visible = `SELECT rspu_id,count(*),count(*) FILTER(WHERE is_primary),
    count(*) FILTER(WHERE searchable) FROM visible GROUP BY rspu_id ORDER BY rspu_id;`;
  const before = 'mixed|4|3|3';
  assert.equal(sql(visible), before);
  // Demotion alone leaves both details and vector results visible.
  assert.equal(sql(`BEGIN; UPDATE image_assets SET is_primary=false WHERE image_id<>'keep';
    ${visible} ROLLBACK;`), 'mixed|4|1|3');
  const guard = table => `SELECT snapshot=(SELECT snapshot FROM ${table}) FROM state;`;
  const requireState = table => `
    LOCK TABLE image_assets,product_image_embedding IN SHARE ROW EXCLUSIVE MODE;
    DO $$ BEGIN
      IF (SELECT snapshot FROM state) IS DISTINCT FROM (SELECT snapshot FROM ${table})
      THEN RAISE EXCEPTION 'stale evidence'; END IF;
    END $$;`;
  const apply = `${requireState('baseline')}
    UPDATE image_assets SET deleted_at=now() WHERE image_id IN ('duplicate','chair','other');
    INSERT INTO image_assets(image_id,rspu_id,image_type,storage_path,is_primary,content_hash)
    VALUES ('candidate','missing','original','candidate.jpg',true,repeat('d',64));`;
  const after = 'missing|1|1|0\nmixed|1|1|1';
  assert.throws(() => sql(`BEGIN; UPDATE image_assets SET content_revision=2 WHERE image_id='other';
    ${apply} ROLLBACK;`), /stale evidence/);
  assert.equal(sql(guard('baseline')), 't');
  assert.equal(sql(`BEGIN; ${apply} ${visible} ROLLBACK; ${guard('baseline')}`), after + '\nt');
  assert.equal(sql('SELECT count(*) FROM audit_log;'), '0');
  assert.equal(sql(`BEGIN; ${apply} CREATE TABLE applied AS SELECT * FROM state; COMMIT; ${visible}`), after);
  const undo = `${requireState('applied')}
    UPDATE image_assets SET deleted_at=NULL WHERE image_id IN ('duplicate','chair','other');
    UPDATE image_assets SET deleted_at=now() WHERE image_id='candidate';`;
  for (const change of [
    "UPDATE image_assets SET content_revision=2 WHERE image_id='candidate';",
    "INSERT INTO product_image_embedding SELECT 'candidate',profile_id,1,input_hash,embedding,now(),now() FROM product_image_embedding WHERE image_id='keep';"
  ]) {
    assert.throws(() => sql(`BEGIN; ${change} ${undo} ROLLBACK;`), /stale evidence/);
    assert.equal(sql(guard('applied')), 't');
  }
  assert.equal(sql(`BEGIN; ${undo} COMMIT; ${visible}`), before);
  assert.throws(() => sql(`BEGIN; ${undo} ROLLBACK;`), /stale evidence/);
  assert.equal(sql(`
    SELECT (SELECT jsonb_agg(i ORDER BY image_id) FROM image_assets i WHERE deleted_at IS NULL)=b.snapshot->0,
           s.snapshot->1=b.snapshot->1,
           (SELECT count(*) FROM image_assets WHERE image_id='candidate' AND deleted_at IS NOT NULL),
           (SELECT count(*) FROM audit_log WHERE operator='rehearsal')
    FROM state s,baseline b;`), 't|t|1|8');
  console.log('PASS demotion, transaction rollback, committed compensation, stale revision/vector, original rows and audit');
} finally {
  run(['stop', '--time', '2', id]);
}
