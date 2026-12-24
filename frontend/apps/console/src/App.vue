<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { theme as antTheme } from 'ant-design-vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from './components/AppIcon.vue'
import { useAuthStore } from './stores/auth'
import { useApprovalStore } from './stores/approvals'
import { apiFetch } from './services/api'

interface SearchItem {
  id: string
  kind: 'project' | 'requirement' | 'workflow' | 'run'
  kindLabel: string
  title: string
  subtitle: string
  to: string
}

const auth = useAuthStore()
const approvalStore = useApprovalStore()
const route = useRoute()
const router = useRouter()
const showShell = computed(() => route.path !== '/login')
const theme = ref(localStorage.getItem('forgecore.theme') ?? 'light')
const sidebarCollapsed = ref(localStorage.getItem('forgecore.sidebarCollapsed') === '1')
const searchInput = ref<HTMLInputElement | null>(null)
const searchQuery = ref('')
const searchOpen = ref(false)
const searchLoading = ref(false)
const searchLoaded = ref(false)
let searchLoadedAt = 0
let searchBlurTimer: number | undefined
const searchIndex = ref<SearchItem[]>([])

const nav = [
  { path: '/dashboard', label: '对话工作台', icon: 'chat', group: '工作台' },
  { path: '/projects', label: '项目与本地 Git', icon: 'folder', group: '工作台' },
  { path: '/requirements', label: '需求与任务', icon: 'requirement', group: '工作台' },
  { path: '/artifacts', label: '产物中心', icon: 'artifact', group: '工作台' },
  { path: '/workflows', label: '流程编排', icon: 'workflow', group: '流程与运行' },
  { path: '/templates', label: '流程模板库', icon: 'layers', group: '流程与运行' },
  { path: '/runs', label: '运行记录', icon: 'run', group: '流程与运行' },
  { path: '/schedules', label: '定时计划', icon: 'clock', group: '流程与运行' },
  { path: '/approvals', label: '待我确认', icon: 'approval', group: '流程与运行' },
  { path: '/agents', label: 'Agent 与 CLI', icon: 'agent', group: 'Agent 能力' },
  { path: '/quality', label: '质量门禁', icon: 'quality', group: '治理与交付' },
  { path: '/reviews', label: '代码评审', icon: 'review', group: '治理与交付' },
  { path: '/delivery', label: '交付发布', icon: 'delivery', group: '治理与交付' },
  { path: '/knowledge', label: '知识库', icon: 'knowledge', group: '治理与交付' },
  { path: '/audit', label: '审计与统计', icon: 'audit', group: '治理与交付' },
  { path: '/help', label: '使用说明', icon: 'help', group: '帮助' },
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
const pageTitle = computed(() => String(route.meta.title ?? nav.find((item) => item.path === route.path)?.label ?? 'ForgeCore'))
const fullBleed = computed(() => route.meta.fullBleed === true)
const searchResults = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  if (!keyword) return searchIndex.value.slice(0, 8)
  return searchIndex.value.filter((item) => (item.title + ' ' + item.subtitle + ' ' + item.id).toLowerCase().includes(keyword)).slice(0, 10)
})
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
let approvalPoll: number | undefined
async function loadSearchIndex() {
  if (searchLoading.value || !auth.authenticated) return
  if (searchLoaded.value && Date.now() - searchLoadedAt < 30000) return
  searchLoading.value = true
  try {
    const [projects, requirements, workflows, runs] = await Promise.all([
      apiFetch<Array<{ id: string; projectKey: string; name: string; status: string }>>('/api/v1/projects'),
      apiFetch<Array<{ id: string; requirementKey: string; title: string; status: string }>>('/api/v1/requirements'),
      apiFetch<Array<{ id: string; workflowCode: string; name: string; status: string }>>('/api/v1/workflows'),
      apiFetch<Array<{ id: string; displayName: string; status: string; currentNodeKey?: string }>>('/api/v1/runs'),
    ])
    searchIndex.value = [
      ...projects.map((item) => ({ id: item.id, kind: 'project' as const, kindLabel: '项目', title: item.name, subtitle: item.projectKey + ' · ' + item.status, to: '/projects?projectId=' + encodeURIComponent(item.id) })),
      ...requirements.map((item) => ({ id: item.id, kind: 'requirement' as const, kindLabel: '需求', title: item.title, subtitle: item.requirementKey + ' · ' + item.status, to: '/requirements?requirementId=' + encodeURIComponent(item.id) })),
      ...workflows.map((item) => ({ id: item.id, kind: 'workflow' as const, kindLabel: '流程', title: item.name, subtitle: item.workflowCode + ' · ' + item.status, to: '/workflows?workflowId=' + encodeURIComponent(item.id) })),
      ...runs.map((item) => ({ id: item.id, kind: 'run' as const, kindLabel: '运行', title: item.displayName, subtitle: item.status + (item.currentNodeKey ? ' · ' + item.currentNodeKey : ''), to: '/runs?runId=' + encodeURIComponent(item.id) })),
    ]
    searchLoaded.value = true
    searchLoadedAt = Date.now()
  } catch {
    searchLoaded.value = false
  } finally {
    searchLoading.value = false
  }
}
function searchIcon(kind: SearchItem['kind']) {
  return kind === 'run' ? 'run' : kind === 'workflow' ? 'workflow' : kind === 'project' ? 'folder' : 'requirement'
}
function clearSearchBlurTimer() {
  if (searchBlurTimer) {
    window.clearTimeout(searchBlurTimer)
    searchBlurTimer = undefined
  }
}
function focusSearch() {
  clearSearchBlurTimer()
  searchOpen.value = true
  void loadSearchIndex()
}
function closeSearch() {
  clearSearchBlurTimer()
  searchOpen.value = false
  searchQuery.value = ''
}
function openSearchItem(item: SearchItem) {
  closeSearch()
  void router.push(item.to)
}
function openFirstSearchResult() {
  const item = searchResults.value[0]
  if (item) openSearchItem(item)
}
function onSearchFocusOut(event: FocusEvent) {
  const current = event.currentTarget as HTMLElement
  const next = event.relatedTarget as Node | null
  if (next && current.contains(next)) return
  searchBlurTimer = window.setTimeout(() => {
    searchOpen.value = false
    searchBlurTimer = undefined
  }, 120)
}
function onGlobalShortcut(event: KeyboardEvent) {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    searchInput.value?.focus()
    focusSearch()
  }
}
function refreshApprovals() {
  if (showShell.value && auth.authenticated) void approvalStore.refresh()
}
onMounted(() => {
  refreshApprovals()
  approvalPoll = window.setInterval(refreshApprovals, 15000)
  window.addEventListener('keydown', onGlobalShortcut)
})
onBeforeUnmount(() => {
  if (approvalPoll) window.clearInterval(approvalPoll)
  clearSearchBlurTimer()
  window.removeEventListener('keydown', onGlobalShortcut)
})
watch(() => route.path, (path) => {
  if (path !== '/login') window.setTimeout(refreshApprovals, 120)
})
watch(() => auth.authenticated, (authenticated) => {
  if (authenticated) {
    void approvalStore.refresh()
    searchLoaded.value = false
  } else {
    approvalStore.setPendingCount(0)
    searchIndex.value = []
    searchLoaded.value = false
    searchLoadedAt = 0
    closeSearch()
  }
})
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
      <aside class="fc-sidebar">
        <div class="fc-brand">
          <button class="fc-brand-mark" :title="sidebarCollapsed ? '展开侧栏' : '返回工作台'" @click="sidebarCollapsed ? toggleSidebar() : router.push('/dashboard')">
            <span class="fc-brand-dot" />
            <span class="fc-brand-ring" />
          </button>
          <div v-if="!sidebarCollapsed" class="fc-brand-copy">
            <b>ForgeCore</b>
            <small>把想法，变成下一步。</small>
          </div>
          <button v-if="!sidebarCollapsed" class="fc-icon-btn fc-sidebar-toggle" title="折叠侧栏" @click="toggleSidebar">
            <AppIcon name="panel" :size="17" />
          </button>
        </div>

        <router-link class="fc-new-chat" to="/dashboard" :title="sidebarCollapsed ? '新对话' : undefined">
          <AppIcon name="plus" :size="17" />
          <span v-if="!sidebarCollapsed">新对话</span>
          <kbd v-if="!sidebarCollapsed">N</kbd>
        </router-link>

        <nav class="fc-nav">
          <section v-for="group in groups" :key="group.name" class="fc-nav-group">
            <div v-if="!sidebarCollapsed" class="fc-nav-title">{{ group.name }}</div>
            <div v-else class="fc-nav-separator" />
            <router-link
              v-for="item in group.items"
              :key="item.path"
              class="fc-nav-item"
              :class="{ active: isActive(item.path), 'has-dot': item.path === '/approvals' && approvalStore.pendingCount > 0 }"
              :to="item.path"
              :title="sidebarCollapsed ? item.label : undefined"
            >
              <AppIcon :name="item.icon" :size="17" />
              <span v-if="!sidebarCollapsed" class="fc-nav-label">{{ item.label }}</span>
              <span v-if="item.path === '/approvals' && approvalStore.pendingCount > 0" class="fc-nav-dot" :title="approvalStore.pendingCount + ' 条待确认'" />
            </router-link>
          </section>
        </nav>

        <div class="fc-sidebar-foot">
          <div class="fc-user-chip" :title="sidebarCollapsed ? displayName : undefined">
            <span class="fc-avatar">{{ avatarText }}</span>
            <div v-if="!sidebarCollapsed">
              <b>{{ displayName }}</b>
              <small>本地工作区</small>
            </div>
          </div>
          <div class="fc-sidebar-actions">
            <button class="fc-icon-btn" title="切换主题" @click="toggleTheme">
              <AppIcon :name="theme === 'dark' ? 'sun' : 'moon'" :size="17" />
            </button>
            <button class="fc-icon-btn" title="退出登录" @click="logout">
              <AppIcon name="logout" :size="17" />
            </button>
          </div>
        </div>
      </aside>

      <main class="fc-main">
        <header class="fc-topbar">
          <button class="fc-icon-btn topbar-menu" title="切换侧栏" @click="toggleSidebar">
            <AppIcon name="menu" :size="18" />
          </button>
          <div class="fc-page-context">
            <b>{{ pageTitle }}</b>
          </div>
          <div class="fc-search-wrap" @focusout="onSearchFocusOut">
            <label class="fc-search">
              <AppIcon name="search" :size="16" />
              <input ref="searchInput" v-model="searchQuery" aria-label="全局搜索" placeholder="搜索项目、需求、流程或运行" @focus="focusSearch" @keydown.esc.prevent="closeSearch" @keydown.enter.prevent="openFirstSearchResult" />
              <kbd>Ctrl K</kbd>
            </label>
            <div v-if="searchOpen" class="fc-search-pop">
              <div class="fc-search-pop-head">
                <span>{{ searchQuery.trim() ? '搜索结果' : '快速跳转' }}</span>
                <small><kbd>Enter</kbd> 打开 · <kbd>Esc</kbd> 关闭</small>
              </div>
              <div v-if="searchLoading" class="fc-search-state">正在建立索引…</div>
              <template v-else-if="searchResults.length">
                <button v-for="item in searchResults" :key="item.kind + item.id" class="fc-search-result" @click="openSearchItem(item)">
                  <span class="fc-search-result-icon"><AppIcon :name="searchIcon(item.kind)" :size="15" /></span>
                  <span class="fc-search-result-copy"><b>{{ item.title }}</b><small>{{ item.subtitle }}</small></span>
                  <span class="fc-chip">{{ item.kindLabel }}</span>
                </button>
              </template>
              <div v-else-if="searchQuery.trim()" class="fc-search-state">没有匹配项目、需求、流程或运行。</div>
              <div v-else class="fc-search-state">输入关键词搜索项目、需求、流程和运行。</div>
            </div>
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
