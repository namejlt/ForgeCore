<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import { apiBlob, apiFetch } from '../services/api'
import { actionLabel as translateAction, artifactTypeLabel, decisionLabel, resourceTypeLabel, statusLabel as translateStatus } from '../utils/labels'

interface ProjectRow { id: string; name: string; projectKey: string }
interface WorkflowRow { id: string; name: string; workflowCode: string; projectId?: string }
interface VersionRow { id: string; versionNo: number; status: string }
interface RequirementRow { id: string; requirementKey: string; title: string; status: string }
interface RepositoryRow { id: string; projectPath: string; localPath?: string; cloneUrl: string; provider: string }
interface RunRow {
  id: string; projectId: string; workflowVersionId: string; workflowId?: string; requirementId?: string
  displayName: string; status: string; currentNodeKey?: string; createdAt?: string; startedAt?: string
  completedAt?: string; totalTokens?: number; totalCost?: number
}
interface RunNodeRow {
  id: string; nodeKey: string; nodeType: string; iterationNo?: number; status: string; retryCount?: number
  inputSnapshot?: unknown; outputSnapshot?: unknown; errorCode?: string; errorMessage?: string
  startedAt?: string; completedAt?: string
}
interface RunEventRow { id: string; action: string; resourceType?: string; resourceId?: string; occurredAt?: string; metadata?: unknown }
interface RunArtifactRow { id: string; runId?: string; artifactKey: string; artifactType: string; name: string; versionNo?: number; contentType?: string; downloadUrl?: string; sourceNodeKey?: string; createdAt?: string }

const route = useRoute()
const router = useRouter()
const projects = ref<ProjectRow[]>([])
const workflows = ref<WorkflowRow[]>([])
const versions = ref<VersionRow[]>([])
const requirements = ref<RequirementRow[]>([])
const repositories = ref<RepositoryRow[]>([])
const runs = ref<RunRow[]>([])
const selectedRunId = ref('')
const detail = ref<RunRow | null>(null)
const nodes = ref<RunNodeRow[]>([])
const events = ref<RunEventRow[]>([])
const runArtifacts = ref<RunArtifactRow[]>([])
const artifactOpen = ref(false)
const artifactPreview = reactive({ name: '', loading: false, error: '', text: '', contentType: '' })
const workflowNodeCount = ref(0)
const workflowNodeOrder = ref<string[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const createOpen = ref(false)
const search = ref('')
const filterProject = ref('')
const filterStatus = ref('')
const createForm = reactive({
  projectId: '', workflowId: '', workflowVersionId: '', requirementId: '',
  repositoryId: '', displayName: '', prompt: '',
})
let pollTimer: number | undefined

const selectedRun = computed(() => detail.value ?? runs.value.find((item) => item.id === selectedRunId.value) ?? null)
const filteredRuns = computed(() => runs.value.filter((item) => {
  if (filterProject.value && item.projectId !== filterProject.value) return false
  if (filterStatus.value && item.status !== filterStatus.value) return false
  const keyword = search.value.trim().toLowerCase()
  if (keyword && !(item.displayName + ' ' + item.id + ' ' + projectName(item.projectId)).toLowerCase().includes(keyword)) return false
  return true
}))
const completedNodes = computed(() => nodes.value.filter((item) => ['succeeded','skipped'].includes(item.status)).length)
const totalNodes = computed(() => Math.max(workflowNodeCount.value, completedNodes.value, 1))
const orderedNodes = computed(() => {
  if (!workflowNodeOrder.value.length) return nodes.value
  const order = new Map(workflowNodeOrder.value.map((key, index) => [key, index]))
  return [...nodes.value].sort((left, right) => (order.get(left.nodeKey) ?? Number.MAX_SAFE_INTEGER) - (order.get(right.nodeKey) ?? Number.MAX_SAFE_INTEGER))
})
const progressPercent = computed(() => Math.round(completedNodes.value / totalNodes.value * 100))
const activeStatus = computed(() => Boolean(selectedRun.value && ['queued','running','waiting_approval'].includes(selectedRun.value.status)))
const unfinishedNodes = computed(() => nodes.value.filter((node) => ['pending','ready','running','waiting_approval','failed','blocked'].includes(node.status)))
const projectionMismatch = computed(() => selectedRun.value?.status === 'completed' && unfinishedNodes.value.length > 0)
const createVersions = computed(() => versions.value.filter((item) => item.status === 'published'))
const retryNodeKey = computed(() => selectedRun.value?.currentNodeKey || nodes.value.find((item) => ['failed','blocked'].includes(item.status))?.nodeKey || '')
const createRequirements = computed(() => requirements.value)
const createWorkflows = computed(() => workflows.value.filter((item) => !item.projectId || item.projectId === createForm.projectId))

const nodeTypeLabels: Record<string, string> = {
  start: '开始', end: '结束', agent: 'Agent', human_gate: '人工确认', quality_gate: '质量门禁', test: '测试',
  build: '构建', script: '脚本', git: 'Git', command: '命令',
}
function statusLabel(status?: string, context: 'run' | 'node' = 'run') { return translateStatus(status, context) }
function nodeTypeLabel(type: string) { return nodeTypeLabels[type.toLowerCase()] ?? type }
function actionLabel(action: string) { return translateAction(action) }

onMounted(async () => {
  try {
    loading.value = true
    projects.value = await apiFetch<ProjectRow[]>('/api/v1/projects')
    await loadRuns()
    const queryRunId = typeof route.query.runId === 'string' ? route.query.runId : ''
    if (queryRunId) await openDetail(queryRunId)
    else if (runs.value.length) await openDetail(runs.value[0].id)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载运行失败'
  } finally {
    loading.value = false
  }
})
onBeforeUnmount(() => { if (pollTimer) window.clearTimeout(pollTimer) })
watch(() => route.query.runId, (value) => {
  if (typeof value === 'string' && value && value !== selectedRunId.value) openDetail(value)
})

async function loadRuns() {
  runs.value = await apiFetch<RunRow[]>('/api/v1/runs')
}

async function openDetail(id: string) {
  selectedRunId.value = id
  error.value = ''
  try {
    const [run, nodeRows, eventRows] = await Promise.all([
      apiFetch<RunRow>('/api/v1/runs/' + id),
      apiFetch<RunNodeRow[]>('/api/v1/runs/' + id + '/nodes'),
      apiFetch<RunEventRow[]>('/api/v1/runs/' + id + '/events'),
    ])
    detail.value = run
    nodes.value = nodeRows
    events.value = eventRows
    await loadRunArtifacts(run.projectId, id)
    if (route.query.runId !== id) router.replace({ path: '/runs', query: { runId: id } })
    await loadWorkflowNodeCount(run.workflowVersionId)
    schedulePoll()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载运行详情失败'
  }
}

async function loadRunArtifacts(projectId: string, runId: string) {
  try {
    const rows = await apiFetch<RunArtifactRow[]>('/api/v1/artifacts?projectId=' + encodeURIComponent(projectId))
    runArtifacts.value = rows.filter((artifact) => artifact.runId === runId)
  } catch {
    runArtifacts.value = []
  }
}

async function openArtifact(artifact: RunArtifactRow) {
  artifactPreview.name = artifact.name
  artifactPreview.contentType = artifact.contentType ?? ''
  artifactPreview.loading = true
  artifactPreview.error = ''
  artifactPreview.text = ''
  artifactOpen.value = true
  try {
    const result = await apiBlob(artifact.downloadUrl || '/api/v1/artifacts/' + artifact.id + '/content')
    let content = await result.blob.text()
    const contentType = result.contentType || artifact.contentType || ''
    if (contentType.includes('json')) {
      try {
        const fence = String.fromCharCode(96).repeat(3)
        content = fence + 'json\n' + JSON.stringify(JSON.parse(content), null, 2) + '\n' + fence
      } catch { /* keep raw */ }
    }
    artifactPreview.text = content
  } catch (e) {
    artifactPreview.error = e instanceof Error ? e.message : '读取产物失败'
  } finally {
    artifactPreview.loading = false
  }
}

async function loadWorkflowNodeCount(versionId: string) {
  try {
    const version = await apiFetch<{ spec?: { nodes?: Array<{ key?: string }> } }>('/api/v1/workflow-versions/' + versionId)
    workflowNodeCount.value = version.spec?.nodes?.length ?? 0
    workflowNodeOrder.value = (version.spec?.nodes ?? []).map((node) => node.key).filter((key): key is string => Boolean(key))
  } catch {
    workflowNodeCount.value = nodes.value.length
    workflowNodeOrder.value = []
  }
}

function schedulePoll() {
  if (pollTimer) window.clearTimeout(pollTimer)
  if (!activeStatus.value || !selectedRunId.value) return
  pollTimer = window.setTimeout(async () => {
    try {
      await Promise.all([refreshDetail(), loadRuns()])
    } catch { /* keep current state */ }
    schedulePoll()
  }, 2000)
}

async function refreshDetail() {
  if (!selectedRunId.value) return
  const id = selectedRunId.value
  const [run, nodeRows, eventRows] = await Promise.all([
    apiFetch<RunRow>('/api/v1/runs/' + id),
    apiFetch<RunNodeRow[]>('/api/v1/runs/' + id + '/nodes'),
    apiFetch<RunEventRow[]>('/api/v1/runs/' + id + '/events'),
  ])
  detail.value = run
  nodes.value = nodeRows
  events.value = eventRows
  await loadRunArtifacts(run.projectId, id)
}

async function act(action: string) {
  if (!selectedRunId.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await apiFetch('/api/v1/runs/' + selectedRunId.value + '/' + action, { method: 'POST', body: '{}' })
    await refreshDetail()
    await loadRuns()
    notice.value = action === 'reconcile' ? '运行投影已对账' : '运行状态已更新'
    schedulePoll()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '操作失败'
  } finally {
    busy.value = false
  }
}

async function retryRun(fromNodeKey?: string) {
  if (!selectedRunId.value) return
  const nodeKey = fromNodeKey || retryNodeKey.value
  if (!nodeKey) {
    error.value = '没有可重跑的失败或阻塞节点'
    return
  }
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await apiFetch('/api/v1/runs/' + selectedRunId.value + '/retry', { method: 'POST', body: JSON.stringify({ fromNodeKey: nodeKey, cascade: true }) })
    await refreshDetail()
    await loadRuns()
    notice.value = '已从节点 ' + nodeKey + ' 重新开始，后续节点将按流程快照重新执行'
    schedulePoll()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '重跑失败'
  } finally {
    busy.value = false
  }
}
async function openCreate() {
  error.value = ''
  filterProject.value = filterProject.value || projects.value[0]?.id || ''
  createForm.projectId = filterProject.value || projects.value[0]?.id || ''
  createForm.displayName = ''
  createForm.prompt = ''
  createForm.requirementId = ''
  createForm.repositoryId = ''
  createOpen.value = true
  await projectChanged()
}

async function projectChanged() {
  requirements.value = []
  repositories.value = []
  createForm.requirementId = ''
  createForm.repositoryId = ''
  if (!createForm.projectId) return
  const [reqs, repos] = await Promise.all([
    apiFetch<RequirementRow[]>('/api/v1/requirements?projectId=' + encodeURIComponent(createForm.projectId)),
    apiFetch<RepositoryRow[]>('/api/v1/projects/' + createForm.projectId + '/repositories'),
  ])
  requirements.value = reqs
  repositories.value = repos
  if (repos.length) createForm.repositoryId = repos[0].id
  const visible = createWorkflows.value
  if (!visible.some((item) => item.id === createForm.workflowId)) createForm.workflowId = visible[0]?.id ?? ''
  await workflowChanged()
}

async function workflowChanged() {
  versions.value = []
  createForm.workflowVersionId = ''
  if (!createForm.workflowId) return
  const rows = await apiFetch<VersionRow[]>('/api/v1/workflows/' + createForm.workflowId + '/versions')
  versions.value = rows
  const published = rows.filter((item) => item.status === 'published')
  createForm.workflowVersionId = published[0]?.id ?? ''
}

async function createRun() {
  error.value = ''
  if (!createForm.projectId || !createForm.workflowVersionId) {
    error.value = '请选择项目和已发布的流程版本'
    return
  }
  busy.value = true
  try {
    const created = await apiFetch<RunRow>('/api/v1/runs', {
      method: 'POST',
      body: JSON.stringify({
        projectId: createForm.projectId,
        workflowVersionId: createForm.workflowVersionId,
        requirementId: createForm.requirementId || undefined,
        displayName: createForm.displayName || 'ForgeCore 运行',
        input: { prompt: createForm.prompt || createForm.displayName || '执行 ForgeCore 流程', description: createForm.prompt || createForm.displayName },
        selectedRepositories: createForm.repositoryId ? [createForm.repositoryId] : [],
      }),
    })
    createOpen.value = false
    await loadRuns()
    await openDetail(created.id)
    notice.value = '运行已创建并进入队列'
  } catch (e) {
    error.value = e instanceof Error ? e.message : '创建运行失败'
  } finally {
    busy.value = false
  }
}

function projectName(id: string) { return projects.value.find((item) => item.id === id)?.name ?? id }
function workflowName(id?: string) { return workflows.value.find((item) => item.id === id)?.name ?? (id ? '流程 ' + id.slice(0, 8) : '未关联流程') }
function requirementTitle(id?: string) { return requirements.value.find((item) => item.id === id)?.title ?? (id ? '需求 ' + id.slice(0, 8) : '未绑定需求') }
function versionNo(id: string) { return versions.value.find((item) => item.id === id)?.versionNo }
function formatTime(value?: string) {
  if (!value) return '-'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '-' : date.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' })
}
function parseJson(value: unknown): Record<string, any> | null {
  if (!value) return null
  if (typeof value === 'object') {
    const raw = value as Record<string, any>
    if (typeof raw.value === 'string') {
      try { return JSON.parse(raw.value) } catch { return raw }
    }
    return raw
  }
  if (typeof value !== 'string') return null
  try { return JSON.parse(value) } catch { return null }
}
function outputOf(node: RunNodeRow) { return parseJson(node.outputSnapshot) ?? {} }
function markdownFromNodeValue(value: unknown): string {
  if (value == null) return ''
  if (typeof value !== 'string') return String(value)
  const trimmed = value.trim()
  if ((trimmed.startsWith('{') && trimmed.endsWith('}')) || (trimmed.startsWith('[') && trimmed.endsWith(']'))) {
    try {
      const parsed = JSON.parse(trimmed)
      if (parsed && typeof parsed === 'object') {
        if (typeof parsed.prdMarkdown === 'string' && parsed.prdMarkdown.trim()) return parsed.prdMarkdown
        if (typeof parsed.summary === 'string' && parsed.summary.trim()) return parsed.summary
        if (typeof parsed.message === 'string' && parsed.message.trim()) return parsed.message
      }
      return JSON.stringify(parsed, null, 2)
    } catch { /* plain text */ }
  }
  return value
}
function summaryOf(node: RunNodeRow) {
  const output = outputOf(node)
  return markdownFromNodeValue(node.errorMessage || output.message || output.summary || output.output || node.status)
}
function gitInfo(node: RunNodeRow) {
  const output = outputOf(node)
  const commit = output.commitSha || output.repositories?.[0]?.commitSha
  if (!commit) return ''
  return String(commit).slice(0, 9) + (output.pushed ? ' · 已推送' : ' · 已提交')
}
function eventDetail(event: RunEventRow) {
  const meta = parseJson(event.metadata)
  if (!meta) return ''
  const raw = meta.summary || meta.message || ''
  if (typeof raw === 'string' && raw.trim()) {
    const trimmed = raw.trim()
    if (trimmed.startsWith('{')) {
      try {
        const parsed = JSON.parse(trimmed)
        const heading = typeof parsed.prdMarkdown === 'string' ? parsed.prdMarkdown.split('\n').find((line: string) => line.trim()) : ''
        if (heading) return '已生成需求文档：' + heading.replace(/^#+\s*/, '').slice(0, 100)
        if (typeof parsed.summary === 'string') return parsed.summary.slice(0, 220)
      } catch { /* plain text */ }
    }
    return trimmed.replace(/\s+/g, ' ').slice(0, 220)
  }
  if (typeof meta.decision === 'string' && meta.decision) return decisionLabel(meta.decision)
  if (typeof meta.status === 'string' && meta.status) return translateStatus(meta.status)
  if (typeof meta.artifactType === 'string' && meta.artifactType) return '产物类型：' + artifactTypeLabel(meta.artifactType)
  return ''
}
function eventMeta(event: RunEventRow) { return parseJson(event.metadata) }
function copyRunId() {
  if (!selectedRunId.value) return
  navigator.clipboard?.writeText(selectedRunId.value).then(() => { notice.value = '运行 ID 已复制' }).catch(() => {})
}
</script>

<template>
  <div class="runs-page">
    <div class="fc-page-header">
      <div>
        <h1 class="fc-page-title">运行记录</h1>
        <p class="fc-page-subtitle">查看真实 Agent CLI、人工审批、命令/测试节点和本地 Git 提交的完整运行证据。</p>
      </div>
      <div class="fc-header-actions">
        <button class="fc-btn" @click="loadRuns(); if (selectedRunId) refreshDetail()"><AppIcon name="refresh" :size="15" />刷新</button>
        <button class="fc-btn primary" @click="openCreate"><AppIcon name="play" :size="15" />发起运行</button>
      </div>
    </div>

    <div v-if="error" class="fc-alert">{{ error }}</div>
    <div v-if="notice" class="fc-alert success">{{ notice }}</div>

    <div class="runs-layout">
      <aside class="runs-list fc-card">
        <div class="runs-list-head">
          <div><b>全部运行</b><small>{{ filteredRuns.length }} / {{ runs.length }} 条</small></div>
        </div>
        <div class="runs-filters">
          <div class="runs-search"><AppIcon name="search" :size="14" /><input v-model="search" placeholder="搜索运行或项目" /></div>
          <select v-model="filterProject" class="fc-select"><option value="">全部项目</option><option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</option></select>
          <select v-model="filterStatus" class="fc-select"><option value="">全部状态</option><option value="running">运行中</option><option value="waiting_approval">待确认</option><option value="completed">已完成</option><option value="blocked">已阻塞</option><option value="failed">失败</option><option value="cancelled">已取消</option></select>
        </div>
        <div class="runs-list-body">
          <button v-for="run in filteredRuns" :key="run.id" class="runs-row" :class="{ active: run.id === selectedRunId }" @click="openDetail(run.id)">
            <span class="runs-row-icon"><AppIcon name="run" :size="16" /></span>
            <span class="runs-row-copy">
              <b>{{ run.displayName }}</b>
              <small>{{ projectName(run.projectId) }} · {{ formatTime(run.createdAt) }}</small>
            </span>
            <span class="fc-status" :class="run.status">{{ statusLabel(run.status) }}</span>
          </button>
          <div v-if="!filteredRuns.length" class="fc-empty">{{ loading ? '正在加载…' : '暂无运行记录' }}</div>
        </div>
      </aside>

      <section v-if="selectedRun" class="run-detail fc-card">
        <div class="run-detail-head">
          <div class="run-heading">
            <div class="run-heading-icon"><AppIcon name="run" :size="19" /></div>
            <div>
              <div class="run-title-line"><h2>{{ selectedRun.displayName }}</h2><span class="fc-status" :class="selectedRun.status">{{ statusLabel(selectedRun.status) }}</span></div>
              <div class="run-meta-line"><span>Run <code>{{ selectedRun.id.slice(0, 8) }}</code> <button @click="copyRunId"><AppIcon name="copy" :size="11" /></button></span><span>{{ projectName(selectedRun.projectId) }}</span><span>{{ workflowName(selectedRun.workflowId) }}</span><span v-if="selectedRun.currentNodeKey">当前节点 <code>{{ selectedRun.currentNodeKey }}</code></span></div>
            </div>
          </div>
          <div class="run-actions">
            <button v-if="selectedRun.status === 'running'" class="fc-btn" :disabled="busy" @click="act('pause')"><AppIcon name="stop" :size="14" />暂停</button>
            <button v-if="['paused','blocked'].includes(selectedRun.status)" class="fc-btn primary" :disabled="busy" @click="act('resume')"><AppIcon name="play" :size="14" />继续</button>
            <button v-if="['blocked','failed'].includes(selectedRun.status)" class="fc-btn primary" :disabled="busy || !retryNodeKey" title="重置该节点及其后代并重新执行" @click="retryRun()"><AppIcon name="refresh" :size="14" />从此节点重跑</button>
            <button v-if="activeStatus" class="fc-btn danger" :disabled="busy" @click="act('cancel')"><AppIcon name="x" :size="14" />取消</button>
            <button class="fc-btn" :disabled="busy" @click="act('reconcile')"><AppIcon name="refresh" :size="14" />对账</button>
          </div>
        </div>

        <div v-if="selectedRun.status === 'waiting_approval'" class="run-banner warning">
          <AppIcon name="hand" :size="19" /><div><b>运行正在等待人工确认</b><small>请到“待我确认”处理审批，或直接提交补充信息、通过、退回上游。</small></div><router-link class="fc-btn primary" to="/approvals">去审批</router-link>
        </div>
        <div v-else-if="['blocked','failed'].includes(selectedRun.status)" class="run-banner error">
          <AppIcon name="alert" :size="19" /><div><b>运行遇到阻塞{{ selectedRun.status === 'failed' ? '并失败' : '' }}</b><small>查看下方节点错误信息，修复后可恢复重试，或在流程画布调整配置后重新运行。</small></div>
        </div>
        <div v-if="projectionMismatch" class="run-banner error">
          <AppIcon name="alert" :size="19" /><div><b>运行状态与节点投影不一致</b><small>该运行标记为已完成，但仍有 {{ unfinishedNodes.length }} 个节点未进入终态；请点击“对账”或检查节点输出。</small></div>
        </div>

        <div class="run-overview-strip">
          <div class="run-overview-card progress-card">
            <small>执行进度</small>
            <div class="run-progress-title"><b>{{ completedNodes }} / {{ totalNodes }} 节点已结束</b><span>{{ progressPercent }}%</span></div>
            <div class="run-progress-bar"><span :style="{ width: progressPercent + '%' }" /></div>
            <small>{{ totalNodes - completedNodes }} 个节点尚未完成</small>
          </div>
          <div class="run-overview-card"><small>Token 消耗</small><b>{{ selectedRun.totalTokens ?? 0 }}</b><span>累计输入 + 输出</span></div>
          <div class="run-overview-card"><small>成本</small><b>{{ Number(selectedRun.totalCost ?? 0).toFixed(4) }}</b><span>模型与工具成本</span></div>
          <div class="run-overview-card"><small>时间</small><b>{{ formatTime(selectedRun.startedAt || selectedRun.createdAt) }}</b><span>开始 · 更新 {{ formatTime(selectedRun.completedAt || selectedRun.createdAt) }}</span></div>
        </div>

        <div class="run-detail-scroll">
          <div class="run-section-head"><div><b>节点执行</b><small>每个节点的真实 Agent/命令输出和 Git 结果</small></div></div>
          <div v-if="nodes.length" class="run-node-grid">
            <article v-for="node in orderedNodes" :key="node.id" class="run-node-card">
              <div class="run-node-head">
                <span class="run-node-type"><AppIcon :name="node.nodeType === 'agent' ? 'bot' : node.nodeType === 'human_gate' ? 'hand' : node.nodeType === 'test' ? 'test' : node.nodeType === 'git' ? 'git' : node.nodeType === 'quality_gate' ? 'shield' : 'terminal'" :size="15" /></span>
                <div><b>{{ node.nodeKey }}</b><small>{{ nodeTypeLabel(node.nodeType) }} · 迭代 {{ (node.iterationNo ?? 0) + 1 }}</small></div>
                <span class="fc-status" :class="node.status">{{ statusLabel(node.status, 'node') }}</span>
              </div>
              <div class="run-node-body">
                <MarkdownContent class="run-node-summary" compact :source="summaryOf(node)" />
                <div v-if="gitInfo(node)" class="run-git-line"><AppIcon name="git" :size="13" /><span>{{ gitInfo(node) }}</span></div>
                <details v-if="outputOf(node).output || outputOf(node).changedFiles?.length" class="run-node-output">
                  <summary>查看执行输出</summary>
                  <pre>{{ outputOf(node).output || JSON.stringify(outputOf(node), null, 2) }}</pre>
                </details>
                <div class="run-node-times"><span>{{ formatTime(node.startedAt) }}</span><span>→</span><span>{{ formatTime(node.completedAt) }}</span></div>
              </div>
            </article>
          </div>
          <div v-else class="fc-empty">该运行尚未创建节点执行记录。</div>

          <div class="run-section-head events-head"><div><b>运行产物</b><small>本次运行生成的需求、设计、测试和交付证据</small></div></div>
          <div v-if="runArtifacts.length" class="run-artifact-grid">
            <article v-for="artifact in runArtifacts" :key="artifact.id" class="run-artifact-card">
              <span class="run-artifact-icon"><AppIcon name="artifact" :size="15" /></span>
              <div><b>{{ artifact.name }}</b><small>{{ artifactTypeLabel(artifact.artifactType) }} · v{{ artifact.versionNo ?? 1 }} · {{ artifact.sourceNodeKey || artifact.artifactKey }}</small></div>
              <button class="fc-btn small" @click="openArtifact(artifact)">查看</button>
            </article>
          </div>
          <div v-else class="fc-empty run-artifact-empty">本次运行未生成产物。</div>

          <div class="run-section-head events-head"><div><b>运行事件</b><small>审批、状态变更、Agent 执行和命令记录</small></div></div>
          <div class="run-events">
            <div v-for="event in events" :key="event.id" class="run-event">
              <span class="run-event-dot" /><div class="run-event-copy"><b>{{ actionLabel(event.action) }}</b><small>{{ formatTime(event.occurredAt) }} · {{ resourceTypeLabel(event.resourceType) }}</small><p v-if="eventDetail(event)">{{ eventDetail(event) }}</p></div>
            </div>
            <div v-if="!events.length" class="fc-empty">暂无事件</div>
          </div>
        </div>
      </section>

      <section v-else class="run-empty-detail fc-card">
        <div class="run-empty-icon"><AppIcon name="run" :size="26" /></div>
        <h3>选择一个运行查看详情</h3>
        <p>运行详情会展示每个节点的真实输出、Git 提交、审批状态和完整事件链。</p>
        <button class="fc-btn primary" @click="openCreate"><AppIcon name="play" :size="14" />发起第一个运行</button>
      </section>
    </div>

    <a-modal v-model:open="createOpen" title="发起运行" width="660px" :confirm-loading="busy" @ok="createRun">
      <div class="fc-form-grid">
        <div class="fc-field"><label>项目</label><select v-model="createForm.projectId" class="fc-select" @change="projectChanged"><option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</option></select></div>
        <div class="fc-field"><label>流程</label><select v-model="createForm.workflowId" class="fc-select" @change="workflowChanged"><option v-for="workflow in createWorkflows" :key="workflow.id" :value="workflow.id">{{ workflow.name }}</option></select></div>
        <div class="fc-field"><label>已发布版本</label><select v-model="createForm.workflowVersionId" class="fc-select"><option value="">请选择已发布版本</option><option v-for="version in createVersions" :key="version.id" :value="version.id">v{{ version.versionNo }}</option></select></div>
        <div class="fc-field"><label>需求 / 任务</label><select v-model="createForm.requirementId" class="fc-select"><option value="">不绑定任务</option><option v-for="item in createRequirements" :key="item.id" :value="item.id">{{ item.requirementKey }} · {{ item.title }}</option></select></div>
        <div class="fc-field"><label>执行仓库</label><select v-model="createForm.repositoryId" class="fc-select"><option value="">自动选择主仓库</option><option v-for="repo in repositories" :key="repo.id" :value="repo.id">{{ repo.provider === 'local' ? '本地 Git · ' : 'GitLab · ' }}{{ repo.localPath || repo.cloneUrl }}</option></select></div>
        <div class="fc-field"><label>运行名称</label><input v-model="createForm.displayName" class="fc-input" placeholder="例如：博客站点交付" /></div>
        <div class="fc-field span-2"><label>任务输入 / Prompt</label><textarea v-model="createForm.prompt" class="fc-textarea" rows="3" placeholder="告诉 Agent 要实现什么；绑定任务后还会自动补充完整需求上下文。" /></div>
      </div>
    </a-modal>

    <a-modal v-model:open="artifactOpen" :title="artifactPreview.name || '运行产物'" width="760px" :footer="null">
      <div v-if="artifactPreview.loading" class="run-artifact-loading">正在读取产物预览…</div>
      <div v-else-if="artifactPreview.error" class="fc-alert">{{ artifactPreview.error }}</div>
      <div v-else class="run-artifact-preview"><MarkdownContent :source="artifactPreview.text" /></div>
    </a-modal>
  </div>
</template>

<style scoped>
.runs-page { min-height: 100%; }
.runs-layout { display: grid; grid-template-columns: 318px minmax(0, 1fr); gap: 14px; min-height: 690px; height: calc(100vh - 160px); }
.runs-list, .run-detail, .run-empty-detail { min-height: 0; overflow: hidden; display: flex; flex-direction: column; }
.runs-list-head { padding: 15px 15px 10px; display: flex; justify-content: space-between; align-items: center; border-bottom: 1px solid var(--fc-border); }
.runs-list-head > div { display: flex; align-items: baseline; gap: 7px; }
.runs-list-head b { font-size: 13.5px; }
.runs-list-head small { color: var(--fc-muted); font-size: 10.5px; }
.runs-filters { padding: 10px 11px; display: grid; gap: 7px; border-bottom: 1px solid var(--fc-border); }
.runs-filters .fc-select { height: 31px; font-size: 11.5px; }
.runs-search { height: 32px; display: flex; align-items: center; gap: 7px; padding: 0 9px; border: 1px solid var(--fc-border-strong); border-radius: 8px; background: var(--fc-surface); color: var(--fc-muted); }
.runs-search input { min-width: 0; flex: 1; border: 0; outline: 0; background: transparent; color: var(--fc-text); font-size: 11.5px; }
.runs-list-body { flex: 1; overflow-y: auto; padding: 8px; }
.runs-row { width: 100%; display: flex; align-items: center; gap: 9px; padding: 10px 8px; margin: 2px 0; border: 1px solid transparent; border-radius: 10px; background: transparent; color: var(--fc-text); text-align: left; cursor: pointer; }
.runs-row:hover { background: var(--fc-hover); }
.runs-row.active { background: var(--fc-selected); border-color: color-mix(in srgb, var(--fc-accent) 22%, var(--fc-border)); }
.runs-row-icon { width: 29px; height: 29px; display: grid; place-items: center; flex: none; border-radius: 9px; background: var(--fc-surface-3); color: var(--fc-muted); }
.runs-row.active .runs-row-icon { background: var(--fc-accent-soft); color: var(--fc-accent); }
.runs-row-copy { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.runs-row-copy b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12px; font-weight: 550; }
.runs-row-copy small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 10px; }
.run-detail { background: var(--fc-surface); }
.run-detail-head { flex: none; display: flex; align-items: flex-start; justify-content: space-between; gap: 14px; padding: 16px 18px; border-bottom: 1px solid var(--fc-border); }
.run-heading { min-width: 0; display: flex; align-items: center; gap: 11px; }
.run-heading-icon { width: 38px; height: 38px; display: grid; place-items: center; flex: none; border-radius: 11px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.run-heading > div:last-child { min-width: 0; display: flex; flex-direction: column; gap: 6px; }
.run-title-line { display: flex; align-items: center; gap: 8px; }
.run-title-line h2 { margin: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 18px; letter-spacing: -.3px; }
.run-meta-line { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; color: var(--fc-muted); font-size: 10.5px; }
.run-meta-line code { font-family: var(--fc-mono); color: var(--fc-text-2); }
.run-meta-line button { padding: 0; border: 0; background: transparent; color: var(--fc-muted); cursor: pointer; }
.run-actions { display: flex; gap: 6px; flex-wrap: wrap; justify-content: flex-end; }
.run-banner { margin: 12px 16px 0; padding: 11px 12px; display: flex; align-items: center; gap: 10px; border: 1px solid color-mix(in srgb, var(--fc-warning) 32%, var(--fc-border)); border-radius: 11px; background: color-mix(in srgb, var(--fc-warning) 8%, var(--fc-surface)); color: var(--fc-warning); }
.run-banner > div { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.run-banner b { color: var(--fc-text-2); font-size: 12px; }
.run-banner small { color: var(--fc-muted); font-size: 10.5px; }
.run-banner.error { border-color: color-mix(in srgb, var(--fc-error) 32%, var(--fc-border)); background: color-mix(in srgb, var(--fc-error) 7%, var(--fc-surface)); color: var(--fc-error); }
.run-overview-strip { flex: none; display: grid; grid-template-columns: 1.5fr repeat(3, 1fr); gap: 9px; padding: 13px 16px; border-bottom: 1px solid var(--fc-border); background: var(--fc-surface-2); }
.run-overview-card { min-width: 0; padding: 10px 11px; display: flex; flex-direction: column; gap: 4px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface); }
.run-overview-card small { color: var(--fc-muted); font-size: 10px; }
.run-overview-card b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; }
.run-overview-card span { color: var(--fc-muted); font-size: 10px; }
.run-progress-title { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 11px; }
.run-progress-title span { font-weight: 650; color: var(--fc-accent); }
.run-progress-bar { height: 6px; overflow: hidden; border-radius: 999px; background: var(--fc-surface-3); }
.run-progress-bar span { display: block; height: 100%; border-radius: inherit; background: linear-gradient(90deg, var(--fc-accent), var(--fc-purple)); transition: width .35s var(--fc-ease); }
.run-detail-scroll { flex: 1; min-height: 0; overflow-y: auto; padding: 16px 17px 24px; }
.run-section-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 11px; }
.run-section-head > div { display: flex; flex-direction: column; gap: 2px; }
.run-section-head b { font-size: 13px; }
.run-section-head small { color: var(--fc-muted); font-size: 10.5px; }
.run-node-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 10px; }
.run-node-card { min-width: 0; border: 1px solid var(--fc-border); border-radius: 12px; background: var(--fc-surface); overflow: hidden; }
.run-node-head { display: flex; align-items: center; gap: 8px; padding: 11px; border-bottom: 1px solid var(--fc-border); }
.run-node-type { width: 29px; height: 29px; display: grid; place-items: center; flex: none; border-radius: 8px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.run-node-head > div { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.run-node-head b { font-size: 12px; }
.run-node-head small { color: var(--fc-muted); font-size: 10px; }
.run-node-body { padding: 11px; }
.run-node-summary { max-height: 148px; overflow: hidden; margin: 0; color: var(--fc-text-2); font-size: 11px; line-height: 1.65; word-break: break-word; }
.run-node-summary :deep(p) { margin: 0 0 6px; }
.run-node-summary :deep(h2), .run-node-summary :deep(h3), .run-node-summary :deep(h4), .run-node-summary :deep(h5), .run-node-summary :deep(h6) { margin: 8px 0 4px; color: var(--fc-text); font-size: 12px; line-height: 1.45; }
.run-node-summary :deep(ul), .run-node-summary :deep(ol) { margin: 4px 0 7px; padding-left: 18px; }
.run-node-summary :deep(li) { margin: 2px 0; }
.run-node-summary :deep(pre) { max-height: 100px; overflow: hidden; }
.run-git-line { display: flex; align-items: center; gap: 5px; margin-top: 9px; padding: 6px 8px; border-radius: 7px; background: color-mix(in srgb, var(--fc-success) 9%, transparent); color: var(--fc-success); font-size: 10px; }
.run-node-output { margin-top: 9px; }
.run-node-output summary { color: var(--fc-muted); font-size: 10.5px; cursor: pointer; }
.run-node-output pre { max-height: 180px; overflow: auto; margin: 7px 0 0; padding: 8px; border-radius: 7px; background: #11151f; color: #d9e1ef; font: 10px/1.6 var(--fc-mono); white-space: pre-wrap; word-break: break-word; }
.run-node-times { display: flex; align-items: center; gap: 5px; margin-top: 9px; padding-top: 8px; border-top: 1px solid var(--fc-border); color: var(--fc-muted-2); font-size: 9.5px; }
.run-artifact-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: 8px; }
.run-artifact-card { min-width: 0; display: flex; align-items: center; gap: 8px; padding: 9px 10px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface); }
.run-artifact-icon { width: 29px; height: 29px; display: grid; place-items: center; flex: none; border-radius: 8px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.run-artifact-card > div { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.run-artifact-card b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 11px; }
.run-artifact-card small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 9.5px; }
.run-artifact-empty { padding: 12px; border: 1px dashed var(--fc-border-strong); border-radius: 10px; background: var(--fc-surface-2); }
.run-artifact-loading { padding: 18px; color: var(--fc-muted); font-size: 12px; }
.run-artifact-preview { max-height: 65vh; overflow-y: auto; padding: 2px 2px 4px; }
.events-head { margin-top: 22px; }
.run-events { display: grid; gap: 0; padding-left: 6px; }
.run-event { position: relative; display: flex; gap: 10px; padding-bottom: 14px; }
.run-event::before { content: ""; position: absolute; left: 4px; top: 13px; bottom: -5px; width: 1px; background: var(--fc-border); }
.run-event:last-child::before { display: none; }
.run-event-dot { width: 9px; height: 9px; margin-top: 4px; flex: none; border: 2px solid var(--fc-surface); border-radius: 50%; background: var(--fc-accent); box-shadow: 0 0 0 1px var(--fc-accent); }
.run-event-copy { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.run-event-copy b { font-size: 11.5px; }
.run-event-copy small { color: var(--fc-muted); font-size: 10px; }
.run-event-copy p { margin: 3px 0 0; color: var(--fc-muted); font-size: 10.5px; line-height: 1.55; white-space: pre-wrap; word-break: break-word; }
.run-empty-detail { align-items: center; justify-content: center; padding: 30px; text-align: center; color: var(--fc-muted); }
.run-empty-icon { width: 60px; height: 60px; margin-bottom: 14px; display: grid; place-items: center; border-radius: 18px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.run-empty-detail h3 { margin: 0 0 6px; color: var(--fc-text); font-size: 16px; }
.run-empty-detail p { max-width: 400px; margin: 0 0 17px; font-size: 12px; line-height: 1.7; }
@media (max-width: 1180px) { .runs-layout { grid-template-columns: 280px minmax(0, 1fr); } .run-overview-strip { grid-template-columns: repeat(2, 1fr); } }
@media (max-width: 900px) { .runs-layout { height: auto; grid-template-columns: 1fr; } .runs-list { max-height: 330px; } .run-detail { min-height: 640px; } .run-detail-head { flex-direction: column; } .run-actions { justify-content: flex-start; } }
</style>
