<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import StructuredDataEditor from '../components/StructuredDataEditor.vue'
import { apiFetch } from '../services/api'
import { repositoryRoleLabel, statusLabel as translateStatus } from '../utils/labels'
import type { StructuredFieldPreset } from '../utils/structured'

interface ProjectRow {
  id: string
  projectKey: string
  name: string
  description?: string
  defaultBranch: string
  status: string
  frontendStack?: Record<string, unknown>
  backendStack?: Record<string, unknown>
  databaseStack?: Record<string, unknown>
  buildConfig?: Record<string, unknown>
  developmentRules?: string
  settings?: Record<string, unknown>
}
interface RepositoryRow {
  id: string
  provider: string
  gitlabInstanceUrl?: string
  gitlabProjectId?: number
  projectPath: string
  cloneUrl: string
  webUrl?: string
  defaultBranch: string
  repositoryRole?: string
  primary: boolean
  status: string
  localPath?: string
}

const route = useRoute()
const rows = ref<ProjectRow[]>([])
const highlightedProjectId = ref('')
const loading = ref(false)
const creating = ref(false)
const editing = ref(false)
const repoOpen = ref(false)
const selectedProject = ref<ProjectRow | null>(null)
const repositories = ref<RepositoryRow[]>([])
const error = ref('')
const notice = ref('')
const repoMode = ref<'local' | 'gitlab'>('local')
const editTab = ref<'basic' | 'stack' | 'build'>('basic')

const FRONTEND_STACK_PRESETS: readonly StructuredFieldPreset[] = [
  { key: 'framework', label: '前端框架', placeholder: 'Vue 3 / React / Astro' },
  { key: 'language', label: '开发语言', placeholder: 'TypeScript' },
  { key: 'module', label: '模块规范', options: [{ label: 'ES Modules', value: 'ESM' }, { label: 'CommonJS', value: 'CJS' }] },
  { key: 'runtime', label: '运行时环境', placeholder: 'Node.js 20+' },
  { key: 'buildTool', label: '构建与开发工具', placeholder: 'Vite / Webpack' },
  { key: 'styling', label: '样式方案', placeholder: 'CSS Modules / Tailwind' },
  { key: 'testFramework', label: '测试框架', placeholder: 'Vitest / Playwright', wide: true },
]

const BACKEND_STACK_PRESETS: readonly StructuredFieldPreset[] = [
  { key: 'framework', label: '后端框架', placeholder: 'Spring Boot / NestJS' },
  { key: 'language', label: '开发语言', placeholder: 'Java / TypeScript' },
  { key: 'module', label: '模块规范', options: [{ label: 'ES Modules', value: 'ESM' }, { label: 'CommonJS', value: 'CJS' }] },
  { key: 'runtime', label: '运行时环境', placeholder: 'JVM 21 / Node.js 20+' },
  { key: 'apiStyle', label: '接口风格', placeholder: 'REST / GraphQL / gRPC' },
  { key: 'testFramework', label: '测试框架', placeholder: 'JUnit / Vitest', wide: true },
]

const DATABASE_STACK_PRESETS: readonly StructuredFieldPreset[] = [
  { key: 'engine', label: '数据库类型', placeholder: 'PostgreSQL / MySQL' },
  { key: 'version', label: '版本', placeholder: '16' },
  { key: 'orm', label: 'ORM / 数据访问', placeholder: 'MyBatis / JPA' },
  { key: 'migrationTool', label: '迁移工具', placeholder: 'Flyway / Liquibase' },
  { key: 'hosting', label: '部署方式', placeholder: '本地 / Docker / 托管服务', wide: true },
]

const BUILD_CONFIG_PRESETS: readonly StructuredFieldPreset[] = [
  { key: 'packageManager', label: '包管理器', options: [{ label: 'npm', value: 'npm' }, { label: 'pnpm', value: 'pnpm' }, { label: 'yarn', value: 'yarn' }, { label: 'bun', value: 'bun' }] },
  { key: 'installCommand', label: '安装依赖命令', placeholder: 'npm install' },
  { key: 'testCommand', label: '测试命令', placeholder: 'npm test' },
  { key: 'buildCommand', label: '构建命令', placeholder: 'npm run build' },
  { key: 'startCommand', label: '启动命令', placeholder: 'npm run dev' },
  { key: 'lintCommand', label: '静态检查命令', placeholder: 'npm run lint' },
  { key: 'outputDir', label: '构建输出目录', placeholder: 'dist', wide: true, hint: '生成物输出目录，例如 dist、build 或 target。' },
]

const form = reactive({
  projectKey: '',
  name: '',
  description: '',
  defaultBranch: 'main',
  initLocalGit: true,
  localPath: '',
})
const defaultLocalRoot = 'D:/code/local-projects'
const editForm = reactive({
  name: '',
  description: '',
  status: 'active',
  defaultBranch: 'main',
  developmentRules: '',
  frontendStack: {} as Record<string, unknown>,
  backendStack: {} as Record<string, unknown>,
  databaseStack: {} as Record<string, unknown>,
  buildConfig: {} as Record<string, unknown>,
  settings: {} as Record<string, unknown>,
})
const localRepoForm = reactive({
  localPath: '',
  defaultBranch: 'main',
  projectPath: '',
  initializeLocal: true,
  primary: true,
})
const gitlabRepoForm = reactive({
  gitlabInstanceUrl: 'https://gitlab.example.com',
  gitlabProjectId: 0,
  namespacePath: '',
  projectPath: '',
  cloneUrl: '',
  webUrl: '',
  defaultBranch: 'main',
  credentialSecretRef: 'env:GITLAB_TOKEN',
  repositoryRole: 'primary',
  primary: true,
})

const activeCount = computed(() => rows.value.filter((item) => item.status === 'active').length)
const archivedCount = computed(() => rows.value.filter((item) => item.status === 'archived').length)

function projectStatusLabel(status: string) { return translateStatus(status, 'project') }
function repositoryStatusLabel(status: string) { return translateStatus(status, 'repository') }
function stackText(value?: Record<string, unknown>) {
  if (!value || !Object.keys(value).length) return ''
  return Object.entries(value).slice(0, 3).map(([key, item]) => key + ': ' + String(item)).join(' · ')
}
function repoIcon(repo: RepositoryRow) { return repo.provider === 'local' ? 'git' : 'branch' }
function repoAddress(repo: RepositoryRow) { return repo.provider === 'local' ? (repo.localPath || repo.cloneUrl) : repo.cloneUrl }

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await apiFetch<ProjectRow[]>('/api/v1/projects')
    const requestedId = typeof route.query.projectId === 'string' ? route.query.projectId : ''
    highlightedProjectId.value = requestedId && rows.value.some((item) => item.id === requestedId) ? requestedId : ''
    if (highlightedProjectId.value) {
      await nextTick()
      const target = Array.from(document.querySelectorAll<HTMLElement>('[data-project-id]')).find((item) => item.dataset.projectId === highlightedProjectId.value)
      target?.scrollIntoView({ block: 'center', behavior: 'smooth' })
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载项目失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
watch(() => route.query.projectId, async (value) => {
  const requestedId = typeof value === 'string' ? value : ''
  highlightedProjectId.value = requestedId && rows.value.some((item) => item.id === requestedId) ? requestedId : ''
  if (!highlightedProjectId.value) return
  await nextTick()
  const target = Array.from(document.querySelectorAll<HTMLElement>('[data-project-id]')).find((item) => item.dataset.projectId === highlightedProjectId.value)
  target?.scrollIntoView({ block: 'center', behavior: 'smooth' })
})

function openCreate() {
  Object.assign(form, { projectKey: '', name: '', description: '', defaultBranch: 'main', initLocalGit: true, localPath: '' })
  creating.value = true
}

function suggestedPath() {
  const key = form.projectKey.trim() || 'new-project'
  return defaultLocalRoot + '/' + key.replace(/[^a-zA-Z0-9_-]/g, '-')
}

async function create() {
  error.value = ''
  notice.value = ''
  if (!form.projectKey.trim() || !form.name.trim()) {
    error.value = '请填写项目标识和名称'
    return
  }
  try {
    const project = await apiFetch<ProjectRow>('/api/v1/projects', {
      method: 'POST',
      body: JSON.stringify({ projectKey: form.projectKey.trim(), name: form.name.trim(), description: form.description, defaultBranch: form.defaultBranch || 'main' }),
    })
    if (form.initLocalGit) {
      const path = form.localPath.trim() || suggestedPath()
      await apiFetch('/api/v1/projects/' + project.id + '/repositories', {
        method: 'POST',
        body: JSON.stringify({
          provider: 'local',
          localPath: path,
          defaultBranch: form.defaultBranch || 'main',
          projectPath: form.name.trim(),
          initializeLocal: true,
          primary: true,
          repositoryRole: 'primary',
        }),
      })
      notice.value = '项目与本地 Git 仓库已创建：' + path
    } else {
      notice.value = '项目已创建'
    }
    creating.value = false
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '创建项目失败'
  }
}

function cloneRecord(value?: Record<string, unknown>) {
  if (!value) return {}
  try { return JSON.parse(JSON.stringify(value)) as Record<string, unknown> } catch { return { ...value } }
}

function openEdit(project: ProjectRow) {
  selectedProject.value = project
  editTab.value = 'basic'
  Object.assign(editForm, {
    name: project.name,
    description: project.description ?? '',
    status: project.status,
    defaultBranch: project.defaultBranch,
    developmentRules: project.developmentRules ?? '',
    frontendStack: cloneRecord(project.frontendStack),
    backendStack: cloneRecord(project.backendStack),
    databaseStack: cloneRecord(project.databaseStack),
    buildConfig: cloneRecord(project.buildConfig),
    settings: cloneRecord(project.settings),
  })
  editing.value = true
}

async function saveEdit() {
  if (!selectedProject.value) return
  error.value = ''
  try {
    await apiFetch('/api/v1/projects/' + selectedProject.value.id, {
      method: 'PATCH',
      body: JSON.stringify({
        name: editForm.name,
        description: editForm.description,
        status: editForm.status,
        defaultBranch: editForm.defaultBranch,
        developmentRules: editForm.developmentRules,
        frontendStack: editForm.frontendStack,
        backendStack: editForm.backendStack,
        databaseStack: editForm.databaseStack,
        buildConfig: editForm.buildConfig,
        settings: editForm.settings,
      }),
    })
    editing.value = false
    notice.value = '项目配置已更新'
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '更新项目失败'
  }
}

async function changeStatus(project: ProjectRow, action: string) {
  error.value = ''
  try {
    await apiFetch('/api/v1/projects/' + project.id + '/' + action, { method: 'POST', body: '{}' })
    notice.value = '项目状态已更新'
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '更新状态失败'
  }
}

async function openRepositories(project: ProjectRow) {
  selectedProject.value = project
  error.value = ''
  notice.value = ''
  repoMode.value = 'local'
  Object.assign(localRepoForm, {
    localPath: 'D:/code/local-projects/' + project.projectKey,
    defaultBranch: project.defaultBranch || 'main',
    projectPath: project.name,
    initializeLocal: true,
    primary: true,
  })
  repoOpen.value = true
  await loadRepositories()
}

async function loadRepositories() {
  if (!selectedProject.value) return
  try {
    repositories.value = await apiFetch<RepositoryRow[]>('/api/v1/projects/' + selectedProject.value.id + '/repositories')
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载仓库失败'
  }
}

async function linkLocalRepository() {
  if (!selectedProject.value) return
  error.value = ''
  notice.value = ''
  if (!localRepoForm.localPath.trim()) {
    error.value = '请填写本地 Git 项目目录'
    return
  }
  try {
    await apiFetch('/api/v1/projects/' + selectedProject.value.id + '/repositories', {
      method: 'POST',
      body: JSON.stringify({
        provider: 'local',
        localPath: localRepoForm.localPath.trim(),
        defaultBranch: localRepoForm.defaultBranch || 'main',
        projectPath: localRepoForm.projectPath || selectedProject.value.name,
        initializeLocal: localRepoForm.initializeLocal,
        primary: localRepoForm.primary,
        repositoryRole: localRepoForm.primary ? 'primary' : 'shared',
      }),
    })
    notice.value = '本地 Git 仓库已绑定'
    await loadRepositories()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '绑定本地 Git 失败'
  }
}

async function linkGitlabRepository() {
  if (!selectedProject.value) return
  error.value = ''
  notice.value = ''
  try {
    await apiFetch('/api/v1/projects/' + selectedProject.value.id + '/repositories', {
      method: 'POST',
      body: JSON.stringify({ ...gitlabRepoForm, provider: 'gitlab', gitlabProjectId: Number(gitlabRepoForm.gitlabProjectId) }),
    })
    notice.value = 'GitLab 仓库已绑定'
    await loadRepositories()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '绑定 GitLab 失败'
  }
}

async function checkRepository(repo: RepositoryRow) {
  if (!selectedProject.value) return
  error.value = ''
  try {
    const result = await apiFetch<{ reachable: boolean; message?: string }>('/api/v1/projects/' + selectedProject.value.id + '/repositories/' + repo.id + '/check', { method: 'POST', body: '{}' })
    notice.value = result.reachable ? '仓库连通性检查通过' : '仓库不可达：' + (result.message ?? '')
    await loadRepositories()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '检查失败'
  }
}

async function unlinkRepository(repo: RepositoryRow) {
  if (!selectedProject.value) return
  error.value = ''
  try {
    await apiFetch('/api/v1/projects/' + selectedProject.value.id + '/repositories/' + repo.id, { method: 'DELETE' })
    notice.value = '仓库已解绑'
    await loadRepositories()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '解绑失败'
  }
}
</script>

<template>
  <div class="projects-page">
    <div class="fc-page-header">
      <div>
        <h1 class="fc-page-title">项目与本地 Git</h1>
        <p class="fc-page-subtitle">项目是需求、流程运行和 Agent 工作区的边界；可以直接初始化或绑定本地 Git 仓库，不依赖远程 GitLab。</p>
      </div>
      <div class="fc-header-actions">
        <button class="fc-btn" @click="load"><AppIcon name="refresh" :size="15" />刷新</button>
        <button class="fc-btn primary" @click="openCreate"><AppIcon name="plus" :size="15" />新建项目</button>
      </div>
    </div>

    <div v-if="error" class="fc-alert">{{ error }}</div>
    <div v-if="notice" class="fc-alert success">{{ notice }}</div>

    <div class="project-stats">
      <div class="project-stat fc-card"><span class="stat-icon blue"><AppIcon name="folder" :size="18" /></span><div><b>{{ rows.length }}</b><small>全部项目</small></div></div>
      <div class="project-stat fc-card"><span class="stat-icon green"><AppIcon name="play" :size="18" /></span><div><b>{{ activeCount }}</b><small>可运行项目</small></div></div>
      <div class="project-stat fc-card"><span class="stat-icon violet"><AppIcon name="git" :size="18" /></span><div><b>本地 Git 模式</b><small>真实分支与提交</small></div></div>
      <div class="project-stat fc-card"><span class="stat-icon amber"><AppIcon name="layers" :size="18" /></span><div><b>{{ archivedCount }}</b><small>已归档</small></div></div>
    </div>

    <div v-if="loading" class="fc-card fc-empty">正在加载项目…</div>
    <div v-else-if="!rows.length" class="fc-card project-empty">
      <div class="project-empty-icon"><AppIcon name="folder" :size="26" /></div>
      <h3>还没有项目</h3>
      <p>新建项目并初始化本地 Git 仓库，然后到对话工作台用真实 Agent CLI 完成第一个需求。</p>
      <button class="fc-btn primary" @click="openCreate"><AppIcon name="plus" :size="15" />新建项目</button>
    </div>
    <div v-else class="project-grid">
      <article v-for="project in rows" :key="project.id" class="project-card fc-card" :class="{ highlighted: project.id === highlightedProjectId }" :data-project-id="project.id">
        <div class="project-card-head">
          <div class="project-icon">{{ project.name.slice(0, 1) }}</div>
          <div class="project-title">
            <b>{{ project.name }}</b>
            <small>{{ project.projectKey }} · {{ project.defaultBranch }}</small>
          </div>
          <span class="fc-status" :class="project.status">{{ projectStatusLabel(project.status) }}</span>
        </div>
        <p class="project-desc">{{ project.description || '暂无项目说明' }}</p>
        <div class="project-stack">
          <span v-if="stackText(project.frontendStack)" class="fc-chip"><AppIcon name="code" :size="12" />{{ stackText(project.frontendStack) }}</span>
          <span v-if="stackText(project.backendStack)" class="fc-chip"><AppIcon name="layers" :size="12" />{{ stackText(project.backendStack) }}</span>
          <span v-if="!stackText(project.frontendStack) && !stackText(project.backendStack)" class="fc-chip">技术栈待补充</span>
        </div>
        <div class="project-card-actions">
          <button class="fc-btn small soft" @click="openRepositories(project)"><AppIcon name="git" :size="13" />仓库与本地 Git</button>
          <button class="fc-btn small" @click="openEdit(project)"><AppIcon name="settings" :size="13" />配置</button>
          <button v-if="project.status === 'active'" class="fc-btn small" @click="changeStatus(project, 'pause')">暂停</button>
          <button v-else class="fc-btn small" @click="changeStatus(project, 'activate')">激活</button>
          <button v-if="project.status !== 'archived'" class="fc-btn small danger" @click="changeStatus(project, 'archive')">归档</button>
        </div>
      </article>
    </div>

    <a-modal v-model:open="creating" title="新建项目" width="640px" :confirm-loading="false" @ok="create">
      <div class="fc-form-grid">
        <div class="fc-field"><label>项目标识</label><input v-model="form.projectKey" class="fc-input" placeholder="blog-site" /></div>
        <div class="fc-field"><label>项目名称</label><input v-model="form.name" class="fc-input" placeholder="个人博客站点" /></div>
        <div class="fc-field span-2"><label>项目描述</label><textarea v-model="form.description" class="fc-textarea" rows="3" placeholder="描述项目目标、范围和交付要求" /></div>
        <div class="fc-field"><label>默认分支</label><input v-model="form.defaultBranch" class="fc-input" placeholder="main" /></div>
        <div class="fc-field"><label>初始化本地 Git</label><label class="project-check"><input v-model="form.initLocalGit" type="checkbox" /><span>创建本地 Git 仓库并提交初始版本</span></label></div>
        <div v-if="form.initLocalGit" class="fc-field span-2"><label>本地仓库目录</label><input v-model="form.localPath" class="fc-input" :placeholder="suggestedPath()" /><small>留空会自动使用 {{ suggestedPath() }}。目录可以是空目录，也可以是已有未初始化 Git 的项目目录。</small></div>
      </div>
    </a-modal>

    <a-modal v-model:open="editing" title="编辑项目配置" width="860px" ok-text="保存配置" cancel-text="取消" @ok="saveEdit">
      <div class="repo-mode-tabs project-edit-tabs">
        <button type="button" :class="{ active: editTab === 'basic' }" @click="editTab = 'basic'">基本信息</button>
        <button type="button" :class="{ active: editTab === 'stack' }" @click="editTab = 'stack'">技术栈</button>
        <button type="button" :class="{ active: editTab === 'build' }" @click="editTab = 'build'">构建配置</button>
      </div>

      <div v-if="editTab === 'basic'" class="fc-form-grid">
        <div class="fc-field"><label>项目名称</label><input v-model="editForm.name" class="fc-input" /></div>
        <div class="fc-field"><label>状态</label><select v-model="editForm.status" class="fc-select"><option value="active">进行中</option><option value="paused">已暂停</option><option value="archived">已归档</option></select></div>
        <div class="fc-field"><label>默认分支</label><input v-model="editForm.defaultBranch" class="fc-input" /></div>
        <div class="fc-field"><label>开发规范</label><textarea v-model="editForm.developmentRules" class="fc-textarea" rows="3" placeholder="例如：必须包含自动化测试，使用 TypeScript/Vue 3，禁止引入大型框架" /></div>
        <div class="fc-field span-2"><label>项目描述</label><textarea v-model="editForm.description" class="fc-textarea" rows="2" /></div>
      </div>

      <div v-else-if="editTab === 'stack'" class="project-config-stack">
        <section class="project-config-section">
          <div class="project-config-head"><div><b>前端技术栈</b><small>框架、语言、构建工具和测试方案</small></div><span class="fc-chip">{{ Object.keys(editForm.frontendStack).length }} 项</span></div>
          <StructuredDataEditor v-model="editForm.frontendStack" :presets="FRONTEND_STACK_PRESETS" add-label="添加前端自定义项" empty-text="尚未配置前端技术栈" />
        </section>
        <section class="project-config-section">
          <div class="project-config-head"><div><b>后端技术栈</b><small>服务框架、运行时和接口风格</small></div><span class="fc-chip">{{ Object.keys(editForm.backendStack).length }} 项</span></div>
          <StructuredDataEditor v-model="editForm.backendStack" :presets="BACKEND_STACK_PRESETS" add-label="添加后端自定义项" empty-text="尚未配置后端技术栈" />
        </section>
        <section class="project-config-section">
          <div class="project-config-head"><div><b>数据库技术栈</b><small>数据库类型、版本、数据访问和迁移方式</small></div><span class="fc-chip">{{ Object.keys(editForm.databaseStack).length }} 项</span></div>
          <StructuredDataEditor v-model="editForm.databaseStack" :presets="DATABASE_STACK_PRESETS" add-label="添加数据库自定义项" empty-text="尚未配置数据库技术栈" />
        </section>
      </div>

      <div v-else class="project-config-section">
        <div class="project-config-head"><div><b>构建与验证配置</b><small>安装、测试、构建、启动和输出目录</small></div><span class="fc-chip">{{ Object.keys(editForm.buildConfig).length }} 项</span></div>
        <StructuredDataEditor v-model="editForm.buildConfig" :presets="BUILD_CONFIG_PRESETS" add-label="添加构建自定义项" empty-text="尚未配置构建命令" />
      </div>
    </a-modal>

    <a-modal v-model:open="repoOpen" :title="'仓库与本地 Git · ' + (selectedProject?.name ?? '')" width="920px" :footer="null">
      <div v-if="error" class="fc-alert">{{ error }}</div>
      <div v-if="notice" class="fc-alert success">{{ notice }}</div>
      <div class="repo-list">
        <div v-for="repo in repositories" :key="repo.id" class="repo-row">
          <span class="repo-icon"><AppIcon :name="repoIcon(repo)" :size="17" /></span>
          <div class="repo-copy">
            <div class="repo-title-line"><b>{{ repo.projectPath }}</b><span class="fc-chip accent">{{ repo.provider === 'local' ? '本地 Git' : 'GitLab' }}</span><span v-if="repo.primary" class="fc-chip success">主仓库</span></div>
            <small class="fc-mono">{{ repoAddress(repo) }}</small>
            <small>{{ repo.defaultBranch }} · {{ repositoryRoleLabel(repo.repositoryRole || 'primary') }} · {{ repositoryStatusLabel(repo.status) }}</small>
          </div>
          <div class="repo-actions">
            <button class="fc-btn small" @click="checkRepository(repo)">检查</button>
            <button class="fc-btn small danger" @click="unlinkRepository(repo)">解绑</button>
          </div>
        </div>
        <div v-if="!repositories.length" class="fc-empty">尚未绑定仓库</div>
      </div>
      <div class="repo-add-card">
        <div class="repo-mode-tabs">
          <button :class="{ active: repoMode === 'local' }" @click="repoMode = 'local'"><AppIcon name="git" :size="14" />本地 Git</button>
          <button :class="{ active: repoMode === 'gitlab' }" @click="repoMode = 'gitlab'"><AppIcon name="branch" :size="14" />GitLab</button>
        </div>
        <div v-if="repoMode === 'local'" class="fc-form-grid">
          <div class="fc-field span-2"><label>本地目录</label><input v-model="localRepoForm.localPath" class="fc-input" placeholder="D:/code/local-projects/blog-site" /><small>支持新目录初始化，也支持已有 Git 仓库直接绑定。运行时会克隆到工作区并在成功后更新本地默认分支。</small></div>
          <div class="fc-field"><label>默认分支</label><input v-model="localRepoForm.defaultBranch" class="fc-input" /></div>
          <div class="fc-field"><label>仓库显示名</label><input v-model="localRepoForm.projectPath" class="fc-input" /></div>
          <div class="fc-field"><label class="project-check"><input v-model="localRepoForm.initializeLocal" type="checkbox" /><span>目录不是 Git 仓库时自动初始化</span></label></div>
          <div class="fc-field"><label class="project-check"><input v-model="localRepoForm.primary" type="checkbox" /><span>设为主仓库</span></label></div>
          <div class="span-2"><button class="fc-btn primary" @click="linkLocalRepository"><AppIcon name="plus" :size="14" />绑定本地 Git</button></div>
        </div>
        <div v-else class="fc-form-grid">
          <div class="fc-field"><label>GitLab 地址</label><input v-model="gitlabRepoForm.gitlabInstanceUrl" class="fc-input" /></div>
          <div class="fc-field"><label>GitLab 项目 ID</label><input v-model.number="gitlabRepoForm.gitlabProjectId" class="fc-input" type="number" /></div>
          <div class="fc-field"><label>命名空间</label><input v-model="gitlabRepoForm.namespacePath" class="fc-input" /></div>
          <div class="fc-field"><label>项目路径</label><input v-model="gitlabRepoForm.projectPath" class="fc-input" /></div>
          <div class="fc-field span-2"><label>Clone URL</label><input v-model="gitlabRepoForm.cloneUrl" class="fc-input" /></div>
          <div class="fc-field"><label>默认分支</label><input v-model="gitlabRepoForm.defaultBranch" class="fc-input" /></div>
          <div class="fc-field"><label>凭据 SecretRef</label><input v-model="gitlabRepoForm.credentialSecretRef" class="fc-input" placeholder="env:GITLAB_TOKEN" /></div>
          <div class="span-2"><button class="fc-btn primary" @click="linkGitlabRepository"><AppIcon name="plus" :size="14" />绑定 GitLab</button></div>
        </div>
      </div>
    </a-modal>
  </div>
</template>

<style scoped>
.project-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 18px; }
.project-stat { display: flex; align-items: center; gap: 11px; padding: 14px; }
.project-stat .stat-icon { width: 36px; height: 36px; display: grid; place-items: center; border-radius: 11px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.project-stat .stat-icon.green { background: color-mix(in srgb, var(--fc-success) 12%, transparent); color: var(--fc-success); }
.project-stat .stat-icon.violet { background: color-mix(in srgb, var(--fc-purple) 12%, transparent); color: var(--fc-purple); }
.project-stat .stat-icon.amber { background: color-mix(in srgb, var(--fc-warning) 12%, transparent); color: var(--fc-warning); }
.project-stat div { display: flex; flex-direction: column; gap: 2px; }
.project-stat b { font-size: 15px; }
.project-stat small { color: var(--fc-muted); font-size: 11px; }
.project-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(360px, 1fr)); gap: 14px; }
.project-card { padding: 16px; display: flex; flex-direction: column; min-height: 186px; }
.project-card.highlighted { border-color: var(--fc-accent); box-shadow: 0 0 0 3px var(--fc-accent-soft); }
.project-card-head { display: flex; align-items: center; gap: 10px; }
.project-icon { width: 36px; height: 36px; display: grid; place-items: center; flex: none; border-radius: 11px; background: var(--fc-accent-soft); color: var(--fc-accent); font-weight: 700; }
.project-title { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.project-title b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 14px; }
.project-title small { color: var(--fc-muted); font-size: 11px; }
.project-desc { flex: 1; margin: 12px 0; color: var(--fc-muted); font-size: 12px; line-height: 1.65; }
.project-stack { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 12px; }
.project-card-actions { display: flex; gap: 6px; flex-wrap: wrap; padding-top: 12px; border-top: 1px solid var(--fc-border); }
.project-empty { padding: 60px 20px; text-align: center; }
.project-empty-icon { width: 58px; height: 58px; margin: 0 auto 14px; display: grid; place-items: center; border-radius: 18px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.project-empty h3 { margin: 0 0 6px; }
.project-empty p { margin: 0 auto 18px; max-width: 420px; color: var(--fc-muted); line-height: 1.7; }
.project-check { display: flex; align-items: center; gap: 8px; min-height: 34px; color: var(--fc-text-2); font-size: 12px; cursor: pointer; }
.project-check input { accent-color: var(--fc-accent); }
.repo-list { display: grid; gap: 8px; margin-bottom: 16px; }
.repo-row { display: flex; align-items: center; gap: 10px; padding: 11px; border: 1px solid var(--fc-border); border-radius: 12px; background: var(--fc-surface-2); }
.repo-icon { width: 34px; height: 34px; display: grid; place-items: center; flex: none; border-radius: 10px; background: var(--fc-surface-3); color: var(--fc-muted); }
.repo-copy { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 3px; }
.repo-title-line { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.repo-title-line b { font-size: 12.5px; }
.repo-copy small { overflow-wrap: anywhere; color: var(--fc-muted); font-size: 10.5px; }
.repo-actions { display: flex; gap: 6px; flex: none; }
.repo-add-card { padding: 14px; border: 1px solid var(--fc-border); border-radius: 12px; background: var(--fc-surface-2); }
.repo-mode-tabs { display: flex; gap: 6px; margin-bottom: 13px; padding: 3px; width: fit-content; border-radius: 9px; background: var(--fc-surface-3); }
.repo-mode-tabs button { height: 29px; padding: 0 11px; display: inline-flex; align-items: center; gap: 5px; border: 0; border-radius: 7px; background: transparent; color: var(--fc-muted); cursor: pointer; }
.repo-mode-tabs button.active { background: var(--fc-surface); color: var(--fc-text); box-shadow: var(--fc-shadow-sm); }
.project-edit-tabs { margin-bottom: 14px; }
.project-config-stack { display: grid; gap: 12px; }
.project-config-section { padding: 13px; border: 1px solid var(--fc-border); border-radius: 12px; background: var(--fc-surface); }
.project-config-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 11px; padding-bottom: 9px; border-bottom: 1px solid var(--fc-border); }
.project-config-head > div { display: flex; flex-direction: column; gap: 2px; }
.project-config-head b { font-size: 12.5px; }
.project-config-head small { color: var(--fc-muted); font-size: 10px; }
@media (max-width: 1000px) { .project-stats { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 600px) { .project-grid { grid-template-columns: 1fr; } .project-stats { grid-template-columns: 1fr; } }
</style>
