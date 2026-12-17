const { test } = require('node:test');
const assert = require('node:assert/strict');
const { createHash } = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { assess, fingerprint } = require('./audit_product_images');
const { plan, preserve, render } = require('./plan_product_image_repairs');
const sha = x => createHash('sha256').update(x).digest('hex');
const read = name => ({ file: 'images/' + name, digest: sha(name) });
const photo = id => ({ id, file: 'same.jpg', primary: true, revision: 1, traces: [], vectorRevision: 1 });

function fixture() {
  const item = { id: 'style-1', code: 'A', variants: [], sources: [], photos: [photo('a'), photo('b')] };
  const copy = structuredClone(item);
  assess([copy], read);
  const reviews = [[fingerprint(copy), 'A', 2, 1, 0, '', 'group', '<script>']];
  const priorities = [[sha(JSON.stringify(item)), 'A', 'model', 'verify']];
  return [[item], reviews, priorities, read];
}

test('same bytes retain both IDs, no mutation or external source in report', () => {
  const args = fixture();
  const items = plan(...args);
  assert.equal(args[0][0].photos[0].local, undefined);
  const photos = items[0].before.photos;
  assert.deepEqual(photos.map(p => p.id), ['a', 'b']);
  assert.equal(photos[0].copy, photos[1].copy);
  assert.match(render(items), /&lt;script&gt;/);
  assert.doesNotMatch(render(items), /<script>|https?:|same\.jpg/);
});

test('reject stale dependencies, source, role and revision even with unchanged bytes', () => {
  for (const diff of [{ revision: 2 }, { kind: 'detail' }, { vectorRevision: 2 },
    { recognitions: 2 }, { orderItems: 1 }, { traces: [{ row: 51 }] }]) {
    const args = fixture();
    Object.assign(args[0][0].photos[0], diff);
    assert.throws(() => plan(...args), /Changed priority/);
  }
});

test('reject changed file, reused code, changed ownership, unreadable file and duplicate ID', () => {
  for (const change of [r => r.id = 'new', r => r.photos[0].variant = 'v', r => r.photos[0].file = 'other.jpg']) {
    const args = fixture();
    change(args[0][0]);
    assert.throws(() => plan(...args), /Stale/);
  }
  const args = fixture();
  assert.throws(() => plan(...args.slice(0, 3), () => null), /Unreadable/);
  args[0][0].photos[1].id = 'a';
  assert.throws(() => plan(...args), /Duplicate image/);
});

test('reject missing, duplicate or mismatched manual reviews', () => {
  const [rows, ledger, priority] = fixture();
  assert.throws(() => plan(rows, [], priority, read), /Changed priority/);
  assert.throws(() => plan(rows, ledger.concat(ledger), priority, read), /Stale/);
  priority[0][1] = 'B';
  assert.throws(() => plan(rows, ledger, priority, read), /Wrong style/);
});

test('verified evidence is never overwritten, a changed file cannot enter the pack', t => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'rsdp-repair-'));
  const from = path.join(temp, 'source'), to = path.join(temp, 'copy');
  t.after(() => { for (const f of [from, to]) if (fs.existsSync(f)) fs.unlinkSync(f); fs.rmdirSync(temp); });
  fs.writeFileSync(from, 'photo');
  assert.throws(() => preserve(from, sha('other'), to), /Changed source/);
  assert.equal(fs.existsSync(to), false);
  preserve(from, sha('photo'), to);
  assert.throws(() => preserve(from, sha('photo'), to), /EEXIST/);
  assert.equal(fs.readFileSync(to, 'utf8'), 'photo');
});
