<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import { apiFetch } from '../services/api'

interface ProjectRow { id: string; projectKey: string; name: string }
interface WorkflowRow { id: string; workflowCode: string; name: string; projectId?: string }
interface VersionRow { id: string; versionNo: number; status: string }
interface ScheduleRow {
  id: string; projectId: string; workflowVersionId: string; requirementId?: string; name: string
  cronExpression: string; timezone: string; enabled: boolean; nextRunAt: string; lastRunAt?: string; lastRunId?: string
  input?: Record<string, unknown>
}

const router = useRouter()
const projects = ref<ProjectRow[]>([])
const workflows = ref<WorkflowRow[]>([])
const versions = ref<VersionRow[]>([])
const requirements = ref<Array<{ id: string; requirementKey: string; title: string }>>([])
const schedules = ref<ScheduleRow[]>([])
const selectedProjectId = ref('')
const loading = ref(false)
const saving = ref(false)
const createOpen = ref(false)
const error = ref('')
const notice = ref('')
const form = reactive({ name: '', workflowId: '', workflowVersionId: '', requirementId: '', cronExpression: '0 9 * * 1-5', timezone: 'Asia/Shanghai', prompt: '', enabled: true })

const projectSchedules = computed(() => schedules.value.filter((item) => item.projectId === selectedProjectId.value))
const publishedVersions = computed(() => versions.value.filter((item) => item.status === 'published'))
const activeCount = computed(() => projectSchedules.value.filter((item) => item.enabled).length)

async function load() {
  loading.value = true
  error.value = ''
  try {
    projects.value = await apiFetch<ProjectRow[]>('/api/v1/projects')
    const remembered = localStorage.getItem('forgecore.projectId')
    if (!selectedProjectId.value) selectedProjectId.value = projects.value.find((item) => item.id === remembered)?.id ?? projects.value[0]?.id ?? ''
    await loadProjectData()
  } catch (e) { error.value = e instanceof Error ? e.message : '加载定时计划失败' }
  finally { loading.value = false }
}

async function loadProjectData() {
  if (!selectedProjectId.value) return
  const [workflowRows, requirementRows, scheduleRows] = await Promise.all([
    apiFetch<WorkflowRow[]>('/api/v1/workflows'),
    apiFetch<Array<{ id: string; requirementKey: string; title: string }>>('/api/v1/requirements?projectId=' + encodeURIComponent(selectedProjectId.value)),
    apiFetch<ScheduleRow[]>('/api/v1/run-schedules?projectId=' + encodeURIComponent(selectedProjectId.value)),
  ])
  workflows.value = workflowRows.filter((item) => !item.projectId || item.projectId === selectedProjectId.value)
  requirements.value = requirementRows
  schedules.value = scheduleRows
}

watch(selectedProjectId, async (value, previous) => {
  if (!value || value === previous) return
  localStorage.setItem('forgecore.projectId', value)
  try { await loadProjectData() } catch (e) { error.value = e instanceof Error ? e.message : '刷新计划失败' }
})

watch(() => form.workflowId, async (value) => {
  versions.value = []
  form.workflowVersionId = ''
  if (!value) return
  try {
    versions.value = await apiFetch<VersionRow[]>('/api/v1/workflows/' + value + '/versions')
    form.workflowVersionId = publishedVersions.value[0]?.id ?? ''
  } catch { versions.value = [] }
})

function openCreate() {
  Object.assign(form, { name: '', workflowId: workflows.value[0]?.id ?? '', workflowVersionId: '', requirementId: '', cronExpression: '0 9 * * 1-5', timezone: 'Asia/Shanghai', prompt: '', enabled: true })
  createOpen.value = true
  void loadVersionsFor(form.workflowId)
}

async function loadVersionsFor(workflowId: string) {
  if (!workflowId) return
  versions.value = await apiFetch<VersionRow[]>('/api/v1/workflows/' + workflowId + '/versions')
  form.workflowVersionId = publishedVersions.value[0]?.id ?? ''
}

async function createSchedule() {
  error.value = ''
  if (!form.name.trim() || !form.workflowId || !form.workflowVersionId || !form.cronExpression.trim()) {
    error.value = '请填写计划名称、流程版本和 Cron 表达式'
    return
  }
  saving.value = true
  try {
    await apiFetch('/api/v1/run-schedules', {
      method: 'POST',
      body: JSON.stringify({
        projectId: selectedProjectId.value,
        workflowVersionId: form.workflowVersionId,
        requirementId: form.requirementId || null,
        name: form.name.trim(),
        cronExpression: form.cronExpression.trim(),
        timezone: form.timezone.trim() || 'Asia/Shanghai',
        enabled: form.enabled,
        input: form.prompt.trim() ? { prompt: form.prompt.trim(), description: form.prompt.trim() } : {},
        selectedRepositories: [],
      }),
    })
    createOpen.value = false
    await loadProjectData()
    notice.value = '定时计划已创建，下一次触发时间已计算'
  } catch (e) { error.value = e instanceof Error ? e.message : '创建计划失败' }
  finally { saving.value = false }
}

async function toggle(schedule: ScheduleRow) {
  error.value = ''
  try {
    await apiFetch('/api/v1/run-schedules/' + schedule.id, { method: 'PATCH', body: JSON.stringify({ enabled: !schedule.enabled }) })
    await loadProjectData()
    notice.value = schedule.enabled ? '计划已停用' : '计划已启用，将按 Cron 继续执行'
  } catch (e) { error.value = e instanceof Error ? e.message : '更新计划失败' }
}

async function trigger(schedule: ScheduleRow) {
  error.value = ''
  try {
    const run = await apiFetch<{ id: string }>('/api/v1/run-schedules/' + schedule.id + '/trigger', { method: 'POST', body: '{}' })
    await loadProjectData()
    notice.value = '已按计划立即创建运行'
    await router.push({ path: '/runs', query: { runId: run.id } })
  } catch (e) { error.value = e instanceof Error ? e.message : '触发计划失败' }
}

async function remove(schedule: ScheduleRow) {
  if (!window.confirm('删除定时计划“' + schedule.name + '”？历史运行会保留。')) return
  error.value = ''
  try {
    await apiFetch('/api/v1/run-schedules/' + schedule.id, { method: 'DELETE' })
    await loadProjectData()
    notice.value = '定时计划已删除，历史运行记录保留'
  } catch (e) { error.value = e instanceof Error ? e.message : '删除计划失败' }
}

function formatTime(value?: string) { return value ? new Date(value).toLocaleString('zh-CN') : '尚未执行' }
function workflowName(versionId: string) { return workflows.value.find((item) => item.id === versions.value.find((version) => version.id === versionId)?.id)?.name || versionId.slice(0, 8) }

onMounted(load)
</script>

<template>
  <section class="sch-page">
    <header class="sch-head">
      <div>
        <div class="sch-eyebrow"><AppIcon name="clock" :size="14" /> 无人值守运行</div>
        <h1>定时计划</h1>
        <p>按 Cron 自动创建新的流程运行；计划只绑定已发布版本，每次触发都会保留独立运行记录、审批与产物。</p>
      </div>
      <div class="sch-actions">
        <select v-model="selectedProjectId" class="fc-select sch-project"><option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }} · {{ project.projectKey }}</option></select>
        <button class="fc-btn primary" @click="openCreate"><AppIcon name="plus" :size="14" />新建定时计划</button>
      </div>
    </header>
    <div v-if="error" class="sch-banner error">{{ error }}</div>
    <div v-if="notice" class="sch-banner ok">{{ notice }}</div>
    <div class="sch-stats">
      <div><small>当前项目</small><b>{{ projectSchedules.length }}</b><span>个计划</span></div>
      <div><small>已启用</small><b>{{ activeCount }}</b><span>个自动执行</span></div>
      <div><small>Cron 时区</small><b>本地配置</b><span>默认 Asia/Shanghai</span></div>
    </div>
    <div v-if="loading" class="sch-empty">正在加载定时计划…</div>
    <div v-else-if="!projectSchedules.length" class="sch-empty"><AppIcon name="clock" :size="30" /><h3>还没有定时计划</h3><p>选择已发布流程，配置 Cron 表达式即可让 ForgeCore 按计划自动发起运行。</p><button class="fc-btn primary" @click="openCreate"><AppIcon name="plus" :size="14" />创建第一个计划</button></div>
    <div v-else class="sch-grid">
      <article v-for="item in projectSchedules" :key="item.id" class="sch-card" :class="{ off: !item.enabled }">
        <header><div><span class="sch-cron"><AppIcon name="clock" :size="13" /> {{ item.cronExpression }}</span><h3>{{ item.name }}</h3></div><span class="sch-state" :class="{ on: item.enabled }">{{ item.enabled ? '运行中' : '已停用' }}</span></header>
        <dl>
          <div><dt>时区</dt><dd>{{ item.timezone }}</dd></div>
          <div><dt>下一次</dt><dd>{{ formatTime(item.nextRunAt) }}</dd></div>
          <div><dt>最近触发</dt><dd>{{ formatTime(item.lastRunAt) }}</dd></div>
          <div><dt>最近运行</dt><dd><router-link v-if="item.lastRunId" :to="{ path: '/runs', query: { runId: item.lastRunId } }">{{ item.lastRunId.slice(0, 8) }}</router-link><span v-else>无</span></dd></div>
        </dl>
        <p v-if="item.input?.prompt" class="sch-prompt">{{ item.input.prompt }}</p>
        <footer>
          <button class="fc-btn small" @click="toggle(item)"><AppIcon :name="item.enabled ? 'stop' : 'play'" :size="13" />{{ item.enabled ? '停用' : '启用' }}</button>
          <button class="fc-btn small primary" @click="trigger(item)"><AppIcon name="play" :size="13" />立即触发</button>
          <button class="fc-btn small danger" @click="remove(item)"><AppIcon name="trash" :size="13" />删除</button>
        </footer>
      </article>
    </div>
    <div v-if="createOpen" class="sch-modal-backdrop" @click.self="createOpen = false">
      <div class="sch-modal">
        <header><div><h2>新建定时计划</h2><p>5 位或 6 位 Cron 均可；未填写秒时默认从第 0 秒开始。</p></div><button class="fc-icon-btn" @click="createOpen = false"><AppIcon name="x" :size="18" /></button></header>
        <div class="sch-modal-body">
          <div class="fc-field"><label>计划名称</label><input v-model="form.name" class="fc-input" placeholder="例如：工作日回归测试" /></div>
          <div class="sch-form-grid">
            <div class="fc-field"><label>流程</label><select v-model="form.workflowId" class="fc-select"><option v-for="item in workflows" :key="item.id" :value="item.id">{{ item.name }} · {{ item.workflowCode }}</option></select></div>
            <div class="fc-field"><label>已发布版本</label><select v-model="form.workflowVersionId" class="fc-select"><option v-for="item in publishedVersions" :key="item.id" :value="item.id">v{{ item.versionNo }}</option></select></div>
          </div>
          <div class="sch-form-grid">
            <div class="fc-field"><label>Cron 表达式</label><input v-model="form.cronExpression" class="fc-input sch-mono" placeholder="0 9 * * 1-5" /><small>分 时 日 月 周，或填写带秒的 6 位表达式。</small></div>
            <div class="fc-field"><label>时区</label><input v-model="form.timezone" class="fc-input" placeholder="Asia/Shanghai" /></div>
          </div>
          <div class="fc-field"><label>关联需求（可选）</label><select v-model="form.requirementId" class="fc-select"><option value="">不关联固定需求</option><option v-for="item in requirements" :key="item.id" :value="item.id">{{ item.requirementKey }} · {{ item.title }}</option></select></div>
          <div class="fc-field"><label>运行输入（可选）</label><textarea v-model="form.prompt" class="fc-textarea" rows="4" placeholder="触发时传给流程的 prompt / description 文本"></textarea></div>
          <label class="sch-check"><input v-model="form.enabled" type="checkbox" /> 创建后立即启用</label>
        </div>
        <footer><button class="fc-btn ghost" @click="createOpen = false">取消</button><button class="fc-btn primary" :disabled="saving" @click="createSchedule">{{ saving ? '正在保存…' : '保存计划' }}</button></footer>
      </div>
    </div>
  </section>
</template>

<style scoped>
.sch-page { min-height: 100%; padding: 24px 28px 36px; background: var(--fc-bg); color: var(--fc-text); }
.sch-head { display: flex; align-items: flex-end; justify-content: space-between; gap: 20px; margin-bottom: 18px; }
.sch-eyebrow { display: inline-flex; align-items: center; gap: 6px; color: var(--fc-accent); font-size: 11px; font-weight: 650; letter-spacing: .08em; text-transform: uppercase; }
.sch-head h1 { margin: 6px 0 8px; font-size: 25px; letter-spacing: -.03em; }
.sch-head p { max-width: 690px; margin: 0; color: var(--fc-muted); font-size: 12px; line-height: 1.7; }
.sch-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; justify-content: flex-end; }
.sch-project { width: 220px; }
.sch-banner { padding: 10px 13px; margin-bottom: 12px; border: 1px solid var(--fc-border); border-radius: 10px; font-size: 12px; }
.sch-banner.error { color: var(--fc-error); background: color-mix(in srgb, var(--fc-error) 8%, var(--fc-surface)); border-color: color-mix(in srgb, var(--fc-error) 30%, var(--fc-border)); }
.sch-banner.ok { color: var(--fc-success); background: color-mix(in srgb, var(--fc-success) 8%, var(--fc-surface)); border-color: color-mix(in srgb, var(--fc-success) 30%, var(--fc-border)); }
.sch-stats { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; margin-bottom: 16px; }
.sch-stats > div { display: flex; align-items: baseline; gap: 7px; padding: 12px 14px; border: 1px solid var(--fc-border); border-radius: 12px; background: var(--fc-surface); }
.sch-stats small { color: var(--fc-muted); font-size: 10.5px; }
.sch-stats b { margin-left: auto; font-size: 17px; color: var(--fc-accent); }
.sch-stats span { color: var(--fc-muted); font-size: 10px; }
.sch-empty { min-height: 300px; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 9px; color: var(--fc-muted); text-align: center; }
.sch-empty h3 { margin: 5px 0 0; color: var(--fc-text); }
.sch-empty p { margin: 0 0 10px; font-size: 12px; }
.sch-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 14px; }
.sch-card { display: flex; flex-direction: column; padding: 16px; border: 1px solid var(--fc-border); border-radius: 15px; background: var(--fc-surface); box-shadow: 0 7px 24px rgba(15, 23, 42, .035); }
.sch-card.off { opacity: .72; }
.sch-card header { display: flex; justify-content: space-between; gap: 12px; }
.sch-cron { display: inline-flex; align-items: center; gap: 5px; color: var(--fc-accent); font: 650 10.5px var(--fc-mono); }
.sch-card h3 { margin: 8px 0 0; font-size: 15px; }
.sch-state { align-self: flex-start; padding: 4px 8px; border-radius: 999px; background: var(--fc-surface-2); color: var(--fc-muted); font-size: 9.5px; }
.sch-state.on { color: var(--fc-success); background: color-mix(in srgb, var(--fc-success) 10%, var(--fc-surface)); }
.sch-card dl { display: grid; grid-template-columns: 1fr 1fr; gap: 9px 12px; margin: 15px 0 12px; padding: 11px; border-radius: 10px; background: var(--fc-surface-2); }
.sch-card dl div { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.sch-card dt { color: var(--fc-muted); font-size: 9.5px; }
.sch-card dd { margin: 0; font-size: 11px; color: var(--fc-text-2); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.sch-card dd a { color: var(--fc-accent); text-decoration: none; }
.sch-prompt { flex: 1; margin: 0 0 12px; color: var(--fc-muted); font-size: 11px; line-height: 1.6; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.sch-card footer { display: flex; gap: 6px; flex-wrap: wrap; padding-top: 11px; border-top: 1px solid var(--fc-border); }
.sch-modal-backdrop { position: fixed; inset: 0; z-index: 1000; display: flex; align-items: center; justify-content: center; padding: 20px; background: rgba(15, 23, 42, .34); backdrop-filter: blur(3px); }
.sch-modal { width: min(650px, 96vw); max-height: 92vh; display: flex; flex-direction: column; border: 1px solid var(--fc-border); border-radius: 16px; background: var(--fc-surface); box-shadow: 0 24px 70px rgba(15, 23, 42, .24); overflow: hidden; }
.sch-modal > header { display: flex; justify-content: space-between; gap: 16px; padding: 20px 22px 15px; border-bottom: 1px solid var(--fc-border); }
.sch-modal h2 { margin: 0 0 4px; font-size: 19px; }
.sch-modal header p { margin: 0; color: var(--fc-muted); font-size: 11px; }
.sch-modal-body { padding: 18px 22px; overflow-y: auto; display: flex; flex-direction: column; gap: 12px; }
.sch-form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.sch-mono { font-family: var(--fc-mono); }
.sch-check { display: flex; align-items: center; gap: 8px; color: var(--fc-text-2); font-size: 11.5px; }
.sch-modal > footer { display: flex; justify-content: flex-end; gap: 8px; padding: 14px 22px; border-top: 1px solid var(--fc-border); }
@media (max-width: 900px) { .sch-head { flex-direction: column; align-items: flex-start; } .sch-stats, .sch-form-grid { grid-template-columns: 1fr; } }
</style>
