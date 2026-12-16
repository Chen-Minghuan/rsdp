const {test} = require('node:test')
const assert = require('node:assert/strict')
const {score, samples} = require('./score_product_vision_blind')

const ref = {hash:'a', index:1, code:'x', category:'OF', type:'TASK_CHAIR',
  expected:{A:['x'],B:['a','b'],C:['c'],D:['d'],E:['fabric:WB'],F:['f']}}
const result = {classification:{categoryCode:'OF', productType:'TASK_CHAIR'},
  tags:{...ref.expected, B:['b','a','a'], E:['material:MESH'], F:['f','g']}}

test('按集合比较，跨来源同名不计分，额外预测降低精确率', () => {
  const metrics = score([ref],new Map([['a',{result}]]))
  assert.equal(metrics.types,1)
  assert.equal(metrics.acdExact,1)
  assert.equal(metrics.dims.B.exact,1)
  assert.deepEqual(metrics.dims.E,{exact:0,tp:0,fp:1,fn:1})
  assert.deepEqual(metrics.all,{exact:0,tp:6,fp:2,fn:1})
})
test('失败或拒答保留分母，不用主档类别兜底', () => {
  const metrics = score([ref],new Map())
  assert.equal(metrics.complete,0)
  assert.equal(metrics.categories,0)
  assert.equal(metrics.types,0)
  assert.equal(metrics.all.fn,7)
})
test('高置信错分仍计入分歧，支撑错标不能算 A/C/D 全部一致', () => {
  const prediction = {classification:{categoryCode:'OF',productType:'GUEST_CHAIR',confidence:'HIGH'},
    tags:{...ref.expected,D:['other']}}
  const metrics = score([ref],new Map([['a',{result:prediction}]]))
  assert.equal(metrics.highMismatch,1)
  assert.equal(metrics.acdExact,0)
  assert.equal(metrics.types,0)
})
test('跨轮核对图片和参照，拒绝错配', () => {
  const round = row => new Map([[row.hash,row]])
  assert.throws(() => samples([round(ref),round({...ref,type:'GUEST_CHAIR'})]))
  assert.throws(() => samples([round(ref),round({...ref,hash:'b'})]))
  assert.equal(samples([round(ref),round(ref)]).length,1)
})
