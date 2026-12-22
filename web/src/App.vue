<script setup lang="ts">
import { NConfigProvider, zhCN, dateZhCN, NLayout, NLayoutHeader, NButton, NSpace, NDialogProvider, NDropdown, NMessageProvider, NNotificationProvider, NTag, NModal, NSpin, NBadge, type GlobalThemeOverrides, type DropdownOption } from 'naive-ui'
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter, isNavigationFailure } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { ROLES } from '@/utils/constants'
import { navGroups, type NavGroup, type NavItem } from '@/config/navigation'
import { getPublicContent } from '@/api/platform'
import { getLeadSourceStats } from '@/api/lead'
import { sanitizeHtml } from '@/utils/htmlSanitizer'
import SelectionBasket from '@/components/SelectionBasket.vue'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()

/**
 * Naive UI 全局主题覆盖（style-b「现代极简工作台」），色值与 styles/tokens.css 保持一致。
 */
const themeOverrides: GlobalThemeOverrides = {
  common: {
    primaryColor: '#1A1A1A',
    primaryColorHover: '#333333',
    primaryColorPressed: '#000000',
    primaryColorSuppl: '#F0F0F0',
    successColor: '#5B7163',
    warningColor: '#C2622B',
    errorColor: '#A1402F',
    borderRadius: '6px',
    fontFamily:
      '"Helvetica Neue", Helvetica, "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", Arial, sans-serif',
    fontFamilyMono: '"JetBrains Mono", "Consolas", "Courier New", monospace'
  },
  Card: {
    borderRadius: '6px'
  },
  Button: {
    borderRadiusMedium: '6px'
  }
}

function navigate(path: string) {
  router.push(path).catch((failure) => {
    // 重复点击同一路由产生的 NavigationFailure 直接忽略
    if (isNavigationFailure(failure)) return
    console.error('[navigate] 路由跳转失败', failure)
  })
}

onMounted(async () => {
  // 公开路由（登录页、分享页、邀请页、首页等）不主动拉取登录信息，
  // 避免无 token 时 /auth/me 返回 403 触发全局登录跳转，导致公开页面无法访问。
  if (!userStore.userInfo && !route.meta.public) {
    try {
      await userStore.fetchUserInfo()
    } catch {
      userStore.clearUserInfo()
    }
  }
  await loadLeadPendingCount()
})

const isFactoryAdmin = computed(() => userStore.hasRole(ROLES.FACTORY_ADMIN))

/** 全局选品篮：仅登录后的管理端页面可见（公开页/无头页不显示）。 */
const showSelectionBasket = computed(
  () => userStore.isLoggedIn && !route.meta.public && !route.meta.hideHeader
)

/** 意向客户待跟进数（导航「意向客户」角标，仅平台运营角色拉取）。 */
const leadPendingCount = ref(0)

async function loadLeadPendingCount() {
  if (!userStore.hasAnyRole([ROLES.ADMIN, ROLES.EDITOR])) return
  try {
    const stats = await getLeadSourceStats()
    leadPendingCount.value = stats.pending
  } catch {
    // 角标失败不影响导航
  }
}

/** 导航项角标数（0 表示不显示）。 */
function navBadgeCount(item: NavItem): number {
  if (item.badgeKey === 'leadPending') return leadPendingCount.value
  return 0
}

/** 导航项可见性：按配置中的权限/角色要求判定。 */
function isItemVisible(item: NavItem): boolean {
  if (item.requiredPermissions?.some(permission => !userStore.hasPermission(permission))) return false
  if (item.permission && !userStore.hasPermission(item.permission)) return false
  if (item.roles && item.roles.length > 0 && !userStore.hasAnyRole(item.roles)) return false
  if (item.role && !userStore.hasRole(item.role)) return false
  return true
}

/** 导航项高亮：exact 精确匹配；prefix 前缀匹配并支持排除子路径。 */
function isItemActive(item: NavItem): boolean {
  if (item.activeMatch === 'prefix') {
    if (!route.path.startsWith(item.path)) return false
    return !(item.activeExcludes ?? []).includes(route.path)
  }
  return route.path === item.path
}

/** 导航分组可见性：组内至少保留一个可见项，空组不渲染。 */
const visibleNavGroups = computed<NavGroup[]>(() =>
  navGroups
    .map((group) => ({ ...group, items: group.items.filter(isItemVisible) }))
    .filter((group) => group.items.length > 0)
)

/** 导航组高亮：组内任意项命中当前路由即高亮。 */
function isGroupActive(group: NavGroup): boolean {
  return group.items.some(isItemActive)
}

/** 下拉菜单选项：以路径作为 key，select 时直接跳转。 */
function groupDropdownOptions(group: NavGroup): DropdownOption[] {
  return group.items.map((item) => ({ label: item.label, key: item.path }))
}

const userDropdownOptions = computed(() => {
  const options: { label: string; key: string; disabled?: boolean }[] = [
    {
      label: isFactoryAdmin.value
        ? `企业归属：${userStore.companyId ? '企业成员' : '未加入企业团队'}`
        : `账号类型：${userStore.accountTypeLabel}`,
      key: 'account-type',
      disabled: true
    },
    { label: `角色：${userStore.roles.map(role => role === ROLES.FACTORY_ADMIN ? '工厂管理员' : role).join(', ') || '-'}`, key: 'role', disabled: true },
    { label: '个人中心', key: 'user-center' }
  ]
  if (isFactoryAdmin.value) {
    options.push({ label: '账号设置', key: 'settings' })
  }
  options.push({ label: '退出登录', key: 'logout' })
  return options
})

async function handleUserAction(key: string) {
  if (key === 'logout') {
    await userStore.logout()
    await router.replace('/login')
  } else if (key === 'settings') {
    await router.push('/settings')
  } else if (key === 'user-center') {
    await router.push('/user/info')
  }
}

// 顶栏「咨询」弹窗（CMS 内容 platform_consulting_service 驱动，免登录公开接口）
const showConsult = ref(false)
const consultLoading = ref(false)
const consultTitle = ref('客服咨询')
const consultContent = ref('')
const safeConsultContent = computed(() => sanitizeHtml(consultContent.value))

async function openConsult() {
  showConsult.value = true
  if (consultContent.value) return
  consultLoading.value = true
  try {
    const content = await getPublicContent('platform_consulting_service')
    consultTitle.value = content.title || '客服咨询'
    consultContent.value = content.content || ''
  } catch {
    consultContent.value = ''
  } finally {
    consultLoading.value = false
  }
}
</script>

<template>
  <n-config-provider :locale="zhCN" :date-locale="dateZhCN" :theme-overrides="themeOverrides">
    <n-layout style="height: 100vh;">
      <n-layout-header v-if="!route.meta.hideHeader" bordered class="app-header">
        <n-space align="center" justify="space-between" style="min-height: 100%; row-gap: 8px;">
          <div class="brand" @click="navigate('/')">
            <span class="brand-name">RSDP</span>
            <span class="brand-divider" />
            <span class="brand-sub">家居全案平台</span>
          </div>
          <n-space align="center">
            <template v-for="group in visibleNavGroups" :key="group.key">
              <n-button
                v-if="group.items.length === 1"
                :type="isItemActive(group.items[0]) ? 'primary' : 'default'"
                @click="navigate(group.items[0].path)"
              >
                {{ group.label }}
                <n-badge
                  v-if="navBadgeCount(group.items[0]) > 0"
                  :value="navBadgeCount(group.items[0])"
                  :max="99"
                  style="margin-left: 6px;"
                />
              </n-button>
              <n-dropdown
                v-else
                trigger="hover"
                :options="groupDropdownOptions(group)"
                @select="navigate"
              >
                <n-button :type="isGroupActive(group) ? 'primary' : 'default'">
                  {{ group.label }} ▾
                </n-button>
              </n-dropdown>
            </template>
            <n-button quaternary @click="openConsult">咨询</n-button>
            <n-dropdown
              v-if="userStore.isLoggedIn"
              :options="userDropdownOptions"
              @select="handleUserAction"
            >
              <n-button quaternary class="user-button">
                {{ userStore.displayName }}
                <n-tag
                  v-if="isFactoryAdmin || userStore.accountType !== 'tourist'"
                  :type="!isFactoryAdmin && userStore.accountType === 'company' ? 'success' : 'info'"
                  size="tiny"
                  :bordered="false"
                  style="margin-left: 6px;"
                >
                  {{ isFactoryAdmin ? '工厂管理员' : userStore.accountTypeLabel }}
                </n-tag>
              </n-button>
            </n-dropdown>
            <n-button v-else quaternary @click="navigate('/login')">
              登录
            </n-button>
          </n-space>
        </n-space>
      </n-layout-header>

      <n-layout content-style="overflow-y: auto;">
        <n-message-provider>
          <n-notification-provider>
            <n-dialog-provider>
              <!-- 切换款式时销毁旧详情的编辑表单和待提交报价，避免把旧输入提交给新商品。 -->
              <router-view :key="route.name === 'ProductDetail' ? route.path : undefined" />
              <SelectionBasket v-if="showSelectionBasket" />
            </n-dialog-provider>
          </n-notification-provider>
        </n-message-provider>
      </n-layout>
    </n-layout>

    <!-- 客服咨询弹窗（CMS 内容驱动） -->
    <n-modal v-model:show="showConsult" preset="card" :title="consultTitle" style="width: 560px;">
      <n-spin :show="consultLoading">
        <!-- 内容仅 ADMIN/EDITOR 可在管理端维护，已做 HTML 消毒 -->
        <div v-if="consultContent" class="consult-content" v-html="safeConsultContent" />
        <p v-else-if="!consultLoading" style="color: var(--rsdp-text-secondary);">暂无咨询内容</p>
      </n-spin>
    </n-modal>
  </n-config-provider>
</template>

<style>
* {
  margin: 0;
  padding: 0;
  box-sizing: border-box;
}

#app {
  width: 100vw;
  height: 100vh;
}
</style>

<style scoped>
/* 高度不锁死：导航项较多或窗口较窄时 NSpace 会换行，
   头部随内容撑高，避免溢出覆盖下方页面内容 */
.app-header {
  min-height: var(--rsdp-header-height);
  height: auto;
  padding: 6px var(--rsdp-page-padding);
  background: var(--rsdp-card-bg);
}

.brand {
  display: flex;
  align-items: baseline;
  gap: 10px;
  cursor: pointer;
  user-select: none;
}

.brand-name {
  font-family: var(--rsdp-font-display);
  font-size: 24px;
  letter-spacing: 1px;
  color: var(--rsdp-primary);
  line-height: 1;
}

.brand-divider {
  width: 1px;
  height: 14px;
  background: var(--rsdp-border);
  align-self: center;
}

.brand-sub {
  font-size: 14px;
  color: var(--rsdp-text);
  letter-spacing: 2px;
}

.user-button {
  font-weight: 600;
  color: var(--rsdp-text);
}

.consult-content {
  font-size: 14px;
  line-height: 1.8;
  max-height: 60vh;
  overflow-y: auto;
}
</style>
