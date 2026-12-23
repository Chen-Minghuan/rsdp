const test = require('node:test')
const assert = require('node:assert/strict')
const { compareBox, scoreImages, scoreText, networkCounts, verifiedReader, textTrial } = require('./score_entry_pilot')
const { compareGroups } = require('./score_entry_contrast')

test('打乱候选后按外发首项统计位置，修复前后分别使用自己的短名单并分开计算对照组', () => {
  const pool = ['a', 'b', 'c']
  const rows = [{ row: 1, pool, expected: ['a'], group: 'main' }, { row: 2, pool, expected: [], group: 'control' }]
  const before = rows.map(({ row }) => ({ row, ids: ['c', 'b'], result: 'c' }))
  const after = rows.map(({ row }) => ({ row, ids: ['a', 'b'], result: row === 1 ? 'a' : null }))
  const sent = rows.map(({ row }) => ({ index: row, ids: ['b', 'a'] }))
  const events = rows.flatMap(({ row }) => {
    const e = { provider: 'test', service: 'text', id: 'T' + row }
    return [{ ...e, type: 'attempt' }, { ...e, type: 'response', status: 200, ms: 3 }]
  })
  const run = cases => compareGroups(rows, before, after, cases, events,
    () => ({ model: 'model', status: 'review', matches: [{ key: 'a' }] }))
  const result = run(sent)
  assert.equal(result.main.firstHits, 0)
  assert.equal(result.main.paired.model.top, 1)
  assert.equal(result.main.paired.raw.recalled, 0)
  assert.equal(result.main.paired.split.recalled, 1)
  assert.equal(result.control.paired.model.falseSuggestion, 1)
  assert.throws(() => run([sent[0], sent[0]]))
  assert.throws(() => run([sent[0], { index: 2, ids: ['a', 'c'] }]))
})

test('渠道独立复算只比较共同有效行，待核建议、未发与回退分开计数', () => {
  const rows = [['a'], [], null, [], ['b']].map((expected, row) => ({ row, expected }))
  const plan = { rows, caps: { text: 6 } }
  const base = rows.map(({ row }) => ({ row, ids: ['a', 'b'], splitIds: ['a', 'b'], raw: null, split: null }))
  const events = [0, 1, 2, 3].flatMap(i => {
    const e = { provider: 'test', service: 'text', id: 'T' + i }
    return [{ ...e, type: 'attempt' }, { ...e, type: 'response', status: i === 3 ? 402 : 200, ms: 8 }]
  })
  function read(name) {
    const status = { 'text-1': 'none', 'text-3': 'fallback' }[name] || 'review'
    return { status, matches: status === 'review' ? [{ key: 'a' }] : [], model: 'model' }
  }
  const r = textTrial(plan, base, events, read, 2)
  assert.equal(r.attemptsUsed, 6)
  assert.equal(r.fallback, 1)
  assert.equal(r.unsent, 1)
  assert.equal(r.firstHits, 1)
  assert.equal(r.pendingSuggestions, 1)
  for (const counts of [r.paired.raw, r.paired.split, r.paired.model]) {
    assert.equal(counts.positive, 1)
    assert.equal(counts.negative, 1)
  }
  assert.throws(() => textTrial(plan, base, events, read, 3))
  assert.throws(() => textTrial(plan, base, events, n => ({ ...read(n), model: n }), 2))
  assert.throws(() => textTrial(plan, base, events, () => read('text-0'), 2))
  assert.throws(() => textTrial(plan, base, events.map((e, i) => i ? e : { ...e, provider: 'other' }), read, 2))
})

test('无匹配、未核实、服务失败和错误推荐分别计量', () => {
  const rows = [['a'], [], [], null].map((expected, row) => ({ row, expected }))
  const base = rows.map(({ row }) => ({
    row, ids: ['a'], splitIds: ['a'], raw: null, split: row === 0 ? 'a' : null
  }))
  const read = name => {
    if (name === 'text-1') return { status: 'review', matches: [{ key: 'a' }] }
    if (name === 'text-3') return { status: 'none', matches: [] }
    return { status: 'fallback', matches: [] }
  }
  const result = scoreText(rows, base, read)
  assert.equal(result.raw.top, 0)
  assert.equal(result.raw.recalled, 1)
  assert.equal(result.split.top, 1)
  assert.equal(result.pending, 1)
  assert.equal(result.fallback, 2)
  assert.equal(result.model.positive, 0)
  assert.equal(result.model.negative, 1)
  assert.equal(result.model.falseSuggestion, 1)
  assert.equal(scoreText(rows, base, () => read('text-0')).model, null)
  assert.throws(() => scoreText(rows, base, () => ({ status: 'review', matches: [{ key: 'z' }] })))
})

test('覆盖参考框与定位分别打分，字段有值不等于命中预标特征', () => {
  const image = { id: 'V01', reference: 'a', box: [0, 0, 0.5, 1], anchors: { A: '直排', B: '低靠' } }
  const narrow = { x: 0, y: 0, width: 0.375, height: 1 }
  const wide = { x: 0, y: 0, width: 1, height: 1 }
  assert.deepEqual(compareBox(image.box, wide), { iou: 0.5, coverage: 1 })
  const plan = { iou: 0.5, coverage: 0.98, images: [image] }
  const read = () => ({ before: [{ box: narrow }], refined: [{ box: wide }],
    sixDimSuggestions: { A: ['直排', '其他'], B: ['高靠'] } })
  const result = scoreImages(plan, read)
  assert.deepEqual(result.before, { located: 1, covered: 0 })
  assert.deepEqual(result.refined, { located: 1, covered: 1 })
  assert.equal(result.dimensions.A.hits, 1)
  assert.deepEqual(result.dimensions.B, { filled: 1, anchors: 1, hits: 0 })
  assert.equal(result.dimensions.E.anchors, 0)
  assert.equal(scoreImages(plan, () => ({})).refined.located, 0)
  assert.throws(() => scoreImages({ ...plan, images: [image, image] }, read))
  assert.throws(() => scoreImages(plan, () => ({ before: [{}, {}] })))
})

test('按实际外发计量，缺少用量时不填零，重试单独计次', () => {
  const start = { type: 'attempt', service: 'text', id: 'T1' }
  const end = { ...start, type: 'response', ms: 100, status: 402 }
  const ok = { ...end, status: 200, usage: { prompt_tokens: 80, completion_tokens: 20 } }
  const events = [start, end, start, ok]
  assert.deepEqual(networkCounts(events, 'text', 2),
    { attempts: 2, failures: 1, retries: 1, incomplete: 0, ms: 200, metered: 1, tokens: null })
  assert.equal(networkCounts([start], 'text', 1).incomplete, 1)
  assert.deepEqual(networkCounts([start, ok], 'text', 1).tokens, { input: 80, output: 20 })
  assert.throws(() => networkCounts(events, 'text', 1))
  assert.throws(() => networkCounts([end], 'text', 1))
  const plan = { images: [] }
  const read = () => ({ status: 'none', matches: [] })
  assert.throws(() => verifiedReader(plan, [end], read)('text-1'))
  assert.equal(verifiedReader(plan, [end, ok], read)('text-1').status, 'none')
  assert.throws(() => verifiedReader(plan, [ok], () => ({ sixDimSuggestions: {} }))('image-V01'))
  assert.throws(() => verifiedReader({ images: [{ id: 'V01', sha256: 'changed' }] }, [], read, () => 'img'))
})
