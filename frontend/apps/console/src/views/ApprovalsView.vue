<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import AppIcon from '../components/AppIcon.vue'
import MarkdownContent from '../components/MarkdownContent.vue'
import { apiBlob, apiFetch } from '../services/api'
import { useApprovalStore } from '../stores/approvals'

interface ApprovalRow {
  id: string; projectId: string; runId: string; approvalCode: string; approvalType: string; status: string
  approverUserId?: string; comment?: string; dueAt?: string; createdAt?: string
  runName?: string; runStatus?: string; currentNodeKey?: string; requirementId?: string
  projectName?: string; projectKey?: string; requirementTitle?: string; requirementKey?: string
}
interface WorkflowNode { key: string; type: string; name?: string; config?: Record<string, unknown> }
interface WorkflowEdge { fromKey: string; toKey: string; condition?: string }
interface RunNode {
  id: string; nodeKey: string; nodeType: string; iterationNo?: number; status: string
  outputSnapshot?: unknown; errorCode?: string; errorMessage?: string; startedAt?: string; completedAt?: string
}
interface ArtifactRow {
  id: string; artifactKey: string; artifactType: string; name: string; versionNo?: number
  contentType?: string; fileSizeBytes?: number; sourceNodeKey?: string; contentUrl: string; metadata?: Record<string, unknown>; createdAt?: string
}
interface HistoryRow { id: string; action: string; actorType?: string; actorId?: string; metadata?: Record<string, unknown>; occurredAt?: string }
interface ApprovalDetail {
  approval: ApprovalRow & { decision?: string; decisionPayload?: Record<string, any> }
  run: { id: string; displayName: string; status: string; currentNodeKey?: string; requirementId?: string; workflowVersionId?: string; totalTokens?: number; totalCost?: number; createdAt?: string; startedAt?: string; completedAt?: string }
  project: { id?: string; projectKey?: string; name?: string; description?: string; status?: string }
  requirement: { id?: string; requirementKey?: string; title?: string; requirementType?: string; priority?: string; status?: string; currentVersionNo?: number; prdMarkdown?: string; rawInput?: Record<string, any>; acceptanceCriteria?: unknown[]; userStories?: unknown[]; openQuestions?: unknown[] }
  workflow: { id?: string; workflowCode?: string; name?: string; versionId?: string; versionNo?: number; versionStatus?: string; spec?: { nodes?: WorkflowNode[]; edges?: WorkflowEdge[] } }
  nodes: RunNode[]
  artifacts: ArtifactRow[]
  history: HistoryRow[]
}

const approvalStore = useApprovalStore()
const rows = ref<ApprovalRow[]>([])
const selectedId = ref('')
const detail = ref<ApprovalDetail | null>(null)
const loading = ref(false)
const detailLoading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const decisionForm = reactive({
  decision: 'approve',
  comment: '',
  artifactVersionId: '',
  feedbackTargetNodeKey: '',
  feedback: '',
  informationRequest: '',
  targetApproverUserId: '',
  escalationReason: '',
})
const information = reactive({ response: '' })
const artifactPreview = reactive({ id: '', name: '', loading: false, error: '', text: '', contentType: '' })

const approvalStatusLabels: Record<string, string> = {
  pending: '待处理', escalated: '已升级', information_required: '待补充信息', approved: '已通过', rejected: '已拒绝',
  changes_requested: '需修改', cancelled: '已取消', expired: '已过期',
}
const approvalTypeLabels: Record<string, string> = {
  business: '业务确认', prd: 'PRD 评审', prototype: '原型确认', ui: 'UI 确认', architecture: '架构评审',
  quality: '质量门禁', release: '发布确认', exception: '异常处理',
}
const runStatusLabels: Record<string, string> = {
  created: '已创建', queued: '排队中', running: '运行中', waiting_approval: '待确认', paused: '已暂停',
  blocked: '已阻塞', failed: '失败', completed: '已完成', cancelled: '已取消', terminated: '已终止',
}
const nodeStatusLabels: Record<string, string> = {
  pending: '待执行', ready: '就绪', running: '运行中', waiting_approval: '待确认', succeeded: '已完成', failed: '失败',
  skipped: '已跳过', cancelled: '已取消', blocked: '已阻塞',
}
const nodeTypeLabels: Record<string, string> = {
  start: '开始', end: '结束', agent: 'Agent', human_gate: '人工确认', quality_gate: '质量门禁', test: '测试',
  build: '构建', script: '脚本', git: 'Git', command: '命令',
}
const decisionLabels: Record<string, string> = {
  approve: '通过', approve_with_changes: '修改后通过', request_changes: '退回修改', provide_information: '要求补充信息',
  escalate: '升级审批', reject: '拒绝', cancel: '取消',
}

const selectedRow = computed(() => rows.value.find((row) => row.id === selectedId.value) ?? null)
const currentApproval = computed(() => detail.value?.approval ?? null)
const requirement = computed(() => detail.value?.requirement ?? {})
const run = computed(() => detail.value?.run ?? { id: '', displayName: '', status: '' })
const description = computed(() => {
  const value = requirement.value.rawInput?.description
  return typeof value === 'string' ? value : ''
})
const acceptanceCriteria = computed(() => {
  const value = requirement.value.acceptanceCriteria
  return Array.isArray(value) ? value.map(String) : []
})
const nodeMap = computed(() => new Map((detail.value?.nodes ?? []).map((node) => [node.nodeKey, node])))
const flowNodes = computed(() => {
  const specNodes = detail.value?.workflow?.spec?.nodes ?? []
  const currentKey = detail.value?.run?.currentNodeKey
  return specNodes.map((node) => {
    const execution = nodeMap.value.get(node.key)
    const type = String(node.type ?? '').toLowerCase()
    let status = execution?.status
    if (!status && type === 'start') status = 'succeeded'
    if (!status && node.key === currentKey) status = 'waiting_approval'
    return {
      key: node.key,
      name: node.name || node.key,
      type,
      status: status || 'pending',
      error: execution?.errorMessage,
    }
  })
})
const upstreamOutputs = computed(() => {
  const specNames = new Map((detail.value?.workflow?.spec?.nodes ?? []).map((node) => [node.key, node.name || node.key]))
  return (detail.value?.nodes ?? [])
    .filter((node) => node.status === 'succeeded')
    .map((node) => ({ key: node.nodeKey, label: specNames.get(node.nodeKey) || node.nodeKey, markdown: nodeOutputMarkdown(node) }))
    .filter((item) => item.markdown.trim().length > 0)
    .slice(-3)
})
const feedbackTargets = computed(() => {
  const gateKey = detail.value?.run?.currentNodeKey
  const gateIndex = flowNodes.value.findIndex((node) => node.key === gateKey)
  return flowNodes.value
    .slice(0, gateIndex >= 0 ? gateIndex : flowNodes.value.length)
    .filter((node) => node.type !== 'start' && node.type !== 'end')
})
const isInformationRequired = computed(() => currentApproval.value?.status === 'information_required')
const textArtifacts = computed(() => (detail.value?.artifacts ?? []).filter((artifact) => isTextArtifact(artifact)))
const approvalCodeLabel = computed(() => currentApproval.value ? `${currentApproval.value.approvalCode} · ${approvalTypeLabels[currentApproval.value.approvalType] ?? currentApproval.value.approvalType}` : '')
const detailTitle = computed(() => requirement.value.title || run.value.displayName || '审批详情')

onMounted(load)
watch(selectedId, (id, previous) => {
  if (!id || id === previous) return
  void loadDetail(id)
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await apiFetch<ApprovalRow[]>('/api/v1/approvals/pending')
    approvalStore.setPendingCount(rows.value.length)
    if (selectedId.value && rows.value.some((row) => row.id === selectedId.value)) {
      await loadDetail(selectedId.value)
    } else if (rows.value.length) {
      selectedId.value = rows.value[0].id
    } else {
      selectedId.value = ''
      detail.value = null
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载待办失败'
  } finally {
    loading.value = false
  }
}

async function loadDetail(id: string) {
  detailLoading.value = true
  error.value = ''
  try {
    const value = await apiFetch<ApprovalDetail>('/api/v1/approvals/' + id)
    detail.value = value
    resetDecisionForm(value.approval.status)
    artifactPreview.id = ''
    artifactPreview.name = ''
    artifactPreview.text = ''
    artifactPreview.error = ''
    const firstArtifact = value.artifacts.find((artifact) => isTextArtifact(artifact))
    if (firstArtifact) await previewArtifact(firstArtifact)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载审批详情失败'
    detail.value = null
  } finally {
    detailLoading.value = false
  }
}

function resetDecisionForm(status: string) {
  Object.assign(decisionForm, {
    decision: status === 'information_required' ? 'provide_information' : 'approve',
    comment: '', artifactVersionId: '', feedbackTargetNodeKey: '', feedback: '', informationRequest: '',
    targetApproverUserId: '', escalationReason: '',
  })
  information.response = ''
}

function parseValue(value: unknown): any {
  if (value == null) return null
  if (typeof value === 'object') {
    const object = value as Record<string, any>
    if (typeof object.value === 'string') return parseValue(object.value)
    return value
  }
  if (typeof value !== 'string') return value
  const trimmed = value.trim()
  if (!trimmed) return ''
  if ((trimmed.startsWith('{') && trimmed.endsWith('}')) || (trimmed.startsWith('[') && trimmed.endsWith(']')) || (trimmed.startsWith('"') && trimmed.endsWith('"'))) {
    try { return JSON.parse(trimmed) } catch { return value }
  }
  return value
}

function nodeOutputMarkdown(node: RunNode): string {
  const output = parseValue(node.outputSnapshot)
  if (!output) return node.errorMessage ?? ''
  if (typeof output === 'string') return output
  const raw = output.prdMarkdown ?? output.summary ?? output.message ?? output.output ?? output.content
  if (raw == null) return node.errorMessage ?? ''
  const parsed = parseValue(raw)
  if (typeof parsed === 'string') return parsed
  if (parsed && typeof parsed === 'object') {
    if (typeof parsed.prdMarkdown === 'string') return parsed.prdMarkdown
    if (typeof parsed.summary === 'string') return parsed.summary
    if (typeof parsed.message === 'string') return parsed.message
    return '```json\n' + JSON.stringify(parsed, null, 2) + '\n```'
  }
  return String(parsed ?? '')
}

function isTextArtifact(artifact: ArtifactRow) {
  const type = (artifact.contentType ?? '').toLowerCase()
  const artifactType = (artifact.artifactType ?? '').toLowerCase()
  return type.startsWith('text/') || type.includes('json') || type.includes('yaml') || type.includes('markdown') || artifactType.includes('prd') || artifactType.includes('architecture') || artifactType.includes('report') || artifactType.includes('spec')
}

async function previewArtifact(artifact: ArtifactRow) {
  artifactPreview.id = artifact.id
  artifactPreview.name = artifact.name
  artifactPreview.loading = true
  artifactPreview.error = ''
  artifactPreview.text = ''
  artifactPreview.contentType = artifact.contentType ?? ''
  try {
    const result = await apiBlob(artifact.contentUrl)
    let text = await result.blob.text()
    if ((result.contentType || artifact.contentType || '').includes('json')) {
      try { text = '```json\n' + JSON.stringify(JSON.parse(text), null, 2) + '\n```' } catch { /* keep raw text */ }
    }
    artifactPreview.text = text
  } catch (e) {
    artifactPreview.error = e instanceof Error ? e.message : '读取产物失败'
  } finally {
    artifactPreview.loading = false
  }
}

async function decide() {
  if (!currentApproval.value || busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  const body: Record<string, unknown> = {
    decision: decisionForm.decision,
    comment: decisionForm.comment || undefined,
    artifactVersionId: decisionForm.artifactVersionId || undefined,
    feedbackTargetNodeKey: decisionForm.feedbackTargetNodeKey || undefined,
    feedback: decisionForm.feedback || undefined,
    informationRequest: decisionForm.informationRequest || undefined,
    targetApproverUserId: decisionForm.targetApproverUserId || undefined,
    escalationReason: decisionForm.escalationReason || undefined,
  }
  try {
    await apiFetch('/api/v1/approvals/' + currentApproval.value.id + '/decide', { method: 'POST', body: JSON.stringify(body) })
    notice.value = '审批动作已记录：' + (decisionLabels[decisionForm.decision] ?? decisionForm.decision)
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '提交审批失败'
  } finally {
    busy.value = false
  }
}

async function provideInformation() {
  if (!currentApproval.value || busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await apiFetch('/api/v1/approvals/' + currentApproval.value.id + '/information', {
      method: 'POST',
      body: JSON.stringify({ response: information.response }),
    })
    notice.value = '补充信息已提交，审批已重新激活'
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '提交信息失败'
  } finally {
    busy.value = false
  }
}

function approvalStatusLabel(status?: string) { return approvalStatusLabels[status ?? ''] ?? status ?? '未知' }
function runStatusLabel(status?: string) { return runStatusLabels[status ?? ''] ?? status ?? '未知' }
function nodeStatusLabel(status?: string) { return nodeStatusLabels[status ?? ''] ?? status ?? '未知' }
function nodeTypeLabel(type?: string) { return nodeTypeLabels[(type ?? '').toLowerCase()] ?? type ?? '节点' }
function formatTime(value?: string) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}
function historyText(event: HistoryRow) {
  const meta = event.metadata ?? {}
  return meta.summary || meta.comment || meta.decision || meta.status || event.action
}
</script>

<template>
  <div class="approval-page">
    <div class="fc-page-header approval-header">
      <div>
        <h2 class="fc-page-title">待我确认</h2>
        <p class="fc-page-subtitle">先看流程进度、任务内容和上游产物，再做人工决策；审批不会再脱离上下文。</p>
      </div>
      <div class="fc-header-actions">
        <span class="approval-count">{{ rows.length }} 条待确认</span>
        <button class="fc-btn" :disabled="loading" @click="load"><AppIcon name="refresh" :size="15" />刷新</button>
      </div>
    </div>

    <div v-if="error" class="fc-alert">{{ error }}</div>
    <div v-if="notice" class="fc-alert success">{{ notice }}</div>

    <div class="approval-layout" :class="{ 'is-loading': loading || detailLoading }">
      <aside class="approval-list fc-card">
        <div class="approval-list-head">
          <div><b>审批队列</b><small>等待人工确认的门禁</small></div>
          <span class="fc-chip" :class="{ accent: rows.length > 0 }">{{ rows.length }}</span>
        </div>
        <div v-if="rows.length" class="approval-list-body">
          <button v-for="row in rows" :key="row.id" class="approval-row" :class="{ active: row.id === selectedId }" @click="selectedId = row.id">
            <span class="approval-row-icon"><AppIcon name="approval" :size="16" /></span>
            <span class="approval-row-copy">
              <span class="approval-row-top"><b>{{ row.approvalCode }} · {{ approvalTypeLabels[row.approvalType] ?? row.approvalType }}</b><span class="fc-status" :class="row.status">{{ approvalStatusLabel(row.status) }}</span></span>
              <strong>{{ row.requirementTitle || row.runName || '未命名任务' }}</strong>
              <small>{{ row.projectName || row.projectKey || '项目' }} · Run {{ row.runId.slice(0, 8) }}</small>
              <small>当前节点 <code>{{ row.currentNodeKey || '—' }}</code> · 截止 {{ formatTime(row.dueAt) }}</small>
            </span>
          </button>
        </div>
        <div v-else class="approval-empty-list">
          <span class="approval-empty-icon"><AppIcon name="check" :size="22" /></span>
          <b>没有待确认事项</b>
          <small>流程运行到人工门禁时，会在这里显示完整上下文与审批操作。</small>
        </div>
      </aside>

      <section class="approval-detail fc-card">
        <template v-if="detail && currentApproval">
          <div class="approval-detail-head">
            <div class="approval-title-block">
              <span class="approval-heading-icon"><AppIcon name="approval" :size="19" /></span>
              <div>
                <div class="approval-title-line">
                  <h3>{{ detailTitle }}</h3>
                  <span class="fc-status" :class="currentApproval.status">{{ approvalStatusLabel(currentApproval.status) }}</span>
                </div>
                <div class="approval-meta-line">
                  <span>{{ approvalCodeLabel }}</span>
                  <span>{{ detail.project?.name || detail.project?.projectKey || '本地项目' }}</span>
                  <span v-if="requirement.requirementKey">需求 <code>{{ requirement.requirementKey }}</code></span>
                  <span>Run <code>{{ detail.run.id.slice(0, 8) }}</code></span>
                </div>
              </div>
            </div>
            <div class="approval-due">
              <small>截止时间</small>
              <b>{{ formatTime(currentApproval.dueAt) }}</b>
            </div>
          </div>

          <div class="approval-detail-scroll">
            <div class="approval-stat-grid">
              <div class="approval-stat"><small>运行状态</small><b><span class="fc-status" :class="detail.run.status">{{ runStatusLabel(detail.run.status) }}</span></b><span>当前节点 {{ detail.run.currentNodeKey || '—' }}</span></div>
              <div class="approval-stat"><small>流程版本</small><b>{{ detail.workflow?.name || '未关联流程' }}</b><span>v{{ detail.workflow?.versionNo ?? '—' }} · {{ detail.workflow?.versionStatus || '—' }}</span></div>
              <div class="approval-stat"><small>审批类型</small><b>{{ approvalTypeLabels[currentApproval.approvalType] ?? currentApproval.approvalType }}</b><span>{{ currentApproval.approvalCode }} · 人工门禁</span></div>
              <div class="approval-stat"><small>消耗</small><b>{{ detail.run.totalTokens ?? 0 }} tokens</b><span>开始 {{ formatTime(detail.run.startedAt || detail.run.createdAt) }}</span></div>
            </div>

            <section class="approval-section">
              <div class="approval-section-head"><div><b>流程详情</b><small>节点执行到当前门禁的真实进度</small></div></div>
              <div class="approval-flow">
                <div v-for="(node, index) in flowNodes" :key="node.key" class="approval-flow-item" :class="node.status">
                  <div class="approval-flow-node">
                    <span class="approval-flow-icon"><AppIcon :name="node.type === 'human_gate' ? 'hand' : node.type === 'agent' ? 'bot' : node.type === 'start' ? 'play' : node.type === 'end' ? 'check' : 'workflow'" :size="14" /></span>
                    <div><b>{{ node.name }}</b><small>{{ nodeTypeLabel(node.type) }} · {{ nodeStatusLabel(node.status) }}</small></div>
                  </div>
                  <AppIcon v-if="index < flowNodes.length - 1" class="approval-flow-arrow" name="chevronRight" :size="14" />
                </div>
              </div>
            </section>

            <section class="approval-section">
              <div class="approval-section-head"><div><b>审批依据</b><small>任务描述、上游节点输出与 PRD</small></div></div>
              <div class="approval-basis-grid">
                <div class="approval-task-card">
                  <div class="approval-card-title"><AppIcon name="requirement" :size="15" /><b>任务内容</b></div>
                  <MarkdownContent v-if="description" :source="description" />
                  <p v-else class="approval-muted">暂无任务描述。</p>
                  <div v-if="acceptanceCriteria.length" class="approval-ac">
                    <small>验收标准</small>
                    <ol><li v-for="(item, index) in acceptanceCriteria" :key="index">{{ item }}</li></ol>
                  </div>
                </div>
                <div class="approval-output-card">
                  <div class="approval-card-title"><AppIcon name="sparkles" :size="15" /><b>上游节点输出</b></div>
                  <template v-if="upstreamOutputs.length">
                    <details v-for="output in upstreamOutputs" :key="output.key" class="approval-output-detail" open>
                      <summary>{{ output.label }}</summary>
                      <MarkdownContent :source="output.markdown" />
                    </details>
                  </template>
                  <p v-else class="approval-muted">上游节点尚未产生可展示的输出。</p>
                  <details v-if="requirement.prdMarkdown" class="approval-output-detail" open>
                    <summary>需求 PRD</summary>
                    <MarkdownContent :source="requirement.prdMarkdown" />
                  </details>
                </div>
              </div>
            </section>

            <section class="approval-section">
              <div class="approval-section-head"><div><b>待审产物</b><small>点击产物查看原文，审批前可核对交付物</small></div></div>
              <div v-if="detail.artifacts.length" class="approval-artifact-layout">
                <div class="approval-artifact-list">
                  <button v-for="artifact in detail.artifacts" :key="artifact.id" class="approval-artifact-item" :class="{ active: artifact.id === artifactPreview.id, disabled: !isTextArtifact(artifact) }" :disabled="!isTextArtifact(artifact)" @click="previewArtifact(artifact)">
                    <AppIcon name="artifact" :size="15" />
                    <span><b>{{ artifact.name }}</b><small>{{ artifact.artifactType }} · v{{ artifact.versionNo ?? 1 }} · {{ artifact.sourceNodeKey || '运行产物' }}</small></span>
                    <AppIcon name="chevronRight" :size="14" />
                  </button>
                </div>
                <div class="approval-artifact-preview">
                  <div v-if="artifactPreview.id" class="approval-preview-head"><b>{{ artifactPreview.name }}</b><small>{{ artifactPreview.contentType }}</small></div>
                  <div v-if="artifactPreview.loading" class="approval-muted">正在读取产物…</div>
                  <div v-else-if="artifactPreview.error" class="fc-alert">{{ artifactPreview.error }}</div>
                  <MarkdownContent v-else-if="artifactPreview.text" :source="artifactPreview.text" />
                  <div v-else class="approval-muted">选择左侧产物查看内容。</div>
                </div>
              </div>
              <div v-else class="approval-muted approval-empty-box">该运行暂未生成待审产物。</div>
            </section>

            <section v-if="detail.history.length" class="approval-section">
              <div class="approval-section-head"><div><b>审批记录</b><small>此前的审批动作与系统事件</small></div></div>
              <div class="approval-history">
                <div v-for="event in detail.history" :key="event.id" class="approval-history-item">
                  <span class="approval-history-dot" />
                  <div><b>{{ event.action }}</b><small>{{ formatTime(event.occurredAt) }} · {{ event.actorType || 'system' }}</small><p>{{ historyText(event) }}</p></div>
                </div>
              </div>
            </section>
          </div>

          <div class="approval-decision">
            <template v-if="isInformationRequired">
              <div class="approval-decision-head"><div><b>补充信息</b><small>该审批需要补充信息后才会重新激活</small></div></div>
              <textarea v-model="information.response" class="native-textarea approval-textarea" rows="4" placeholder="填写需要补充的信息，例如验收标准、范围说明或风险处理方案" />
              <div class="approval-decision-actions"><button class="fc-btn primary" :disabled="busy || !information.response.trim()" @click="provideInformation"><AppIcon name="send" :size="14" />提交补充信息</button></div>
            </template>
            <template v-else>
              <div class="approval-decision-head">
                <div><b>审批操作</b><small>查看上方内容后，选择动作并写清意见；流程会按结果继续或回退</small></div>
                <div class="approval-quick-actions">
                  <button class="fc-btn small" :class="{ primary: decisionForm.decision === 'approve' }" @click="decisionForm.decision = 'approve'"><AppIcon name="check" :size="13" />通过</button>
                  <button class="fc-btn small" :class="{ primary: decisionForm.decision === 'request_changes' }" @click="decisionForm.decision = 'request_changes'"><AppIcon name="undo" :size="13" />退回修改</button>
                  <button class="fc-btn small danger" :class="{ primary: decisionForm.decision === 'reject' }" @click="decisionForm.decision = 'reject'"><AppIcon name="x" :size="13" />拒绝</button>
                </div>
              </div>
              <div class="approval-decision-grid">
                <label class="approval-field"><span>审批动作</span><select v-model="decisionForm.decision" class="fc-select"><option v-for="(label, value) in decisionLabels" :key="value" :value="value">{{ label }}</option></select></label>
                <label v-if="decisionForm.decision === 'approve_with_changes'" class="approval-field"><span>修改后通过的产物</span><select v-model="decisionForm.artifactVersionId" class="fc-select"><option value="">选择产物</option><option v-for="artifact in detail.artifacts" :key="artifact.id" :value="artifact.id">{{ artifact.name }} · v{{ artifact.versionNo ?? 1 }}</option></select></label>
                <label v-if="decisionForm.decision === 'request_changes'" class="approval-field"><span>退回到节点</span><select v-model="decisionForm.feedbackTargetNodeKey" class="fc-select"><option value="">选择上游节点</option><option v-for="node in feedbackTargets" :key="node.key" :value="node.key">{{ node.name }}（{{ nodeStatusLabel(node.status) }}）</option></select></label>
                <label v-if="decisionForm.decision === 'escalate'" class="approval-field"><span>升级给用户 ID</span><input v-model="decisionForm.targetApproverUserId" class="approval-input" placeholder="项目成员用户 ID" /></label>
                <label v-if="decisionForm.decision === 'provide_information'" class="approval-field wide"><span>需要补充的信息</span><textarea v-model="decisionForm.informationRequest" class="native-textarea" rows="2" placeholder="写清楚需要补充哪些信息" /></label>
                <label v-if="decisionForm.decision === 'escalate'" class="approval-field wide"><span>升级原因</span><input v-model="decisionForm.escalationReason" class="approval-input" placeholder="为什么需要升级审批" /></label>
                <label v-if="decisionForm.decision === 'request_changes'" class="approval-field wide"><span>返工反馈</span><textarea v-model="decisionForm.feedback" class="native-textarea" rows="2" placeholder="写明需要返工的问题和验收要求" /></label>
                <label class="approval-field wide"><span>审批意见</span><textarea v-model="decisionForm.comment" class="native-textarea" rows="3" placeholder="写下你的判断依据或补充说明" /></label>
              </div>
              <div class="approval-decision-actions">
                <small>当前选择：{{ decisionLabels[decisionForm.decision] }}。提交后会写入审批历史与运行事件。</small>
                <button class="fc-btn primary" :disabled="busy" @click="decide"><AppIcon name="approval" :size="14" />提交审批决策</button>
              </div>
            </template>
          </div>
        </template>

        <div v-else class="approval-empty-detail">
          <span class="approval-empty-icon"><AppIcon name="approval" :size="26" /></span>
          <h3>{{ rows.length ? '选择一个待确认事项' : '当前没有需要处理的审批' }}</h3>
          <p>选中左侧审批后，会加载流程节点、任务内容、上游产物和审批记录，确认后再做决定。</p>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.approval-page { height: calc(100vh - 104px); min-height: 0; display: flex; flex-direction: column; gap: 14px; }
.approval-header { margin-bottom: 0; }
.approval-count { color: var(--fc-muted); font-size: 12px; }
.approval-layout { flex: 1; display: grid; grid-template-columns: 330px minmax(0, 1fr); gap: 14px; align-items: stretch; min-height: 0; }
.approval-layout.is-loading { opacity: .72; transition: opacity .15s; }
.approval-list { display: flex; flex-direction: column; min-height: 0; overflow: hidden; }
.approval-list-head { display: flex; align-items: center; justify-content: space-between; padding: 15px 15px 12px; border-bottom: 1px solid var(--fc-border); }
.approval-list-head > div { display: flex; flex-direction: column; gap: 2px; }
.approval-list-head b { font-size: 13px; }
.approval-list-head small { color: var(--fc-muted); font-size: 10.5px; }
.approval-list-body { display: flex; flex-direction: column; gap: 7px; padding: 10px; overflow-y: auto; }
.approval-row { display: flex; align-items: flex-start; gap: 9px; width: 100%; padding: 11px; border: 1px solid var(--fc-border); border-radius: 11px; background: var(--fc-surface); color: var(--fc-text); text-align: left; cursor: pointer; transition: border-color .15s, background .15s, box-shadow .15s; }
.approval-row:hover { background: var(--fc-hover); }
.approval-row.active { border-color: color-mix(in srgb, var(--fc-accent) 40%, var(--fc-border)); background: var(--fc-accent-soft); box-shadow: var(--fc-shadow-sm); }
.approval-row-icon { width: 30px; height: 30px; display: grid; place-items: center; flex: none; border-radius: 9px; background: var(--fc-surface-3); color: var(--fc-accent); }
.approval-row-copy { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 4px; }
.approval-row-top { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.approval-row-copy b { font-size: 11.5px; color: var(--fc-text-2); }
.approval-row-copy strong { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12.5px; }
.approval-row-copy small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 10px; }
.approval-row-copy code { font-family: var(--fc-mono); color: var(--fc-text-2); }
.approval-empty-list, .approval-empty-detail { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 7px; min-height: 280px; padding: 28px; color: var(--fc-muted); text-align: center; }
.approval-empty-list { margin: auto; }
.approval-empty-icon { width: 46px; height: 46px; display: grid; place-items: center; margin-bottom: 4px; border-radius: 14px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.approval-empty-list b, .approval-empty-detail h3 { margin: 0; color: var(--fc-text); font-size: 14px; }
.approval-empty-list small, .approval-empty-detail p { max-width: 420px; margin: 0; color: var(--fc-muted); font-size: 11px; line-height: 1.7; }
.approval-detail { display: flex; flex-direction: column; min-width: 0; min-height: 0; height: 100%; overflow: hidden; }
.approval-detail-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 14px; padding: 15px 17px; border-bottom: 1px solid var(--fc-border); }
.approval-title-block { display: flex; align-items: flex-start; gap: 10px; min-width: 0; }
.approval-heading-icon { width: 34px; height: 34px; display: grid; place-items: center; flex: none; border-radius: 10px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.approval-title-line { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.approval-title-line h3 { margin: 0; font-size: 15px; line-height: 1.4; }
.approval-meta-line { display: flex; gap: 8px; flex-wrap: wrap; margin-top: 4px; color: var(--fc-muted); font-size: 10.5px; }
.approval-meta-line code { font-family: var(--fc-mono); color: var(--fc-text-2); }
.approval-due { display: flex; flex-direction: column; align-items: flex-end; gap: 3px; flex: none; color: var(--fc-muted); font-size: 10px; }
.approval-due b { color: var(--fc-text-2); font-size: 11px; }
.approval-detail-scroll { flex: 1; min-height: 0; overflow-y: auto; padding: 15px 17px 18px; }
.approval-stat-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.approval-stat { display: flex; flex-direction: column; gap: 4px; min-width: 0; padding: 10px 11px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); }
.approval-stat small, .approval-stat > span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 10px; }
.approval-stat b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-text); font-size: 12px; }
.approval-stat .fc-status { align-self: flex-start; }
.approval-section { margin-top: 18px; }
.approval-section-head, .approval-decision-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 9px; }
.approval-section-head > div, .approval-decision-head > div:first-child { display: flex; flex-direction: column; gap: 2px; }
.approval-section-head b, .approval-decision-head b { font-size: 12.5px; }
.approval-section-head small, .approval-decision-head small { color: var(--fc-muted); font-size: 10.5px; }
.approval-flow { display: flex; align-items: stretch; gap: 2px; overflow-x: auto; padding: 4px 2px 6px; }
.approval-flow-item { display: flex; align-items: center; gap: 2px; flex: 1 0 102px; }
.approval-flow-node { flex: 1; min-width: 0; display: flex; align-items: center; gap: 5px; padding: 7px 6px; border: 1px solid var(--fc-border); border-radius: 9px; background: var(--fc-surface); }
.approval-flow-node > div { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.approval-flow-node b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 10.5px; }
.approval-flow-node small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 9.5px; }
.approval-flow-icon { width: 22px; height: 22px; display: grid; place-items: center; flex: none; border-radius: 6px; background: var(--fc-surface-3); color: var(--fc-muted); }
.approval-flow-item.succeeded .approval-flow-node { border-color: color-mix(in srgb, var(--fc-success) 25%, var(--fc-border)); }
.approval-flow-item.succeeded .approval-flow-icon { background: color-mix(in srgb, var(--fc-success) 12%, transparent); color: var(--fc-success); }
.approval-flow-item.waiting_approval .approval-flow-node, .approval-flow-item.running .approval-flow-node { border-color: color-mix(in srgb, var(--fc-warning) 45%, var(--fc-border)); background: color-mix(in srgb, var(--fc-warning) 6%, var(--fc-surface)); }
.approval-flow-item.waiting_approval .approval-flow-icon, .approval-flow-item.running .approval-flow-icon { background: color-mix(in srgb, var(--fc-warning) 13%, transparent); color: var(--fc-warning); }
.approval-flow-item.failed .approval-flow-node, .approval-flow-item.blocked .approval-flow-node { border-color: color-mix(in srgb, var(--fc-error) 35%, var(--fc-border)); }
.approval-flow-arrow { width: 12px; color: var(--fc-muted-2); flex: none; }
.approval-basis-grid { display: grid; grid-template-columns: minmax(0, .9fr) minmax(0, 1.25fr); gap: 10px; align-items: start; }
.approval-task-card, .approval-output-card { min-width: 0; padding: 12px; border: 1px solid var(--fc-border); border-radius: 11px; background: var(--fc-surface-2); }
.approval-card-title { display: flex; align-items: center; gap: 6px; margin-bottom: 8px; color: var(--fc-text); font-size: 11.5px; }
.approval-card-title .app-icon { color: var(--fc-accent); }
.approval-muted { margin: 0; color: var(--fc-muted); font-size: 11px; line-height: 1.65; }
.approval-ac { margin-top: 12px; padding-top: 10px; border-top: 1px solid var(--fc-border); }
.approval-ac small { color: var(--fc-muted); font-size: 10px; }
.approval-ac ol { margin: 6px 0 0; padding-left: 18px; color: var(--fc-text-2); font-size: 10.5px; line-height: 1.7; }
.approval-output-detail { margin: 0 0 8px; }
.approval-output-detail:last-child { margin-bottom: 0; }
.approval-output-detail summary { margin-bottom: 6px; color: var(--fc-text-2); font-size: 11px; font-weight: 600; cursor: pointer; }
.approval-artifact-layout { display: grid; grid-template-columns: 230px minmax(0, 1fr); gap: 10px; min-height: 170px; }
.approval-artifact-list { display: flex; flex-direction: column; gap: 6px; max-height: 340px; overflow-y: auto; }
.approval-artifact-item { display: flex; align-items: center; gap: 7px; width: 100%; padding: 8px 9px; border: 1px solid var(--fc-border); border-radius: 9px; background: var(--fc-surface); color: var(--fc-text-2); text-align: left; cursor: pointer; }
.approval-artifact-item:hover, .approval-artifact-item.active { border-color: color-mix(in srgb, var(--fc-accent) 40%, var(--fc-border)); background: var(--fc-accent-soft); }
.approval-artifact-item.disabled { opacity: .5; cursor: default; }
.approval-artifact-item > span { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.approval-artifact-item b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 10.5px; }
.approval-artifact-item small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 9px; }
.approval-artifact-preview { min-width: 0; max-height: 340px; overflow: auto; padding: 11px 12px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface); }
.approval-preview-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 8px; padding-bottom: 7px; border-bottom: 1px solid var(--fc-border); }
.approval-preview-head b { font-size: 11px; }
.approval-preview-head small { color: var(--fc-muted); font-size: 9.5px; }
.approval-empty-box { padding: 14px; border: 1px dashed var(--fc-border-strong); border-radius: 10px; background: var(--fc-surface-2); }
.approval-history { display: flex; flex-direction: column; gap: 0; padding-left: 4px; }
.approval-history-item { position: relative; display: flex; gap: 9px; padding-bottom: 12px; }
.approval-history-item::before { content: ""; position: absolute; left: 4px; top: 12px; bottom: -4px; width: 1px; background: var(--fc-border); }
.approval-history-item:last-child::before { display: none; }
.approval-history-dot { width: 9px; height: 9px; margin-top: 3px; flex: none; border: 2px solid var(--fc-surface); border-radius: 50%; background: var(--fc-accent); box-shadow: 0 0 0 1px var(--fc-accent); }
.approval-history-item > div { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.approval-history-item b { font-size: 11px; }
.approval-history-item small, .approval-history-item p { color: var(--fc-muted); font-size: 10px; }
.approval-history-item p { margin: 2px 0 0; line-height: 1.5; word-break: break-word; }
.approval-decision { flex: none; padding: 13px 17px 15px; border-top: 1px solid var(--fc-border); background: var(--fc-surface-2); }
.approval-quick-actions { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.approval-quick-actions .fc-btn.primary { border-color: var(--fc-accent); background: var(--fc-accent); color: #fff; }
.approval-decision-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 9px; }
.approval-field { display: flex; flex-direction: column; gap: 5px; min-width: 0; color: var(--fc-muted); font-size: 10.5px; }
.approval-field.wide { grid-column: 1 / -1; }
.approval-input { height: 34px; padding: 0 10px; border: 1px solid var(--fc-border-strong); border-radius: 8px; background: var(--fc-surface); color: var(--fc-text); outline: 0; font-size: 11.5px; }
.approval-input:focus, .approval-field .fc-select:focus, .approval-textarea:focus { border-color: color-mix(in srgb, var(--fc-accent) 55%, var(--fc-border)); box-shadow: 0 0 0 3px color-mix(in srgb, var(--fc-accent) 10%, transparent); }
.approval-textarea { width: 100%; min-height: 64px; }
.approval-decision-actions { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-top: 10px; }
.approval-decision-actions small { color: var(--fc-muted); font-size: 10px; line-height: 1.5; }
@media (max-width: 1180px) {
  .approval-layout { grid-template-columns: 285px minmax(0, 1fr); }
  .approval-stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .approval-basis-grid { grid-template-columns: 1fr; }
}
@media (max-width: 900px) {
  .approval-page { height: auto; min-height: 0; }
  .approval-layout { grid-template-columns: 1fr; min-height: 0; }
  .approval-list { max-height: 310px; }
  .approval-detail { min-height: 620px; }
  .approval-detail-head, .approval-decision-actions { flex-direction: column; align-items: stretch; }
  .approval-due { align-items: flex-start; }
  .approval-artifact-layout { grid-template-columns: 1fr; }
  .approval-decision-grid { grid-template-columns: 1fr; }
}
</style>
