<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import { apiFetch } from '../services/api'

interface ProjectRow { id: string; projectKey: string; name: string; description?: string; status: string; defaultBranch: string }
interface Capability { id: string; name: string; available: boolean; version?: string; message?: string; credentialAvailable: boolean; engine: string }
interface ConversationRow { id: string; projectId: string; title: string; executorKind: string; modelCode?: string; updatedAt?: string; messageCount?: number; requirementId?: string }
interface ConversationSession { id: string; projectId: string; title: string; executorKind: string; modelCode?: string; requirementId?: string; workspacePath?: string; updatedAt?: string }
interface ConversationMessage { id: string; role: string; content: string; activity?: string; usage?: string; createdAt?: string }
interface ConversationDetail { session: ConversationSession; messages: ConversationMessage[] }
interface RequirementDetail { requirement: { id: string; requirementKey: string; title: string; requirementType: string; priority: string; status: string; currentVersionNo: number }; currentVersion?: { rawInput?: Record<string, unknown>; acceptanceCriteria?: unknown[] }; versions?: unknown[] }
interface RepositoryRow { id: string; provider: string; projectPath: string; localPath?: string; cloneUrl: string; defaultBranch: string; status: string; primary: boolean }
interface WorkflowRow { id: string; workflowCode: string; name: string; category: string; projectId?: string }
interface VersionRow { id: string; versionNo: number; status: string }
interface WorkflowOption { workflowId: string; workflowName: string; versionId: string; versionNo: number }
interface CliModelOption { modelCode: string; displayName: string; description?: string }
interface CliModelCatalog { cliKind: string; defaultModel?: string; models: CliModelOption[]; source?: string }

const router = useRouter()
const projects = ref<ProjectRow[]>([])
const capabilities = ref<Capability[]>([])
const modelCatalogs = ref<CliModelCatalog[]>([])
const conversations = ref<ConversationRow[]>([])
const repositories = ref<RepositoryRow[]>([])
const selectedRepositoryIds = ref<string[]>([])
const workflowOptions = ref<WorkflowOption[]>([])
const selectedProjectId = ref('')
const selectedConversationId = ref('')
const selectedExecutor = ref('codex')
const modelCode = ref('')
const selectedWorkflowVersionId = ref('')
const conversationDetail = ref<ConversationDetail | null>(null)
const taskDetail = ref<RequirementDetail | null>(null)
const messageText = ref('')
const busy = ref(false)
const loading = ref(false)
const error = ref('')
const notice = ref('')
const messageScroll = ref<HTMLElement | null>(null)

const selectedProject = computed(() => projects.value.find((item) => item.id === selectedProjectId.value) ?? null)
const selectedCapability = computed(() => capabilities.value.find((item) => item.id === selectedExecutor.value) ?? null)
const activeModelCatalog = computed(() => modelCatalogs.value.find((item) => item.cliKind === selectedExecutor.value) ?? null)
const activeModelOptions = computed<CliModelOption[]>(() => {
  const options = activeModelCatalog.value?.models ?? []
  if (modelCode.value && !options.some((item) => item.modelCode === modelCode.value)) {
    return [...options, { modelCode: modelCode.value, displayName: modelCode.value, description: '当前会话使用的模型' }]
  }
  return options
})
const defaultModelLabel = computed(() => activeModelCatalog.value?.defaultModel ? 'CLI 默认模型（' + activeModelCatalog.value.defaultModel + '）' : 'CLI 默认模型')
const messages = computed(() => conversationDetail.value?.messages ?? [])
const activeConversation = computed(() => conversations.value.find((item) => item.id === selectedConversationId.value) ?? null)
const canSend = computed(() => Boolean(messageText.value.trim()) && !busy.value && Boolean(selectedProjectId.value))
const canCreateTask = computed(() => Boolean(selectedConversationId.value) && messages.value.length > 0 && !busy.value)
const canRun = computed(() => Boolean(taskDetail.value && selectedWorkflowVersionId.value) && !busy.value)
const starterPrompts = [
  '新建一个个人博客站点，包含文章列表、文章详情、标签筛选、响应式样式和自动化测试。',
  '修复登录偶发超时问题，增加重试与超时测试，并在完成后提交到当前本地 Git 仓库。',
  '给现有项目增加一个任务看板页面，支持状态流转、搜索和本地构建验证。',
]

watch(selectedProjectId, async (value) => {
  if (!value) return
  localStorage.setItem('forgecore.projectId', value)
  selectedConversationId.value = ''
  conversationDetail.value = null
  taskDetail.value = null
  selectedWorkflowVersionId.value = ''
  selectedRepositoryIds.value = []
  await Promise.all([loadConversations(), loadRepositories(), loadWorkflowOptions()])
})

function executorChanged() {
  modelCode.value = ''
}

onMounted(async () => {
  try {
    const [projectRows, capabilityRows, modelCatalogRows] = await Promise.all([
      apiFetch<ProjectRow[]>('/api/v1/projects'),
      apiFetch<Capability[]>('/api/v1/assistant/capabilities'),
      apiFetch<CliModelCatalog[]>('/api/v1/assistant/cli-models').catch(() => [] as CliModelCatalog[]),
    ])
    projects.value = projectRows
    capabilities.value = capabilityRows
    modelCatalogs.value = modelCatalogRows
    const preferred = capabilityRows.find((item) => item.id === 'codex' && item.available) ?? capabilityRows.find((item) => item.available) ?? capabilityRows[0]
    if (preferred) selectedExecutor.value = preferred.id
    const savedProject = localStorage.getItem('forgecore.projectId')
    selectedProjectId.value = projectRows.find((item) => item.id === savedProject)?.id ?? projectRows[0]?.id ?? ''
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载工作台失败'
  }
})

async function loadConversations() {
  if (!selectedProjectId.value) return
  try {
    conversations.value = await apiFetch<ConversationRow[]>('/api/v1/assistant/conversations?projectId=' + encodeURIComponent(selectedProjectId.value))
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载对话失败'
  }
}

async function loadRepositories() {
  if (!selectedProjectId.value) return
  try {
    repositories.value = await apiFetch<RepositoryRow[]>('/api/v1/projects/' + selectedProjectId.value + '/repositories')
    const available = new Set(repositories.value.map((repo) => repo.id))
    selectedRepositoryIds.value = selectedRepositoryIds.value.filter((id) => available.has(id))
    if (!selectedRepositoryIds.value.length && repositories.value.length) {
      const preferred = repositories.value.find((repo) => repo.primary) ?? repositories.value[0]
      selectedRepositoryIds.value = [preferred.id]
    }
  } catch {
    repositories.value = []
    selectedRepositoryIds.value = []
  }
}

async function loadWorkflowOptions() {
  if (!selectedProjectId.value) return
  try {
    const workflows = await apiFetch<WorkflowRow[]>('/api/v1/workflows')
    const visible = workflows.filter((item) => !item.projectId || item.projectId === selectedProjectId.value)
    const nested = await Promise.all(visible.map(async (workflow) => {
      const versions = await apiFetch<VersionRow[]>('/api/v1/workflows/' + workflow.id + '/versions')
      return versions.filter((version) => version.status === 'published').map((version) => ({
        workflowId: workflow.id,
        workflowName: workflow.name,
        versionId: version.id,
        versionNo: version.versionNo,
      }))
    }))
    workflowOptions.value = nested.flat().sort((a, b) => (a.workflowName.includes('本地') ? -1 : 0) - (b.workflowName.includes('本地') ? -1 : 0))
    selectedWorkflowVersionId.value = workflowOptions.value[0]?.versionId ?? ''
  } catch {
    workflowOptions.value = []
    selectedWorkflowVersionId.value = ''
  }
}

function newConversation() {
  selectedConversationId.value = ''
  conversationDetail.value = null
  taskDetail.value = null
  messageText.value = ''
  error.value = ''
  notice.value = ''
}

async function selectConversation(row: ConversationRow) {
  selectedConversationId.value = row.id
  error.value = ''
  loading.value = true
  try {
    const detail = await apiFetch<ConversationDetail>('/api/v1/assistant/conversations/' + row.id)
    applyConversation(detail)
    if (detail.session.requirementId) await loadTask(detail.session.requirementId)
    else taskDetail.value = null
    await scrollBottom()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载对话失败'
  } finally {
    loading.value = false
  }
}

function applyConversation(detail: ConversationDetail) {
  conversationDetail.value = detail
  selectedConversationId.value = detail.session.id
  if (detail.session.executorKind) selectedExecutor.value = detail.session.executorKind
  modelCode.value = detail.session.modelCode ?? ''
}

async function loadTask(requirementId: string) {
  try {
    taskDetail.value = await apiFetch<RequirementDetail>('/api/v1/requirements/' + requirementId)
  } catch {
    taskDetail.value = null
  }
}

async function saveConversationConfig() {
  if (!selectedConversationId.value || !conversationDetail.value) return
  const detail = await apiFetch<ConversationDetail>('/api/v1/assistant/conversations/' + selectedConversationId.value, {
    method: 'PATCH',
    body: JSON.stringify({ executorKind: selectedExecutor.value, modelCode: modelCode.value }),
  })
  applyConversation(detail)
}

async function sendMessage() {
  if (!canSend.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  const content = messageText.value.trim()
  try {
    if (!selectedConversationId.value) {
      const created = await apiFetch<ConversationDetail>('/api/v1/assistant/conversations', {
        method: 'POST',
        body: JSON.stringify({ projectId: selectedProjectId.value, executorKind: selectedExecutor.value, modelCode: modelCode.value || undefined }),
      })
      applyConversation(created)
    } else {
      await saveConversationConfig()
    }
    messageText.value = ''
    const detail = await apiFetch<ConversationDetail>('/api/v1/assistant/conversations/' + selectedConversationId.value + '/messages', {
      method: 'POST',
      body: JSON.stringify({ content }),
    })
    applyConversation(detail)
    await loadConversations()
    if (detail.session.requirementId) await loadTask(detail.session.requirementId)
    await scrollBottom()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '发送失败'
  } finally {
    busy.value = false
  }
}

async function createTask() {
  if (!canCreateTask.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    taskDetail.value = await apiFetch<RequirementDetail>('/api/v1/assistant/conversations/' + selectedConversationId.value + '/create-task', {
      method: 'POST',
      body: '{}',
    })
    const detail = await apiFetch<ConversationDetail>('/api/v1/assistant/conversations/' + selectedConversationId.value)
    applyConversation(detail)
    await loadConversations()
    notice.value = '已从对话创建任务，下一步可以启动真实流程运行。'
    await scrollBottom()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '创建任务失败'
  } finally {
    busy.value = false
  }
}

async function runTask() {
  if (!canRun.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const run = await apiFetch<{ id: string }>('/api/v1/assistant/conversations/' + selectedConversationId.value + '/run', {
      method: 'POST',
      body: JSON.stringify({ workflowVersionId: selectedWorkflowVersionId.value, displayName: taskDetail.value?.requirement.title, selectedRepositories: selectedRepositoryIds.value }),
    })
    await router.push({ path: '/runs', query: { runId: run.id } })
  } catch (e) {
    error.value = e instanceof Error ? e.message : '启动运行失败'
  } finally {
    busy.value = false
  }
}

async function removeConversation() {
  if (!selectedConversationId.value) return
  try {
    await apiFetch('/api/v1/assistant/conversations/' + selectedConversationId.value, { method: 'DELETE' })
    newConversation()
    await loadConversations()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '删除对话失败'
  }
}

async function scrollBottom() {
  await nextTick()
  if (messageScroll.value) messageScroll.value.scrollTop = messageScroll.value.scrollHeight
}

function useStarter(text: string) {
  messageText.value = text
  nextTick(() => {
    const input = document.querySelector<HTMLTextAreaElement>('.wb-composer textarea')
    input?.focus()
  })
}

function formatTime(value?: string) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  return date.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}

function messageMeta(message: ConversationMessage) {
  if (!message.activity) return ''
  try {
    const activity = JSON.parse(message.activity)
    return [activity.provider, activity.failed ? '失败' : ''].filter(Boolean).join(' · ')
  } catch {
    return ''
  }
}

function taskDescription() {
  const raw = taskDetail.value?.currentVersion?.rawInput
  if (!raw) return ''
  const description = raw.description
  return typeof description === 'string' ? description : ''
}

function taskAcceptance() {
  const raw = taskDetail.value?.currentVersion?.rawInput
  const value = raw?.acceptanceCriteria
  if (Array.isArray(value)) return value.map(String)
  if (Array.isArray(taskDetail.value?.currentVersion?.acceptanceCriteria)) return taskDetail.value?.currentVersion?.acceptanceCriteria?.map(String) ?? []
  return []
}

const statusLabels: Record<string, string> = {
  draft: '草稿', analyzing: '分析中', in_progress: '进行中', completed: '已完成', rejected: '已拒绝',
  cancelled: '已取消', active: '可用', invalid: '不可用', published: '已发布', waiting_approval: '待确认', approved: '已批准',
}
function statusLabel(status: string) { return statusLabels[status] ?? status }
</script>

<template>
  <div class="wb-page">
    <aside class="wb-history fc-card">
      <div class="wb-history-head">
        <div>
          <b>对话</b>
          <small>{{ conversations.length }} 条会话</small>
        </div>
        <button class="fc-icon-btn" title="新对话" @click="newConversation">
          <AppIcon name="plus" :size="17" />
        </button>
      </div>
      <div class="wb-history-list">
        <button
          v-for="row in conversations"
          :key="row.id"
          class="wb-history-item"
          :class="{ active: row.id === selectedConversationId }"
          @click="selectConversation(row)"
        >
          <span class="wb-history-icon"><AppIcon name="chat" :size="15" /></span>
          <span class="wb-history-copy">
            <b>{{ row.title }}</b>
            <small>{{ formatTime(row.updatedAt) }} · {{ row.messageCount ?? 0 }} 条消息</small>
          </span>
          <span v-if="row.requirementId" class="wb-task-dot" title="已创建任务" />
        </button>
        <div v-if="!conversations.length" class="wb-history-empty">
          <AppIcon name="chat" :size="22" />
          <span>还没有对话</span>
          <small>描述你的需求，Main Bot 会帮你澄清并创建任务。</small>
        </div>
      </div>
      <div class="wb-history-foot">
        <div class="wb-project-mini">
          <span class="fc-live-dot" />
          <div>
            <b>{{ selectedProject?.name ?? '未选择项目' }}</b>
            <small>{{ selectedProject?.projectKey ?? '请先创建项目' }}</small>
          </div>
        </div>
      </div>
    </aside>

    <section class="wb-chat fc-card">
      <template v-if="!conversationDetail || messages.length === 0">
        <div class="wb-empty">
          <div class="wb-emblem">
            <span class="wb-emblem-dot" />
            <span class="wb-emblem-ring" />
          </div>
          <h1>ForgeCore</h1>
          <p>把想法，变成下一步。</p>
          <div class="wb-starters">
            <button v-for="prompt in starterPrompts" :key="prompt" class="wb-starter" @click="useStarter(prompt)">
              <span>{{ prompt }}</span>
              <AppIcon name="chevronRight" :size="15" />
            </button>
          </div>
        </div>
      </template>
      <template v-else>
        <div class="wb-chat-head">
          <div>
            <b>{{ conversationDetail.session.title }}</b>
            <small>{{ activeConversation?.messageCount ?? messages.length }} 条消息 · 每个会话独立上下文</small>
          </div>
          <div class="wb-chat-head-actions">
            <span class="fc-chip accent">{{ selectedExecutor === 'deepseek-harness' ? 'DeepSeek Harness' : 'Codex CLI' }}</span>
            <button class="fc-icon-btn" title="删除对话" @click="removeConversation">
              <AppIcon name="trash" :size="16" />
            </button>
          </div>
        </div>
        <div ref="messageScroll" class="wb-messages">
          <article v-for="message in messages" :key="message.id" class="wb-message" :class="message.role">
            <div class="wb-message-avatar">
              <AppIcon v-if="message.role === 'assistant'" name="sparkles" :size="16" />
              <span v-else>你</span>
            </div>
            <div class="wb-message-body">
              <div class="wb-message-meta">
                <b>{{ message.role === 'assistant' ? 'ForgeCore Main Bot' : '你' }}</b>
                <small>{{ formatTime(message.createdAt) }}</small>
                <small v-if="messageMeta(message)">{{ messageMeta(message) }}</small>
              </div>
              <MarkdownContent v-if="message.role === 'assistant'" class="wb-message-text" :source="message.content" />
              <div v-else class="wb-message-text user-plain">{{ message.content }}</div>
            </div>
          </article>
          <article v-if="busy" class="wb-message assistant">
            <div class="wb-message-avatar"><AppIcon name="sparkles" :size="16" /></div>
            <div class="wb-message-body">
              <div class="wb-message-meta"><b>ForgeCore Main Bot</b><small>正在调用真实 Agent CLI…</small></div>
              <div class="wb-message-text wb-thinking"><span /><span /><span /></div>
            </div>
          </article>
        </div>
      </template>

      <div class="wb-composer-wrap">
        <div class="wb-context-row">
          <div class="wb-context-chip">
            <AppIcon name="folder" :size="15" />
            <select v-model="selectedProjectId" class="wb-inline-select">
              <option value="" disabled>选择项目</option>
              <option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</option>
            </select>
          </div>
          <div class="wb-context-chip">
            <AppIcon name="terminal" :size="15" />
            <select v-model="selectedExecutor" class="wb-inline-select" :disabled="busy" @change="executorChanged">
              <option v-for="capability in capabilities" :key="capability.id" :value="capability.id" :disabled="!capability.available">
                {{ capability.name }}{{ capability.available ? '' : '（未安装）' }}
              </option>
            </select>
          </div>
          <div class="wb-context-chip wb-model-chip" :title="activeModelCatalog?.source || '当前 CLI 可用模型'">
            <AppIcon name="sparkles" :size="15" />
            <select v-model="modelCode" class="wb-inline-select wb-model-select" :disabled="busy" aria-label="选择模型">
              <option value="">{{ defaultModelLabel }}</option>
              <option v-for="model in activeModelOptions" :key="model.modelCode" :value="model.modelCode">
                {{ model.displayName || model.modelCode }}<template v-if="model.displayName && model.displayName !== model.modelCode">（{{ model.modelCode }}）</template>
              </option>
            </select>
          </div>
        </div>
        <div class="wb-composer">
          <textarea
            v-model="messageText"
            rows="3"
            placeholder="描述一个真实需求，例如：新建一个博客站点，包含文章列表、详情、标签和自动化测试……"
            :disabled="busy"
            @keydown.enter.exact.prevent="sendMessage"
          />
          <div class="wb-composer-foot">
            <div class="wb-capability">
              <span class="fc-live-dot" :style="{ background: selectedCapability?.available ? 'var(--fc-success)' : 'var(--fc-error)' }" />
              <span>{{ selectedCapability ? selectedCapability.name + (selectedCapability.available ? ' 已就绪' : ' 不可用') : '选择执行器' }}</span>
              <small v-if="selectedCapability?.credentialAvailable">凭据已配置</small>
            </div>
            <button class="wb-send" :disabled="!canSend" title="发送" @click="sendMessage">
              <AppIcon :name="busy ? 'stop' : 'send'" :size="18" />
            </button>
          </div>
        </div>
        <small class="wb-composer-hint">Enter 发送，Shift + Enter 换行。Agent 会在真实本地 CLI 中处理当前对话。</small>
      </div>
    </section>

    <aside class="wb-task fc-card">
      <div class="wb-task-head">
        <div>
          <b>任务与运行</b>
          <small>从对话到真实交付</small>
        </div>
        <span class="fc-chip" :class="{ success: taskDetail }">{{ taskDetail ? '已建任务' : '待建任务' }}</span>
      </div>
      <div v-if="error" class="fc-alert">{{ error }}</div>
      <div v-if="notice" class="fc-alert success">{{ notice }}</div>

      <div class="wb-task-section">
        <div class="wb-task-label">当前项目</div>
        <div v-if="selectedProject" class="wb-project-card">
          <div class="wb-project-avatar">{{ selectedProject.name.slice(0, 1) }}</div>
          <div class="wb-project-copy">
            <b>{{ selectedProject.name }}</b>
            <small>{{ selectedProject.projectKey }} · {{ selectedProject.defaultBranch }}</small>
          </div>
          <span class="fc-status" :class="selectedProject.status">{{ statusLabel(selectedProject.status) }}</span>
        </div>
        <div v-else class="wb-empty-inline">请先在工作台中选择或创建一个项目。</div>
      </div>

      <div class="wb-task-section">
        <div class="wb-task-label">本地 Git 仓库</div>
        <div v-if="repositories.length" class="wb-repo-list">
          <div v-for="repo in repositories" :key="repo.id" class="wb-repo-item">
            <span class="wb-repo-icon"><AppIcon name="git" :size="15" /></span>
            <div class="wb-repo-copy">
              <b>{{ repo.localPath || repo.cloneUrl }}</b>
              <small>{{ repo.provider === 'local' ? '本地 Git' : 'GitLab' }} · {{ repo.defaultBranch }}</small>
            </div>
            <span class="fc-chip" :class="repo.status === 'active' ? 'success' : 'error'">{{ repo.status === 'active' ? '已连接' : '异常' }}</span>
          </div>
        </div>
        <div v-else class="wb-empty-inline">
          尚未绑定仓库。到 <router-link to="/projects">项目与本地 Git</router-link> 初始化一个本地 Git 项目，流程才能提交代码。
        </div>
        <div v-if="repositories.length > 1" class="wb-repo-picker">
          <small>本次运行使用的仓库（可多选）</small>
          <label v-for="repo in repositories" :key="'pick-' + repo.id" class="wb-repo-option">
            <input v-model="selectedRepositoryIds" type="checkbox" :value="repo.id" />
            <span>{{ repo.localPath || repo.cloneUrl }}</span>
          </label>
          <em v-if="!selectedRepositoryIds.length">未勾选时默认使用主仓库</em>
        </div>
      </div>

      <div class="wb-task-section">
        <div class="wb-task-heading-row">
          <div class="wb-task-label">任务</div>
          <button class="fc-btn small soft" :disabled="!canCreateTask" @click="createTask">
            <AppIcon name="sparkles" :size="13" />
            从对话创建任务
          </button>
        </div>
        <div v-if="taskDetail" class="wb-requirement-card">
          <div class="wb-requirement-top">
            <span class="fc-chip accent">{{ taskDetail.requirement.requirementKey }}</span>
            <span class="fc-status" :class="taskDetail.requirement.status">{{ statusLabel(taskDetail.requirement.status) }}</span>
          </div>
          <b>{{ taskDetail.requirement.title }}</b>
          <MarkdownContent class="wb-requirement-description" compact :source="taskDescription() || '任务将根据对话上下文执行。'" />
          <div v-if="taskAcceptance().length" class="wb-ac-list">
            <small>验收标准</small>
            <ul>
              <li v-for="(item, index) in taskAcceptance()" :key="index">{{ item }}</li>
            </ul>
          </div>
        </div>
        <div v-else class="wb-empty-inline">
          先和 Main Bot 澄清需求，然后点击“从对话创建任务”。创建后会在需求中心出现一条真实任务。
        </div>
      </div>

      <div class="wb-task-section">
        <div class="wb-task-label">启动真实流程</div>
        <div class="fc-field">
          <label>已发布的流程版本</label>
          <select v-model="selectedWorkflowVersionId" class="fc-select">
            <option value="">请选择已发布流程</option>
            <option v-for="option in workflowOptions" :key="option.versionId" :value="option.versionId">
              {{ option.workflowName }} · v{{ option.versionNo }}
            </option>
          </select>
        </div>
        <div v-if="!workflowOptions.length" class="wb-empty-inline wb-top-gap">
          当前项目还没有已发布流程。先到 <router-link to="/workflows">流程编排</router-link> 使用模板创建。
        </div>
        <button class="fc-btn primary block wb-run-button" :disabled="!canRun" @click="runTask">
          <AppIcon name="play" :size="15" />
          运行流程
        </button>
        <small class="wb-run-hint">运行将调用真实 Agent CLI，在工作区中修改/新建项目文件，并通过本地 Git 提交和验证。</small>
      </div>
    </aside>
  </div>
</template>

<style scoped>
.wb-page {
  height: 100%;
  min-height: 620px;
  display: grid;
  grid-template-columns: 246px minmax(0, 1fr) 326px;
  gap: 14px;
}
.wb-history, .wb-chat, .wb-task { min-height: 0; overflow: hidden; display: flex; flex-direction: column; }
.wb-history { background: var(--fc-surface); }
.wb-history-head, .wb-chat-head, .wb-task-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 15px 16px; border-bottom: 1px solid var(--fc-border); }
.wb-history-head > div, .wb-task-head > div { display: flex; flex-direction: column; gap: 2px; }
.wb-history-head b, .wb-task-head b { font-size: 13.5px; }
.wb-history-head small, .wb-task-head small { color: var(--fc-muted); font-size: 10.5px; }
.wb-history-list { flex: 1; overflow-y: auto; padding: 8px; }
.wb-history-item { width: 100%; display: flex; align-items: center; gap: 9px; padding: 9px 8px; border: 1px solid transparent; border-radius: 10px; background: transparent; color: var(--fc-text); text-align: left; cursor: pointer; }
.wb-history-item:hover { background: var(--fc-hover); }
.wb-history-item.active { background: var(--fc-selected); border-color: color-mix(in srgb, var(--fc-accent) 22%, var(--fc-border)); }
.wb-history-icon { width: 28px; height: 28px; display: grid; place-items: center; flex: none; border-radius: 8px; background: var(--fc-surface-3); color: var(--fc-muted); }
.wb-history-item.active .wb-history-icon { background: var(--fc-accent-soft); color: var(--fc-accent); }
.wb-history-copy { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.wb-history-copy b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12px; font-weight: 550; }
.wb-history-copy small { color: var(--fc-muted); font-size: 10px; }
.wb-task-dot { width: 7px; height: 7px; flex: none; border-radius: 50%; background: var(--fc-success); }
.wb-history-empty { padding: 30px 14px; display: flex; flex-direction: column; align-items: center; gap: 8px; color: var(--fc-muted-2); text-align: center; }
.wb-history-empty span { color: var(--fc-muted); font-size: 12px; }
.wb-history-empty small { font-size: 10.5px; line-height: 1.6; }
.wb-history-foot { padding: 12px 14px; border-top: 1px solid var(--fc-border); }
.wb-project-mini { display: flex; align-items: center; gap: 9px; }
.wb-project-mini > div { min-width: 0; display: flex; flex-direction: column; }
.wb-project-mini b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 11.5px; }
.wb-project-mini small { color: var(--fc-muted); font-size: 10px; }

.wb-chat { background: var(--fc-surface); position: relative; }
.wb-empty { flex: 1; min-height: 0; overflow-y: auto; display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 40px 30px 20px; text-align: center; }
.wb-emblem { position: relative; width: 64px; height: 64px; margin-bottom: 14px; border-radius: 20px; background: var(--fc-accent-soft); }
.wb-emblem-dot { position: absolute; left: 15px; top: 15px; width: 16px; height: 16px; border-radius: 50%; background: var(--fc-accent); }
.wb-emblem-ring { position: absolute; right: 11px; bottom: 11px; width: 25px; height: 25px; border: 4px solid var(--fc-purple); border-radius: 50%; }
.wb-empty h1 { margin: 0; font-size: 30px; letter-spacing: -.7px; }
.wb-empty p { margin: 8px 0 24px; color: var(--fc-muted); font-size: 13px; }
.wb-starters { width: min(100%, 600px); display: grid; gap: 8px; }
.wb-starter { width: 100%; display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 14px; border: 1px solid var(--fc-border); border-radius: 12px; background: var(--fc-surface); color: var(--fc-text-2); text-align: left; cursor: pointer; transition: border-color .15s, box-shadow .15s, transform .15s; }
.wb-starter:hover { border-color: color-mix(in srgb, var(--fc-accent) 38%, var(--fc-border)); box-shadow: var(--fc-shadow-sm); transform: translateY(-1px); }
.wb-chat-head { flex: none; }
.wb-chat-head > div:first-child { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.wb-chat-head b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; }
.wb-chat-head small { color: var(--fc-muted); font-size: 10.5px; }
.wb-chat-head-actions { display: flex; align-items: center; gap: 6px; }
.wb-messages { flex: 1; overflow-y: auto; padding: 20px 22px 12px; display: flex; flex-direction: column; gap: 18px; }
.wb-message { display: flex; gap: 11px; max-width: 90%; }
.wb-message.user { align-self: flex-end; flex-direction: row-reverse; }
.wb-message-avatar { width: 30px; height: 30px; display: grid; place-items: center; flex: none; border-radius: 10px; background: var(--fc-accent-soft); color: var(--fc-accent); font-size: 11px; font-weight: 700; }
.wb-message.user .wb-message-avatar { background: #2f3442; color: #fff; }
.wb-message-body { min-width: 0; display: flex; flex-direction: column; gap: 5px; }
.wb-message.user .wb-message-body { align-items: flex-end; }
.wb-message-meta { display: flex; align-items: center; gap: 7px; color: var(--fc-muted); font-size: 10.5px; }
.wb-message-meta b { color: var(--fc-text-2); font-size: 11px; }
.wb-message-text { padding: 11px 13px; border: 1px solid var(--fc-border); border-radius: 4px 13px 13px 13px; background: var(--fc-surface-2); color: var(--fc-text); white-space: pre-wrap; word-break: break-word; line-height: 1.72; font-size: 12.5px; }
.wb-message.user .wb-message-text { border-radius: 13px 4px 13px 13px; border-color: transparent; background: var(--fc-accent-soft); color: var(--fc-text); }
.wb-message-text.fc-markdown { white-space: normal; }
.wb-message-text.fc-markdown > :first-child { margin-top: 0; }
.wb-message-text.fc-markdown > :last-child { margin-bottom: 0; }
.wb-message-text.user-plain { white-space: pre-wrap; }
.wb-thinking { display: flex; align-items: center; gap: 5px; min-width: 66px; }
.wb-thinking span { width: 6px; height: 6px; border-radius: 50%; background: var(--fc-accent); animation: wbDot 1.1s infinite ease-in-out; }
.wb-thinking span:nth-child(2) { animation-delay: .16s; }
.wb-thinking span:nth-child(3) { animation-delay: .32s; }
@keyframes wbDot { 0%, 80%, 100% { opacity: .25; transform: translateY(0); } 40% { opacity: 1; transform: translateY(-3px); } }
.wb-composer-wrap { flex: none; padding: 12px 16px 14px; border-top: 1px solid var(--fc-border); background: var(--fc-surface); }
.wb-context-row { display: flex; align-items: center; gap: 7px; margin-bottom: 8px; flex-wrap: wrap; }
.wb-context-chip { height: 30px; display: inline-flex; align-items: center; gap: 6px; padding: 0 8px; border: 1px solid var(--fc-border); border-radius: 8px; background: var(--fc-surface); color: var(--fc-muted); }
.wb-inline-select { max-width: 170px; border: 0; outline: 0; background: transparent; color: var(--fc-text-2); font-size: 11.5px; }
.wb-model-chip { min-width: 0; max-width: 280px; }
.wb-model-select { max-width: 250px; }
.wb-composer { overflow: hidden; border: 1px solid var(--fc-border-strong); border-radius: 14px; background: var(--fc-surface); box-shadow: 0 2px 8px rgba(15, 23, 42, .04); }
.wb-composer:focus-within { border-color: color-mix(in srgb, var(--fc-accent) 55%, var(--fc-border)); box-shadow: 0 0 0 3px color-mix(in srgb, var(--fc-accent) 11%, transparent); }
.wb-composer textarea { width: 100%; min-height: 76px; max-height: 170px; resize: vertical; border: 0; outline: 0; padding: 12px 14px 6px; background: transparent; color: var(--fc-text); font-size: 13px; line-height: 1.65; }
.wb-composer-foot { display: flex; align-items: center; justify-content: space-between; padding: 6px 8px 8px 12px; }
.wb-capability { display: flex; align-items: center; gap: 6px; color: var(--fc-muted); font-size: 10.5px; }
.wb-capability small { padding-left: 6px; border-left: 1px solid var(--fc-border); color: var(--fc-muted-2); }
.wb-send { width: 34px; height: 34px; display: grid; place-items: center; border: 0; border-radius: 10px; background: var(--fc-accent); color: #fff; cursor: pointer; }
.wb-send:disabled { opacity: .35; cursor: default; }
.wb-composer-hint { display: block; margin-top: 7px; color: var(--fc-muted-2); font-size: 10px; }

.wb-task { background: var(--fc-surface); overflow-y: auto; }
.wb-task-head { flex: none; }
.wb-task-section { padding: 14px 15px; border-bottom: 1px solid var(--fc-border); }
.wb-task-section:last-child { border-bottom: 0; }
.wb-task-label { margin-bottom: 9px; color: var(--fc-muted); font-size: 11px; font-weight: 600; letter-spacing: .02em; }
.wb-task-heading-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 9px; }
.wb-task-heading-row .wb-task-label { margin: 0; }
.wb-project-card, .wb-repo-item { display: flex; align-items: center; gap: 9px; padding: 10px; border: 1px solid var(--fc-border); border-radius: 11px; background: var(--fc-surface-2); }
.wb-project-avatar { width: 30px; height: 30px; display: grid; place-items: center; flex: none; border-radius: 9px; background: var(--fc-accent-soft); color: var(--fc-accent); font-weight: 700; }
.wb-project-copy, .wb-repo-copy { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.wb-project-copy b, .wb-repo-copy b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12px; }
.wb-project-copy small, .wb-repo-copy small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 10px; }
.wb-repo-list { display: grid; gap: 7px; }
.wb-repo-item { padding: 8px 9px; }
.wb-repo-picker { display: grid; gap: 5px; margin-top: 8px; padding: 9px 10px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); }
.wb-repo-picker > small { color: var(--fc-muted); font-size: 10px; }
.wb-repo-picker > em { color: var(--fc-warning); font-size: 9.5px; font-style: normal; }
.wb-repo-option { display: flex; align-items: flex-start; gap: 7px; color: var(--fc-text-2); font-size: 10.5px; line-height: 1.45; cursor: pointer; }
.wb-repo-option input { margin-top: 1px; accent-color: var(--fc-accent); }
.wb-repo-option span { min-width: 0; overflow-wrap: anywhere; }
.wb-repo-icon { width: 28px; height: 28px; display: grid; place-items: center; flex: none; border-radius: 8px; background: var(--fc-surface-3); color: var(--fc-muted); }
.wb-requirement-card { padding: 11px; border: 1px solid color-mix(in srgb, var(--fc-accent) 22%, var(--fc-border)); border-radius: 11px; background: linear-gradient(180deg, var(--fc-accent-soft), var(--fc-surface)); }
.wb-requirement-top { display: flex; align-items: center; justify-content: space-between; gap: 6px; margin-bottom: 8px; }
.wb-requirement-card b { display: block; font-size: 12.5px; line-height: 1.5; }
.wb-requirement-description { max-height: 104px; overflow: hidden; margin-top: 6px; color: var(--fc-muted); font-size: 11px; line-height: 1.65; }
.wb-requirement-description :deep(p) { margin: 0 0 5px; }
.wb-requirement-description :deep(h2), .wb-requirement-description :deep(h3), .wb-requirement-description :deep(h4) { margin: 6px 0 4px; color: var(--fc-text-2); font-size: 11.5px; }
.wb-ac-list { margin-top: 9px; padding-top: 8px; border-top: 1px solid var(--fc-border); }
.wb-ac-list small { color: var(--fc-muted); font-size: 10px; }
.wb-ac-list ul { margin: 5px 0 0; padding-left: 16px; color: var(--fc-text-2); font-size: 10.5px; line-height: 1.65; }
.wb-empty-inline { padding: 10px; border: 1px dashed var(--fc-border-strong); border-radius: 10px; color: var(--fc-muted); font-size: 11px; line-height: 1.65; background: var(--fc-surface-2); }
.wb-empty-inline a { color: var(--fc-accent); }
.wb-top-gap { margin-top: 8px; }
.wb-run-button { margin-top: 11px; height: 36px; }
.wb-run-hint { display: block; margin-top: 8px; color: var(--fc-muted-2); font-size: 10px; line-height: 1.55; }

@media (max-width: 1380px) {
  .wb-page { grid-template-columns: 210px minmax(0, 1fr) 290px; }
}
@media (max-width: 1120px) {
  .wb-page { grid-template-columns: 1fr; height: auto; min-height: 0; }
  .wb-history { max-height: 240px; }
  .wb-chat { min-height: 620px; }
  .wb-task { overflow: visible; }
}
</style>
