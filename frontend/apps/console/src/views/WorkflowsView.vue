<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { addEdge, ConnectionMode, MiniMap, VueFlow, type Connection, type Edge, type Node } from '@xyflow/vue'
import '@xyflow/vue/style.css'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import FlowNode from '../components/FlowNode.vue'
import FlowEdge from '../components/FlowEdge.vue'
import StructuredDataEditor from '../components/StructuredDataEditor.vue'
import { apiFetch } from '../services/api'

interface ProjectRow { id: string; name: string; projectKey: string; defaultBranch: string }
interface WorkflowRow { id: string; workflowCode: string; name: string; category: string; status: string; projectId?: string }
interface VersionRow { id: string; versionNo: number; status: string; specSchemaVersion?: string }
interface AgentRow { id: string; agentCode: string; name: string; roleType: string }
interface AgentVersionRow { id: string; versionNo: number; status: string; executorType: string }
interface AgentVersionOption { id: string; agentName: string; agentCode: string; roleType: string; versionNo: number; status: string; executorType: string }
interface RequirementRow { id: string; requirementKey: string; title: string; status: string }
interface RunRow { id: string; workflowId?: string; workflowVersionId?: string; requirementId?: string; displayName: string; status: string; current_node_key?: string }
interface RunNodeRow { nodeKey: string; status: string }
interface TemplateRow { templateId?: string; versionId?: string; versionNo?: number; scope?: string; templateCode: string; name: string; description: string; category: string }
interface FlowTag { text: string; warn?: boolean; mono?: boolean }
interface FlowNodeData extends Record<string, unknown> {
  label: string
  subtitle: string
  nodeType: string
  agentVersionId?: string
  timeoutSeconds: number
  maxTokens?: number | null
  config: Record<string, unknown>
  tags: FlowTag[]
  status?: string
}
interface FlowEdgeData extends Record<string, unknown> { condition?: string; label?: string }
type StudioNode = Node<FlowNodeData, 'flow'>
type StudioEdge = Edge<FlowEdgeData, 'flow'>
interface GraphNode { key: string; type: string; agentVersionId?: string | null; timeoutSeconds?: number; maxTokens?: number | null; config?: Record<string, unknown>; name?: string; x?: number; y?: number }
interface GraphEdge { id?: string; fromKey: string; toKey: string; condition?: string | null; label?: string | null }
interface GraphSpec { nodes: GraphNode[]; edges: GraphEdge[] }
interface ValidationIssue { code: string; message: string; severity: string }
interface ValidationReport { valid: boolean; errors: ValidationIssue[]; warnings: ValidationIssue[] }

const route = useRoute()
const router = useRouter()
const flowInstance = ref<any>(null)
const projects = ref<ProjectRow[]>([])
const workflows = ref<WorkflowRow[]>([])
const versions = ref<VersionRow[]>([])
const templates = ref<TemplateRow[]>([])
const agentVersionOptions = ref<AgentVersionOption[]>([])
const runs = ref<RunRow[]>([])
const requirements = ref<RequirementRow[]>([])
const selectedProjectId = ref('')
const selectedWorkflowId = ref('')
const selectedVersionId = ref('')
const currentVersionStatus = ref('')
const activeRun = ref<RunRow | null>(null)
const runNodeStatuses = ref<Record<string, string>>({})
const flowNodes = ref<StudioNode[]>([])
const flowEdges = ref<StudioEdge[]>([])
const selectedNodeId = ref('')
const selectedEdgeId = ref('')
const paletteCollapsed = ref(true)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const notice = ref('')
const dirty = ref(false)
const createWorkflowOpen = ref(false)
const templateOpen = ref(false)
const runOpen = ref(false)
const validationOpen = ref(false)
const validationReport = ref<ValidationReport | null>(null)
const runForm = reactive({ requirementId: '', displayName: '' })
const workflowForm = reactive({ projectId: '', workflowCode: '', name: '', category: 'product_delivery', description: '' })
const templateForm = reactive({ projectId: '', templateCode: 'LOCAL-01', executorKind: 'codex', model: '', name: '' })
const AGENT_ROLE_OPTIONS = [
  { value: 'analysis', label: '需求分析' },
  { value: 'design', label: '方案设计' },
  { value: 'implementation', label: '编码实现' },
  { value: 'review', label: '代码评审' },
  { value: 'test', label: '测试验证' },
]
const ARTIFACT_TYPE_OPTIONS = [
  'requirement_prd', 'product_page_spec', 'prototype_html', 'ui_design_system', 'ui_page_impl',
  'architecture_md', 'database_schema_sql', 'openapi_yaml', 'erd_mermaid', 'development_tasks',
  'test_report', 'delivery_report',
]
const APPROVAL_TYPE_OPTIONS = [
  { value: 'business', label: '业务确认' },
  { value: 'prd', label: 'PRD 评审' },
  { value: 'prototype', label: '原型确认' },
  { value: 'ui', label: 'UI 确认' },
  { value: 'architecture', label: '架构评审' },
  { value: 'quality', label: '质量门禁' },
  { value: 'release', label: '发布确认' },
  { value: 'exception', label: '异常处理' },
]
const KNOWN_NODE_CONFIG_KEYS = new Set([
  'role', 'outputArtifactType', 'artifactKey', 'artifactName', 'checkCode',
  'approvalCode', 'approvalType', 'command', 'prompt', 'taskPrompt',
  'maxAttempts', 'joinRule', 'networkAccess', 'requiresAgentBinding',
])
const nodeForm = reactive({
  label: '', nodeType: 'AGENT', agentVersionId: '', timeoutSeconds: 900,
  maxAttempts: 1, joinRule: 'all_success', networkAccess: false,
  command: '', nodePrompt: '', role: 'implementation', outputArtifactType: '', artifactKey: '', artifactName: '',
  checkCode: '', approvalCode: '', approvalType: 'business', requiresAgentBinding: false,
  extraConfig: {} as Record<string, unknown>,
})
const edgeForm = reactive({ condition: '', label: '' })
const historySnapshots = ref<string[]>([])
const historyIndex = ref(0)
const zoomPercent = ref(100)
let pollTimer: number | undefined
let nodeCounter = 1

const visibleWorkflows = computed(() => workflows.value.filter((item) => !item.projectId || item.projectId === selectedProjectId.value))
const selectedWorkflow = computed(() => workflows.value.find((item) => item.id === selectedWorkflowId.value) ?? null)
const selectedNode = computed(() => flowNodes.value.find((item) => item.id === selectedNodeId.value) ?? null)
const selectedEdge = computed(() => flowEdges.value.find((item) => item.id === selectedEdgeId.value) ?? null)
const selectedProject = computed(() => projects.value.find((item) => item.id === selectedProjectId.value) ?? null)
const canUndo = computed(() => historyIndex.value > 0)
const canRedo = computed(() => historyIndex.value < historySnapshots.value.length - 1)
const publishedVersion = computed(() => versions.value.find((item) => item.status === 'published') ?? null)
const workflowStatusLabel = computed(() => {
  if (!selectedWorkflow.value) return '未选择'
  if (dirty.value) return '未保存'
  if (!selectedVersionId.value) return '新流程'
  return currentVersionStatus.value === 'published' ? '已发布' : '草稿'
})
const workflowStatusClass = computed(() => currentVersionStatus.value === 'published' && !dirty.value ? 'completed' : 'draft')

const paletteItems = [
  { type: 'AGENT', label: 'Agent 节点', desc: '绑定交付角色与 CLI', icon: 'bot' },
  { type: 'HUMAN_GATE', label: '人工确认', desc: '等待有人审批/退回', icon: 'hand' },
  { type: 'TEST', label: '测试验证', desc: '执行真实测试命令', icon: 'test' },
  { type: 'BUILD', label: '构建检查', desc: '执行构建并记录质量', icon: 'layers' },
  { type: 'SCRIPT', label: '脚本步骤', desc: '执行自定义命令', icon: 'terminal' },
  { type: 'GIT', label: 'Git 步骤', desc: '检查分支与工作区', icon: 'git' },
  { type: 'QUALITY_GATE', label: '质量门禁', desc: '汇总检查与阻断项', icon: 'shield' },
  { type: 'START', label: '开始', desc: '流程入口', icon: 'play' },
  { type: 'END', label: '结束', icon: 'check', desc: '流程终点' },
]
const nodeLabels: Record<string, string> = {
  AGENT: 'Agent', HUMAN_GATE: '人工确认', TEST: '测试验证', BUILD: '构建检查', SCRIPT: '脚本', GIT: 'Git 操作',
  QUALITY_GATE: '质量门禁', START: '开始', END: '结束', PROMPT: '提示词',
}
const statusLabels: Record<string, string> = {
  draft: '草稿', published: '已发布', deprecated: '已弃用', queued: '排队中', running: '运行中', waiting_approval: '待确认',
  blocked: '已阻塞', paused: '已暂停', completed: '已完成', failed: '失败', cancelled: '已取消', succeeded: '已完成', skipped: '已跳过',
}
function statusLabel(status: string) { return statusLabels[status] ?? status }

onMounted(async () => {
  window.addEventListener('keydown', onKeydown)
  try {
    loading.value = true
    const [projectRows, templateRows] = await Promise.all([
      apiFetch<ProjectRow[]>('/api/v1/projects'),
      apiFetch<TemplateRow[]>('/api/v1/workflows/templates'),
    ])
    projects.value = projectRows
    templates.value = templateRows
    const savedProject = localStorage.getItem('forgecore.projectId')
    selectedProjectId.value = projectRows.find((item) => item.id === savedProject)?.id ?? projectRows[0]?.id ?? ''
    const requestedWorkflowId = typeof route.query.workflowId === 'string' ? route.query.workflowId : ''
    if (requestedWorkflowId) await openRequestedWorkflow(requestedWorkflowId, projectRows)
    await Promise.all([loadWorkflows(), loadAgentVersions(), loadRuns()])
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载流程工作台失败'
  } finally {
    loading.value = false
  }
})

watch(() => route.query.workflowId, (workflowId) => { if (typeof workflowId === 'string' && workflowId) void openRequestedWorkflow(workflowId) })

async function openRequestedWorkflow(workflowId: string, projectRows = projects.value) {
  try {
    const allRows = await apiFetch<WorkflowRow[]>('/api/v1/workflows')
    const requested = allRows.find((item) => item.id === workflowId)
    if (!requested) return false
    selectedWorkflowId.value = requested.id
    if (requested.projectId && requested.projectId !== selectedProjectId.value && projectRows.some((item) => item.id === requested.projectId)) {
      selectedProjectId.value = requested.projectId
      return true
    }
    await loadWorkflows()
    return true
  } catch {
    return false
  }
}

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  if (pollTimer) window.clearTimeout(pollTimer)
})

watch(selectedProjectId, async (value, previous) => {
  if (!value || value === previous) return
  localStorage.setItem('forgecore.projectId', value)
  runForm.requirementId = ''
  await loadWorkflows()
})

watch(selectedNodeId, () => syncNodeForm())
watch(selectedEdgeId, () => syncEdgeForm())
watch(agentVersionOptions, () => decorateAllNodes(), { deep: true })

async function loadWorkflows() {
  if (!selectedProjectId.value) return
  const rows = await apiFetch<WorkflowRow[]>('/api/v1/workflows')
  workflows.value = rows.filter((item) => !item.projectId || item.projectId === selectedProjectId.value)
  const current = workflows.value.find((item) => item.id === selectedWorkflowId.value)
  const next = current ?? workflows.value[0]
  if (next) await openWorkflow(next.id)
  else resetCanvas()
}

async function openWorkflow(workflowId: string) {
  selectedWorkflowId.value = workflowId
  selectedNodeId.value = ''
  selectedEdgeId.value = ''
  const versionRows = await apiFetch<VersionRow[]>('/api/v1/workflows/' + workflowId + '/versions')
  versions.value = versionRows
  if (versionRows.length) await loadVersion(versionRows[0].id)
  else resetCanvas()
  await loadLatestRun()
}

async function loadVersion(versionId: string) {
  try {
    const detail = await apiFetch<{ id: string; status: string; spec: GraphSpec }>('/api/v1/workflow-versions/' + versionId)
    selectedVersionId.value = detail.id
    currentVersionStatus.value = detail.status
    flowNodes.value = (detail.spec.nodes ?? []).map((item, index) => toStudioNode(item, index))
    flowEdges.value = (detail.spec.edges ?? []).filter((item) => item.fromKey && item.toKey).map((item, index) => ({
      id: item.id || item.fromKey + '-' + item.toKey + '-' + index,
      source: item.fromKey,
      target: item.toKey,
      type: 'flow',
      data: { condition: item.condition || '', label: item.label || '' },
      markerEnd: 'url(#fc-arrow)',
    }))
    decorateAllNodes()
    dirty.value = false
    resetHistory()
    await nextTick()
    window.setTimeout(() => fitCanvas({ padding: 0.24, duration: 240 }), 80)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载版本失败'
  }
}

function toStudioNode(item: GraphNode, index: number): StudioNode {
  const config = { ...(item.config ?? {}) }
  const nodeType = String(item.type || 'AGENT').toUpperCase()
  if (config.command && !nodeForm.command) config.command = String(config.command)
  const data: FlowNodeData = {
    label: item.name || item.key,
    subtitle: '',
    nodeType,
    agentVersionId: item.agentVersionId || '',
    timeoutSeconds: item.timeoutSeconds ?? 900,
    maxTokens: item.maxTokens ?? null,
    config,
    tags: [],
    status: '',
  }
  return {
    id: item.key,
    type: 'flow',
    position: { x: item.x ?? 80 + index * 280, y: item.y ?? 180 },
    data,
  }
}

function resetCanvas() {
  selectedVersionId.value = ''
  currentVersionStatus.value = ''
  flowNodes.value = [
    { id: 'start', type: 'flow', position: { x: 80, y: 180 }, data: makeNodeData('START', '开始') },
    { id: 'end', type: 'flow', position: { x: 420, y: 180 }, data: makeNodeData('END', '完成') },
  ]
  flowEdges.value = [{ id: 'edge-start-end', source: 'start', target: 'end', type: 'flow', data: { condition: '', label: '' }, markerEnd: 'url(#fc-arrow)' }]
  selectedNodeId.value = ''
  selectedEdgeId.value = ''
  dirty.value = true
  decorateAllNodes()
  resetHistory()
  nextTick(() => fitCanvas({ padding: 0.3, duration: 180 }))
}

function makeNodeData(type: string, label: string): FlowNodeData {
  return {
    label,
    subtitle: '',
    nodeType: type.toUpperCase(),
    agentVersionId: '',
    timeoutSeconds: defaultTimeout(type),
    config: defaultConfig(type),
    tags: [],
    status: '',
  }
}

function defaultTimeout(type: string) {
  if (type === 'START' || type === 'END') return 30
  if (type === 'HUMAN_GATE' || type === 'QUALITY_GATE') return 300
  if (type === 'AGENT') return 1800
  return 600
}

function defaultConfig(type: string) {
  const kind = type.toUpperCase()
  if (kind === 'AGENT') return { role: 'implementation', prompt: '' }
  if (kind === 'HUMAN_GATE') return { approvalCode: 'G' + String(nodeCounter).padStart(2, '0'), approvalType: 'business' }
  if (kind === 'TEST') return { role: 'test', command: 'npm test', checkCode: 'unit-tests' }
  if (kind === 'BUILD') return { role: 'build', command: 'npm run build', checkCode: 'build' }
  if (kind === 'GIT') return { role: 'git', command: 'git status --short' }
  if (kind === 'SCRIPT') return { role: 'script', command: '' }
  if (kind === 'QUALITY_GATE') return { role: 'quality', checkCode: 'quality-gate' }
  return {}
}

async function loadAgentVersions() {
  const agents = await apiFetch<AgentRow[]>('/api/v1/agents')
  const nested = await Promise.all(agents.map(async (agent) => {
    try {
      const rows = await apiFetch<AgentVersionRow[]>('/api/v1/agents/' + agent.id + '/versions')
      return rows.map((version) => ({ id: version.id, agentName: agent.name, agentCode: agent.agentCode, roleType: agent.roleType, versionNo: version.versionNo, status: version.status, executorType: version.executorType }))
    } catch { return [] as AgentVersionOption[] }
  }))
  agentVersionOptions.value = nested.flat().sort((a, b) => (a.status === 'published' ? -1 : 0) - (b.status === 'published' ? -1 : 0))
  decorateAllNodes()
}

async function loadRuns() {
  try {
    runs.value = await apiFetch<RunRow[]>('/api/v1/runs')
  } catch {
    runs.value = []
  }
}

async function loadLatestRun() {
  const queryRunId = typeof router.currentRoute.value.query.runId === 'string' ? router.currentRoute.value.query.runId : ''
  await loadRuns()
  const match = runs.value.find((item) => item.id === queryRunId) ?? runs.value.find((item) => item.workflowId === selectedWorkflowId.value)
  activeRun.value = match ?? null
  runNodeStatuses.value = {}
  if (activeRun.value) {
    try {
      const nodes = await apiFetch<RunNodeRow[]>('/api/v1/runs/' + activeRun.value.id + '/nodes')
      const map: Record<string, string> = {}
      nodes.forEach((node) => { map[node.nodeKey] = node.status })
      runNodeStatuses.value = map
      applyRunStatuses()
      scheduleRunPoll()
    } catch { /* no run detail yet */ }
  }
}

function scheduleRunPoll() {
  if (pollTimer) window.clearTimeout(pollTimer)
  if (!activeRun.value || !['queued','running','waiting_approval'].includes(activeRun.value.status)) return
  pollTimer = window.setTimeout(async () => {
    try {
      const current = await apiFetch<RunRow>('/api/v1/runs/' + activeRun.value?.id)
      activeRun.value = current
      const nodes = await apiFetch<RunNodeRow[]>('/api/v1/runs/' + current.id + '/nodes')
      const map: Record<string, string> = {}
      nodes.forEach((node) => { map[node.nodeKey] = node.status })
      runNodeStatuses.value = map
      applyRunStatuses()
    } catch { /* keep previous status */ }
    scheduleRunPoll()
  }, 2200)
}

function applyRunStatuses() {
  flowNodes.value.forEach((node) => {
    node.data.status = runNodeStatuses.value[node.id] || ''
  })
}

function decorateAllNodes() {
  flowNodes.value.forEach((node) => decorateNode(node))
}

function decorateNode(node: StudioNode) {
  const data = node.data
  const kind = data.nodeType || 'AGENT'
  const version = data.agentVersionId ? agentVersionOptions.value.find((item) => item.id === data.agentVersionId) : null
  if (kind === 'AGENT') data.subtitle = version ? version.agentName + ' · v' + version.versionNo : '未绑定 Agent 版本'
  else if (kind === 'HUMAN_GATE') data.subtitle = '人工审批 / 退回'
  else if (kind === 'TEST') data.subtitle = data.config.command ? '运行：' + String(data.config.command) : '自动测试'
  else if (kind === 'BUILD') data.subtitle = data.config.command ? '构建：' + String(data.config.command) : '构建检查'
  else if (kind === 'SCRIPT') data.subtitle = String(data.config.command || '未配置脚本')
  else if (kind === 'GIT') data.subtitle = 'Git 工作区操作'
  else if (kind === 'QUALITY_GATE') data.subtitle = '质量门禁与阻断项'
  else if (kind === 'START') data.subtitle = '流程入口'
  else if (kind === 'END') data.subtitle = '流程结束'
  else data.subtitle = nodeLabels[kind] || kind
  const tags: FlowTag[] = []
  if (kind === 'AGENT' && version) tags.push({ text: version.executorType === 'cli' ? 'CLI' : 'API', mono: true })
  if (data.config.outputArtifactType) tags.push({ text: '产物 ' + String(data.config.outputArtifactType) })
  if (data.config.command) tags.push({ text: String(data.config.command), mono: true })
  if (data.config.checkCode) tags.push({ text: '检查 ' + String(data.config.checkCode) })
  if (!tags.length) tags.push({ text: data.timeoutSeconds + 's' })
  data.tags = tags.slice(0, 2)
}

function extraConfigFrom(config: Record<string, unknown> = {}) {
  const extra: Record<string, unknown> = {}
  for (const [key, value] of Object.entries(config)) {
    if (!KNOWN_NODE_CONFIG_KEYS.has(key)) extra[key] = value
  }
  return extra
}

function syncNodeForm() {
  const node = selectedNode.value
  if (!node) return
  const data = node.data
  const config = data.config ?? {}
  Object.assign(nodeForm, {
    label: data.label || node.id,
    nodeType: data.nodeType || 'AGENT',
    agentVersionId: data.agentVersionId || '',
    timeoutSeconds: data.timeoutSeconds ?? 900,
    maxAttempts: Number(config.maxAttempts ?? 1) || 1,
    joinRule: String(config.joinRule ?? 'all_success'),
    networkAccess: Boolean(config.networkAccess),
    command: String(config.command ?? ''),
    nodePrompt: String(config.prompt ?? config.taskPrompt ?? ''),
    role: String(config.role ?? (data.nodeType === 'AGENT' ? 'implementation' : '')),
    outputArtifactType: String(config.outputArtifactType ?? ''),
    artifactKey: String(config.artifactKey ?? ''),
    artifactName: String(config.artifactName ?? ''),
    checkCode: String(config.checkCode ?? ''),
    approvalCode: String(config.approvalCode ?? ''),
    approvalType: String(config.approvalType ?? 'business'),
    requiresAgentBinding: Boolean(config.requiresAgentBinding),
    extraConfig: extraConfigFrom(config),
  })
}

function updateExtraConfig(value: Record<string, unknown>) {
  nodeForm.extraConfig = value
  applyNodeForm()
}

function applyNodeType() {
  if (nodeForm.nodeType === 'AGENT' && !nodeForm.role.trim()) nodeForm.role = 'implementation'
  if (nodeForm.nodeType === 'HUMAN_GATE' && !nodeForm.approvalCode.trim() && selectedNode.value) nodeForm.approvalCode = 'G' + String(nodeCounter).padStart(2, '0')
  applyNodeForm()
}

function syncEdgeForm() {
  const edge = selectedEdge.value
  if (!edge) return
  edgeForm.condition = edge.data?.condition ?? ''
  edgeForm.label = edge.data?.label ?? ''
}

function applyNodeForm() {
  const node = selectedNode.value
  if (!node) return
  const kind = nodeForm.nodeType.toUpperCase()
  const parsed: Record<string, unknown> = { ...(nodeForm.extraConfig ?? {}) }
  const role = nodeForm.role.trim() || (kind === 'AGENT' ? 'implementation' : '')
  if (role) parsed.role = role
  else delete parsed.role

  if (kind === 'AGENT') {
    if (nodeForm.nodePrompt.trim()) parsed.prompt = nodeForm.nodePrompt.trim()
    else delete parsed.prompt
    parsed.networkAccess = Boolean(nodeForm.networkAccess)
    if (nodeForm.requiresAgentBinding) parsed.requiresAgentBinding = true
    else delete parsed.requiresAgentBinding
    if (nodeForm.outputArtifactType) parsed.outputArtifactType = nodeForm.outputArtifactType
    else delete parsed.outputArtifactType
    if (nodeForm.artifactKey.trim()) parsed.artifactKey = nodeForm.artifactKey.trim()
    else delete parsed.artifactKey
    if (nodeForm.artifactName.trim()) parsed.artifactName = nodeForm.artifactName.trim()
    else delete parsed.artifactName
  } else {
    delete parsed.prompt
    delete parsed.networkAccess
    delete parsed.requiresAgentBinding
    delete parsed.outputArtifactType
    delete parsed.artifactKey
    delete parsed.artifactName
  }

  if (['TEST', 'BUILD', 'SCRIPT', 'GIT'].includes(kind)) {
    if (nodeForm.command.trim()) parsed.command = nodeForm.command.trim()
    else delete parsed.command
  } else {
    delete parsed.command
  }
  if (['TEST', 'BUILD', 'QUALITY_GATE'].includes(kind)) {
    if (nodeForm.checkCode.trim()) parsed.checkCode = nodeForm.checkCode.trim()
    else delete parsed.checkCode
  } else {
    delete parsed.checkCode
  }
  if (kind === 'HUMAN_GATE') {
    if (nodeForm.approvalCode.trim()) parsed.approvalCode = nodeForm.approvalCode.trim()
    else delete parsed.approvalCode
    if (nodeForm.approvalType.trim()) parsed.approvalType = nodeForm.approvalType.trim()
    else delete parsed.approvalType
  } else {
    delete parsed.approvalCode
    delete parsed.approvalType
  }

  const attempts = Math.max(1, Number(nodeForm.maxAttempts) || 1)
  if (attempts > 1) parsed.maxAttempts = attempts
  else delete parsed.maxAttempts
  if (nodeForm.joinRule && nodeForm.joinRule !== 'all_success') parsed.joinRule = nodeForm.joinRule
  else delete parsed.joinRule

  node.data = {
    ...node.data,
    label: nodeForm.label.trim() || node.id,
    nodeType: kind,
    agentVersionId: nodeForm.agentVersionId,
    timeoutSeconds: Number(nodeForm.timeoutSeconds) || 900,
    config: parsed,
  }
  decorateNode(node)
  dirty.value = true
  error.value = ''
  recordHistory()
}

function applyEdgeForm() {
  const edge = selectedEdge.value
  if (!edge) return
  edge.data = { ...(edge.data ?? {}), condition: edgeForm.condition.trim(), label: edgeForm.label.trim() }
  dirty.value = true
  recordHistory()
}

function selectNode(id: string) {
  selectedNodeId.value = id
  selectedEdgeId.value = ''
}

function selectEdge(id: string) {
  selectedEdgeId.value = id
  selectedNodeId.value = ''
}

function clearSelection() {
  selectedNodeId.value = ''
  selectedEdgeId.value = ''
}

function onNodeClick(event: any) {
  const id = event?.node?.id ?? event?.id ?? ''
  if (id) selectNode(String(id))
}
function onEdgeClick(event: any) {
  const id = event?.edge?.id ?? event?.id ?? ''
  if (id) selectEdge(String(id))
}
function onNodeDragStop() {
  dirty.value = true
  recordHistory()
}

function onConnect(connection: Connection) {
  if (!connection.source || !connection.target) return
  const duplicate = flowEdges.value.some((edge) => edge.source === connection.source && edge.target === connection.target)
  if (duplicate) {
    error.value = '这两个节点之间已经存在连线'
    return
  }
  flowEdges.value = addEdge({
    ...connection,
    id: 'edge-' + connection.source + '-' + connection.target + '-' + Date.now(),
    type: 'flow',
    data: { condition: '', label: '' },
    markerEnd: 'url(#fc-arrow)',
  }, flowEdges.value) as StudioEdge[]
  dirty.value = true
  error.value = ''
  recordHistory()
}

function addPaletteNode(type: string) {
  const maxX = flowNodes.value.length ? Math.max(...flowNodes.value.map((node) => node.position.x)) : 40
  const idBase = type.toLowerCase()
  let id = idBase + '_' + nodeCounter++
  while (flowNodes.value.some((node) => node.id === id)) id = idBase + '_' + nodeCounter++
  const label = nodeLabels[type] || type
  const node: StudioNode = {
    id,
    type: 'flow',
    position: { x: maxX + 280, y: 180 },
    data: makeNodeData(type, label),
  }
  decorateNode(node)
  flowNodes.value.push(node)
  selectNode(id)
  dirty.value = true
  recordHistory()
  nextTick(() => fitCanvas({ padding: 0.24, duration: 220 }))
}

function deleteSelection() {
  if (selectedEdgeId.value) {
    flowEdges.value = flowEdges.value.filter((edge) => edge.id !== selectedEdgeId.value)
    selectedEdgeId.value = ''
    dirty.value = true
    recordHistory()
    return
  }
  if (!selectedNodeId.value) return
  const id = selectedNodeId.value
  const node = flowNodes.value.find((item) => item.id === id)
  if (node && (node.data.nodeType === 'START' || node.data.nodeType === 'END') && flowNodes.value.filter((item) => item.data.nodeType === 'START' || item.data.nodeType === 'END').length <= 2) {
    error.value = '流程需要保留开始和结束节点'
    return
  }
  flowNodes.value = flowNodes.value.filter((item) => item.id !== id)
  flowEdges.value = flowEdges.value.filter((edge) => edge.source !== id && edge.target !== id)
  selectedNodeId.value = ''
  dirty.value = true
  recordHistory()
}

function duplicateSelectedNode() {
  const source = selectedNode.value
  if (!source) return
  let id = source.data.nodeType.toLowerCase() + '_' + nodeCounter++
  while (flowNodes.value.some((item) => item.id === id)) id = source.data.nodeType.toLowerCase() + '_' + nodeCounter++
  const clone: StudioNode = {
    id,
    type: 'flow',
    position: { x: source.position.x + 40, y: source.position.y + 48 },
    data: JSON.parse(JSON.stringify({ ...source.data, label: source.data.label + ' 副本' })) as FlowNodeData,
  }
  flowNodes.value.push(clone)
  decorateNode(clone)
  selectNode(id)
  dirty.value = true
  recordHistory()
}

function serializeGraph(): GraphSpec {
  return {
    nodes: flowNodes.value.map((node) => ({
      key: node.id,
      type: node.data.nodeType,
      agentVersionId: node.data.agentVersionId || null,
      timeoutSeconds: Number(node.data.timeoutSeconds) || 900,
      maxTokens: node.data.maxTokens ?? null,
      config: node.data.config || {},
      name: node.data.label,
      x: Math.round(node.position.x),
      y: Math.round(node.position.y),
    })),
    edges: flowEdges.value.map((edge) => ({
      id: edge.id,
      fromKey: edge.source,
      toKey: edge.target,
      condition: edge.data?.condition || null,
      label: edge.data?.label || null,
    })),
  }
}

function snapshot() {
  return JSON.stringify({
    nodes: flowNodes.value.map((node) => ({ id: node.id, type: 'flow', position: { ...node.position }, data: JSON.parse(JSON.stringify(node.data)) })),
    edges: flowEdges.value.map((edge) => ({ id: edge.id, source: edge.source, target: edge.target, type: 'flow', data: JSON.parse(JSON.stringify(edge.data ?? {})) })),
  })
}
function resetHistory() {
  historySnapshots.value = [snapshot()]
  historyIndex.value = 0
}
function recordHistory() {
  const next = snapshot()
  const current = historySnapshots.value[historyIndex.value]
  if (next === current) return
  const kept = historySnapshots.value.slice(0, historyIndex.value + 1)
  kept.push(next)
  if (kept.length > 60) kept.shift()
  historySnapshots.value = kept
  historyIndex.value = kept.length - 1
}
function restoreHistory(index: number) {
  if (index < 0 || index >= historySnapshots.value.length) return
  const parsed = JSON.parse(historySnapshots.value[index]) as { nodes: StudioNode[]; edges: StudioEdge[] }
  flowNodes.value = parsed.nodes
  flowEdges.value = parsed.edges
  historyIndex.value = index
  dirty.value = true
  clearSelection()
  decorateAllNodes()
  applyRunStatuses()
}
function undo() { restoreHistory(historyIndex.value - 1) }
function redo() { restoreHistory(historyIndex.value + 1) }

function onKeydown(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null
  if (target && ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName)) return
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'z') {
    event.preventDefault()
    if (event.shiftKey) redo()
    else undo()
    return
  }
  if (event.key === 'Delete' || event.key === 'Backspace') {
    event.preventDefault()
    deleteSelection()
  }
  if (event.key === 'Escape') clearSelection()
}

async function saveDraft() {
  if (!selectedWorkflowId.value) {
    error.value = '请先选择一个工作流'
    return null
  }
  saving.value = true
  error.value = ''
  notice.value = ''
  try {
    const created = await apiFetch<VersionRow>('/api/v1/workflows/' + selectedWorkflowId.value + '/versions', {
      method: 'POST',
      body: JSON.stringify({ specSchemaVersion: '2.0', spec: serializeGraph() }),
    })
    selectedVersionId.value = created.id
    currentVersionStatus.value = created.status
    versions.value = await apiFetch<VersionRow[]>('/api/v1/workflows/' + selectedWorkflowId.value + '/versions')
    dirty.value = false
    notice.value = '草稿已保存为 v' + created.versionNo
    return created
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存失败'
    return null
  } finally {
    saving.value = false
  }
}

async function publishWorkflow() {
  error.value = ''
  notice.value = ''
  let versionId = selectedVersionId.value
  if (!versionId || dirty.value || currentVersionStatus.value !== 'draft') {
    const created = await saveDraft()
    if (!created) return
    versionId = created.id
  }
  saving.value = true
  try {
    const published = await apiFetch<VersionRow>('/api/v1/workflow-versions/' + versionId + '/publish', { method: 'POST', body: '{}' })
    currentVersionStatus.value = published.status
    versions.value = await apiFetch<VersionRow[]>('/api/v1/workflows/' + selectedWorkflowId.value + '/versions')
    notice.value = '版本 v' + (published.versionNo ?? '') + ' 已发布，可用于真实运行'
  } catch (e) {
    error.value = e instanceof Error ? e.message : '发布失败'
  } finally {
    saving.value = false
  }
}

async function validateWorkflow() {
  error.value = ''
  let versionId = selectedVersionId.value
  if (!versionId || dirty.value) {
    const created = await saveDraft()
    if (!created) return
    versionId = created.id
  }
  try {
    validationReport.value = await apiFetch<ValidationReport>('/api/v1/workflow-versions/' + versionId + '/validate', { method: 'POST', body: '{}' })
    validationOpen.value = true
  } catch (e) {
    error.value = e instanceof Error ? e.message : '校验失败'
  }
}

function openCreateWorkflow() {
  Object.assign(workflowForm, { projectId: selectedProjectId.value, workflowCode: '', name: '', category: 'product_delivery', description: '' })
  createWorkflowOpen.value = true
}

async function createWorkflow() {
  error.value = ''
  if (!workflowForm.projectId || !workflowForm.workflowCode.trim() || !workflowForm.name.trim()) {
    error.value = '请填写项目和流程名称'
    return
  }
  try {
    const created = await apiFetch<WorkflowRow>('/api/v1/workflows', { method: 'POST', body: JSON.stringify(workflowForm) })
    createWorkflowOpen.value = false
    selectedProjectId.value = created.projectId || selectedProjectId.value
    await loadWorkflows()
    await openWorkflow(created.id)
    notice.value = '已创建新流程，请用左侧节点面板搭建并发布'
  } catch (e) {
    error.value = e instanceof Error ? e.message : '创建流程失败'
  }
}

async function saveCurrentAsTemplate() {
  if (!selectedWorkflowId.value || !selectedVersionId.value) {
    error.value = '请先保存并选择一个流程版本'
    return
  }
  error.value = ''
  try {
    saving.value = true
    const result = await apiFetch<{ template: { name: string }; versionId: string }>('/api/v1/workflows/' + selectedWorkflowId.value + '/versions/' + selectedVersionId.value + '/save-as-template', {
      method: 'POST',
      body: JSON.stringify({ publish: true }),
    })
    notice.value = '已保存并发布为模板：' + (result.template?.name || '流程模板')
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存为模板失败'
  } finally {
    saving.value = false
  }
}
function openTemplateModal() {
  Object.assign(templateForm, {
    projectId: selectedProjectId.value,
    templateCode: templates.value.find((item) => item.templateCode === 'LOCAL-01')?.templateCode ?? templates.value[0]?.templateCode ?? 'LOCAL-01',
    executorKind: 'codex',
    model: '',
    name: '',
  })
  templateOpen.value = true
}

async function createFromTemplate() {
  error.value = ''
  if (!templateForm.projectId) {
    error.value = '请先选择项目'
    return
  }
  try {
    const result = await apiFetch<{ workflow: WorkflowRow }>('/api/v1/workflows/from-template', {
      method: 'POST',
      body: JSON.stringify({
        projectId: templateForm.projectId,
        templateCode: templateForm.templateCode,
        templateVersionId: templates.value.find((item) => item.templateCode === templateForm.templateCode)?.versionId || null,
        executorKind: templateForm.executorKind,
        model: templateForm.model || null,
        name: templateForm.name || null,
      }),
    })
    templateOpen.value = false
    selectedProjectId.value = result.workflow.projectId || selectedProjectId.value
    await loadAgentVersions()
    await loadWorkflows()
    await openWorkflow(result.workflow.id)
    notice.value = '已按模板创建并发布流程，Agent 角色会自动绑定'
  } catch (e) {
    error.value = e instanceof Error ? e.message : '模板创建失败'
  }
}

async function openRunModal() {
  error.value = ''
  if (!selectedProjectId.value || !selectedWorkflowId.value) {
    error.value = '请先选择项目和流程'
    return
  }
  if (!publishedVersion.value) {
    error.value = '当前流程还没有已发布版本，请先点击“发布版本”'
    return
  }
  try {
    requirements.value = await apiFetch<RequirementRow[]>('/api/v1/requirements?projectId=' + encodeURIComponent(selectedProjectId.value))
    runForm.requirementId = requirements.value[0]?.id ?? ''
    runForm.displayName = requirements.value[0]?.title ?? (selectedWorkflow.value?.name || 'ForgeCore 运行')
    runOpen.value = true
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载需求失败'
  }
}

async function startRun() {
  if (!publishedVersion.value) return
  error.value = ''
  try {
    const requirement = requirements.value.find((item) => item.id === runForm.requirementId)
    const prompt = requirement ? requirement.title : runForm.displayName || '执行 ForgeCore 流程'
    const created = await apiFetch<RunRow>('/api/v1/runs', {
      method: 'POST',
      body: JSON.stringify({
        projectId: selectedProjectId.value,
        workflowVersionId: publishedVersion.value.id,
        requirementId: runForm.requirementId || undefined,
        displayName: runForm.displayName || 'ForgeCore 运行',
        input: { prompt, description: prompt },
        selectedRepositories: [],
      }),
    })
    runOpen.value = false
    await router.push({ path: '/runs', query: { runId: created.id } })
  } catch (e) {
    error.value = e instanceof Error ? e.message : '启动运行失败'
  }
}

function miniMapColor(node: any) {
  const kind = String(node?.data?.nodeType || 'AGENT').toLowerCase()
  const colors: Record<string, string> = { agent: '#5b6cff', human_gate: '#16a37f', test: '#7b61ff', build: '#0e9f6e', script: '#d97706', git: '#0ea5e9', quality_gate: '#0e9a9a', start: '#64748b', end: '#64748b', condition: '#ec4899' }
  return colors[kind] || '#5b6cff'
}

function onFlowInit(instance: any) {
  flowInstance.value = instance
  const zoom = instance?.viewport?.value?.zoom ?? instance?.getViewport?.()?.zoom
  if (zoom) zoomPercent.value = Math.round(zoom * 100)
}
function onFlowMove(event: any) {
  const zoom = event?.viewport?.zoom ?? event?.zoom
  if (zoom) zoomPercent.value = Math.round(zoom * 100)
}
function fitCanvas(options?: any) { flowInstance.value?.fitView?.(options ?? { padding: 0.24, duration: 220 }) }
function zoomInCanvas() { flowInstance.value?.zoomIn?.() }
function zoomOutCanvas() { flowInstance.value?.zoomOut?.() }

function agentVersionsForNode() {
  return agentVersionOptions.value
}
</script>
<template>
  <div class="studio-page">
    <header class="studio-head">
      <div class="studio-title-side">
        <div class="studio-mark"><AppIcon name="workflow" :size="18" /></div>
        <div class="studio-title-copy">
          <div class="studio-title-row">
            <select v-model="selectedWorkflowId" class="studio-workflow-select" @change="openWorkflow(selectedWorkflowId)">
              <option value="" disabled>选择流程</option>
              <option v-for="workflow in visibleWorkflows" :key="workflow.id" :value="workflow.id">{{ workflow.name }}</option>
            </select>
            <span class="fc-status" :class="workflowStatusClass">{{ workflowStatusLabel }}</span>
            <span v-if="selectedVersionId" class="studio-version">v{{ versions.find((item) => item.id === selectedVersionId)?.versionNo ?? '-' }}</span>
          </div>
          <div class="studio-subtitle">
            <span>{{ selectedWorkflow?.workflowCode || '未保存流程' }}</span>
            <span>{{ flowNodes.length }} 个节点</span>
            <span>{{ flowEdges.length }} 条连线</span>
            <span v-if="selectedProject">{{ selectedProject.name }}</span>
            <span v-if="activeRun" class="studio-run-link" @click="router.push({ path: '/runs', query: { runId: activeRun.id } })">运行 {{ statusLabel(activeRun.status) }}</span>
          </div>
        </div>
      </div>
      <div class="studio-header-actions">
        <select v-model="selectedProjectId" class="studio-project-select" title="切换项目">
          <option value="" disabled>项目</option>
          <option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</option>
        </select>
        <select v-if="versions.length" v-model="selectedVersionId" class="studio-version-select" title="版本历史" @change="loadVersion(selectedVersionId)">
          <option v-for="version in versions" :key="version.id" :value="version.id">v{{ version.versionNo }} · {{ statusLabel(version.status) }}</option>
        </select>
        <button class="fc-btn ghost" @click="openTemplateModal"><AppIcon name="sparkles" :size="14" />模板创建</button>
        <button class="fc-btn ghost" @click="openCreateWorkflow"><AppIcon name="plus" :size="14" />新建</button>
        <span class="studio-saved"><AppIcon name="check" :size="14" />{{ dirty ? '有未保存变更' : '已保存' }}</span>
        <button class="fc-btn" :disabled="saving" @click="saveDraft"><AppIcon name="save" :size="14" />保存草稿</button>
        <button class="fc-btn primary" :disabled="saving" @click="publishWorkflow"><AppIcon name="arrowUp" :size="14" />发布版本</button>
        <button class="fc-btn ghost" :disabled="saving || !selectedVersionId" @click="saveCurrentAsTemplate"><AppIcon name="copy" :size="14" />存为模板</button>
        <button class="fc-btn run" :disabled="saving" @click="openRunModal"><AppIcon name="play" :size="14" />运行流程</button>
      </div>
    </header>

    <div v-if="error" class="studio-alert error">{{ error }}<button @click="error = ''"><AppIcon name="x" :size="13" /></button></div>
    <div v-if="notice" class="studio-alert success">{{ notice }}<button @click="notice = ''"><AppIcon name="x" :size="13" /></button></div>

    <div class="studio-body">
      <aside class="fd-palette" :class="{ collapsed: paletteCollapsed }">
        <div class="fd-pal-head">
          <button class="fd-pal-toggle" title="展开/收起节点面板" @click="paletteCollapsed = !paletteCollapsed"><AppIcon name="panel" :size="16" /></button>
          <div v-if="!paletteCollapsed"><b>节点</b><small>点击添加到画布</small></div>
        </div>
        <div class="fd-pal-body">
          <template v-for="(item, index) in paletteItems" :key="item.type">
            <div v-if="index === 0 || item.type === 'START'" class="fd-pal-group">{{ index === 0 ? '执行节点' : '控制节点' }}</div>
            <button class="fd-pal-item" :class="'t-' + item.type.toLowerCase()" :title="item.label + ' · ' + item.desc" @click="addPaletteNode(item.type)">
              <span class="fd-pal-tile"><AppIcon :name="item.icon" :size="16" /></span>
              <span v-if="!paletteCollapsed" class="fd-pal-copy"><b>{{ item.label }}</b><small>{{ item.desc }}</small></span>
            </button>
          </template>
        </div>
        <div class="fd-pal-foot"><AppIcon name="layers" :size="14" /><span>拖拽/点击搭建真实流程</span></div>
      </aside>

      <section class="fd-stage">
        <div class="fd-stage-top">
          <div class="fd-view-tabs"><button class="active">画布</button><button @click="validateWorkflow">配置检查</button></div>
          <div v-if="activeRun" class="fd-run-state">
            <span class="fc-live-dot" :style="{ background: activeRun.status === 'failed' ? 'var(--fc-error)' : activeRun.status === 'completed' ? 'var(--fc-success)' : 'var(--fc-accent)' }" />
            最近运行 · {{ statusLabel(activeRun.status) }}
            <button @click="loadLatestRun">刷新</button>
          </div>
        </div>
        <div class="fd-canvas" @click.self="clearSelection">
          <svg class="fd-markers" width="0" height="0" aria-hidden="true">
            <defs><marker id="fc-arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse"><path d="M 1 1.5 L 8.5 5 L 1 8.5" fill="var(--fc-muted-2)" /></marker></defs>
          </svg>
          <VueFlow
            v-model:nodes="flowNodes"
            v-model:edges="flowEdges"
            class="fd-vueflow"
            :connection-mode="ConnectionMode.Strict"
            :fit-view-on-init="false"
            :min-zoom="0.25"
            :max-zoom="2"
            :pro-options="{ hideAttribution: true }"
            @connect="onConnect"
            @init="onFlowInit"
            @move="onFlowMove"
            @node-click="onNodeClick"
            @edge-click="onEdgeClick"
            @pane-click="clearSelection"
            @node-drag-stop="onNodeDragStop"
          >
            <template #node-flow="nodeProps"><FlowNode v-bind="nodeProps" /></template>
            <template #edge-flow="edgeProps"><FlowEdge v-bind="edgeProps" /></template>
            <MiniMap pannable zoomable :node-color="miniMapColor" />
          </VueFlow>
        </div>
        <div class="fd-bottom-tools">
          <button title="撤销" :disabled="!canUndo" @click="undo"><AppIcon name="undo" :size="16" /></button>
          <button title="重做" :disabled="!canRedo" @click="redo"><AppIcon name="redo" :size="16" /></button>
          <span class="fd-tool-sep" />
          <button title="缩小" @click="zoomOutCanvas()"><AppIcon name="x" :size="0" /><span class="fd-zoom-minus">−</span></button>
          <span class="fd-zoom-value">{{ zoomPercent }}%</span>
          <button title="放大" @click="zoomInCanvas()">+</button>
          <span class="fd-tool-sep" />
          <button title="适应画布" @click="fitCanvas({ padding: 0.24, duration: 220 })"><AppIcon name="fit" :size="16" /></button>
        </div>
        <div class="fd-shortcuts">Del 删除 · Ctrl+Z 撤销 · Esc 取消选择</div>
      </section>

      <aside class="fd-inspector">
        <template v-if="selectedNode">
          <div class="fd-inspector-head">
            <div class="fd-inspector-tile" :class="'t-' + selectedNode.data.nodeType.toLowerCase()">
              <AppIcon :name="selectedNode.data.nodeType === 'AGENT' ? 'bot' : selectedNode.data.nodeType === 'HUMAN_GATE' ? 'hand' : selectedNode.data.nodeType === 'TEST' ? 'test' : selectedNode.data.nodeType === 'GIT' ? 'git' : selectedNode.data.nodeType === 'QUALITY_GATE' ? 'shield' : selectedNode.data.nodeType === 'START' ? 'play' : selectedNode.data.nodeType === 'END' ? 'check' : 'terminal'" :size="17" />
            </div>
            <div class="fd-inspector-title"><b>{{ selectedNode.data.label }}</b><small>{{ nodeLabels[selectedNode.data.nodeType] }} · {{ selectedNode.id }}</small></div>
            <button class="fc-icon-btn" title="复制节点" @click="duplicateSelectedNode"><AppIcon name="copy" :size="15" /></button>
            <button class="fc-icon-btn danger" title="删除节点" @click="deleteSelection"><AppIcon name="trash" :size="15" /></button>
          </div>
          <div class="fd-inspector-body">
            <div class="fd-inspector-label">主配置</div>
            <div class="fc-field"><label>节点名称</label><input v-model="nodeForm.label" class="fc-input" @change="applyNodeForm" /></div>
            <div class="fc-field"><label>节点类型</label><select v-model="nodeForm.nodeType" class="fc-select" @change="applyNodeType"><option v-for="item in paletteItems" :key="item.type" :value="item.type">{{ item.label }}</option></select></div>
            <div v-if="nodeForm.nodeType === 'AGENT'" class="fc-field">
              <label>绑定 Agent 版本</label>
              <select v-model="nodeForm.agentVersionId" class="fc-select" @change="applyNodeForm">
                <option value="">未绑定</option>
                <option v-for="option in agentVersionsForNode()" :key="option.id" :value="option.id">{{ option.agentName }} · v{{ option.versionNo }} · {{ statusLabel(option.status) }}</option>
              </select>
              <small v-if="!agentVersionOptions.length">还没有可绑定的 Agent。使用“模板创建”会自动生成并发布整套角色。</small>
              <small v-else>Agent 版本来自 Agent 与 CLI 页面；模板创建的版本已自动发布。</small>
            </div>
            <div class="fd-inspector-row">
              <div class="fc-field"><label>超时（秒）</label><input v-model.number="nodeForm.timeoutSeconds" class="fc-input" type="number" min="1" @change="applyNodeForm" /></div>
              <div class="fc-field"><label>节点 ID</label><input :value="selectedNode.id" class="fc-input" disabled /></div>
            </div>
            <div class="fd-inspector-row">
              <div class="fc-field"><label>最多尝试次数</label><input v-model.number="nodeForm.maxAttempts" class="fc-input" type="number" min="1" max="9" @change="applyNodeForm" /><small>失败后按次数自动重试；超过后进入阻塞。</small></div>
              <div class="fc-field"><label>分支汇合规则</label><select v-model="nodeForm.joinRule" class="fc-select" @change="applyNodeForm"><option value="all_success">全部上游成功</option><option value="none_failed_min_one_success">至少一个上游成功</option></select></div>
            </div>
            <template v-if="nodeForm.nodeType === 'AGENT'">
              <div class="fd-inspector-row">
                <div class="fc-field">
                  <label>Agent 角色</label>
                  <select v-model="nodeForm.role" class="fc-select" @change="applyNodeForm">
                    <option v-for="option in AGENT_ROLE_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
                    <option v-if="nodeForm.role && !AGENT_ROLE_OPTIONS.some((option) => option.value === nodeForm.role)" :value="nodeForm.role">{{ nodeForm.role }}</option>
                  </select>
                </div>
                <div class="fc-field">
                  <label>产物类型（可选）</label>
                  <select v-model="nodeForm.outputArtifactType" class="fc-select" @change="applyNodeForm">
                    <option value="">不声明产物</option>
                    <option v-for="item in ARTIFACT_TYPE_OPTIONS" :key="item" :value="item">{{ item }}</option>
                    <option v-if="nodeForm.outputArtifactType && !ARTIFACT_TYPE_OPTIONS.includes(nodeForm.outputArtifactType)" :value="nodeForm.outputArtifactType">{{ nodeForm.outputArtifactType }}</option>
                  </select>
                </div>
              </div>
              <div v-if="nodeForm.outputArtifactType" class="fd-inspector-row">
                <div class="fc-field"><label>产物标识</label><input v-model="nodeForm.artifactKey" class="fc-input" placeholder="例如 prd.main" @change="applyNodeForm" /></div>
                <div class="fc-field"><label>产物名称</label><input v-model="nodeForm.artifactName" class="fc-input" placeholder="例如 需求分析 PRD" @change="applyNodeForm" /></div>
              </div>
              <label class="fd-switch-row">
                <input v-model="nodeForm.networkAccess" type="checkbox" @change="applyNodeForm" />
                <span><b>允许 Agent CLI 访问网络</b><small>用于 npm install、本地服务、浏览器 E2E 和本地模型网关；关闭时仍可执行纯离线任务。</small></span>
              </label>
              <div class="fc-field"><label>节点附加提示词</label><textarea v-model="nodeForm.nodePrompt" class="fc-textarea" rows="3" placeholder="给这个节点补充具体交付要求，例如：必须包含 README、测试和本地构建" @change="applyNodeForm" /></div>
              <div class="fd-info-card"><AppIcon name="git" :size="16" /><div><b>真实交付</b><small>Agent 会直接在 Git 工作区修改真实文件；节点完成后自动提交并推送到本地仓库分支。</small></div></div>
            </template>

            <template v-if="['TEST','BUILD','SCRIPT','GIT'].includes(nodeForm.nodeType)">
              <div class="fc-field"><label>执行命令</label><input v-model="nodeForm.command" class="fc-input" placeholder="npm test / npm run build / git status" @change="applyNodeForm" /><small>命令会在真实运行工作区中执行，输出和退出码写入运行证据。</small></div>
            </template>
            <div v-if="['TEST','BUILD','QUALITY_GATE'].includes(nodeForm.nodeType)" class="fc-field">
              <label>检查项编码</label>
              <input v-model="nodeForm.checkCode" class="fc-input" placeholder="例如 unit-tests / build / quality-gate" @change="applyNodeForm" />
              <small>用于关联质量门禁规则和运行证据。</small>
            </div>

            <template v-if="nodeForm.nodeType === 'HUMAN_GATE'">
              <div class="fd-inspector-row">
                <div class="fc-field"><label>审批编码</label><input v-model="nodeForm.approvalCode" class="fc-input" placeholder="例如 G04" @change="applyNodeForm" /></div>
                <div class="fc-field">
                  <label>审批类型</label>
                  <select v-model="nodeForm.approvalType" class="fc-select" @change="applyNodeForm">
                    <option v-for="option in APPROVAL_TYPE_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
                    <option v-if="nodeForm.approvalType && !APPROVAL_TYPE_OPTIONS.some((option) => option.value === nodeForm.approvalType)" :value="nodeForm.approvalType">{{ nodeForm.approvalType }}</option>
                  </select>
                </div>
              </div>
              <div class="fd-info-card"><AppIcon name="hand" :size="16" /><div><b>人工关口</b><small>运行会在这里等待审批；审批动作包括通过、补充信息、退回上游和拒绝。</small></div></div>
            </template>

            <div class="fc-field">
              <label>扩展参数</label>
              <div class="fd-extra-config">
                <StructuredDataEditor :model-value="nodeForm.extraConfig" add-label="添加扩展参数" empty-text="没有额外扩展参数" @update:model-value="updateExtraConfig" />
              </div>
              <small>常用配置已经在上方表单中完成；这里只用于工作流扩展字段，不再需要手写 JSON。</small>
            </div>
          </div>
        </template>

        <template v-else-if="selectedEdge">
          <div class="fd-inspector-head">
            <div class="fd-inspector-tile"><AppIcon name="branch" :size="17" /></div>
            <div class="fd-inspector-title"><b>连线配置</b><small>{{ selectedEdge.source }} → {{ selectedEdge.target }}</small></div>
            <button class="fc-icon-btn danger" title="删除连线" @click="deleteSelection"><AppIcon name="trash" :size="15" /></button>
          </div>
          <div class="fd-inspector-body">
            <div class="fd-inspector-label">路由条件</div>
            <div class="fc-field"><label>显示标签</label><input v-model="edgeForm.label" class="fc-input" placeholder="例如：通过 / 返工" @change="applyEdgeForm" /></div>
            <div class="fc-field"><label>条件表达式</label><input v-model="edgeForm.condition" class="fc-input" placeholder='例如：decision == "approved"' @change="applyEdgeForm" /><small>留空表示无条件顺序边。条件表达式会基于上游节点输出匹配。</small></div>
            <div class="fd-info-card"><AppIcon name="branch" :size="16" /><div><b>路由说明</b><small>当条件不匹配时，下游节点会被标记为跳过；支持 ==、!= 和布尔字段判断。</small></div></div>
          </div>
        </template>

        <template v-else>
          <div class="fd-inspector-empty">
            <div class="fd-empty-mark"><AppIcon name="workflow" :size="26" /></div>
            <h3>选择节点或连线</h3>
            <p>点击画布中的节点编辑 Agent、命令和门禁配置；点击连线设置条件路由。也可以从左侧面板添加新节点。</p>
            <div class="fd-overview-grid">
              <div><b>{{ flowNodes.length }}</b><small>节点</small></div>
              <div><b>{{ flowEdges.length }}</b><small>连线</small></div>
              <div><b>{{ agentVersionOptions.length }}</b><small>可用角色版本</small></div>
            </div>
            <div class="fd-steps">
              <div><span>1</span><b>从模板创建</b><small>自动生成 Agent 与已发布流程</small></div>
              <div><span>2</span><b>编辑画布</b><small>点击节点和连线配置细节</small></div>
              <div><span>3</span><b>发布并运行</b><small>在真实本地 Git 项目里交付</small></div>
            </div>
          </div>
        </template>
      </aside>
    </div>

    <a-modal v-model:open="createWorkflowOpen" title="新建流程" width="620px" @ok="createWorkflow">
      <div class="fc-form-grid">
        <div class="fc-field"><label>所属项目</label><select v-model="workflowForm.projectId" class="fc-select"><option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</option></select></div>
        <div class="fc-field"><label>流程标识</label><input v-model="workflowForm.workflowCode" class="fc-input" placeholder="blog_delivery" /></div>
        <div class="fc-field"><label>流程名称</label><input v-model="workflowForm.name" class="fc-input" placeholder="博客站点交付流程" /></div>
        <div class="fc-field"><label>类别</label><select v-model="workflowForm.category" class="fc-select"><option value="product_delivery">产品交付</option><option value="feature_iteration">功能迭代</option><option value="bugfix">缺陷修复</option><option value="custom">自定义</option></select></div>
        <div class="fc-field span-2"><label>说明</label><textarea v-model="workflowForm.description" class="fc-textarea" rows="3" /></div>
      </div>
      <div class="fd-modal-hint">新建后默认有一个开始和结束节点，你可以从左侧添加 Agent、测试、人工确认等节点并连线。</div>
    </a-modal>

    <a-modal v-model:open="templateOpen" title="按模板创建流程" width="720px" @ok="createFromTemplate">
      <div class="fc-form-grid">
        <div class="fc-field span-2"><label>流程模板</label><select v-model="templateForm.templateCode" class="fc-select"><option v-for="item in templates" :key="item.templateCode" :value="item.templateCode">{{ item.name }} · {{ item.templateCode }}</option></select><small>{{ templates.find((item) => item.templateCode === templateForm.templateCode)?.description }}</small></div>
        <div class="fc-field"><label>项目</label><select v-model="templateForm.projectId" class="fc-select"><option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</option></select></div>
        <div class="fc-field"><label>CLI 执行器</label><select v-model="templateForm.executorKind" class="fc-select"><option value="codex">Codex CLI</option><option value="deepseek-harness">DeepSeek Harness (dsh)</option></select></div>
        <div class="fc-field"><label>模型覆盖（可选）</label><input v-model="templateForm.model" class="fc-input" placeholder="留空使用 CLI 默认模型" /></div>
        <div class="fc-field"><label>流程名称（可选）</label><input v-model="templateForm.name" class="fc-input" placeholder="自动使用模板名称" /></div>
      </div>
      <div class="fd-modal-hint">模板会同时创建并发布所需 Agent 版本，并把它们绑定到画布节点。推荐先用“AI 本地交付流程”跑通真实项目。</div>
    </a-modal>

    <a-modal v-model:open="runOpen" title="运行真实流程" width="620px" @ok="startRun">
      <div class="fc-form-grid">
        <div class="fc-field span-2"><label>需求 / 任务</label><select v-model="runForm.requirementId" class="fc-select"><option value="">不绑定需求（仅预览输入）</option><option v-for="item in requirements" :key="item.id" :value="item.id">{{ item.requirementKey }} · {{ item.title }}</option></select><small>勾选任务后，Agent 会在 Prompt 上下文中收到完整需求、PRD 和验收标准。</small></div>
        <div class="fc-field span-2"><label>运行显示名称</label><input v-model="runForm.displayName" class="fc-input" /></div>
        <div class="fd-info-card span-2"><AppIcon name="play" :size="16" /><div><b>真实执行说明</b><small>流程会使用已发布版本 v{{ publishedVersion?.versionNo }}，克隆/复用本地 Git 工作区，调用真实 Codex CLI 或 DeepSeek Harness CLI，并在完成后提交代码。</small></div></div>
      </div>
    </a-modal>

    <a-modal v-model:open="validationOpen" title="配置检查" width="620px" :footer="null">
      <div v-if="validationReport" class="fd-validation">
        <div class="fd-validation-result" :class="{ ok: validationReport.valid }">
          <AppIcon :name="validationReport.valid ? 'check' : 'alert'" :size="18" />
          <b>{{ validationReport.valid ? '流程结构校验通过，可以发布' : '流程存在配置错误' }}</b>
        </div>
        <div v-for="issue in validationReport.errors" :key="issue.code + issue.message" class="fd-issue error"><b>{{ issue.code }}</b><span>{{ issue.message }}</span></div>
        <div v-for="issue in validationReport.warnings" :key="issue.code + issue.message" class="fd-issue warning"><b>{{ issue.code }}</b><span>{{ issue.message }}</span></div>
        <div v-if="!validationReport.errors.length && !validationReport.warnings.length" class="fc-empty">没有发现问题。</div>
      </div>
    </a-modal>
  </div>
</template>

<style scoped>
.studio-page {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--fc-bg);
}
.studio-head {
  height: 60px;
  min-height: 60px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 0 16px;
  border-bottom: 1px solid var(--fc-border);
  background: var(--fc-surface);
  z-index: 8;
  white-space: nowrap;
}
.studio-title-side { min-width: 0; display: flex; align-items: center; gap: 10px; }
.studio-mark { width: 34px; height: 34px; display: grid; place-items: center; flex: none; border-radius: 10px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.studio-title-copy { min-width: 0; display: flex; flex-direction: column; gap: 4px; }
.studio-title-row { display: flex; align-items: center; gap: 7px; }
.studio-workflow-select { max-width: 240px; border: 0; outline: 0; background: transparent; color: var(--fc-text); font-size: 13.5px; font-weight: 650; cursor: pointer; }
.studio-version { color: var(--fc-muted); font-size: 11px; }
.studio-subtitle { display: flex; align-items: center; gap: 12px; color: var(--fc-muted); font-size: 10.5px; overflow: hidden; }
.studio-subtitle span { overflow: hidden; text-overflow: ellipsis; }
.studio-run-link { color: var(--fc-accent); cursor: pointer; }
.studio-header-actions { display: flex; align-items: center; gap: 7px; }
.studio-project-select, .studio-version-select { max-width: 150px; height: 32px; padding: 0 8px; border: 1px solid var(--fc-border); border-radius: 8px; background: var(--fc-surface); color: var(--fc-text-2); font-size: 11.5px; outline: 0; }
.studio-saved { display: inline-flex; align-items: center; gap: 4px; color: var(--fc-muted); font-size: 10.5px; }
.fc-btn.run { border-color: color-mix(in srgb, var(--fc-accent) 38%, var(--fc-border)); color: var(--fc-accent); background: var(--fc-accent-soft); }
.fc-btn.run:hover:not(:disabled) { background: color-mix(in srgb, var(--fc-accent) 15%, transparent); color: var(--fc-accent); }
.studio-alert { position: absolute; z-index: 40; left: 50%; top: 68px; transform: translateX(-50%); width: min(680px, calc(100% - 36px)); padding: 9px 10px 9px 13px; display: flex; align-items: center; justify-content: space-between; gap: 8px; border: 1px solid color-mix(in srgb, var(--fc-error) 28%, var(--fc-border)); border-radius: 10px; background: var(--fc-surface); color: var(--fc-error); box-shadow: var(--fc-shadow); font-size: 12px; }
.studio-alert.success { border-color: color-mix(in srgb, var(--fc-success) 30%, var(--fc-border)); color: var(--fc-success); }
.studio-alert button { width: 24px; height: 24px; display: grid; place-items: center; border: 0; border-radius: 6px; background: transparent; color: inherit; cursor: pointer; }
.studio-body { flex: 1; min-height: 0; display: grid; grid-template-columns: 230px minmax(0, 1fr) 360px; }
.studio-body:has(.fd-palette.collapsed) { grid-template-columns: 58px minmax(0, 1fr) 360px; }

.fd-palette { min-width: 0; display: flex; flex-direction: column; border-right: 1px solid var(--fc-border); background: var(--fc-surface); transition: width .2s var(--fc-ease); }
.fd-pal-head { display: flex; align-items: center; gap: 8px; padding: 12px 12px 8px; }
.fd-pal-head > div { min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.fd-pal-head b { font-size: 12.5px; }
.fd-pal-head small { color: var(--fc-muted); font-size: 10px; }
.fd-pal-toggle { width: 30px; height: 30px; display: grid; place-items: center; flex: none; border: 0; border-radius: 8px; background: transparent; color: var(--fc-muted); cursor: pointer; }
.fd-pal-toggle:hover { background: var(--fc-hover); color: var(--fc-text); }
.fd-pal-body { flex: 1; overflow-y: auto; padding: 2px 8px 12px; }
.fd-pal-group { padding: 11px 6px 5px; color: var(--fc-muted-2); font-size: 10.5px; font-weight: 600; letter-spacing: .02em; }
.fd-pal-item { width: 100%; display: flex; align-items: center; gap: 9px; padding: 7px 6px; margin: 2px 0; border: 1px solid transparent; border-radius: 9px; background: transparent; color: var(--fc-text); text-align: left; cursor: pointer; }
.fd-pal-item:hover { background: var(--fc-hover); border-color: var(--fc-border); }
.fd-palette.collapsed .fd-pal-head { flex-direction: column; padding: 10px 8px 5px; }
.fd-palette.collapsed .fd-pal-body { padding: 2px 7px 10px; }
.fd-palette.collapsed .fd-pal-group { height: 1px; padding: 0; margin: 8px 3px; overflow: hidden; background: var(--fc-border); color: transparent; font-size: 0; }
.fd-palette.collapsed .fd-pal-item { justify-content: center; padding: 4px; }
.fd-palette.collapsed .fd-pal-foot { display: none; }
.fd-pal-tile { --tint: var(--fc-accent); width: 30px; height: 30px; display: grid; place-items: center; flex: none; border-radius: 8px; background: color-mix(in srgb, var(--tint) 13%, transparent); color: var(--tint); }
.fd-pal-item.t-agent .fd-pal-tile, .fd-inspector-tile.t-agent, .fd-inspector-tile:not([class*="t-"]) { --tint: #4f6bff; }
.fd-pal-item.t-human_gate .fd-pal-tile, .fd-inspector-tile.t-human_gate { --tint: #10a37f; }
.fd-pal-item.t-test .fd-pal-tile, .fd-inspector-tile.t-test { --tint: #7b61ff; }
.fd-pal-item.t-build .fd-pal-tile, .fd-inspector-tile.t-build { --tint: #0e9f6e; }
.fd-pal-item.t-script .fd-pal-tile, .fd-inspector-tile.t-script { --tint: #d97706; }
.fd-pal-item.t-git .fd-pal-tile, .fd-inspector-tile.t-git { --tint: #0ea5e9; }
.fd-pal-item.t-quality_gate .fd-pal-tile, .fd-inspector-tile.t-quality_gate { --tint: #0e9a9a; }
.fd-pal-item.t-condition .fd-pal-tile, .fd-inspector-tile.t-condition { --tint: #ec4899; }
.fd-pal-item.t-start .fd-pal-tile, .fd-pal-item.t-end .fd-pal-tile, .fd-inspector-tile.t-start, .fd-inspector-tile.t-end { --tint: #64748b; }
.fd-pal-copy { min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.fd-pal-copy b { font-size: 12px; font-weight: 520; }
.fd-pal-copy small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 10px; }
.fd-pal-foot { display: flex; align-items: center; gap: 6px; padding: 10px 12px; border-top: 1px solid var(--fc-border); color: var(--fc-muted-2); font-size: 10px; }

.fd-stage { position: relative; min-width: 0; min-height: 0; overflow: hidden; background-color: #f3f5f9; background-image: radial-gradient(circle, rgba(15, 23, 42, .15) 1px, transparent 1.2px); background-size: 18px 18px; }
:global(html[data-theme="dark"]) .fd-stage { background-color: #0c1017; background-image: radial-gradient(circle, rgba(255, 255, 255, .11) 1px, transparent 1.2px); }
.fd-stage-top { position: absolute; z-index: 16; top: 12px; left: 14px; right: 14px; display: flex; align-items: center; justify-content: space-between; pointer-events: none; }
.fd-stage-top > * { pointer-events: auto; }
.fd-view-tabs { display: flex; align-items: center; gap: 2px; padding: 3px; border: 1px solid var(--fc-border); border-radius: 10px; background: color-mix(in srgb, var(--fc-surface) 88%, transparent); backdrop-filter: blur(12px); box-shadow: var(--fc-shadow-sm); }
.fd-view-tabs button { height: 28px; padding: 0 11px; border: 0; border-radius: 7px; background: transparent; color: var(--fc-muted); font-size: 11.5px; cursor: pointer; }
.fd-view-tabs button.active { background: var(--fc-surface); color: var(--fc-text); font-weight: 550; box-shadow: var(--fc-shadow-sm); }
.fd-run-state { display: flex; align-items: center; gap: 6px; height: 32px; padding: 0 10px; border: 1px solid var(--fc-border); border-radius: 9px; background: color-mix(in srgb, var(--fc-surface) 90%, transparent); backdrop-filter: blur(12px); color: var(--fc-muted); font-size: 11px; box-shadow: var(--fc-shadow-sm); }
.fd-run-state button { border: 0; background: transparent; color: var(--fc-accent); cursor: pointer; font-size: 11px; }
.fd-canvas { position: absolute; inset: 0; }
.fd-markers { position: absolute; }
.fd-vueflow { width: 100%; height: 100%; background: transparent; }
:deep(.vue-flow__pane) { cursor: default; }
:deep(.vue-flow__node) { border: 0; background: transparent; padding: 0; width: auto; box-shadow: none; }
:deep(.vue-flow__node.selected) { box-shadow: none; }
:deep(.vue-flow__edge-path) { transition: stroke .15s, stroke-width .15s; }
:deep(.vue-flow__minimap) { width: 180px; height: 118px; margin: 0 12px 12px 0; border: 1px solid var(--fc-border); border-radius: 11px; background: color-mix(in srgb, var(--fc-surface) 88%, transparent); backdrop-filter: blur(12px); box-shadow: var(--fc-shadow); overflow: hidden; }
:deep(.vue-flow__minimap-mask) { fill: color-mix(in srgb, var(--fc-accent) 8%, transparent); stroke: color-mix(in srgb, var(--fc-accent) 55%, transparent); }
:deep(.vue-flow__minimap-svg) { border-radius: 11px; }
.fd-bottom-tools { position: absolute; z-index: 17; left: 16px; bottom: 14px; height: 40px; display: flex; align-items: center; gap: 2px; padding: 0 8px; border: 1px solid var(--fc-border); border-radius: 11px; background: color-mix(in srgb, var(--fc-surface) 90%, transparent); backdrop-filter: blur(12px); box-shadow: var(--fc-shadow); }
.fd-bottom-tools button { width: 30px; height: 30px; display: grid; place-items: center; border: 0; border-radius: 7px; background: transparent; color: var(--fc-muted); cursor: pointer; }
.fd-bottom-tools button:hover:not(:disabled) { background: var(--fc-hover); color: var(--fc-text); }
.fd-bottom-tools button:disabled { opacity: .35; cursor: default; }
.fd-tool-sep { width: 1px; height: 18px; margin: 0 4px; background: var(--fc-border); }
.fd-zoom-value { min-width: 42px; text-align: center; color: var(--fc-muted); font-size: 11px; }
.fd-zoom-minus { font-size: 20px; line-height: 1; }
.fd-shortcuts { position: absolute; z-index: 15; right: 14px; bottom: 14px; color: var(--fc-muted-2); font-size: 10px; }
.fd-shortcuts + .vue-flow__minimap { bottom: 38px; }

.fd-inspector { min-width: 0; min-height: 0; display: flex; flex-direction: column; border-left: 1px solid var(--fc-border); background: var(--fc-surface); }
.fd-inspector-head { min-height: 66px; display: flex; align-items: center; gap: 9px; padding: 12px 12px 11px 15px; border-bottom: 1px solid var(--fc-border); flex: none; }
.fd-inspector-tile { --tint: var(--fc-accent); width: 34px; height: 34px; display: grid; place-items: center; flex: none; border-radius: 10px; background: color-mix(in srgb, var(--tint) 13%, transparent); color: var(--tint); }
.fd-inspector-title { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.fd-inspector-title b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13.5px; }
.fd-inspector-title small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 10.5px; }
.fc-icon-btn.danger { color: var(--fc-error); }
.fc-icon-btn.danger:hover { background: color-mix(in srgb, var(--fc-error) 9%, transparent); }
.fd-switch-row { display: flex; align-items: flex-start; gap: 8px; margin: 10px 0; padding: 9px 10px; border: 1px solid var(--fc-border); border-radius: 9px; background: var(--fc-surface-2); cursor: pointer; }
.fd-switch-row input { margin-top: 2px; accent-color: var(--fc-accent); }
.fd-switch-row span { display: flex; flex-direction: column; gap: 2px; }
.fd-switch-row b { color: var(--fc-text-2); font-size: 11px; }
.fd-switch-row small { color: var(--fc-muted); font-size: 10px; line-height: 1.5; }
.fd-inspector-body { flex: 1; overflow-y: auto; padding: 13px 15px 24px; display: flex; flex-direction: column; gap: 12px; }
.fd-inspector-label { padding-bottom: 10px; border-bottom: 1px solid var(--fc-border); font-size: 12px; font-weight: 650; }
.fd-inspector-row { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.fd-info-card { display: flex; align-items: flex-start; gap: 9px; padding: 10px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); color: var(--fc-muted); }
.fd-info-card > div { min-width: 0; display: flex; flex-direction: column; gap: 3px; }
.fd-info-card b { color: var(--fc-text-2); font-size: 11.5px; }
.fd-info-card small { color: var(--fc-muted); font-size: 10.5px; line-height: 1.6; }
.fd-extra-config { padding: 9px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); }
.fd-inspector-empty { height: 100%; display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 28px 25px; text-align: center; color: var(--fc-muted); }
.fd-empty-mark { width: 58px; height: 58px; display: grid; place-items: center; margin-bottom: 13px; border-radius: 17px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.fd-inspector-empty h3 { margin: 0 0 6px; color: var(--fc-text); font-size: 15px; }
.fd-inspector-empty p { margin: 0; font-size: 11.5px; line-height: 1.7; }
.fd-overview-grid { width: 100%; display: grid; grid-template-columns: repeat(3, 1fr); gap: 7px; margin: 20px 0; }
.fd-overview-grid > div { padding: 10px 4px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); display: flex; flex-direction: column; gap: 2px; }
.fd-overview-grid b { color: var(--fc-text); font-size: 16px; }
.fd-overview-grid small { font-size: 9.5px; }
.fd-steps { width: 100%; display: grid; gap: 8px; text-align: left; }
.fd-steps > div { display: grid; grid-template-columns: 22px minmax(0, 1fr); column-gap: 8px; row-gap: 2px; align-items: center; }
.fd-steps span { grid-row: 1 / 3; width: 22px; height: 22px; display: grid; place-items: center; border-radius: 7px; background: var(--fc-surface-3); color: var(--fc-muted); font-size: 10px; font-weight: 650; }
.fd-steps b { color: var(--fc-text-2); font-size: 11px; }
.fd-steps small { color: var(--fc-muted); font-size: 10px; }
.fd-modal-hint { margin-top: 12px; padding: 10px 11px; border: 1px solid var(--fc-border); border-radius: 9px; background: var(--fc-surface-2); color: var(--fc-muted); font-size: 11px; line-height: 1.65; }
.fd-validation { display: grid; gap: 8px; }
.fd-validation-result { display: flex; align-items: center; gap: 8px; padding: 11px; border: 1px solid color-mix(in srgb, var(--fc-error) 30%, var(--fc-border)); border-radius: 10px; background: color-mix(in srgb, var(--fc-error) 7%, var(--fc-surface)); color: var(--fc-error); }
.fd-validation-result.ok { border-color: color-mix(in srgb, var(--fc-success) 30%, var(--fc-border)); background: color-mix(in srgb, var(--fc-success) 7%, var(--fc-surface)); color: var(--fc-success); }
.fd-issue { display: flex; align-items: flex-start; gap: 8px; padding: 9px 10px; border-radius: 8px; background: var(--fc-surface-2); font-size: 11px; line-height: 1.5; }
.fd-issue b { flex: none; color: var(--fc-error); font: 10px var(--fc-mono); }
.fd-issue.warning b { color: var(--fc-warning); }

@media (max-width: 1320px) {
  .studio-body { grid-template-columns: 58px minmax(0, 1fr) 320px; }
  .studio-body:has(.fd-palette:not(.collapsed)) { grid-template-columns: 205px minmax(0, 1fr) 320px; }
  .studio-saved { display: none; }
  .studio-project-select { display: none; }
}
@media (max-width: 1080px) {
  .studio-body, .studio-body:has(.fd-palette.collapsed) { grid-template-columns: 58px minmax(0, 1fr); }
  .fd-inspector { display: none; }
  .studio-head { overflow-x: auto; }
}
@media (max-width: 720px) {
  .studio-head { gap: 8px; padding: 0 8px; }
  .studio-header-actions .fc-btn.ghost, .studio-version-select { display: none; }
  .studio-body { grid-template-columns: 1fr; }
  .fd-palette { display: none; }
  .fd-bottom-tools { left: 8px; bottom: 8px; }
  .fd-shortcuts { display: none; }
}
</style>
