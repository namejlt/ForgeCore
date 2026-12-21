<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { apiFetch } from '../services/api'
import StatusTag from '../components/StatusTag.vue'
const rows = ref<Record<string, unknown>[]>([]); const loading = ref(false)
async function load() { loading.value = true; try { rows.value = await apiFetch('/api/v1/approvals/pending') } finally { loading.value = false } }
async function decide(id: string, decision: string) { await apiFetch(`/api/v1/approvals/${id}/decide`, { method: 'POST', body: JSON.stringify({ decision, comment: 'Approved from ForgeCore UI' }) }); await load() }
onMounted(load)
</script>
<template><div><h2 class="page-title">待审批</h2><a-card><a-table :data-source="rows" :loading="loading" row-key="id"><a-table-column title="门禁" data-index="approval_code" /><a-table-column title="类型" data-index="approval_type" /><a-table-column title="状态"><template #default="{ record }"><StatusTag :status="String(record.status)" /></template></a-table-column><a-table-column title="操作"><template #default="{ record }"><a-space><a-button type="primary" size="small" @click="decide(String(record.id), 'approve')">通过</a-button><a-button danger size="small" @click="decide(String(record.id), 'reject')">拒绝</a-button></a-space></template></a-table-column></a-table></a-card></div></template>
