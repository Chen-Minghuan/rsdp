const { test } = require('node:test');
const assert = require('node:assert/strict');
const { lineCount, review } = require('./check_source_size');

test('不同换行符和末尾换行不改变物理行数', () => {
  assert.equal(lineCount(''), 0);
  assert.equal(lineCount('\n'), 1);
  assert.equal(lineCount('甲\n\n乙'), 3);
  assert.equal(lineCount('甲\r\n\r\n乙\r\n'), 3);
});

test('不读取测试、声明文件和构建产物', () => {
  const files = ['server/src/test/java/A.java', 'web/src/a.test.ts', 'website/a.spec.ts',
    'web/src/env.d.ts', 'web/dist/bundle.ts', 'rsdp-cad-parser/tests/Test.cs'];
  assert.deepEqual(review(files, () => assert.fail('不应读取该文件')), []);
});

test('只报告超出对应建议值的生产文件，按行数降序排列', () => {
  const sizes = {
    'server/src/main/java/A.java': 800,
    'web/src/a.ts': 601,
    'website/pages/index.vue': 900,
    'rsdp-cad-parser/Parser/A.cs': 801
  };
  assert.deepEqual(review(Object.keys(sizes), file => 'x\n'.repeat(sizes[file])), [
    { file: 'website/pages/index.vue', lines: 900, limit: 800 },
    { file: 'rsdp-cad-parser/Parser/A.cs', lines: 801, limit: 800 },
    { file: 'web/src/a.ts', lines: 601, limit: 600 }
  ]);
});
