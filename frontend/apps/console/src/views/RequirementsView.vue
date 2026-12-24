<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { apiFetch, apiUpload } from '../services/api'
import { priorityLabel, requirementTypeLabel } from '../utils/labels'
import StatusTag from '../components/StatusTag.vue'
interface ProjectRow { id: string; name: string }
interface RequirementRow { id: string; projectId: string; requirementKey: string; title: string; requirementType: string; priority: string; status: string; currentVersionNo: number; updatedAt?: string }
interface WorkflowRow { id: string; workflowCode: string; name: string; projectId?: string }
interface VersionRow { id: string; versionNo: number; status: string }
interface AttachmentRow { id: string; filename: string; contentType: string; fileSizeBytes: number; createdAt: string }
const route = useRoute(); const rows = ref<RequirementRow[]>([]); const highlightedRequirementId = ref(''); const projects = ref<ProjectRow[]>([]); const workflows = ref<WorkflowRow[]>([]); const versions = ref<VersionRow[]>([]); const selectedProjectId = ref(''); const loading = ref(false); const creating = ref(false); const analyzing = ref(false); const analyzeOpen = ref(false); const selectedRequirement = ref<RequirementRow | null>(null); const error = ref(''); const notice = ref('')
const form = reactive({ projectId: '', requirementKey: '', title: '', requirementType: 'feature', priority: 'medium', description: '' })
const analyzeForm = reactive({ workflowId: '', workflowVersionId: '', profile: 'standard_prd_analysis' }); const attachmentOpen = ref(false); const attachments = ref<AttachmentRow[]>([]); const attachmentRequirement = ref<RequirementRow | null>(null); const attachmentFile = ref<File | null>(null); const diffFrom = ref(1); const diffTo = ref(1); const diffResult = ref<Record<string, unknown> | null>(null)
async function load() {
  loading.value = true
  error.value = ''
  try {
    projects.value = await apiFetch<ProjectRow[]>('/api/v1/projects')
    workflows.value = await apiFetch<WorkflowRow[]>('/api/v1/workflows')
    const requestedId = typeof route.query.requirementId === 'string' ? route.query.requirementId : ''
    if (requestedId) {
      const all = await apiFetch<RequirementRow[]>('/api/v1/requirements')
      const target = all.find((item) => item.id === requestedId)
      if (target) selectedProjectId.value = target.projectId
    }
    if (!selectedProjectId.value && projects.value.length) selectedProjectId.value = projects.value[0].id
    form.projectId = selectedProjectId.value
    rows.value = selectedProjectId.value ? await apiFetch<RequirementRow[]>('/api/v1/requirements?projectId=' + encodeURIComponent(selectedProjectId.value)) : []
    highlightedRequirementId.value = requestedId && rows.value.some((item) => item.id === requestedId) ? requestedId : ''
    if (highlightedRequirementId.value) {
      await nextTick()
      document.querySelector('tr[data-row-key="' + requestedId + '"]')?.scrollIntoView({ block: 'center', behavior: 'smooth' })
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}
function requirementRowClass(record: RequirementRow) { return record.id === highlightedRequirementId.value ? 'requirement-highlight' : '' }
function projectChanged() { form.projectId = selectedProjectId.value; load() }
async function create() { error.value = ''; notice.value = ''; try { await apiFetch('/api/v1/requirements', { method: 'POST', body: JSON.stringify({ projectId: form.projectId, requirementKey: form.requirementKey, title: form.title, requirementType: form.requirementType, priority: form.priority, rawInput: { description: form.description } }) }); creating.value = false; form.requirementKey = ''; form.title = ''; form.description = ''; await load() } catch (e) { error.value = e instanceof Error ? e.message : '创建失败' } }
function openAnalyze(row: RequirementRow) { selectedRequirement.value = row; analyzeForm.workflowId = availableWorkflows.value[0]?.id ?? ''; analyzeForm.workflowVersionId = ''; versions.value = []; if (analyzeForm.workflowId) loadVersions(); analyzeOpen.value = true }
async function loadVersions() { if (!analyzeForm.workflowId) { versions.value = []; return } try { const all = await apiFetch<VersionRow[]>('/api/v1/workflows/' + analyzeForm.workflowId + '/versions'); versions.value = all.filter(v => v.status === 'published'); analyzeForm.workflowVersionId = versions.value[0]?.id ?? '' } catch (e) { error.value = e instanceof Error ? e.message : '加载版本失败' } }
async function analyze() { if (!selectedRequirement.value) return; error.value = ''; notice.value = ''; analyzing.value = true; try { const accepted = await apiFetch<{ runId: string; status: string }>('/api/v1/requirements/' + selectedRequirement.value.id + '/analyze', { method: 'POST', body: JSON.stringify({ analysisProfile: analyzeForm.profile, workflowVersionId: analyzeForm.workflowVersionId, constraints: {} }) }); analyzeOpen.value = false; notice.value = '需求分析已排队，运行 ID：' + accepted.runId; await load() } catch (e) { error.value = e instanceof Error ? e.message : '分析提交失败' } finally { analyzing.value = false } }
async function openAttachments(row: RequirementRow) { attachmentRequirement.value = row; attachmentFile.value = null; try { attachments.value = await apiFetch<AttachmentRow[]>('/api/v1/requirements/' + row.id + '/attachments'); attachmentOpen.value = true } catch (e) { error.value = e instanceof Error ? e.message : '加载附件失败' } }
function chooseAttachment(event: Event) { attachmentFile.value = (event.target as HTMLInputElement).files?.[0] ?? null }
async function uploadAttachment() { if (!attachmentRequirement.value || !attachmentFile.value) { error.value = '请选择附件'; return } const body = new FormData(); body.append('file', attachmentFile.value); try { await apiUpload('/api/v1/requirements/' + attachmentRequirement.value.id + '/attachments', body); attachments.value = await apiFetch<AttachmentRow[]>('/api/v1/requirements/' + attachmentRequirement.value.id + '/attachments'); attachmentFile.value = null; notice.value = '附件已上传' } catch (e) { error.value = e instanceof Error ? e.message : '上传失败' } }
async function removeAttachment(id: string) { if (!attachmentRequirement.value) return; try { await apiFetch('/api/v1/requirements/' + attachmentRequirement.value.id + '/attachments/' + id, { method: 'DELETE' }); attachments.value = await apiFetch<AttachmentRow[]>('/api/v1/requirements/' + attachmentRequirement.value.id + '/attachments') } catch (e) { error.value = e instanceof Error ? e.message : '删除失败' } }
async function compareVersions(row: RequirementRow) { const from = window.prompt('起始版本号', '1'); const to = window.prompt('目标版本号', String(row.currentVersionNo)); if (!from || !to) return; try { diffResult.value = await apiFetch<Record<string, unknown>>('/api/v1/requirements/' + row.id + '/versions/' + from + '/diff/' + to); diffFrom.value = Number(from); diffTo.value = Number(to); notice.value = '版本对比已完成' } catch (e) { error.value = e instanceof Error ? e.message : '版本对比失败' } }
async function terminate(row: RequirementRow) { const reason = window.prompt('终止原因', '需求取消'); if (reason === null) return; try { await apiFetch('/api/v1/requirements/' + row.id + '/terminate?reason=' + encodeURIComponent(reason), { method: 'POST', body: '{}' }); notice.value = '需求已终止'; await load() } catch (e) { error.value = e instanceof Error ? e.message : '终止失败' } }
const availableWorkflows = computed(function () { return workflows.value.filter(function (workflow) { return !workflow.projectId ? true : workflow.projectId === (selectedRequirement.value ? selectedRequirement.value.projectId : selectedProjectId.value); }); }); onMounted(load)
watch(() => route.query.requirementId, (value, previous) => { if (value !== previous && typeof value === 'string' && value) void load() })
</script>
<template><div>
  <div class="page-title-row"><h2 class="page-title">需求中心</h2><a-space><select v-model="selectedProjectId" class="native-select" @change="projectChanged"><option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }}</option></select><a-button type="primary" @click="form.projectId = selectedProjectId; creating = true">提交需求</a-button></a-space></div>
  <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom:12px" /><a-alert v-if="notice" type="success" :message="notice" show-icon style="margin-bottom:12px" />
  <a-card><a-table :data-source="rows" :loading="loading" row-key="id" :row-class-name="requirementRowClass"><a-table-column title="标识" data-index="requirementKey" /><a-table-column title="标题" data-index="title" /><a-table-column title="类型"><template #default="{ record }">{{ requirementTypeLabel(record.requirementType) }}</template></a-table-column><a-table-column title="优先级"><template #default="{ record }">{{ priorityLabel(record.priority) }}</template></a-table-column><a-table-column title="状态"><template #default="{ record }"><StatusTag :status="String(record.status)" context="requirement" /></template></a-table-column><a-table-column title="版本" data-index="currentVersionNo" /><a-table-column title="操作"><template #default="{ record }"><a-space wrap><a-button type="primary" size="small" @click="openAnalyze(record)">分析</a-button><a-button size="small" @click="openAttachments(record)">附件</a-button><a-button size="small" @click="compareVersions(record)">版本对比</a-button><a-button size="small" danger :disabled="record.status === 'cancelled'" @click="terminate(record)">终止</a-button></a-space></template></a-table-column></a-table></a-card>
  <a-modal v-model:open="creating" title="提交需求" @ok="create"><a-form layout="vertical"><a-form-item label="项目"><select v-model="form.projectId" class="native-select"><option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }}</option></select></a-form-item><a-form-item label="需求标识"><a-input v-model:value="form.requirementKey" /></a-form-item><a-form-item label="需求标题"><a-input v-model:value="form.title" /></a-form-item><a-form-item label="需求类型"><select v-model="form.requirementType" class="native-select"><option value="product">产品</option><option value="feature">功能</option><option value="bug">缺陷</option><option value="tech_debt">技术债</option><option value="change">变更</option></select></a-form-item><a-form-item label="优先级"><select v-model="form.priority" class="native-select"><option value="critical">紧急</option><option value="high">高</option><option value="medium">中</option><option value="low">低</option></select></a-form-item><a-form-item label="需求描述"><textarea v-model="form.description" rows="5" class="native-textarea" /></a-form-item></a-form></a-modal>
  <a-modal v-model:open="analyzeOpen" title="启动需求分析" :confirm-loading="analyzing" @ok="analyze"><a-form layout="vertical"><a-form-item label="分析工作流"><select v-model="analyzeForm.workflowId" class="native-select" @change="loadVersions"><option value="">请选择</option><option v-for="w in availableWorkflows" :key="w.id" :value="w.id">{{ w.name }} ({{ w.workflowCode }})</option></select></a-form-item><a-form-item label="已发布版本"><select v-model="analyzeForm.workflowVersionId" class="native-select"><option value="">请选择</option><option v-for="v in versions" :key="v.id" :value="v.id">v{{ v.versionNo }}</option></select></a-form-item><a-form-item label="分析配置"><a-input v-model:value="analyzeForm.profile" /></a-form-item><p class="muted">分析会创建真实运行并生成结构化 PRD 产物，可在运行与产物页面查看。</p></a-form></a-modal>
  <a-modal v-model:open="attachmentOpen" :title="'需求附件 · ' + String(attachmentRequirement?.title ?? '')" width="700px" :footer="null"><a-space style="margin-bottom:12px"><input type="file" @change="chooseAttachment" /><a-button type="primary" @click="uploadAttachment">上传附件</a-button></a-space><a-table :data-source="attachments" row-key="id" size="small"><a-table-column title="文件名" data-index="filename" /><a-table-column title="类型" data-index="contentType" /><a-table-column title="大小" data-index="fileSizeBytes" /><a-table-column title="操作"><template #default="{ record }"><a-button size="small" danger @click="removeAttachment(String(record.id))">删除</a-button></template></a-table-column></a-table></a-modal>
  <a-modal :open="diffResult !== null" title="需求版本对比" :footer="null" @cancel="diffResult = null"><a-descriptions v-if="diffResult" bordered :column="2"><a-descriptions-item label="版本">v{{ diffFrom }} → v{{ diffTo }}</a-descriptions-item><a-descriptions-item label="变化字段"><code>{{ JSON.stringify(diffResult.changedFields ?? []) }}</code></a-descriptions-item><a-descriptions-item label="原校验和">{{ diffResult.fromChecksum }}</a-descriptions-item><a-descriptions-item label="新校验和">{{ diffResult.toChecksum }}</a-descriptions-item></a-descriptions></a-modal>
</div></template>

<style scoped>
.requirement-highlight :deep(td) { background: var(--fc-accent-soft) !important; }
</style>
