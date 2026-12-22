<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import AppIcon from '../components/AppIcon.vue'
import { apiFetch } from '../services/api'

interface ProjectRow { id: string; name: string; projectKey: string }
interface Capability { id: string; name: string; available: boolean; version?: string; message?: string; credentialAvailable: boolean; engine: string }
interface ModelRow { id: string; modelCode: string; displayName: string; status?: string }
interface AgentRow { id: string; projectId?: string; agentCode: string; name: string; roleType: string; description?: string; status: string }
interface VersionRow { id: string; versionNo: number; executorType: string; modelConfigId?: string; status: string; checksum: string; createdAt?: string }

const projects = ref<ProjectRow[]>([])
const capabilities = ref<Capability[]>([])
const models = ref<ModelRow[]>([])
const agents = ref<AgentRow[]>([])
const versions = ref<VersionRow[]>([])
const selectedAgentId = ref('')
const selectedAgent = computed(() => agents.value.find((item) => item.id === selectedAgentId.value) ?? null)
const loading = ref(false)
const createOpen = ref(false)
const versionOpen = ref(false)
const error = ref('')
const notice = ref('')

const form = reactive({ projectId: '', agentCode: '', name: '', roleType: 'developer', description: '' })
const versionForm = reactive({
  executorType: 'cli',
  cliKind: 'codex',
  modelConfigId: '',
  model: '',
  systemPrompt: '',
  toolAllowlist: 'git,file,shell,test,artifact',
  executionConfig: '{}',
})

const roleLabels: Record<string, string> = {
  product: '产品', analysis: '需求分析', architect: '架构', design: '方案设计', developer: '开发', implementation: '编码实现',
  tester: '测试', testing: '测试验证', reviewer: '评审', custom: '自定义',
}
const statusLabels: Record<string, string> = { active: '可用', disabled: '已禁用', archived: '已归档', draft: '草稿', published: '已发布', deprecated: '已弃用' }
function statusLabel(status: string) { return statusLabels[status] ?? status }
function roleLabel(role: string) { return roleLabels[role] ?? role }
function capabilityDot(capability: Capability) { return capability.available ? 'var(--fc-success)' : 'var(--fc-error)' }

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [projectRows, capabilityRows, modelRows, agentRows] = await Promise.all([
      apiFetch<ProjectRow[]>('/api/v1/projects'),
      apiFetch<Capability[]>('/api/v1/assistant/capabilities'),
      apiFetch<ModelRow[]>('/api/v1/models/configs'),
      apiFetch<AgentRow[]>('/api/v1/agents'),
    ])
    projects.value = projectRows
    capabilities.value = capabilityRows
    models.value = modelRows
    agents.value = agentRows
    if (!form.projectId && projectRows.length) form.projectId = projectRows[0].id
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载 Agent 数据失败'
  } finally {
    loading.value = false
  }
}
onMounted(load)

function openCreate() {
  Object.assign(form, { projectId: projects.value[0]?.id ?? '', agentCode: '', name: '', roleType: 'developer', description: '' })
  createOpen.value = true
}

async function createAgent() {
  error.value = ''
  if (!form.agentCode.trim() || !form.name.trim()) {
    error.value = '请填写 Agent 标识和名称'
    return
  }
  try {
    await apiFetch('/api/v1/agents', { method: 'POST', body: JSON.stringify({ ...form, projectId: form.projectId || undefined }) })
    createOpen.value = false
    notice.value = 'Agent 已创建，请创建并发布版本'
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '创建 Agent 失败'
  }
}

async function openVersions(agentId: string) {
  selectedAgentId.value = agentId
  error.value = ''
  try {
    versions.value = await apiFetch<VersionRow[]>('/api/v1/agents/' + agentId + '/versions')
    Object.assign(versionForm, {
      executorType: 'cli',
      cliKind: 'codex',
      modelConfigId: '',
      model: '',
      systemPrompt: '你是真实软件交付 Agent。请在当前 Git 仓库中完成分配的任务，修改真实文件并运行验证，不要只输出计划。',
      toolAllowlist: 'git,file,shell,test,artifact',
      executionConfig: '{}',
    })
    versionOpen.value = true
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载版本失败'
  }
}

async function createVersion() {
  if (!selectedAgentId.value) return
  error.value = ''
  let config: Record<string, unknown> = {}
  try {
    config = JSON.parse(versionForm.executionConfig || '{}')
  } catch {
    error.value = '执行配置 JSON 格式错误'
    return
  }
  config.cliKind = versionForm.cliKind
  config.sandboxMode = config.sandboxMode ?? 'workspace-write'
  if (versionForm.model.trim()) config.model = versionForm.model.trim()
  try {
    const created = await apiFetch<VersionRow>('/api/v1/agents/' + selectedAgentId.value + '/versions', {
      method: 'POST',
      body: JSON.stringify({
        executorType: 'cli',
        modelConfigId: versionForm.modelConfigId || null,
        systemPrompt: versionForm.systemPrompt,
        inputSchema: {},
        outputSchema: {},
        toolAllowlist: versionForm.toolAllowlist.split(',').map((item) => item.trim()).filter(Boolean),
        knowledgeScope: {},
        executionConfig: config,
        budgetConfig: {},
      }),
    })
    versions.value = [created, ...versions.value]
    notice.value = '已创建 Agent 草稿版本 #' + created.versionNo
  } catch (e) {
    error.value = e instanceof Error ? e.message : '创建版本失败'
  }
}

async function publishVersion(versionId: string) {
  if (!selectedAgentId.value) return
  error.value = ''
  try {
    await apiFetch('/api/v1/agents/' + selectedAgentId.value + '/versions/' + versionId + '/publish', { method: 'POST', body: '{}' })
    notice.value = 'Agent 版本已发布'
    versions.value = await apiFetch<VersionRow[]>('/api/v1/agents/' + selectedAgentId.value + '/versions')
  } catch (e) {
    error.value = e instanceof Error ? e.message : '发布失败'
  }
}

async function evaluate(versionId: string) {
  if (!selectedAgentId.value) return
  error.value = ''
  notice.value = ''
  try {
    const report = await apiFetch<{ successRate: number; totalTokens: number }>('/api/v1/agents/' + selectedAgentId.value + '/versions/' + versionId + '/evaluate', { method: 'POST', body: JSON.stringify({ cases: [] }) })
    notice.value = '冒烟评估完成：成功率 ' + report.successRate + '，Token ' + report.totalTokens
  } catch (e) {
    error.value = e instanceof Error ? e.message : '评估失败'
  }
}

async function copyText(value: string) {
  try { await navigator.clipboard.writeText(value); notice.value = '已复制版本 ID' } catch { notice.value = value }
}
</script>

<template>
  <div class="agents-page">
    <div class="fc-page-header">
      <div>
        <h1 class="fc-page-title">Agent 与 CLI</h1>
        <p class="fc-page-subtitle">Agent 是可复用的交付角色。每个版本绑定真实 Codex CLI 或 DeepSeek Harness CLI，流程画布节点和对话工作台共用这些角色。</p>
      </div>
      <div class="fc-header-actions">
        <button class="fc-btn" @click="load"><AppIcon name="refresh" :size="15" />刷新</button>
        <button class="fc-btn primary" @click="openCreate"><AppIcon name="plus" :size="15" />新建 Agent</button>
      </div>
    </div>

    <div v-if="error" class="fc-alert">{{ error }}</div>
    <div v-if="notice" class="fc-alert success">{{ notice }}</div>

    <div class="agent-capabilities">
      <div v-for="capability in capabilities" :key="capability.id" class="capability-card fc-card">
        <div class="capability-icon" :class="capability.engine">
          <AppIcon name="terminal" :size="20" />
        </div>
        <div class="capability-copy">
          <div class="capability-title">
            <b>{{ capability.name }}</b>
            <span class="fc-status" :class="capability.available ? 'active' : 'failed'">{{ capability.available ? 'CLI 已安装' : '未安装' }}</span>
            <span class="fc-chip" :class="capability.credentialAvailable ? 'success' : 'warning'">{{ capability.credentialAvailable ? '凭据可用' : '待配置凭据' }}</span>
          </div>
          <small>{{ capability.version || capability.message || '等待检测' }}</small>
          <p>{{ capability.engine === 'dsh' ? '支持 --profile headless、JSONL、独立 DSH_HOME、模型 Patch 和真实工作区。' : '支持 codex exec、JSONL、workspace-write 沙箱和本机登录态复用。' }}</p>
        </div>
      </div>
    </div>

    <div class="agent-section-head">
      <div><b>Agent 角色</b><small>{{ agents.length }} 个可复用角色</small></div>
    </div>

    <div v-if="loading" class="fc-card fc-empty">正在加载 Agent…</div>
    <div v-else-if="!agents.length" class="fc-card agent-empty">
      <div class="agent-empty-icon"><AppIcon name="agent" :size="26" /></div>
      <h3>还没有 Agent</h3>
      <p>可以手动创建 Agent 并绑定 Codex CLI / DeepSeek Harness；也可以在流程编排里用模板一键生成整套角色。</p>
      <button class="fc-btn primary" @click="openCreate"><AppIcon name="plus" :size="15" />新建 Agent</button>
    </div>
    <div v-else class="agent-grid">
      <article v-for="agent in agents" :key="agent.id" class="agent-card fc-card">
        <div class="agent-card-head">
          <div class="agent-avatar">{{ agent.name.slice(0, 1) }}</div>
          <div class="agent-title">
            <b>{{ agent.name }}</b>
            <small>{{ agent.agentCode }} · {{ roleLabel(agent.roleType) }}</small>
          </div>
          <span class="fc-status" :class="agent.status">{{ statusLabel(agent.status) }}</span>
        </div>
        <p class="agent-desc">{{ agent.description || '暂无角色说明' }}</p>
        <div class="agent-card-foot">
          <span class="fc-chip"><AppIcon name="terminal" :size="12" />Codex CLI / DSH</span>
          <button class="fc-btn small soft" @click="openVersions(agent.id)"><AppIcon name="layers" :size="13" />版本与发布</button>
        </div>
      </article>
    </div>

    <a-modal v-model:open="createOpen" title="新建 Agent" width="620px" @ok="createAgent">
      <div class="fc-form-grid">
        <div class="fc-field"><label>所属项目</label><select v-model="form.projectId" class="fc-select"><option value="">组织通用</option><option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</option></select></div>
        <div class="fc-field"><label>角色类型</label><select v-model="form.roleType" class="fc-select"><option value="analysis">需求分析</option><option value="design">方案设计</option><option value="developer">开发实现</option><option value="tester">测试验证</option><option value="reviewer">代码评审</option><option value="custom">自定义</option></select></div>
        <div class="fc-field"><label>Agent 标识</label><input v-model="form.agentCode" class="fc-input" placeholder="blog_builder" /></div>
        <div class="fc-field"><label>显示名称</label><input v-model="form.name" class="fc-input" placeholder="博客站点开发 Agent" /></div>
        <div class="fc-field span-2"><label>说明</label><textarea v-model="form.description" class="fc-textarea" rows="3" /></div>
      </div>
    </a-modal>

    <a-modal v-model:open="versionOpen" :title="'Agent 版本 · ' + (selectedAgent?.name ?? '')" width="1020px" :footer="null">
      <div v-if="error" class="fc-alert">{{ error }}</div>
      <div v-if="notice" class="fc-alert success">{{ notice }}</div>
      <div class="version-create-card">
        <div class="version-create-head"><b>创建新版本</b><span class="fc-chip accent">CLI Agent</span></div>
        <div class="fc-form-grid">
          <div class="fc-field"><label>CLI 执行器</label><select v-model="versionForm.cliKind" class="fc-select"><option v-for="capability in capabilities" :key="capability.id" :value="capability.id">{{ capability.name }}</option></select></div>
          <div class="fc-field"><label>模型配置（可选）</label><select v-model="versionForm.modelConfigId" class="fc-select"><option value="">使用 CLI 默认模型</option><option v-for="model in models" :key="model.id" :value="model.id">{{ model.displayName }} ({{ model.modelCode }})</option></select></div>
          <div class="fc-field"><label>模型覆盖（可选）</label><input v-model="versionForm.model" class="fc-input" placeholder="例如 gpt-5.2-codex / deepseek-chat" /></div>
          <div class="fc-field"><label>工具白名单</label><input v-model="versionForm.toolAllowlist" class="fc-input" placeholder="git,file,shell,test,artifact" /></div>
          <div class="fc-field span-2"><label>系统提示词</label><textarea v-model="versionForm.systemPrompt" class="fc-textarea" rows="5" /></div>
          <div class="fc-field span-2"><label>执行配置 JSON</label><textarea v-model="versionForm.executionConfig" class="fc-textarea" rows="3" placeholder='{"sandboxMode":"workspace-write"}' /></div>
        </div>
        <div class="version-create-actions"><button class="fc-btn primary" @click="createVersion"><AppIcon name="plus" :size="14" />创建草稿版本</button></div>
      </div>

      <div class="version-list">
        <div class="version-list-head"><b>版本历史</b><small>{{ versions.length }} 个版本</small></div>
        <div v-for="version in versions" :key="version.id" class="version-row">
          <div class="version-number">v{{ version.versionNo }}</div>
          <div class="version-copy">
            <div><b>{{ version.executorType === 'cli' ? 'CLI' : 'API' }}</b><span class="fc-status" :class="version.status">{{ statusLabel(version.status) }}</span></div>
            <button class="version-id" title="复制版本 ID" @click="copyText(version.id)"><AppIcon name="copy" :size="12" /><span>{{ version.id }}</span></button>
            <small>校验和 {{ String(version.checksum).slice(0, 16) }}…</small>
          </div>
          <div class="version-actions">
            <button class="fc-btn small" :disabled="version.status !== 'draft'" @click="publishVersion(version.id)"><AppIcon name="arrowUp" :size="13" />发布</button>
            <button class="fc-btn small" @click="evaluate(version.id)"><AppIcon name="play" :size="13" />冒烟评估</button>
          </div>
        </div>
        <div v-if="!versions.length" class="fc-empty">还没有版本，请先创建草稿版本并发布。</div>
      </div>
    </a-modal>
  </div>
</template>

<style scoped>
.agent-capabilities { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; margin-bottom: 20px; }
.capability-card { display: flex; gap: 13px; padding: 16px; }
.capability-icon { width: 42px; height: 42px; display: grid; place-items: center; flex: none; border-radius: 12px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.capability-icon.dsh { background: color-mix(in srgb, var(--fc-purple) 13%, transparent); color: var(--fc-purple); }
.capability-copy { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 5px; }
.capability-title { display: flex; align-items: center; gap: 7px; flex-wrap: wrap; }
.capability-title b { font-size: 14px; }
.capability-copy small { color: var(--fc-muted); font-size: 10.5px; }
.capability-copy p { margin: 2px 0 0; color: var(--fc-muted); font-size: 11.5px; line-height: 1.65; }
.agent-section-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.agent-section-head div { display: flex; align-items: baseline; gap: 8px; }
.agent-section-head b { font-size: 14px; }
.agent-section-head small { color: var(--fc-muted); font-size: 11px; }
.agent-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 14px; }
.agent-card { padding: 15px; display: flex; flex-direction: column; min-height: 170px; }
.agent-card-head { display: flex; align-items: center; gap: 10px; }
.agent-avatar { width: 36px; height: 36px; display: grid; place-items: center; flex: none; border-radius: 11px; background: var(--fc-accent-soft); color: var(--fc-accent); font-weight: 700; }
.agent-title { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.agent-title b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13.5px; }
.agent-title small { color: var(--fc-muted); font-size: 10.5px; }
.agent-desc { flex: 1; margin: 12px 0; color: var(--fc-muted); font-size: 11.5px; line-height: 1.65; }
.agent-card-foot { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding-top: 11px; border-top: 1px solid var(--fc-border); }
.agent-empty { padding: 58px 20px; text-align: center; }
.agent-empty-icon { width: 58px; height: 58px; margin: 0 auto 14px; display: grid; place-items: center; border-radius: 18px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.agent-empty h3 { margin: 0 0 6px; }
.agent-empty p { margin: 0 auto 18px; max-width: 460px; color: var(--fc-muted); line-height: 1.7; }
.version-create-card { padding: 14px; margin-bottom: 16px; border: 1px solid var(--fc-border); border-radius: 12px; background: var(--fc-surface-2); }
.version-create-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.version-create-head b { font-size: 13px; }
.version-create-actions { display: flex; justify-content: flex-end; margin-top: 12px; }
.version-list { display: grid; gap: 8px; max-height: 370px; overflow-y: auto; }
.version-list-head { display: flex; align-items: baseline; gap: 8px; margin-bottom: 2px; }
.version-list-head b { font-size: 13px; }
.version-list-head small { color: var(--fc-muted); font-size: 10.5px; }
.version-row { display: flex; align-items: center; gap: 11px; padding: 11px; border: 1px solid var(--fc-border); border-radius: 11px; background: var(--fc-surface); }
.version-number { width: 38px; height: 38px; display: grid; place-items: center; flex: none; border-radius: 10px; background: var(--fc-surface-3); color: var(--fc-text-2); font-weight: 650; font-size: 12px; }
.version-copy { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 3px; }
.version-copy > div { display: flex; align-items: center; gap: 7px; }
.version-copy b { font-size: 12px; }
.version-id { display: inline-flex; align-items: center; gap: 5px; max-width: 100%; padding: 0; border: 0; background: transparent; color: var(--fc-muted); cursor: pointer; font: 10px var(--fc-mono); }
.version-id span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.version-copy small { color: var(--fc-muted); font-size: 10px; }
.version-actions { display: flex; gap: 6px; flex: none; }
@media (max-width: 900px) { .agent-capabilities { grid-template-columns: 1fr; } }
</style>
