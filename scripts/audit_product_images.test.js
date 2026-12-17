const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { assess, render, readPhoto, fingerprint } = require('./audit_product_images');

const variant = (id, origin, h=750) => ({ id, origin, name: id, dims: { w: 800, d: 600, h } });
const photo = (origin, file, extra={}) => ({ origin, file, primary: true, ...extra });
const style = (id, variants, photos) => ({ id, code: id, category: 'FS', variants, photos });
const read = file => file ? { digest: file, file: '/tmp/' + file } : null;

test('same content under two original styles retains both variant clues across a merge', () => {
  const r = style('a', [variant('v1','a'),variant('v2','b')], [photo('a','x'),photo('b','x')]);
  const s = assess([r],read);
  assert.equal(s.identical,1);
  assert.equal(s.sharingStyles,0);
  assert.deepEqual(r.origins,['v1','v2']);
  assert.equal(r.variants.length,2);
  assert.equal(r.sizes,1);
});

test('unknown or ambiguous original, no link by row order or width', () => {
  const r = style('a',[variant('x','o'),variant('y','o'),variant('z',null)],
    [photo('o','x'),photo(null,'y'),photo('changed','z')]);
  const s = assess([r],read);
  assert.equal(s.different,1);
  assert.equal(s.uniqueOriginMatches,0);
  assert.equal(s.multiVariantsWithoutMatch,3);
});

test('variant, supply and detail images do not count as master images', () => {
  const r = style('a',[variant('x','a')],[photo('a','x',{variant:'x'}),
    photo('a','x',{supply:'s'}),photo('a','x',{primary:false})]);
  assert.equal(assess([r],read).noPrimary,1);
});

test('a historical review cannot silently follow a changed picture, specification or classification', () => {
  const r = style('a', [variant('v', 'a')], [photo('a', 'x')]);
  const summary = assess([r], read);
  const key = fingerprint(r);
  const notes = new Map([[key, '核对扶手']]);
  assert.ok(render([r], summary, '.', notes).includes('核对扶手'));
  for (const change of [
    row => { row.photos[0].local.digest = 'new'; },
    row => { row.variants[0].dims.w = 1600; },
    row => { row.category = 'OF'; },
    row => { row.id = 'b'; },
    row => { row.tags = { C: ['FS-无扶手'] }; }
  ]) {
    const updated = structuredClone(r);
    change(updated);
    assert.ok(!render([updated], summary, '.', notes).includes('核对扶手'));
  }
});

test('shared content groups use file bytes rather than retained pre-crop hashes', () => {
  const a = style('a',[],[photo('a','cropped',{hash:'old'})]);
  const b = style('b',[],[photo('b','old',{hash:'old'})]);
  const c = style('c',[],[photo('c','cropped',{hash:'different'})]);
  const s = assess([a,b,c],read);
  assert.equal(s.sharedPrimaryContents,1);
  assert.equal(s.sharingStyles,2);
  assert.deepEqual(a.peers,['c']);
  assert.deepEqual(b.peers,[]);
});

test('unavailable files do not become duplicates, incomplete dimensions are not invented', () => {
  const r = style('a',[variant('x','a',null),{id:'y'}],[photo('a',null),photo('a',null)]);
  const s = assess([r],read);
  assert.equal(s.identical,0);
  assert.equal(s.unreadable,2);
  assert.equal(r.state,'缺文件');
  assert.ok(r.incomplete);
  assert.equal(r.sizes,1);
});

test('only local raster paths are readable, HTML fields are escaped and IDs must be unique', () => {
  for (const file of ['../image.png','images/../file.png','images/test.svg','https://host/test.png']) {
    assert.equal(readPhoto(fs.realpathSync('.'),file),null);
  }
  const r = style('<img onerror=alert(1)>',[],[]);
  const html = render([r],assess([r],read),'.');
  assert.ok(html.includes('&lt;img onerror=alert(1)&gt;'));
  assert.ok(!html.includes('<img onerror'));
  assert.throws(()=>assess([r,r],read),/duplicate/);
});
