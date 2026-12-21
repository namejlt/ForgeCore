<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { apiFetch } from '../services/api'
const counts = ref({ projects: 0, runs: 0, approvals: 0 })
onMounted(async () => { const [projects, runs, approvals] = await Promise.all([apiFetch<unknown[]>('/api/v1/projects'), apiFetch<unknown[]>('/api/v1/runs'), apiFetch<unknown[]>('/api/v1/approvals/pending')]); counts.value = { projects: projects.length, runs: runs.length, approvals: approvals.length } })
</script>
<template><div><h2 class="page-title">研发工作台</h2><div class="card-grid"><a-card><a-statistic title="项目" :value="counts.projects" /></a-card><a-card><a-statistic title="运行" :value="counts.runs" /></a-card><a-card><a-statistic title="待审批" :value="counts.approvals" /></a-card></div></div></template>
