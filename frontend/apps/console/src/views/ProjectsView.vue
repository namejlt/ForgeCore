<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { apiFetch } from '../services/api'
const rows = ref<Record<string, unknown>[]>([]); const loading = ref(false); const creating = ref(false)
const form = reactive({ projectKey: '', name: '', description: '', defaultBranch: 'main' })
async function load() { loading.value = true; try { rows.value = await apiFetch('/api/v1/projects') } finally { loading.value = false } }
async function create() { await apiFetch('/api/v1/projects', { method: 'POST', body: JSON.stringify(form) }); creating.value = false; form.projectKey = ''; form.name = ''; form.description = ''; await load() }
onMounted(load)
</script>
<template><div><div class="page-title-row"><h2 class="page-title">项目</h2><a-button type="primary" @click="creating = true">新建项目</a-button></div><a-card><a-table :data-source="rows" :loading="loading" row-key="id" :columns="[{ title: '标识', dataIndex: 'project_key' }, { title: '名称', dataIndex: 'name' }, { title: '默认分支', dataIndex: 'default_branch' }, { title: '状态', dataIndex: 'status' }]" /></a-card><a-modal v-model:open="creating" title="新建项目" @ok="create"><a-form layout="vertical"><a-form-item label="项目标识"><a-input v-model:value="form.projectKey" /></a-form-item><a-form-item label="名称"><a-input v-model:value="form.name" /></a-form-item><a-form-item label="描述"><a-input v-model:value="form.description" /></a-form-item></a-form></a-modal></div></template>
