import { PERMISSIONS, ROLES } from '@/utils/constants'

/**
 * 导航高亮匹配方式：
 * - exact：路径完全相等
 * - prefix：路径前缀匹配（可用 activeExcludes 排除特定子路径）
 */
export type NavActiveMatch = 'exact' | 'prefix'

/**
 * 导航项。visibility 由 permission / role 决定（均不设置则始终可见）。
 */
export interface NavItem {
  key: string
  label: string
  path: string
  /** 需要具备的权限（userStore.hasPermission） */
  permission?: string
  /** 需要具备的角色（userStore.hasRole） */
  role?: string
  /** 需要具备的角色之一（userStore.hasAnyRole，优先于 role） */
  roles?: string[]
  /** 高亮匹配方式，默认 exact */
  activeMatch?: NavActiveMatch
  /** prefix 匹配时需要排除的子路径（精确匹配） */
  activeExcludes?: string[]
  /** 角标数据源（目前仅支持 'leadPending'：意向客户待跟进数） */
  badgeKey?: 'leadPending'
}

/**
 * 导航分组。单项分组在顶栏渲染为直接按钮，多项分组渲染为下拉菜单（0.4 启用）。
 */
export interface NavGroup {
  key: string
  label: string
  items: NavItem[]
}

/**
 * 顶栏导航配置。
 * 单项分组渲染为直接按钮，多项分组渲染为下拉菜单。
 */
export const navGroups: NavGroup[] = [
  {
    key: 'home',
    label: '首页',
    items: [{ key: 'home', label: '首页', path: '/' }]
  },
  {
    key: 'projects',
    label: '项目',
    items: [
      {
        key: 'project-list',
        label: '设计项目',
        path: '/projects',
        permission: PERMISSIONS.PROJECT_READ
      }
    ]
  },
  {
    key: 'orders',
    label: '订单',
    items: [
      {
        key: 'order-list',
        label: '设计订单',
        path: '/orders',
        permission: PERMISSIONS.ORDER_READ,
        activeMatch: 'prefix',
        activeExcludes: ['/orders/statistics']
      },
      {
        key: 'order-statistics',
        label: '订单统计',
        path: '/orders/statistics',
        permission: PERMISSIONS.ORDER_READ
      }
    ]
  },
  {
    key: 'statistics',
    label: '统计',
    items: [
      {
        key: 'statistics',
        label: '运营统计',
        path: '/statistics',
        permission: PERMISSIONS.SCHEME_READ
      }
    ]
  },
  {
    key: 'entry',
    label: '录入中心',
    items: [
      {
        key: 'entry',
        label: '新品录入',
        path: '/entry',
        permission: PERMISSIONS.PRODUCT_CREATE,
        roles: [ROLES.ADMIN, ROLES.EDITOR]
      },
      {
        key: 'manual-entry',
        label: '手工录入',
        path: '/products/manual-entry',
        permission: PERMISSIONS.PRODUCT_CREATE,
        roles: [ROLES.ADMIN, ROLES.EDITOR]
      },
      {
        key: 'single-entry',
        label: '单品录入与草稿',
        path: '/products/single-entry',
        permission: PERMISSIONS.PRODUCT_CREATE,
        roles: [ROLES.ADMIN, ROLES.EDITOR, ROLES.FACTORY_ADMIN]
      },
      {
        key: 'factory-entry',
        label: '工厂录入',
        path: '/factory-entry',
        role: ROLES.FACTORY_ADMIN
      },
      {
        key: 'office-product-review',
        label: '商品审核',
        path: '/products/office-reviews',
        permission: PERMISSIONS.PRODUCT_CREATE,
        roles: [ROLES.ADMIN, ROLES.EDITOR]
      },
      {
        key: 'pdf-entry',
        label: '画册录入与草稿',
        path: '/products/pdf-entry',
        permission: PERMISSIONS.PRODUCT_IMPORT,
        roles: [ROLES.ADMIN, ROLES.EDITOR]
      },
      {
        key: 'document-import',
        label: 'PDF 导入',
        path: '/products/document-import',
        permission: PERMISSIONS.PRODUCT_IMPORT,
        roles: [ROLES.ADMIN, ROLES.EDITOR]
      },
      {
        key: 'excel-ai-import',
        label: 'Excel 批量导入',
        path: '/products/excel-ai-import',
        permission: PERMISSIONS.PRODUCT_IMPORT
      }
    ]
  },
  {
    key: 'products',
    label: '产品库',
    items: [
      {
        key: 'products',
        label: '商品列表',
        path: '/products',
        permission: PERMISSIONS.PRODUCT_READ,
        activeMatch: 'prefix',
        activeExcludes: ['/products/pdf-entry', '/products/document-import', '/products/excel-ai-import', '/products/manual-entry', '/products/single-entry', '/products/classification', '/products/office-reviews']
      },
      {
        key: 'classification',
        label: '归类工作台',
        path: '/products/classification',
        permission: PERMISSIONS.PRODUCT_UPDATE
      },
      {
        key: 'favorites',
        label: '我的收藏',
        path: '/favorites',
        permission: PERMISSIONS.PRODUCT_READ
      },
      {
        key: 'collections',
        label: '产品集管理',
        path: '/collections',
        permission: PERMISSIONS.COLLECTION_READ
      }
    ]
  },
  {
    key: 'schemes',
    label: '搭配方案',
    items: [
      {
        key: 'schemes',
        label: '方案列表',
        path: '/schemes',
        permission: PERMISSIONS.SCHEME_READ,
        activeMatch: 'prefix'
      },
      {
        key: 'templates',
        label: '模板库',
        path: '/templates',
        permission: PERMISSIONS.SCHEME_READ
      },
      {
        key: 'room-scheme',
        label: 'AI 搭配方案',
        path: '/matching/room-scheme',
        permission: PERMISSIONS.PRODUCT_READ,
        activeMatch: 'prefix'
      },
      {
        key: 'marketing-agent',
        label: '智能选品',
        path: '/marketing/agent',
        permission: PERMISSIONS.AGENT_USE
      },
      {
        // 户型图搭配：登录即可上传识别（与后端 analyze 接口 product:read 一致），不设权限门槛
        key: 'floor-plan',
        label: '户型图搭配',
        path: '/floor-plan'
      },
      {
        // 分析记录：与向导同权限门槛（登录即可）
        key: 'floor-plan-history',
        label: '分析记录',
        path: '/floor-plan/history'
      },
      {
        key: 'scheme-candidates',
        label: 'AI 候选清单',
        path: '/scheme-candidates',
        permission: PERMISSIONS.SCHEME_CANDIDATE_READ
      }
    ]
  },
  {
    key: 'quotes',
    label: '报价',
    items: [
      {
        key: 'quotes-build',
        label: '报价单生成器',
        path: '/quotes/build',
        permission: PERMISSIONS.QUOTE_GENERATE
      }
    ]
  },
  {
    key: 'factories',
    label: '工厂',
    items: [
      {
        key: 'factories',
        label: '工厂管理',
        path: '/factories',
        permission: PERMISSIONS.FACTORY_READ
      }
    ]
  },
  {
    key: 'website',
    label: '客户运营',
    items: [
      {
        key: 'leads',
        label: '意向客户',
        path: '/leads',
        roles: [ROLES.ADMIN, ROLES.EDITOR],
        badgeKey: 'leadPending'
      }
    ]
  },
  {
    key: 'admin',
    label: '管理',
    items: [
      {
        key: 'admin-users',
        label: '用户管理',
        path: '/admin/users',
        role: ROLES.ADMIN
      },
      {
        key: 'admin-template-tags',
        label: '模板标签',
        path: '/admin/template-tags',
        roles: [ROLES.ADMIN, ROLES.EDITOR]
      },
      {
        key: 'admin-platform',
        label: '官网内容',
        path: '/admin/platform',
        roles: [ROLES.ADMIN, ROLES.EDITOR]
      },
      {
        // 字典浏览对所有登录用户开放（与后端一致），不设角色限制
        key: 'admin-dicts',
        label: '字典管理',
        path: '/dicts'
      }
    ]
  }
]
