// 07-H 单主体样本的离线复算。仅读冻结清单和脱敏结果，不发请求或打印商品内容。
const assert = require('node:assert/strict')
const { createHash } = require('node:crypto')
const fs = require('node:fs')
const path = require('node:path')

function compareBox([left, top, right, bottom], box) {
  assert.ok([left, top, right, bottom].every(v => Number.isFinite(v) && v >= 0 && v <= 1))
  assert.ok(right > left && bottom > top)
  if (!box || box.valid === false) return { iou: 0, coverage: 0 }
  const { x, y, width, height } = box
  assert.ok([x, y, width, height].every(Number.isFinite) && width > 0 && height > 0)
  const overlap = Math.max(0, Math.min(right, x + width) - Math.max(left, x)) *
    Math.max(0, Math.min(bottom, y + height) - Math.max(top, y))
  const area = (right - left) * (bottom - top)
  return { iou: overlap / (area + width * height - overlap), coverage: overlap / area }
}

function scoreImages(plan, read) {
  assert.ok(plan.iou > 0 && plan.iou <= 1 && plan.coverage > 0 && plan.coverage <= 1)
  assert.equal(new Set(plan.images.map(i => i.id)).size, plan.images.length, '图号重复')
  assert.equal(new Set(plan.images.map(i => i.reference)).size, plan.images.length, '每款仅计一图')
  const dimensions = {}
  for (const d of 'ABCDEF') dimensions[d] = { filled: 0, anchors: 0, hits: 0 }
  const counts = () => ({ located: 0, covered: 0 })
  const summary = { images: plan.images.length, before: counts(), refined: counts(), dimensions }
  for (const image of plan.images) {
    assert.match(image.id, /^[VB]\d+$/)
    const output = read('image-' + image.id)
    for (const step of ['before', 'refined']) {
      const frames = output[step] ?? []
      assert.ok(frames.length <= 1, '多主体需要单独登记归属')
      const { iou, coverage } = compareBox(image.box, frames[0]?.box)
      if (iou >= plan.iou) summary[step].located++
      if (coverage >= plan.coverage) summary[step].covered++
    }
    for (const [d, counter] of Object.entries(dimensions)) {
      const tags = output.sixDimSuggestions?.[d] ?? []
      assert.ok(Array.isArray(tags))
      if (tags.some(t => typeof t === 'string' && t.trim())) counter.filled++
      const anchor = image.anchors[d]
      if (anchor) {
        counter.anchors++
        if (tags.includes(anchor)) counter.hits++
      }
    }
  }
  return summary
}

// 空数组表示范围内无匹配，null 表示待核。模型失败和未发出的请求都不能当作答对了无匹配。
function scoreText(rows, baseline, read) {
  const counts = () => ({ positive: 0, top: 0, recalled: 0, negative: 0, falseSuggestion: 0 })
  const result = { pending: 0, raw: counts(), split: counts(), model: counts(), fallback: 0 }
  const index = new Map(baseline.map(r => [r.row, r]))
  assert.equal(index.size, baseline.length)
  assert.equal(index.size, rows.length)
  for (const { row, expected } of rows) {
    assert.ok(Number.isSafeInteger(row) && index.has(row), '行号缺失或重复')
    const { raw, split, ids, rawIds = ids, splitIds } = index.get(row)
    index.delete(row)
    const { status, matches } = read('text-' + row)
    const ranked = matches.map(m => m.key)
    assert.equal(new Set(ranked).size, ranked.length, '候选重复')
    assert.ok(['fallback', 'none', 'review'].includes(status))
    assert.equal(status === 'review', ranked.length > 0)
    assert.ok(ranked.every(k => ids.includes(k)), '模型返回范围外的候选')
    if (status === 'fallback') result.fallback++
    if (expected === null) {
      result.pending++
      continue
    }
    assert.ok(Array.isArray(expected))
    function record(count, first, options) {
      assert.ok(first === null || options.includes(first))
      if (expected.length) {
        count.positive++
        if (expected.includes(first)) count.top++
        if (options.some(id => expected.includes(id))) count.recalled++
      } else {
        count.negative++
        if (first !== null) count.falseSuggestion++
      }
    }
    record(result.raw, raw, rawIds)
    record(result.split, split, splitIds)
    if (status !== 'fallback') record(result.model, ranked[0] ?? null, ranked)
  }
  if (!result.model.positive && !result.model.negative) result.model = null
  return result
}

function networkCounts(events, service, cap) {
  const pending = new Set(), seen = new Set()
  let attempts = 0, failures = 0, retries = 0, ms = 0, input = 0, output = 0, metered = 0
  for (const event of events.filter(e => e.service === service)) {
    if (event.type === 'attempt') {
      assert.ok(!pending.has(event.id))
      if (seen.has(event.id)) retries++
      pending.add(event.id)
      seen.add(event.id)
      attempts++
      continue
    }
    assert.ok(event.type === 'response' && pending.has(event.id), '无法配对请求和响应')
    pending.delete(event.id)
    assert.ok(Number.isFinite(event.ms) && event.ms >= 0)
    ms += event.ms
    if (event.status !== 200) failures++
    const usage = event.usage
    if ([usage?.prompt_tokens, usage?.completion_tokens].every(n => Number.isSafeInteger(n) && n >= 0)) {
      input += usage.prompt_tokens
      output += usage.completion_tokens
      metered++
    }
  }
  assert.ok(attempts <= cap, '实际请求超过登记上限')
  return { attempts, failures, retries, incomplete: pending.size, ms, metered,
    tokens: attempts && metered === attempts ? { input, output } : null }
}

// 本地预演和供应商响应分开存放。只有外发流水中有成功记录的建议才能进入实测。
function verifiedReader(plan, events, read, file) {
  const success = new Set(events.filter(e => e.type === 'response' && e.status === 200)
    .map(e => e.service + '/' + e.id))
  for (const { id, sha256 } of plan.images) {
    assert.match(id, /^[VB]\d+$/)
    assert.equal(createHash('sha256').update(file(id + '.png')).digest('hex'), sha256, '单品图已变化')
  }
  return name => {
    const data = read(name)
    const [type, id] = name.split('-')
    if (type === 'text' && data.status !== 'fallback') assert.ok(success.has('text/T' + id))
    if (type === 'image') {
      if (data.before?.length || data.refined?.length) assert.ok(success.has('vision/' + id + '-box'))
      if (data.sixDimSuggestions) assert.ok(success.has('vision/' + id + '-label'))
    }
    return data
  }
}

// 同一冻结清单可以分渠道跑不同子集。只在有有效响应的共同样本上对照规则和模型。
function textTrial(plan, baseline, events, read, used) {
  assert.ok(Number.isSafeInteger(used) && used >= 0)
  const network = networkCounts(events, 'text', plan.caps.text - used)
  const selected = new Set(events.map(e => e.id))
  const providers = new Set(events.map(e => e.provider))
  assert.ok(events.every(e => e.service === 'text' && e.provider) && providers.size === 1, '文字渠道混用或缺失')
  const sent = plan.rows.filter(r => selected.has('T' + r.row))
  assert.equal(sent.length, selected.size, '出现未登记的样本')
  const verified = verifiedReader({ images: [] }, events, read)
  const results = new Map()
  const models = new Set()
  for (const { row } of sent) {
    const name = 'text-' + row
    const result = verified(name)
    assert.ok(result.model && ['review', 'none', 'fallback'].includes(result.status))
    models.add(result.model)
    if (result.status !== 'fallback') results.set(name, result)
  }
  assert.equal(models.size, 1, '不能混算不同模型')
  const included = r => results.has('text-' + r.row)
  const rows = sent.filter(included)
  const paired = scoreText(rows, baseline.filter(included), name => results.get(name))
  const disputed = rows.filter(r => r.expected === null)
  const pendingSuggestions = disputed.filter(r => results.get('text-' + r.row).status === 'review').length
  const first = new Map(baseline.map(r => [r.row, r.ids[0]]))
  const firstHits = rows.filter(r => r.expected?.includes(first.get(r.row))).length
  return { provider: [...providers][0], model: [...models][0], network, attemptsUsed: used + network.attempts,
    sent: sent.length, unsent: plan.rows.length - sent.length, fallback: sent.length - rows.length,
    paired, pendingSuggestions, firstHits }
}

function readEvents(bytes) {
  return bytes.toString().split(/\r?\n/).filter(Boolean).map(line => JSON.parse(line))
}

if (require.main === module) {
  const [dir, sha256, trial, probes] = process.argv.slice(2)
  assert.ok(dir && sha256, '需要本地结果目录及试验前登记的清单 SHA-256')
  const file = name => fs.readFileSync(path.join(dir, name))
  const read = name => JSON.parse(file(name + '.json'))
  const raw = file('reference.json')
  assert.equal(createHash('sha256').update(raw).digest('hex'), sha256.toLowerCase(), '清单已变化')
  const plan = JSON.parse(raw)
  const events = readEvents(file('network.jsonl'))
  assert.ok(events.every(e => ['text', 'vision'].includes(e.service)))
  const network = {}
  for (const service of ['text', 'vision']) network[service] = networkCounts(events, service, plan.caps[service])
  const verified = verifiedReader(plan, events, read, file)
  const baseline = read('baseline')
  const result = { text: scoreText(plan.rows, baseline, verified), vision: scoreImages(plan, verified), network }
  if (trial) {
    assert.match(probes ?? '', /^\d+$/, '请登记额外的连通性请求次数')
    const input = name => fs.readFileSync(path.join(trial, name))
    result.trial = textTrial(plan, baseline, readEvents(input('network.jsonl')),
      name => JSON.parse(input(name + '.json')), network.text.attempts + Number(probes))
  }
  console.log(JSON.stringify(result, null, 2))
}

module.exports = { compareBox, scoreImages, scoreText, networkCounts, verifiedReader, textTrial }
