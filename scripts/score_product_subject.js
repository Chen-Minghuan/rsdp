// 本机配对盲测。主档只作为对照，有多值的维度按集合比较。
const fs = require('node:fs')
const assert = require('node:assert/strict')

function score(rows) {
  const out = { images: rows.length, category: 0, type: 0, empty: 0, failed: 0 }
  for (const level of ['clear', 'inferred', 'unknown']) {
    out[level] = { filled: 0, unequal: 0, extra: 0, labels: 0 }
  }
  for (const {expected, result, category, type} of rows) {
    if (!result) out.failed++
    if (result?.classification.categoryCode === category) {
      out.category++
      if (result.classification.productType === type) out.type++
    }
    for (const dim of 'ABCDEF') {
      const tags = new Set(result?.tags[dim] ?? [])
      if (!tags.size) {
        out.empty++
        continue
      }
      const target = new Set(expected[dim])
      const level = out[result.certainty[dim] ?? 'unknown']
      const extra = [...tags].filter(t => !target.has(t)).length
      level.filled++
      level.labels += tags.size
      level.extra += extra
      if (extra || target.size !== tags.size) level.unequal++
    }
  }
  return out
}

function paired(rows, previous) {
  const full = new Map()
  const cropped = new Map()
  for (const row of rows) {
    assert.ok(row.hash && ['whole','subject'].includes(row.mode))
    const map = row.mode === 'whole' ? full : cropped
    assert.ok(!map.has(row.hash), '重复输入')
    map.set(row.hash, row)
  }
  const controls = [...cropped.values()].map(row => {
    const ref = full.get(row.hash)
    for (const key of ['code','category','type','model','expected']) {
      assert.deepEqual(row[key], ref?.[key], '配对参照发生变化')
    }
    return ref
  })
  return {
    whole: score([...full.values()]),
    holdout: score([...full.values()].filter(row => !previous.has(row.hash))),
    controls: score(controls),
    subjects: score([...cropped.values()])
  }
}

if (require.main === module) {
  const read = name => fs.readFileSync(name, 'utf8').trim().split(/\r?\n/).map(line => JSON.parse(line))
  const [file, ...baseline] = process.argv.slice(2)
  assert.ok(baseline.length, '指定配对结果和既往盲测缓存')
  console.log(JSON.stringify(paired(read(file), new Set(baseline.flatMap(read).map(x => x.hash))), null, 2))
}
module.exports = { paired }
