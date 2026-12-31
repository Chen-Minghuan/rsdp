import { createSSRApp, h, type Component } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { createPinia } from 'pinia'
import { NConfigProvider, NDialogProvider, NMessageProvider } from 'naive-ui'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import axios from 'axios'
import { useUserStore } from '@/stores/user'

const pages = {
  OrderListView: () => import('./OrderListView.vue'),
  ProductAiCenter: () => import('./ProductAiCenter.vue'),
  HomeView: () => import('./HomeView.vue'),
  PdfEntryView: () => import('./PdfEntryView.vue'),
  ProductClassificationView: () => import('./ProductClassificationView.vue'),
  FloorPlanEntryView: () => import('./FloorPlanEntryView.vue'),
  ProductDetailView: () => import('./ProductDetailView.vue'),
  ProductListView: () => import('./ProductListView.vue'),
  ProductExcelAiImportView: () => import('./ProductExcelAiImportView.vue'),
  DictManagementView: () => import('./DictManagementView.vue'),
  FactoryDetailView: () => import('./FactoryDetailView.vue'),
  SchemeDetailView: () => import('./SchemeDetailView.vue'),
  QuoteBuilderView: () => import('./QuoteBuilderView.vue')
}

// 只执行 setup 和首次渲染，覆盖跨组件的状态依赖、事件和模板绑定。
async function renderPage(view: Component, permissions?: string[]) {
  const app = createSSRApp({
    render: () => h(NConfigProvider, null, {
      default: () => h(NMessageProvider, null, {
        default: () => h(NDialogProvider, null, { default: () => h(RouterView) })
      })
    })
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:rspuId/:schemeId/:factoryCode', component: view }]
  })
  await router.push('/RSPU-TEST/SCHEME-TEST/F001')
  app.use(router)
  const pinia = createPinia()
  app.use(pinia)
  if (permissions) {
    useUserStore(pinia).setUserInfo({ userId: '1', username: 'editor', nickname: '编辑', roles: ['EDITOR'], permissions })
  }
  // Naive UI 的浮层在服务端将样式写入上下文，避免依赖浏览器的 document.head。
  app.provide('@css-render/vue3-ssr', { styles: [], ids: new Set<string>() })
  const warnings: string[] = []
  app.config.warnHandler = message => warnings.push(message)
  const html = await renderToString(app)
  expect(warnings).toEqual([])
  expect(html).toContain('<')
  return html
}

describe('管理端页面初始化', () => {
  const adapter = axios.defaults.adapter
  beforeEach(() => {
    axios.defaults.adapter = async () => { throw new Error('页面初始化测试禁止发出真实请求') }
    const storage = { getItem: () => null, setItem: vi.fn(), removeItem: vi.fn() }
    vi.stubGlobal('localStorage', storage)
    vi.stubGlobal('sessionStorage', storage)
  })
  afterEach(() => {
    axios.defaults.adapter = adapter
    vi.unstubAllGlobals()
  })

  for (const [name, load] of Object.entries(pages)) {
    const skip = process.env.RSDP_SKIP_SLOW_VIEW_TESTS === '1'
      && (name === 'ProductExcelAiImportView' || name === 'FloorPlanEntryView')
    it.skipIf(skip)(name, async () => renderPage((await load()).default))
  }

  it('画册只提供草稿上传，缺少创建或读取权限时不展示上传控件', async () => {
    const view = (await pages.PdfEntryView()).default
    const html = await renderPage(view, ['product:import', 'product:create', 'product:read'])
    expect(html).toContain('200 MB、100 页')
    expect(html).toContain('我的画册')
    expect(html).not.toContain('开始导入')
    expect(html).not.toContain('旧版 PDF 导入进度')
    for (const other of ['product:create', 'product:read']) {
      const limited = await renderPage(view, ['product:import', other])
      expect(limited).toContain('画册录入需要商品创建和读取权限')
      expect(limited).not.toContain('type="file"')
    }
  })
})
