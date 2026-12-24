<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import { apiFetch } from '../services/api'

interface ProjectRow { id: string; projectKey: string; name: string }
interface VersionRow { id: string; versionNo: number; status: string; checksum?: string; publishedAt?: string; createdAt?: string }
interface TemplateRow {
  templateId: string; templateCode: string; name: string; category: string; description?: string
  scope: string; projectId?: string; status: string; versionId?: string; versionNo?: number; publishedAt?: string
}
interface BundleSummary { graph?: { nodes?: unknown[]; edges?: unknown[] }; agents?: unknown[]; requirements?: unknown[] }
interface PublishedVersion extends VersionRow { bundle?: BundleSummary; parameterSchema?: Record<string, unknown>; requirements?: unknown[] }
interface TemplateDetail extends TemplateRow { versions?: VersionRow[]; published?: PublishedVersion }
interface PreflightIssue { code: string; message: string }
interface PreflightResult {
  ready: boolean; blockers: PreflightIssue[]; warnings: PreflightIssue[]; nodeCount?: number; agentCount?: number
  executorKind?: string; templateVersionId?: string
}

const router = useRouter()
const projects = ref<ProjectRow[]>([])
const templates = ref<TemplateRow[]>([])
const selectedProjectId = ref('')
const selectedTemplate = ref<TemplateDetail | null>(null)
const preflight = ref<PreflightResult | null>(null)
const loading = ref(false)
const detailLoading = ref(false)
const working = ref(false)
const error = ref('')
const notice = ref('')
const importOpen = ref(false)
const useOpen = ref(false)
const executorKind = ref<'codex' | 'deepseek-harness'>('codex')
const model = ref('')
const workflowName = ref('')
const importText = ref('')
const importForm = reactive({ templateCode: '', name: '', category: 'custom', publish: true })

const categoryLabels: Record<string, string> = {
  product_delivery: '产品交付', feature_iteration: '功能迭代', bugfix: '缺陷修复',
  refactor: '重构', maintenance: '维护', custom: '自定义',
}
const scopeLabels: Record<string, string> = { built_in: '内置', organization: '组织共享', project: '项目私有' }
const statusLabels: Record<string, string> = { active: '可用', disabled: '已停用', archived: '已归档', draft: '草稿', published: '已发布', deprecated: '已弃用' }

const selectedProject = computed(() => projects.value.find((item) => item.id === selectedProjectId.value) ?? null)
const publishedVersion = computed(() => selectedTemplate.value?.published ?? null)
const filteredTemplates = computed(() => templates.value.slice().sort((a, b) => {
  const scopeOrder = (value: string) => value === 'built_in' ? 0 : value === 'organization' ? 1 : 2
  return scopeOrder(a.scope) - scopeOrder(b.scope) || a.name.localeCompare(b.name, 'zh-CN')
}))

async function load() {
  loading.value = true
  error.value = ''
  try {
    const projectRows = await apiFetch<ProjectRow[]>('/api/v1/projects')
    projects.value = projectRows
    const remembered = localStorage.getItem('forgecore.projectId')
    if (!selectedProjectId.value) selectedProjectId.value = projectRows.find((item) => item.id === remembered)?.id ?? projectRows[0]?.id ?? ''
    await loadTemplates()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载模板失败'
  } finally {
    loading.value = false
  }
}

async function loadTemplates() {
  const query = selectedProjectId.value ? '?projectId=' + encodeURIComponent(selectedProjectId.value) : ''
  templates.value = await apiFetch<TemplateRow[]>('/api/v1/workflow-templates' + query)
}

watch(selectedProjectId, async (value, previous) => {
  if (!value || value === previous) return
  localStorage.setItem('forgecore.projectId', value)
  try {
    await loadTemplates()
    selectedTemplate.value = null
    preflight.value = null
  } catch (e) {
    error.value = e instanceof Error ? e.message : '刷新模板失败'
  }
})

async function openTemplate(templateId: string) {
  detailLoading.value = true
  error.value = ''
  notice.value = ''
  preflight.value = null
  try {
    selectedTemplate.value = await apiFetch<TemplateDetail>('/api/v1/workflow-templates/' + templateId)
    if (selectedTemplate.value.published?.versionNo) {
      workflowName.value = selectedTemplate.value.name
      await runPreflight()
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载模板详情失败'
  } finally {
    detailLoading.value = false
  }
}

async function runPreflight() {
  const version = publishedVersion.value
  if (!version) return
  error.value = ''
  try {
    const params = new URLSearchParams()
    if (selectedProjectId.value) params.set('projectId', selectedProjectId.value)
    params.set('executorKind', executorKind.value)
    if (model.value.trim()) params.set('model', model.value.trim())
    preflight.value = await apiFetch<PreflightResult>('/api/v1/workflow-template-versions/' + version.id + '/preflight?' + params.toString(), { method: 'POST', body: '{}' })
  } catch (e) {
    error.value = e instanceof Error ? e.message : '模板预检失败'
  }
}

function openUseModal() {
  if (!selectedTemplate.value || !publishedVersion.value) return
  workflowName.value = selectedTemplate.value.name
  useOpen.value = true
  void runPreflight()
}

async function instantiateTemplate() {
  if (!selectedTemplate.value || !publishedVersion.value || !selectedProjectId.value) return
  working.value = true
  error.value = ''
  try {
    const result = await apiFetch<{ workflow: { id: string }; templateVersionNo?: number }>('/api/v1/workflows/from-template', {
      method: 'POST',
      body: JSON.stringify({
        projectId: selectedProjectId.value,
        templateVersionId: publishedVersion.value.id,
        executorKind: executorKind.value,
        model: model.value.trim() || null,
        name: workflowName.value.trim() || selectedTemplate.value.name,
      }),
    })
    useOpen.value = false
    notice.value = '已按模板发布流程（版本 v' + publishedVersion.value.versionNo + '），正在打开流程画布'
    await router.push({ path: '/workflows', query: { workflowId: result.workflow.id } })
  } catch (e) {
    error.value = e instanceof Error ? e.message : '按模板创建流程失败'
  } finally {
    working.value = false
  }
}

async function exportTemplate(template?: TemplateRow) {
  const versionId = template?.versionId ?? publishedVersion.value?.id
  if (!versionId) return
  error.value = ''
  try {
    const payload = await apiFetch<Record<string, unknown>>('/api/v1/workflow-template-versions/' + versionId + '/export')
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = String(payload.templateCode ?? 'workflow-template') + '-v' + String(payload.versionNo ?? '1') + '.json'
    link.click()
    URL.revokeObjectURL(link.href)
    notice.value = '模板已导出为 JSON'
  } catch (e) {
    error.value = e instanceof Error ? e.message : '导出模板失败'
  }
}

async function parseImport() {
  error.value = ''
  let parsed: Record<string, unknown>
  try {
    parsed = JSON.parse(importText.value) as Record<string, unknown>
  } catch {
    error.value = '导入内容不是有效 JSON'
    return
  }
  const bundle = (parsed.bundle && typeof parsed.bundle === 'object' ? parsed.bundle : parsed) as Record<string, unknown>
  importForm.templateCode = String(importForm.templateCode || parsed.templateCode || 'IMPORTED-TEMPLATE').toUpperCase()
  importForm.name = importForm.name || String(parsed.name || '导入的流程模板')
  importForm.category = String(parsed.category || 'custom')
  importForm.publish = parsed.status !== 'draft'
  await submitImport(bundle)
}

async function submitImport(bundle?: Record<string, unknown>) {
  if (!importForm.templateCode.trim() || !importForm.name.trim()) {
    error.value = '请填写模板标识和名称'
    return
  }
  error.value = ''
  let parsedBundle = bundle
  if (!parsedBundle) {
    try {
      const parsed = JSON.parse(importText.value) as Record<string, unknown>
      parsedBundle = (parsed.bundle && typeof parsed.bundle === 'object' ? parsed.bundle : parsed) as Record<string, unknown>
      if (!importForm.templateCode) importForm.templateCode = String(parsed.templateCode || '')
      if (!importForm.name) importForm.name = String(parsed.name || '')
      if (parsed.category) importForm.category = String(parsed.category)
    } catch {
      error.value = '导入内容不是有效 JSON'
      return
    }
  }
  working.value = true
  try {
    await apiFetch('/api/v1/workflow-templates/import', {
      method: 'POST',
      body: JSON.stringify({
        templateCode: importForm.templateCode.trim().toUpperCase(),
        name: importForm.name.trim(),
        category: importForm.category,
        description: '从 JSON 导入的流程模板',
        scope: 'organization',
        publish: importForm.publish,
        bundle: parsedBundle,
      }),
    })
    importOpen.value = false
    importText.value = ''
    importForm.templateCode = ''
    importForm.name = ''
    await loadTemplates()
    notice.value = persistImportNotice()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '导入模板失败'
  } finally {
    working.value = false
  }
}

function persistImportNotice() { return '模板已导入并保存为新的模板版本' }

onMounted(load)
</script>

<template>
  <section class="tpl-page">
    <header class="tpl-head">
      <div>
        <div class="tpl-eyebrow"><AppIcon name="layers" :size="14" /> 可复用流程资产</div>
        <h1>流程模板库</h1>
        <p>模板与流程版本分离：模板负责复用、预检和升级；实例化后生成不可变的已发布流程版本。</p>
      </div>
      <div class="tpl-head-actions">
        <select v-model="selectedProjectId" class="fc-select tpl-project">
          <option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }} · {{ project.projectKey }}</option>
        </select>
        <button class="fc-btn ghost" @click="importOpen = true"><AppIcon name="arrowDown" :size="14" />导入模板</button>
        <button class="fc-btn primary" @click="router.push('/workflows')"><AppIcon name="workflow" :size="14" />到流程画布保存模板</button>
      </div>
    </header>

    <div v-if="error" class="tpl-banner error">{{ error }}</div>
    <div v-if="notice" class="tpl-banner ok">{{ notice }}</div>

    <div class="tpl-toolbar">
      <div class="tpl-stats">
        <span><b>{{ templates.length }}</b> 个模板</span>
        <span><b>{{ templates.filter((item) => item.scope === 'built_in').length }}</b> 个内置</span>
        <span><b>{{ templates.filter((item) => item.scope !== 'built_in').length }}</b> 个自定义/共享</span>
      </div>
      <div class="tpl-hint">当前项目：{{ selectedProject?.name || '未选择' }}</div>
    </div>

    <div v-if="loading" class="tpl-empty">正在加载模板目录…</div>
    <div v-else-if="!filteredTemplates.length" class="tpl-empty">
      <AppIcon name="layers" :size="30" />
      <h3>还没有可用模板</h3>
      <p>可在流程画布打开一个已发布流程，通过“保存为模板”创建可复用版本。</p>
    </div>

    <div v-else class="tpl-grid">
      <article v-for="item in filteredTemplates" :key="item.templateId" class="tpl-card" @click="openTemplate(item.templateId)">
        <div class="tpl-card-top">
          <span class="tpl-code">{{ item.templateCode }}</span>
          <span class="tpl-scope" :data-scope="item.scope">{{ scopeLabels[item.scope] || item.scope }}</span>
        </div>
        <h3>{{ item.name }}</h3>
        <p>{{ item.description || '暂无模板说明' }}</p>
        <div class="tpl-card-tags">
          <span>{{ categoryLabels[item.category] || item.category }}</span>
          <span v-if="item.versionNo">v{{ item.versionNo }}</span>
          <span v-if="item.projectId">项目专属</span>
        </div>
        <footer>
          <span class="tpl-status" :data-status="item.status">{{ statusLabels[item.status] || item.status }}</span>
          <span class="tpl-card-actions">
            <button class="fc-icon-btn" title="导出模板" @click.stop="exportTemplate(item)"><AppIcon name="download" :size="15" /></button>
            <button class="fc-btn small" @click.stop="openTemplate(item.templateId)">查看</button>
          </span>
        </footer>
      </article>
    </div>

    <div v-if="selectedTemplate" class="tpl-detail-backdrop" @click.self="selectedTemplate = null">
      <aside class="tpl-detail">
        <header>
          <div>
            <span class="tpl-code">{{ selectedTemplate.templateCode }} · v{{ publishedVersion?.versionNo || '-' }}</span>
            <h2>{{ selectedTemplate.name }}</h2>
            <p>{{ selectedTemplate.description || '暂无模板说明' }}</p>
          </div>
          <button class="fc-icon-btn" title="关闭" @click="selectedTemplate = null"><AppIcon name="x" :size="18" /></button>
        </header>

        <div v-if="detailLoading" class="tpl-empty compact">正在加载模板详情…</div>
        <div v-else class="tpl-detail-body">
          <section class="tpl-detail-summary">
            <div><small>分类</small><b>{{ categoryLabels[selectedTemplate.category] || selectedTemplate.category }}</b></div>
            <div><small>范围</small><b>{{ scopeLabels[selectedTemplate.scope] || selectedTemplate.scope }}</b></div>
            <div><small>节点</small><b>{{ publishedVersion?.bundle?.graph?.nodes?.length || 0 }}</b></div>
            <div><small>角色蓝图</small><b>{{ publishedVersion?.bundle?.agents?.length || 0 }}</b></div>
          </section>

          <section class="tpl-section">
            <div class="tpl-section-head"><div><h3>模板预检</h3><small>在实例化前检查图、角色、工具、项目和凭据依赖</small></div></div>
            <div class="tpl-run-form">
              <div class="fc-field"><label>CLI 执行器</label><select v-model="executorKind" class="fc-select"><option value="codex">Codex CLI</option><option value="deepseek-harness">DeepSeek Harness</option></select></div>
              <div class="fc-field"><label>模型覆盖（可选）</label><input v-model="model" class="fc-input" placeholder="留空使用 CLI 默认模型" /></div>
            </div>
            <button class="fc-btn ghost" :disabled="!publishedVersion" @click="runPreflight"><AppIcon name="shield" :size="14" />重新预检</button>
            <div v-if="preflight" class="tpl-preflight" :class="{ blocked: !preflight.ready }">
              <div class="tpl-preflight-head">
                <span><AppIcon :name="preflight.ready ? 'check' : 'warning'" :size="16" /> {{ preflight.ready ? '预检通过，可以创建流程' : '预检未通过，请先处理阻断项' }}</span>
                <b v-if="preflight.nodeCount">{{ preflight.nodeCount }} 节点</b>
              </div>
              <div v-for="item in preflight.blockers" :key="'b-' + item.code" class="tpl-issue blocker"><b>阻断</b><span>{{ item.message }}</span></div>
              <div v-for="item in preflight.warnings" :key="'w-' + item.code" class="tpl-issue warning"><b>提醒</b><span>{{ item.message }}</span></div>
              <div v-if="!preflight.blockers.length && !preflight.warnings.length" class="tpl-issue ok"><b>就绪</b><span>项目、模板和运行依赖均满足当前检查。</span></div>
            </div>
          </section>

          <section class="tpl-section">
            <div class="tpl-section-head"><div><h3>版本与能力</h3><small>模板版本发布后不可变，实例会记录来源版本</small></div></div>
            <ul class="tpl-versions">
              <li v-for="version in selectedTemplate.versions || []" :key="version.id">
                <span>v{{ version.versionNo }}</span><b :data-status="version.status">{{ statusLabels[version.status] || version.status }}</b>
                <small v-if="version.publishedAt">发布于 {{ new Date(version.publishedAt).toLocaleString('zh-CN') }}</small>
              </li>
            </ul>
          </section>
        </div>

        <footer class="tpl-detail-footer">
          <button class="fc-btn ghost" :disabled="!publishedVersion" @click="exportTemplate()"><AppIcon name="download" :size="14" />导出 JSON</button>
          <button class="fc-btn primary" :disabled="!publishedVersion || !preflight?.ready" @click="openUseModal"><AppIcon name="play" :size="14" />按此模板创建流程</button>
        </footer>
      </aside>
    </div>

    <div v-if="useOpen" class="tpl-modal-backdrop" @click.self="useOpen = false">
      <div class="tpl-modal">
        <header><div><h2>按模板创建流程</h2><p>{{ selectedTemplate?.name }} · v{{ publishedVersion?.versionNo }}</p></div><button class="fc-icon-btn" @click="useOpen = false"><AppIcon name="x" :size="18" /></button></header>
        <div class="tpl-modal-body">
          <div class="fc-field"><label>目标项目</label><div class="tpl-readonly">{{ selectedProject?.name }}</div></div>
          <div class="fc-field"><label>流程名称</label><input v-model="workflowName" class="fc-input" placeholder="例如：本地缺陷修复流程" /></div>
          <div class="fc-field"><label>CLI 执行器</label><select v-model="executorKind" class="fc-select"><option value="codex">Codex CLI</option><option value="deepseek-harness">DeepSeek Harness</option></select></div>
          <div class="fc-field"><label>模型覆盖</label><input v-model="model" class="fc-input" placeholder="留空跟随 CLI 默认模型" /></div>
          <div v-if="preflight" class="tpl-preflight" :class="{ blocked: !preflight.ready }">
            <div class="tpl-preflight-head"><span>{{ preflight.ready ? '预检通过' : '存在阻断项' }}</span></div>
            <div v-for="item in preflight.blockers" :key="item.code" class="tpl-issue blocker"><b>阻断</b><span>{{ item.message }}</span></div>
            <div v-for="item in preflight.warnings" :key="item.code" class="tpl-issue warning"><b>提醒</b><span>{{ item.message }}</span></div>
          </div>
        </div>
        <footer><button class="fc-btn ghost" @click="useOpen = false">取消</button><button class="fc-btn primary" :disabled="working || !preflight?.ready" @click="instantiateTemplate">{{ working ? '正在创建…' : '创建并发布流程' }}</button></footer>
      </div>
    </div>

    <div v-if="importOpen" class="tpl-modal-backdrop" @click.self="importOpen = false">
      <div class="tpl-modal wide">
        <header><div><h2>导入流程模板</h2><p>支持 ForgeCore 导出的模板 JSON；导入会创建新的模板版本，不修改已发布版本。</p></div><button class="fc-icon-btn" @click="importOpen = false"><AppIcon name="x" :size="18" /></button></header>
        <div class="tpl-modal-body">
          <div class="tpl-import-grid">
            <div class="fc-field"><label>模板标识</label><input v-model="importForm.templateCode" class="fc-input" placeholder="例如 LOCAL-CUSTOM" /></div>
            <div class="fc-field"><label>模板名称</label><input v-model="importForm.name" class="fc-input" placeholder="例如 团队本地交付流程" /></div>
            <div class="fc-field"><label>分类</label><select v-model="importForm.category" class="fc-select"><option v-for="(label, value) in categoryLabels" :key="value" :value="value">{{ label }}</option></select></div>
            <label class="tpl-check"><input v-model="importForm.publish" type="checkbox" /> 导入后直接发布</label>
          </div>
          <div class="fc-field"><label>模板 JSON</label><textarea v-model="importText" class="tpl-json" rows="12" placeholder='粘贴从模板库“导出 JSON”得到的内容'></textarea></div>
        </div>
        <footer><button class="fc-btn ghost" @click="importOpen = false">取消</button><button class="fc-btn primary" :disabled="working" @click="parseImport">{{ working ? '正在导入…' : '解析并导入' }}</button></footer>
      </div>
    </div>
  </section>
</template>

<style scoped>
.tpl-page { min-height: 100%; padding: 24px 28px 36px; background: var(--fc-bg); color: var(--fc-text); }
.tpl-head { display: flex; align-items: flex-end; justify-content: space-between; gap: 24px; margin-bottom: 18px; }
.tpl-eyebrow { display: inline-flex; align-items: center; gap: 6px; color: var(--fc-accent); font-size: 11px; font-weight: 650; letter-spacing: .08em; text-transform: uppercase; }
.tpl-head h1 { margin: 6px 0 8px; font-size: 25px; letter-spacing: -.03em; }
.tpl-head p { max-width: 700px; margin: 0; color: var(--fc-muted); font-size: 12px; line-height: 1.7; }
.tpl-head-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; justify-content: flex-end; }
.tpl-project { width: 220px; }
.tpl-banner { padding: 10px 13px; margin-bottom: 12px; border: 1px solid var(--fc-border); border-radius: 10px; font-size: 12px; }
.tpl-banner.error { color: var(--fc-error); background: color-mix(in srgb, var(--fc-error) 8%, var(--fc-surface)); border-color: color-mix(in srgb, var(--fc-error) 30%, var(--fc-border)); }
.tpl-banner.ok { color: var(--fc-success); background: color-mix(in srgb, var(--fc-success) 8%, var(--fc-surface)); border-color: color-mix(in srgb, var(--fc-success) 30%, var(--fc-border)); }
.tpl-toolbar { display: flex; align-items: center; justify-content: space-between; margin-bottom: 14px; color: var(--fc-muted); font-size: 11px; }
.tpl-stats { display: flex; gap: 18px; }
.tpl-stats b { color: var(--fc-text); font-size: 14px; }
.tpl-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 14px; }
.tpl-card { min-height: 210px; display: flex; flex-direction: column; padding: 16px; border: 1px solid var(--fc-border); border-radius: 15px; background: var(--fc-surface); box-shadow: 0 7px 24px rgba(15, 23, 42, .035); cursor: pointer; transition: border-color .16s ease, box-shadow .16s ease, transform .16s ease; }
.tpl-card:hover { transform: translateY(-2px); border-color: color-mix(in srgb, var(--fc-accent) 42%, var(--fc-border)); box-shadow: 0 12px 30px rgba(15, 23, 42, .08); }
.tpl-card-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.tpl-code { color: var(--fc-accent); font: 650 10.5px var(--fc-mono); letter-spacing: .04em; }
.tpl-scope, .tpl-card-tags span { padding: 3px 7px; border-radius: 999px; background: var(--fc-surface-2); color: var(--fc-muted); font-size: 9.5px; }
.tpl-scope[data-scope="built_in"] { color: var(--fc-accent); background: var(--fc-accent-soft); }
.tpl-scope[data-scope="project"] { color: var(--fc-warning); background: color-mix(in srgb, var(--fc-warning) 10%, var(--fc-surface)); }
.tpl-card h3 { margin: 13px 0 7px; font-size: 15px; }
.tpl-card > p { flex: 1; margin: 0; color: var(--fc-muted); font-size: 11.5px; line-height: 1.7; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
.tpl-card-tags { display: flex; flex-wrap: wrap; gap: 6px; margin: 13px 0; }
.tpl-card footer { display: flex; align-items: center; justify-content: space-between; padding-top: 11px; border-top: 1px solid var(--fc-border); }
.tpl-status { color: var(--fc-muted); font-size: 10.5px; }
.tpl-status[data-status="active"] { color: var(--fc-success); }
.tpl-card-actions { display: flex; align-items: center; gap: 5px; }
.tpl-empty { min-height: 300px; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; color: var(--fc-muted); text-align: center; }
.tpl-empty.compact { min-height: 150px; }
.tpl-empty h3 { margin: 6px 0 0; color: var(--fc-text); }
.tpl-empty p { margin: 0; font-size: 12px; }
.tpl-detail-backdrop, .tpl-modal-backdrop { position: fixed; inset: 0; z-index: 1000; display: flex; justify-content: flex-end; background: rgba(15, 23, 42, .34); backdrop-filter: blur(3px); }
.tpl-detail { width: min(620px, 96vw); height: 100%; display: flex; flex-direction: column; background: var(--fc-surface); border-left: 1px solid var(--fc-border); box-shadow: -16px 0 40px rgba(15, 23, 42, .14); }
.tpl-detail > header, .tpl-modal > header { display: flex; justify-content: space-between; gap: 16px; padding: 20px 22px 16px; border-bottom: 1px solid var(--fc-border); }
.tpl-detail h2, .tpl-modal h2 { margin: 6px 0 5px; font-size: 20px; }
.tpl-detail header p, .tpl-modal header p { margin: 0; color: var(--fc-muted); font-size: 11.5px; line-height: 1.6; }
.tpl-detail-body { flex: 1; overflow-y: auto; padding: 18px 22px; display: flex; flex-direction: column; gap: 18px; }
.tpl-detail-summary { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; }
.tpl-detail-summary > div { display: flex; flex-direction: column; gap: 3px; padding: 10px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); }
.tpl-detail-summary small { color: var(--fc-muted); font-size: 9.5px; }
.tpl-detail-summary b { font-size: 12px; }
.tpl-section { padding: 14px; border: 1px solid var(--fc-border); border-radius: 13px; background: var(--fc-surface); }
.tpl-section-head { display: flex; align-items: flex-start; justify-content: space-between; margin-bottom: 11px; }
.tpl-section h3 { margin: 0 0 2px; font-size: 13px; }
.tpl-section small { color: var(--fc-muted); font-size: 10.5px; }
.tpl-run-form, .tpl-import-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-bottom: 10px; }
.tpl-preflight { margin-top: 10px; padding: 10px; border: 1px solid color-mix(in srgb, var(--fc-success) 30%, var(--fc-border)); border-radius: 10px; background: color-mix(in srgb, var(--fc-success) 5%, var(--fc-surface)); }
.tpl-preflight.blocked { border-color: color-mix(in srgb, var(--fc-error) 30%, var(--fc-border)); background: color-mix(in srgb, var(--fc-error) 5%, var(--fc-surface)); }
.tpl-preflight-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 7px; font-size: 11.5px; font-weight: 650; }
.tpl-preflight-head span { display: inline-flex; align-items: center; gap: 6px; }
.tpl-issue { display: grid; grid-template-columns: 38px 1fr; gap: 7px; padding: 7px 8px; margin-top: 6px; border-radius: 8px; background: var(--fc-surface-2); font-size: 11px; line-height: 1.55; }
.tpl-issue b { font-size: 9.5px; }
.tpl-issue.blocker b { color: var(--fc-error); }
.tpl-issue.warning b { color: var(--fc-warning); }
.tpl-issue.ok b { color: var(--fc-success); }
.tpl-versions { margin: 0; padding: 0; list-style: none; display: grid; gap: 7px; }
.tpl-versions li { display: flex; align-items: center; gap: 9px; padding: 8px 10px; border-radius: 9px; background: var(--fc-surface-2); font-size: 11px; }
.tpl-versions b { font-weight: 550; color: var(--fc-muted); }
.tpl-versions b[data-status="published"] { color: var(--fc-success); }
.tpl-versions b[data-status="draft"] { color: var(--fc-warning); }
.tpl-versions small { margin-left: auto; color: var(--fc-muted); }
.tpl-detail-footer, .tpl-modal > footer { display: flex; justify-content: flex-end; gap: 8px; padding: 14px 22px; border-top: 1px solid var(--fc-border); background: var(--fc-surface); }
.tpl-modal-backdrop { align-items: center; justify-content: center; padding: 20px; }
.tpl-modal { width: min(560px, 96vw); max-height: 92vh; display: flex; flex-direction: column; border: 1px solid var(--fc-border); border-radius: 16px; background: var(--fc-surface); box-shadow: 0 24px 70px rgba(15, 23, 42, .24); overflow: hidden; }
.tpl-modal.wide { width: min(760px, 96vw); }
.tpl-modal-body { padding: 18px 22px; overflow-y: auto; display: flex; flex-direction: column; gap: 12px; }
.tpl-readonly { padding: 8px 10px; border: 1px solid var(--fc-border); border-radius: 8px; background: var(--fc-surface-2); font-size: 12px; }
.tpl-check { display: flex; align-items: center; gap: 8px; padding-top: 22px; color: var(--fc-text-2); font-size: 11.5px; }
.tpl-json { width: 100%; resize: vertical; padding: 11px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); color: var(--fc-text); font: 11px/1.6 var(--fc-mono); }
@media (max-width: 900px) { .tpl-head { align-items: flex-start; flex-direction: column; } .tpl-head-actions { justify-content: flex-start; } .tpl-detail-summary { grid-template-columns: 1fr 1fr; } .tpl-run-form, .tpl-import-grid { grid-template-columns: 1fr; } }
</style>
