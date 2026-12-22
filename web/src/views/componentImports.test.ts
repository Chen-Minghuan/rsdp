import { existsSync, readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { parse, compileScript, compileTemplate } from 'vue/compiler-sfc'
import { expect, it } from 'vitest'

// 只挂载首页无法覆盖弹窗、权限分支或分页后才出现的标签。编译所有模板检查全局组件回退。
it('Naive UI 标签由当前组件显式导入', () => {
  const missing: string[] = []
  const sources = readdirSync('src', { recursive: true, encoding: 'utf8' })
    .filter((file): file is string => typeof file === 'string' && file.endsWith('.vue'))
  expect(sources.length).toBeGreaterThan(0)
  for (const file of sources) {
    const filename = join('src', file)
    const { descriptor } = parse(readFileSync(filename, 'utf8'), { filename })
    if (!descriptor.template || !descriptor.scriptSetup) continue
    const script = compileScript(descriptor, {
      id: filename,
      fs: { fileExists: existsSync, readFile: path => readFileSync(path, 'utf8') }
    })
    const result = compileTemplate({
      source: descriptor.template.content,
      filename,
      id: filename,
      compilerOptions: { bindingMetadata: script.bindings }
    })
    expect(result.errors, filename).toEqual([])
    for (const match of result.code.matchAll(/resolveComponent\(["'](n-[^"']+|N[A-Z]\w*)["']/g)) {
      missing.push(`${filename} 缺少 ${match[1]}`)
    }
  }
  expect(missing).toEqual([])
}, 30000)
