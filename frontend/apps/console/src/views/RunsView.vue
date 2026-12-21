<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { apiFetch } from '../services/api'
import StatusTag from '../components/StatusTag.vue'
const rows = ref<Record<string, unknown>[]>([]); const loading = ref(false)
onMounted(async () => { loading.value = true; try { rows.value = await apiFetch('/api/v1/runs') } finally { loading.value = false } })
</script>
<template><div><h2 class="page-title">流程运行</h2><a-card><a-table :data-source="rows" :loading="loading" row-key="id"><a-table-column title="运行" data-index="display_name" /><a-table-column title="状态"><template #default="{ record }"><StatusTag :status="String(record.status)" /></template></a-table-column><a-table-column title="创建时间" data-index="created_at" /></a-table></a-card></div></template>
