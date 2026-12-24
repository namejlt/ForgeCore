<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { apiFetch } from '../services/api'
import { actionLabel, resourceTypeLabel, statusLabel } from '../utils/labels'
import { useAuthStore } from '../stores/auth'
interface ProjectRow { id: string; name: string }
interface AuditRow { id: number; projectId?: string; action: string; resourceType: string; resourceId?: string; runId?: string; actorType?: string; occurredAt: string }
interface CostSummary { from: string; to: string; totalCost: number; rows: { providerCode: string; modelCode: string; inputTokens: number; outputTokens: number; costAmount: number; calls: number }[] }
interface ThroughputSummary { from: string; to: string; statuses: { status: string; count: number }[]; averageCompletedSeconds: number }
const auth = useAuthStore(); const projects = ref<ProjectRow[]>([]); const selectedProjectId = ref(''); const events = ref<AuditRow[]>([]); const cost = ref<CostSummary | null>(null); const throughput = ref<ThroughputSummary | null>(null); const loading = ref(false); const error = ref('')
async function load() { loading.value = true; error.value = ''; try { if (!projects.value.length) projects.value = await apiFetch<ProjectRow[]>('/api/v1/projects'); if (!selectedProjectId.value && projects.value.length) selectedProjectId.value = projects.value[0].id; const projectParam = selectedProjectId.value ? 'projectId=' + encodeURIComponent(selectedProjectId.value) : ''; const [e, c, t] = await Promise.all([apiFetch<AuditRow[]>('/api/v1/audit-events?limit=100' + (projectParam ? '&' + projectParam : '')), apiFetch<CostSummary>('/api/v1/analytics/cost' + (projectParam ? '?' + projectParam : '')), apiFetch<ThroughputSummary>('/api/v1/analytics/throughput' + (projectParam ? '?' + projectParam : ''))]); events.value = e; cost.value = c; throughput.value = t } catch (err) { error.value = err instanceof Error ? err.message : '加载失败' } finally { loading.value = false } }
onMounted(load)
</script>
<template><div>
  <div class="page-title-row"><h2 class="page-title">审计、成本与效能</h2><a-space><select v-model="selectedProjectId" class="native-select" @change="load"><option v-if="auth.user?.roles.includes('ADMIN')" value="">全部项目</option><option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }}</option></select><a-button @click="load">刷新</a-button></a-space></div>
  <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom:12px" />
  <div class="card-grid"><a-card title="模型总成本"><a-statistic :value="Number(cost?.totalCost ?? 0)" :precision="4" /></a-card><a-card title="平均完成耗时（秒）"><a-statistic :value="Number(throughput?.averageCompletedSeconds ?? 0)" :precision="1" /></a-card><a-card title="运行状态分布"><div v-for="item in throughput?.statuses ?? []" :key="item.status" class="muted">{{ statusLabel(item.status, 'run') }}：{{ item.count }}</div></a-card></div>
  <a-card title="模型成本明细" style="margin-top:16px"><a-table :data-source="cost?.rows ?? []" row-key="modelCode" size="small"><a-table-column title="提供方" data-index="providerCode" /><a-table-column title="模型" data-index="modelCode" /><a-table-column title="调用次数" data-index="calls" /><a-table-column title="输入 Token" data-index="inputTokens" /><a-table-column title="输出 Token" data-index="outputTokens" /><a-table-column title="成本" data-index="costAmount" /></a-table></a-card>
  <a-card title="审计事件" style="margin-top:16px"><a-table :data-source="events" :loading="loading" row-key="id" size="small"><a-table-column title="时间" data-index="occurredAt" /><a-table-column title="动作"><template #default="{ record }">{{ actionLabel(record.action) }}</template></a-table-column><a-table-column title="资源类型"><template #default="{ record }">{{ resourceTypeLabel(record.resourceType) }}</template></a-table-column><a-table-column title="资源 ID" data-index="resourceId" /><a-table-column title="运行 ID" data-index="runId" /></a-table></a-card>
</div></template>
