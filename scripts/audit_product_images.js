// Offline review of the JSON returned by image-config-snapshot.sql. No DB or network access.
const fs = require('node:fs');
const path = require('node:path');
const { createHash } = require('node:crypto');
const unique = values => [...new Set(values)];
const isMaster = p => p.primary && !p.variant && !p.supply;
const numberOf = (rows, predicate) => rows.filter(predicate).length;

function readPhoto(root, relative) {
  // Only original local raster files below the upload root. Do not follow links outside it.
  if (!/^images\/[\w.-]+\.(?:jpe?g|png|webp)$/i.test(relative)) return null;
  try {
    const file = fs.realpathSync(path.join(root, relative));
    if (!file.startsWith(root + path.sep) || !fs.statSync(file).isFile()) return null;
    return { file, digest: createHash('sha256').update(fs.readFileSync(file)).digest('hex') };
  } catch (err) {
    if (err.code === 'ENOENT') return null;
    throw err;
  }
}

function assess(rows, read) {
  const shared = new Map();
  const ids = new Set();
  for (const r of rows) {
    if (!r.id || ids.has(r.id)) throw Error('Missing or duplicate style ID');
    ids.add(r.id);
    r.masters = r.photos.filter(isMaster);
    for (const p of r.photos) {
      p.local = read(p.file);
      if (!isMaster(p) || !p.local) continue;
      if (!shared.has(p.local.digest)) shared.set(p.local.digest, new Set());
      shared.get(p.local.digest).add(r);
    }
  }
  for (const r of rows) {
    const hashes = r.masters.map(p => p.local?.digest).filter(Boolean);
    r.distinct = unique(hashes).length;
    r.missing = r.masters.length - hashes.length;
    r.peers = unique(hashes.flatMap(h => [...shared.get(h)])).filter(x => x !== r).map(x => x.code);
    r.state = !r.masters.length ? '无主图' : r.missing ? '缺文件' :
      r.distinct > 1 ? '多图异内容' : r.masters.length > 1 ? '多图同内容' : '单主图';
    r.origins = r.masters.map(p => {
      // Even a one-to-one origin is a clue, never an explicit variant link.
      const matches = p.origin ? r.variants.filter(v => v.origin === p.origin) : [];
      return matches.length === 1 ? matches[0].id : null;
    });
    r.unmatched = r.variants.filter(v => !r.origins.includes(v.id));
    r.sizes = unique(r.variants.filter(v => v.dims?.w > 0 && v.dims?.d > 0)
      .map(v => JSON.stringify([v.dims.w, v.dims.d, v.dims.h, v.dims.unit]))).length;
    r.incomplete = r.variants.some(v => !v.dims?.w || !v.dims?.d || !v.dims?.h);
  }
  const multi = rows.filter(r => r.masters.length > 1);
  return {
    styles: rows.length, variants: rows.flatMap(r => r.variants).length,
    photos: rows.flatMap(r => r.photos).length,
    unreadable: rows.flatMap(r => r.photos).filter(p => !p.local).length,
    noPrimary: numberOf(rows, r => !r.masters.length),
    multi: multi.length, identical: numberOf(multi, r => r.state === '多图同内容'),
    different: numberOf(multi, r => r.state === '多图异内容'),
    multiPrimaryAssets: multi.flatMap(r => r.masters).length,
    multiVariants: multi.flatMap(r => r.variants).length,
    uniqueOriginMatches: multi.flatMap(r => r.origins).filter(Boolean).length,
    multiVariantsWithoutMatch: multi.flatMap(r => r.unmatched).length,
    sharedPrimaryContents: numberOf([...shared.values()], owners => owners.size > 1),
    sharingStyles: numberOf(rows, r => r.peers.length > 0)
  };
}

const escape = s => String(s ?? '').replaceAll('&', '&amp;').replaceAll('<', '&lt;')
  .replaceAll('>', '&gt;').replaceAll('"', '&quot;');

// A historical review belongs to one snapshot. Do not reuse it after a photo or a variant changes.
function fingerprint(r) {
  const input = [r.id, r.category, r.type, r.tags, r.variants,
    r.photos.map(p => [p.id, p.origin, p.variant, p.supply, p.primary, p.local?.digest])];
  return createHash('sha256').update(JSON.stringify(input)).digest('hex');
}

function render(rows, summary, directory, notes = new Map()) {
  const categories = unique(rows.map(r => r.category)).sort();
  const states = ['多图异内容','多图同内容','单主图','无主图','缺文件'];
  const options = labels => labels.map(x => '<option>' + escape(x) + '</option>').join('');
  const cards = rows.sort((a,b) => states.indexOf(a.state) - states.indexOf(b.state)).map(r => {
    const note = notes.get(fingerprint(r));
    const photos = [...r.masters, ...r.photos.filter(p => !isMaster(p))];
    const gallery = photos.map((p, j) => {
      const direct = p.variant && r.variants.find(v => v.id === p.variant);
      const from = r.variants.find(v => v.id === r.origins[j]);
      const hint = p.variant ? '变体图 · ' + (direct?.name || '待查') : p.supply ? '供应图' :
        isMaster(p) ? '主图 ' + (j+1) + ' · ' + (from ? '同源 ' + from.name : '来源待查') : '其他图片';
      const src = p.local && path.relative(directory, p.local.file).split(path.sep).map(encodeURIComponent).join('/');
      return '<figure>' + (src ? '<a target="_blank" rel="noopener" href="' + escape(src) + '"><img loading="lazy" src="' + escape(src) + '" alt="' + escape(hint) + '"></a>' : '文件不可用') +
        '<figcaption>' + escape(hint) + '<br>' + (p.local?.digest.slice(0,12) || '—') + '</figcaption></figure>';
    });
    const variants = r.variants.map(v => {
      const d = v.dims;
      const nums = r.origins.flatMap((id,i) => id === v.id ? [i+1] : []);
      return '<tr><td>' + escape(v.name) + '</td><td>' +
        escape([d?.w,d?.d,d?.h].map(x => x ?? '?').join(' × ') + ' ' + (d?.unit || '')) +
        '</td><td>' + escape(v.rows?.join('、') || '—') + (v.batches > 1 ? '（多批）' : '') +
        '</td><td>' + (nums.join('、') || '—') + '</td></tr>';
    }).join('');
    const labels = Object.entries(r.tags || {}).map(([k,v]) => '<span>' + escape(k + ' ' + [].concat(v).join(' / ')) + '</span>').join('');
    const flags = [r.state, note && '已附核对意见', r.masters.length > 1 && '全部多主图', r.peers.length && '跨款同图',
      r.incomplete && '规格待核', r.variants.length > 1 && '多变体', r.unmatched.length && '无唯一同源线索'].filter(Boolean);
    return '<article data-cat="' + escape(r.category) + '" data-flags="' + flags.join(' ') + '">' +
      '<h2>' + escape(r.code) + ' · ' + escape(r.category) + ' / ' + escape(r.type || '未定类型') + '</h2>' +
      '<b>' + r.state + '</b>　' + r.masters.length + ' 条主图　' + r.distinct + ' 份可读内容　' +
      (r.peers.length ? '同图另见 ' + escape(r.peers.join('、')) : '') +
      (note ? '<p class="note">' + escape(note) + '</p>' : '') +
      '<div class="gallery">' + (gallery.slice(0,r.masters.length).join('') || '暂无款式主图') + '</div>' +
      (photos.length > r.masters.length ? '<details><summary>其他图片与变体图（' + (photos.length-r.masters.length) + '）</summary><div class="gallery">' + gallery.slice(r.masters.length).join('') + '</div></details>' : '') +
      '<table><thead><tr><th>规格名称</th><th>宽 × 深 × 高（原值）</th><th>导入行号</th><th>同源主图号</th></tr></thead><tbody>' + variants + '</tbody></table>' +
      '<div class="tags">' + labels + '</div></article>';
  }).join('\n');
  return `<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>商品主图与交付配置核对</title>
<style>
*{box-sizing:border-box}body{margin:auto;background:#f3f5f6;color:#20313a;font:15px/1.6 system-ui,sans-serif;max-width:1100px;padding:16px}h1{font-size:25px}h2{font-size:18px;margin:0 0 6px}b,summary{color:#97611e}summary{cursor:pointer}
header{background:#143f44;color:white;padding:14px;position:sticky;top:0;display:flex;gap:10px;align-items:center;flex-wrap:wrap;border-radius:10px}
select,input{border:0;background:#fff;color:#193d45;font:inherit;padding:6px;border-radius:5px;max-width:100%}article{border-radius:12px;margin:16px 0;background:#fff;padding:20px}
.gallery{display:flex;overflow:auto;gap:12px;margin:14px 0}figure{margin:0;flex:0 0 min(316px,82%);border:1px solid #dbe2e5;border-radius:8px;overflow:hidden}img{display:block;width:100%;height:210px;object-fit:contain}figcaption{padding:8px;font-size:13px;background:#f3f6f7}
table{width:100%;border-collapse:collapse;margin:12px 0}td,th{text-align:left;border-bottom:1px solid #dde4e7;padding:6px;overflow-wrap:anywhere}span{display:inline-block;padding:4px 8px;margin:3px;background:#eaf4f2;font-size:13px;border-radius:5px}
</style>
<h1>商品主图与交付配置核对</h1>
<p>${summary.styles} 款 · ${summary.variants} 个启用变体 · ${summary.multi} 款多主图 · ${summary.sharingStyles} 款跨款共图</p>
<p>点击图片查看原件。同源主图号仅表示图片与唯一候选变体在创建时属于同一款式。是否属于本次交付还需核对型号、尺寸及清单。问号表示缺值，未提供单位时不作换算。</p>
<header><select aria-label="复核范围" id="mode">${options(['全部多主图',...states,'跨款同图','规格待核','多变体','无唯一同源线索','已附核对意见','全部款式'])}</select>
<select aria-label="一级品类" id="cat"><option value="">全部品类</option>${options(categories)}</select>
<input id="q" aria-label="筛选" placeholder="编码、标签、规格或哈希"><output></output></header>
${cards}
<script>
const mode=document.querySelector('#mode'), cat=document.querySelector('#cat'), q=document.querySelector('#q');
const cards=Array.from(document.querySelectorAll('article'),el=>({el,text:el.textContent.toLowerCase()}));
function filter(){
 let n=0;
 for(const {el,text} of cards){
   el.hidden=(mode.value!=='全部款式'&&!el.dataset.flags.split(' ').includes(mode.value))||
     (cat.value&&cat.value!==el.dataset.cat)||!text.includes(q.value.trim().toLowerCase());
   if(!el.hidden)n++;
 }
 document.querySelector('output').textContent='显示 '+n+' 款';
}
document.addEventListener('input',filter);filter();
</script></html>`;
}

if (require.main === module) {
  const [, , snapshot, html, ledger] = process.argv;
  if (!snapshot || !html || !html.endsWith('.html')) throw Error('Usage: node scripts/audit_product_images.js snapshot.json review.html [review.tsv]');
  const rows = JSON.parse(fs.readFileSync(snapshot, 'utf8').replace(/^\uFEFF/, ''));
  const root = fs.realpathSync(path.join(__dirname, '..', 'data', 'uploads'));
  const summary = assess(rows, file => readPhoto(root, file));
  const notes = new Map();
  if (ledger) {
    const lines = fs.readFileSync(ledger, 'utf8').trimEnd().split(/\r?\n/).slice(1);
    for (const line of lines) {
      const [hash, , , , , , group, note] = line.split('\t');
      if (!/^[0-9a-f]{64}$/.test(hash) || !note || notes.has(hash)) throw Error('Invalid review row');
      notes.set(hash, group + ' · ' + note);
    }
    summary.matchedNotes = numberOf(rows, r => notes.has(fingerprint(r)));
    summary.unmatchedNotes = notes.size - summary.matchedNotes;
  }
  fs.writeFileSync(html, render(rows, summary, path.dirname(path.resolve(html)), notes), 'utf8');
  console.log(JSON.stringify(summary, null, 2));
}
module.exports = { assess, render, readPhoto, fingerprint };
