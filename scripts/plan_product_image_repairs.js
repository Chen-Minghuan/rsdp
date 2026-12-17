// Offline evidence only. No database client, storage API or model calls.
const fs = require('node:fs');
const path = require('node:path');
const { createHash } = require('node:crypto');
const { assess, fingerprint, readPhoto } = require('./audit_product_images');
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const candidateHash = '0ad7fc99d8ad820dcab0cb3d4c9b5201ceebebc475b3d6f18a14664cc821b711';
const unique = a => [...new Set(a)];

function plan(snapshot, reviews, priorities, read) {
  const rows = structuredClone(snapshot);
  const summary = assess(rows, read);
  if (summary.unreadable) throw Error('Unreadable photo');
  const images = rows.flatMap(r => r.photos);
  if (new Set(images.map(p => p.id)).size !== images.length) throw Error('Duplicate image');
  if (images.some(p => p.local.digest === candidateHash)) throw Error('Candidate already present');
  const byKey = new Map(rows.map((r, i) => [fingerprint(r), i]));
  const priority = new Map(priorities.map(([seal, code, model, action], rank) =>
    [seal, { code, model, action, rank }]));
  const result = reviews.map(([key, code,,,,, group, note]) => {
    const i = byKey.get(key);
    const r = rows[i];
    if (!r || r.code !== code || !note || !group) throw Error('Stale review ' + code);
    byKey.delete(key);
    const before = snapshot[i];
    const seal = sha(JSON.stringify(before));
    const decision = priority.get(seal);
    if (decision && decision.code !== code) throw Error('Wrong style ' + code);
    const photos = r.photos.map(({ local, ...p }) => ({
      ...p, digest: local.digest, copy: local.digest + path.extname(local.file).toLowerCase()
    }));
    return { before: { ...before, photos }, key, seal, group, note, decision };
  });
  if (result.filter(x => x.decision).length !== priorities.length) throw Error('Changed priority evidence');
  return result.sort((a, b) => (a.decision?.rank ?? Infinity) - (b.decision?.rank ?? Infinity));
}

function preserve(file, digest, output) {
  const bytes = fs.readFileSync(file);
  if (sha(bytes) !== digest) throw Error('Changed source ' + file);
  fs.writeFileSync(output, bytes, { flag: 'wx' });
  if (sha(fs.readFileSync(output)) !== digest) throw Error('Bad copy ' + output);
}

const esc = s => String(s ?? '').replaceAll('&','&amp;').replaceAll('<','&lt;')
  .replaceAll('>','&gt;').replaceAll('"','&quot;');

function render(items) {
  const thumb = (file, label) => '<a target="_blank" rel="noopener" href="images/' + esc(file) +
    '"><img loading="lazy" alt="' + esc(label) + '" src="images/' + esc(file) + '"></a>';
  const cards = items.map(({ before: r, decision, group, note, candidate }) => {
    const variants = r.variants.map(v => {
      const lines = unique(r.sources.filter(s => s.variant === v.id)
        .map(s => '第 ' + s.row + ' 行提图 ' + (s.extracted ?? '未知')));
      return '<li>' + esc(v.name) + '　' + esc(lines.join(' / ')) + '</li>';
    });
    const pictures = r.photos.map(p => {
      const variant = r.variants.find(v => p.variant === v.id);
      const role = p.supply ? '供应图' : p.variant ? '变体图 · ' + (variant?.name || '待查')
        : p.primary ? '款式主图' : '款式附图';
      const history = unique(p.traces.map(t => '第 ' + t.row + ' 行 · ' + (t.active ? '启用' : '历史')));
      return '<figure>' + thumb(p.copy, role) + '<figcaption><b>' + esc(role) + '</b><br>' +
        esc(history.join(' / ') || '无同源成功行') + '<br>向量版本 ' + esc(p.vectorRevision ?? '无') +
        ' · 识别 ' + esc(p.recognitions) + ' 条<br>SHA-256 ' + esc(p.digest.slice(0,12)) +
        '<br><small>' + esc(p.id) + '</small></figcaption></figure>';
    });
    if (candidate) pictures.push('<figure>' + thumb(candidate.copy, '候选') +
      '<figcaption><b>第 69 行候选 · 尚未挂接</b><br>SHA-256 ' + candidate.digest.slice(0,12) + '</figcaption></figure>');
    return '<details ' + (decision ? 'open' : '') + '><summary>' + esc(r.code) + '　' +
      esc(decision?.model) + '　' + esc(group) + '</summary><p>' + esc(note) + '</p><strong>' +
      esc(decision?.action || '保留现状，待取得对应配置证据后再评审。') +
      '</strong><ul>' + variants.join('') + '</ul><section>' + pictures.join('') + '</section></details>';
  });
  return '<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">' +
    '<title>图片修正复核</title><style>body{margin:3% auto;padding:0 4%;max-width:1200px;font:16px/1.65 system-ui;color:#213946;background:#f3f6f6}' +
    'details{background:white;border-radius:10px;padding:16px;margin:14px 0}summary{font-weight:bold;cursor:pointer}strong{color:#864919}' +
    'section{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(230px,100%),1fr));gap:12px}figure{margin:0;max-width:360px;overflow-wrap:anywhere}' +
    'img{width:100%;height:180px;object-fit:contain}figcaption{border-top:1px solid #cdd;padding:8px;font-size:14px}</style>' +
    '<h1>图片修正复核 · 未执行</h1><p>仅限本机　' + items.length + ' 款中优先核对 ' +
    items.filter(x => x.decision).length + ' 款。点击图片查看原件。行号来自同源变体，不能证明图片归属。重复批次合并显示。</p>' +
    cards.join('') + '</html>';
}

if (require.main === module) {
  const [, , input, candidate, name] = process.argv;
  if (!input || !candidate || !/^[a-z0-9][a-z0-9_-]+$/i.test(name || ''))
    throw Error('Usage: node scripts/plan_product_image_repairs.js snapshot.json candidate.jpg new-report-name');
  const data = path.join(__dirname, '..', 'data');
  const root = fs.realpathSync(path.join(data, 'uploads'));
  const assets = path.join(__dirname, '..', 'docs/08-roadmap/assets/p18a');
  const tsv = file => fs.readFileSync(path.join(assets, file), 'utf8').trimEnd().split(/\r?\n/)
    .slice(1).map(line => line.split('\t'));
  const items = plan(JSON.parse(fs.readFileSync(input, 'utf8').replace(/^\uFEFF/, '')),
    tsv('image-config-review.tsv'), tsv('image-repair-review.tsv'), file => readPhoto(root, file));
  if (items.length !== 90 || items.filter(x => x.decision).length !== 10) throw Error('Incomplete 2026-12-17 review');
  const missing = items.find(x => x.decision?.code === 'FS-TBD-0197');
  if (!missing || missing.before.photos.length) throw Error('Recheck missing photo');
  missing.candidate = { digest: candidateHash, copy: candidateHash + '.jpg', source: '实木座椅 C69' };
  const out = path.join(data, 'reports', name);
  fs.mkdirSync(out);
  fs.mkdirSync(path.join(out, 'images'));
  const copy = (file, p) => preserve(file, p.digest, path.join(out, 'images', p.copy));
  copy(candidate, missing.candidate);
  const saved = new Set();
  for (const { before } of items) for (const p of before.photos) {
    const local = readPhoto(root, p.file);
    if (local?.digest !== p.digest) throw Error('Changed file ' + p.id);
    if (!saved.has(p.copy)) copy(local.file, p);
    saved.add(p.copy);
  }
  fs.writeFileSync(path.join(out, 'manifest.json'), JSON.stringify(items, null, 2), { flag: 'wx' });
  fs.writeFileSync(path.join(out, 'index.html'), render(items), { flag: 'wx' });
  console.log({ styles: items.length, originals: saved.size, candidates: 1, out });
}
module.exports = { plan, preserve, render };
