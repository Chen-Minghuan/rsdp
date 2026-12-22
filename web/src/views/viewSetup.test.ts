import { createSSRApp, h, type Component } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { createPinia } from 'pinia'
import { NConfigProvider, NDialogProvider, NMessageProvider } from 'naive-ui'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import axios from 'axios'

const pages = {
  ProductDocumentImportView: () => import('./ProductDocumentImportView.vue'),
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
async function renderPage(view: Component) {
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
  app.use(createPinia())
  // Naive UI 的浮层在服务端将样式写入上下文，避免依赖浏览器的 document.head。
  app.provide('@css-render/vue3-ssr', { styles: [], ids: new Set<string>() })
  const warnings: string[] = []
  app.config.warnHandler = message => warnings.push(message)
  const html = await renderToString(app)
  expect(warnings).toEqual([])
  expect(html).toContain('<')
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
    it(name, async () => renderPage((await load()).default))
  }
})
