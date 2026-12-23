// 07-H 验收。独立核对冻结答案、两版规则及实际外发顺序。只输出汇总，不读取凭据。
const assert = require('node:assert/strict')
const fs = require('node:fs')
const { createHash } = require('node:crypto')
const path = require('node:path')
const { scoreImages, verifiedReader, textTrial, networkCounts } = require('./score_entry_pilot')

function compareGroups(rows, before, after, cases, events, read) {
  const index = new Map(rows.map(r => [r.row, r]))
  assert.equal(index.size, rows.length)
  function keyed(list, key) {
    const m = new Map(list.map(r => [r[key], r]))
    assert.ok(m.size === list.length && m.size === rows.length && [...index.keys()].every(k => m.has(k)))
    return m
  }
  const left = keyed(before, 'row'), right = keyed(after, 'row'), sent = keyed(cases, 'index')
  assert.ok(events.every(e => /^T\d+$/.test(e.id) && index.has(Number(e.id.slice(1)))))
  const base = rows.map(({ row, pool }) => {
    const a = left.get(row), b = right.get(row), request = sent.get(row)
    assert.ok([a.ids, b.ids, request.ids].every(ids => ids.length > 0 && ids.length <= 12 &&
      new Set(ids).size === ids.length && ids.every(id => pool.includes(id))))
    assert.deepEqual(new Set(request.ids), new Set(b.ids), '外发候选与修复后的规则短名单不同')
    // 规则分别使用各自的短名单。首项位置以真实外发顺序为准。
    return { row, raw: a.result, split: b.result, rawIds: a.ids, ids: request.ids, splitIds: b.ids }
  })
  const groups = {}
  for (const name of new Set(rows.map(r => r.group))) {
    const subset = rows.filter(r => r.group === name)
    const ids = new Set(subset.map(r => r.row))
    const trial = textTrial({ rows: subset, caps: { text: subset.length } },
      base.filter(r => ids.has(r.row)),
      events.filter(e => ids.has(Number(e.id.slice(1)))), read, 0)
    groups[name] = trial
  }
  return groups
}

if (require.main === module) {
  const [dir, frozenHash, casesHash, imagesHash] = process.argv.slice(2)
  const file = name => fs.readFileSync(path.join(dir, name))
  const read = name => JSON.parse(file(name + '.json'))
  const events = prefix => file(prefix + 'network.jsonl').toString().split(/\r?\n/).filter(Boolean).map(s => JSON.parse(s))
  for (const [name, hash] of [['frozen', frozenHash], ['text/cases', casesHash], ['reference', imagesHash]]) {
    assert.equal(createHash('sha256').update(file(name + '.json')).digest('hex'), hash, '冻结文件不一致')
  }
  const plan = read('reference'), frozen = read('frozen'), visual = events(''), text = events('text/')
  assert.equal(plan.book, frozen.catalog)
  assert.ok(visual.every(e => e.service === 'vision' && plan.images.some(i =>
    e.id === i.id + '-box' || e.id === i.id + '-label')))
  const groups = compareGroups(frozen.rows, read('before'), read('after'), read('text/cases').cases,
    text, name => read('text/' + name))
  const result = { groups, vision: scoreImages(plan, verifiedReader(plan, visual, read, file)),
    textCalls: networkCounts(text, 'text', frozen.rows.length),
    visionCalls: networkCounts(visual, 'vision', plan.images.length * 2) }
  console.log(JSON.stringify(result, null, 2))
}

module.exports = { compareGroups }
