// node scripts/score_product_vision_blind.js server/target/blind-base.jsonl server/target/blind-rev.jsonl
// 仅本机读缓存。所有比率均为和主档的一致性，不等价于精确人工金标准确率。
const fs = require('node:fs')
const assert = require('node:assert/strict')
const axes = [...'ABCDEF']

function readRound(file) {
  const map = new Map()
  for (const line of fs.readFileSync(file, 'utf8').split(/\r?\n/).filter(Boolean)) {
    const row = JSON.parse(line)
    assert.ok(row.hash && !map.has(row.hash), '缺少或重复的图片指纹')
    map.set(row.hash, row)
  }
  return map
}

function samples(rounds) {
  const refs = new Map()
  for (const round of rounds) {
    for (const {hash, index, model, code, category, type, expected} of round.values()) {
      const ref = {hash, index, model, code, category, type, expected}
      if (refs.has(hash)) assert.deepEqual(refs.get(hash), ref, '同一图片的样本或参照标签发生变化')
      refs.set(hash, ref)
    }
  }
  const rows = [...refs.values()].sort((a,b) => a.index - b.index)
  assert.equal(new Set(rows.map(row => row.index)).size, rows.length, '轮次间样本图片已改变')
  return rows
}

function score(refs, round) {
  const all = {exact:0, tp:0, fp:0, fn:0}
  const dims = Object.fromEntries(axes.map(k => [k,{...all}]))
  let categories = 0, types = 0, complete = 0, fullMatch = 0
  let high = 0, highMismatch = 0, acdExact = 0
  for (const ref of refs) {
    const result = round.get(ref.hash)?.result
    if (result) complete++
    const c = result?.classification
    const categoryOK = c?.categoryCode === ref.category
    if (categoryOK) categories++
    const typeOK = categoryOK && c.productType === ref.type
    if (typeOK) types++
    if (c?.confidence === 'HIGH') {
      high++
      if (!typeOK) highMismatch++
    }
    let exact = true, acd = true
    for (const axis of axes) {
      assert.ok(Array.isArray(ref.expected[axis]), '参照标签必须是数组')
      assert.ok(Array.isArray(result?.tags?.[axis] ?? []), '候选标签必须是数组')
      const truth = new Set(ref.expected[axis])
      const predicted = new Set(result?.tags?.[axis] ?? [])
      const tp = [...truth].filter(value => predicted.has(value)).length
      const fp = predicted.size - tp, fn = truth.size - tp
      if (result && !fp && !fn) dims[axis].exact++
      else {
        exact = false
        if ('ACD'.includes(axis)) acd = false
      }
      for (const counter of [dims[axis],all]) {
        counter.tp += tp
        counter.fp += fp
        counter.fn += fn
      }
    }
    if (exact && result) fullMatch++
    if (acd) acdExact++
  }
  all.exact = fullMatch
  return {n:refs.length,complete,categories,types,high,highMismatch,acdExact,dims,all}
}

function report(name, refs, round) {
  const {n,complete,categories,types,high,highMismatch,acdExact,dims,all} = score(refs,round)
  console.log(name, {n,complete,categories,types,high,highMismatch,acdExact})
  const pct = (a,b) => b ? (a*100/b).toFixed(1)+'%' : '-'
  console.log('维度  全集一致  命中  多出  漏掉  精确率  召回率  F1')
  for (const [key,{exact,tp,fp,fn}] of Object.entries({...dims,all})) {
    console.log(key,exact,tp,fp,fn,pct(tp,tp+fp),pct(tp,tp+fn),pct(2*tp,2*tp+fp+fn))
  }
}

if (require.main === module) {
  const files = process.argv.slice(2)
  const rounds = files.map(readRound)
  const rows = samples(rounds)
  assert.deepEqual(rows.map(row => row.index), Array.from({length:48}, (_,i) => i+1),
    '需要全部 48 个样本的参照，不能跳过失败样本')
  for (const [i,round] of rounds.entries()) {
    report(files[i], rows, round)
    report('首轮留出组（17–48）', rows.slice(16), round)
  }
}
module.exports = {score, samples}
