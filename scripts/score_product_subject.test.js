const test = require('node:test')
const assert = require('node:assert/strict')
const {paired} = require('./score_product_subject')

const row = {hash:'x', category:'SF', type:'X', mode:'whole', expected:{A:['x','y'], F:['f']},
  result:{classification:{categoryCode:'SF',productType:'X'},tags:{A:['y','x'], F:['g']},
    certainty:{A:'clear', F:'inferred'}}}

test('多值无序，分开计多填与维度缺失，旧指纹不进入留出集', () => {
  const stats = paired([row, {...row,mode:'subject', result:null}], new Set(['x']))
  assert.equal(stats.holdout.images,0)
  assert.equal(stats.controls.clear.unequal,0)
  assert.equal(stats.controls.inferred.extra,1)
  assert.equal(stats.controls.empty,4)
  assert.equal(stats.subjects.failed,1)
  assert.equal(stats.subjects.empty,6)
})
test('重复输入、缺少对照及主档变化中止计分', () => {
  assert.throws(() => paired([row,row], new Set()))
  assert.throws(() => paired([{...row,mode:'subject'}], new Set()))
  assert.throws(() => paired([row,{...row,mode:'subject',type:'Y'}], new Set()))
})
