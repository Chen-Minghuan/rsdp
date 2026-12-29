import { describe, expect, it, vi } from 'vitest'
import { routes } from './routes'
import { createMemoryHistory, createRouter } from 'vue-router'
import { navGroups } from '@/config/navigation'

// 画册编辑器的实际渲染由 viewSetup.test.ts 验证，这里只执行路由跳转。
vi.mock('@/views/PdfEntryView.vue', () => ({ default: {} }))

/**
 * 路由与导航配置测试（阶段 3：意向客户页）。
 *
 * 用内存路由验证匹配与旧链接跳转，不加载应用的登录守卫。
 */
describe('router', () => {
  it('商品详情仅匹配款式主键，未注册的录入地址落到 404', () => {
    const router = createRouter({ history: createMemoryHistory(), routes })
    expect(router.resolve('/products/single-entry').name).toBe('SingleEntry')
    expect(router.resolve('/products/unknown-entry').name).toBe('CatchAll')
    expect(router.resolve('/products/RSPU-ABCD-0123').name).toBe('ProductDetail')
    expect(router.resolve('/products/DEMO-RSPU-MC').name).toBe('ProductDetail')
  })

  it('旧 PDF 书签跳到画册录入，保留草稿参数和原有访问限制', async () => {
    const router = createRouter({ history: createMemoryHistory(), routes })
    const task = 'pdf-12345678-1234-1234-1234-123456789abc'
    await router.push('/products/document-import?task=' + task)
    expect(router.currentRoute.value).toMatchObject({
      name: 'PdfEntry',
      path: '/products/pdf-entry',
      query: { task },
      meta: { requiresAuth: true, roles: ['ADMIN', 'EDITOR'], permissions: ['product:import'] }
    })
  })

  it('should register /leads route for ADMIN and EDITOR roles', () => {
    const route = routes.find(r => r.path === '/leads')

    expect(route).toBeDefined()
    expect(route?.name).toBe('LeadList')
    expect(route?.meta?.requiresAuth).toBe(true)
    expect(route?.meta?.roles).toEqual(['ADMIN', 'EDITOR'])
  })

  it('should keep existing key routes intact', () => {
    const paths = routes.map(r => r.path)

    expect(paths).toContain('/')
    expect(paths).toContain('/products')
    expect(paths).toContain('/orders')
    expect(paths).toContain('/schemes')
    expect(paths).toContain('/admin/platform')
  })

  it('should require auth for home so the guard fetches user info before workbench renders', () => {
    const home = routes.find(r => r.path === '/')

    // 工作台区块按角色/权限门控取数，public 会导致首屏用户信息未加载、全部不渲染
    expect(home?.meta?.requiresAuth).toBe(true)
    expect(home?.meta?.public).toBeFalsy()
  })
})

describe('navigation config', () => {
  it('录入中心以单品为首项，保留工厂、审核和批量业务，各项都有路由', () => {
    const items = navGroups.find(g => g.key === 'entry')!.items
    expect(items.map(i => i.key)).toEqual([
      'single-entry', 'factory-entry', 'office-product-review', 'pdf-entry', 'excel-ai-import'
    ])
    expect(items[0].path).toBe(routes.find(r => r.name === 'SingleEntry')?.path)
    expect(items[0].permission).toBe('product:create')
    expect(items[0].roles).toEqual(['ADMIN', 'EDITOR', 'FACTORY_ADMIN'])
    expect(items.find(i => i.key === 'pdf-entry')).toMatchObject({
      label: '画册录入与草稿',
      path: '/products/pdf-entry',
      permission: 'product:import',
      roles: ['ADMIN', 'EDITOR']
    })
    for (const item of items) expect(routes.some(r => r.path === item.path)).toBe(true)
  })

  it('should place 意向客户 under 客户运营 group with pending badge', () => {
    const group = navGroups.find(g => g.key === 'website')

    expect(group).toBeDefined()
    expect(group?.label).toBe('客户运营')
    const item = group?.items.find(i => i.path === '/leads')
    expect(item).toBeDefined()
    expect(item?.label).toBe('意向客户')
    expect(item?.roles).toEqual(['ADMIN', 'EDITOR'])
    expect(item?.badgeKey).toBe('leadPending')
  })
})
