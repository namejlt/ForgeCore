<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { theme as antTheme } from 'ant-design-vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from './components/AppIcon.vue'
import { useAuthStore } from './stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const showShell = computed(() => route.path !== '/login')
const theme = ref(localStorage.getItem('forgecore.theme') ?? 'light')
const sidebarCollapsed = ref(localStorage.getItem('forgecore.sidebarCollapsed') === '1')

const nav = [
  { path: '/dashboard', label: '对话工作台', icon: 'chat', group: '工作台' },
  { path: '/projects', label: '项目与本地 Git', icon: 'folder', group: '工作台' },
  { path: '/requirements', label: '需求与任务', icon: 'requirement', group: '工作台' },
  { path: '/artifacts', label: '产物中心', icon: 'artifact', group: '工作台' },
  { path: '/workflows', label: '流程编排', icon: 'workflow', group: '流程与运行' },
  { path: '/runs', label: '运行记录', icon: 'run', group: '流程与运行' },
  { path: '/approvals', label: '待我确认', icon: 'approval', group: '流程与运行' },
  { path: '/agents', label: 'Agent 与 CLI', icon: 'agent', group: 'Agent 能力' },
  { path: '/quality', label: '质量门禁', icon: 'quality', group: '治理与交付' },
  { path: '/reviews', label: '代码评审', icon: 'review', group: '治理与交付' },
  { path: '/delivery', label: '交付发布', icon: 'delivery', group: '治理与交付' },
  { path: '/knowledge', label: '知识库', icon: 'knowledge', group: '治理与交付' },
  { path: '/audit', label: '审计与统计', icon: 'audit', group: '治理与交付' },
]
const groups = computed(() => {
  const map = new Map<string, typeof nav>()
  nav.forEach((item) => {
    const list = map.get(item.group) ?? []
    list.push(item)
    map.set(item.group, list)
  })
  return Array.from(map.entries()).map(([name, items]) => ({ name, items }))
})
const railNav = [
  { path: '/dashboard', icon: 'home', label: '工作台' },
  { path: '/workflows', icon: 'workflow', label: '流程编排' },
  { path: '/runs', icon: 'run', label: '运行记录' },
  { path: '/approvals', icon: 'approval', label: '待我确认' },
  { path: '/projects', icon: 'folder', label: '项目与仓库' },
]
const pageTitle = computed(() => String(route.meta.title ?? nav.find((item) => item.path === route.path)?.label ?? 'ForgeCore'))
const fullBleed = computed(() => route.meta.fullBleed === true)
const themeConfig = computed(() => ({
  algorithm: theme.value === 'dark' ? antTheme.darkAlgorithm : antTheme.defaultAlgorithm,
  token: {
    colorPrimary: '#5b6cff',
    colorInfo: '#5b6cff',
    colorSuccess: '#16a37f',
    colorWarning: '#d97706',
    colorError: '#e5484d',
    borderRadius: 9,
    fontFamily: 'Inter, "PingFang SC", "Microsoft YaHei", ui-sans-serif, sans-serif',
  },
}))

watch(theme, (value) => {
  document.documentElement.dataset.theme = value
  localStorage.setItem('forgecore.theme', value)
}, { immediate: true })
watch(sidebarCollapsed, (value) => localStorage.setItem('forgecore.sidebarCollapsed', value ? '1' : '0'))
function toggleTheme() { theme.value = theme.value === 'dark' ? 'light' : 'dark' }
function toggleSidebar() { sidebarCollapsed.value = !sidebarCollapsed.value }
function isActive(path: string) { return route.path === path || (path === '/dashboard' && route.path === '/workbench') }
async function logout() { await auth.logout(); await router.push('/login') }
const displayName = computed(() => auth.user?.displayName || auth.user?.username || '本地用户')
const avatarText = computed(() => displayName.value.slice(0, 1).toUpperCase())
</script>

<template>
  <a-config-provider :theme="themeConfig">
    <div v-if="showShell" class="fc-app" :class="{ 'sidebar-collapsed': sidebarCollapsed }">
      <aside class="fc-rail">
        <button class="fc-rail-logo" title="ForgeCore" @click="router.push('/dashboard')">F</button>
        <div class="fc-rail-main">
          <button
            v-for="item in railNav"
            :key="item.path"
            class="fc-rail-btn"
            :class="{ active: isActive(item.path) }"
            :title="item.label"
            @click="router.push(item.path)"
          >
            <AppIcon :name="item.icon" :size="19" />
          </button>
        </div>
        <div class="fc-rail-bottom">
          <button class="fc-rail-btn" title="切换主题" @click="toggleTheme">
            <AppIcon :name="theme === 'dark' ? 'sun' : 'moon'" :size="18" />
          </button>
          <button class="fc-rail-btn" title="退出登录" @click="logout">
            <AppIcon name="logout" :size="18" />
          </button>
        </div>
      </aside>

      <div class="fc-sidebar-wrap">
        <aside class="fc-sidebar">
          <div class="fc-brand">
            <span class="fc-brand-mark">
              <span class="fc-brand-dot" />
              <span class="fc-brand-ring" />
            </span>
            <div class="fc-brand-copy">
              <b>ForgeCore</b>
              <small>把想法，变成下一步。</small>
            </div>
            <button class="fc-icon-btn" title="折叠侧栏" @click="toggleSidebar">
              <AppIcon name="panel" :size="17" />
            </button>
          </div>
          <router-link class="fc-new-chat" to="/dashboard">
            <AppIcon name="plus" :size="17" />
            <span>新对话</span>
            <kbd>N</kbd>
          </router-link>
          <nav class="fc-nav">
            <section v-for="group in groups" :key="group.name" class="fc-nav-group">
              <div class="fc-nav-title">{{ group.name }}</div>
              <router-link
                v-for="item in group.items"
                :key="item.path"
                class="fc-nav-item"
                :class="{ active: isActive(item.path) }"
                :to="item.path"
              >
                <AppIcon :name="item.icon" :size="17" />
                <span>{{ item.label }}</span>
                <span v-if="item.path === '/approvals'" class="fc-nav-dot" />
              </router-link>
            </section>
          </nav>
          <div class="fc-sidebar-foot">
            <div class="fc-user-chip">
              <span class="fc-avatar">{{ avatarText }}</span>
              <div>
                <b>{{ displayName }}</b>
                <small>本地工作区</small>
              </div>
            </div>
            <button class="fc-icon-btn" title="退出登录" @click="logout">
              <AppIcon name="logout" :size="17" />
            </button>
          </div>
        </aside>
      </div>

      <main class="fc-main">
        <header class="fc-topbar">
          <button class="fc-icon-btn topbar-menu" title="切换侧栏" @click="toggleSidebar">
            <AppIcon name="menu" :size="18" />
          </button>
          <div class="fc-page-context">
            <b>{{ pageTitle }}</b>
          </div>
          <div class="fc-search">
            <AppIcon name="search" :size="16" />
            <span>搜索需求、运行、流程或 Agent</span>
            <kbd>Ctrl K</kbd>
          </div>
          <div class="fc-top-spacer" />
          <div class="fc-mode-pill"><span class="fc-live-dot" />本地模式</div>
          <button class="fc-icon-btn bordered" title="切换主题" @click="toggleTheme">
            <AppIcon :name="theme === 'dark' ? 'sun' : 'moon'" :size="17" />
          </button>
          <router-link v-if="route.path !== '/workflows'" class="fc-btn primary" to="/workflows">
            <AppIcon name="play" :size="14" />
            流程编排
          </router-link>
          <div class="fc-user-mini">
            <span class="fc-avatar small">{{ avatarText }}</span>
            <span>{{ displayName }}</span>
          </div>
        </header>
        <div class="fc-content" :class="{ 'full-bleed': fullBleed }">
          <router-view />
        </div>
      </main>
    </div>
    <router-view v-else />
  </a-config-provider>
</template>
