// 提醒评审关注大文件。只读工作区源码，不因历史文件超出建议值而中断构建。
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');

function reviewLimit(file) {
  if (file.startsWith('server/src/main/java/') && file.endsWith('.java')) return 800;
  if (file.startsWith('rsdp-cad-parser/') && file.endsWith('.cs') && !file.includes('/tests/')) return 800;
  if (!file.startsWith('web/src/') && !file.startsWith('website/')) return null;
  if (/\.(test|spec|d)\.ts$/.test(file)) return null;
  if (file.endsWith('.vue')) return 800;
  if (file.endsWith('.ts')) return 600;
  return null;
}

function lineCount(source) {
  if (!source) return 0;
  const breaks = source.match(/\r\n|[\r\n]/g)?.length ?? 0;
  return /[\r\n]$/.test(source) ? breaks : breaks + 1;
}

function review(files, read) {
  const large = [];
  for (const file of files) {
    const limit = reviewLimit(file);
    if (limit === null) continue;
    const lines = lineCount(read(file));
    if (lines > limit) large.push({ file, lines, limit });
  }
  return large.sort((a, b) => b.lines - a.lines || a.file.localeCompare(b.file));
}

if (require.main === module) {
  const cwd = path.resolve(__dirname, '..');
  const files = execFileSync('git', [
    'ls-files', '-z', '--cached', '--others', '--exclude-standard', '--',
    'server/src/main/java', 'web/src', 'website', 'rsdp-cad-parser'
  ], { cwd, encoding: 'utf8' }).split('\0').filter(file => file && fs.existsSync(path.join(cwd, file)));
  const large = review(files, file => fs.readFileSync(path.join(cwd, file), 'utf8'));
  console.log(`共 ${large.length} 个文件超过建议行数，含注释和空行。请结合职责与改动频率评审。`);
  console.log('  行数  建议值  文件');
  for (const { file, lines, limit } of large) {
    console.log(`${String(lines).padStart(6)}  ${String(limit).padStart(6)}  ${file}`);
  }
}

module.exports = { lineCount, review };
