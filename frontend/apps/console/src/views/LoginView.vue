<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '../stores/auth'
const auth = useAuthStore(); const router = useRouter(); const loading = ref(false); const error = ref('')
const form = reactive({ organizationCode: 'FORGECORE', username: 'admin', password: '' })
async function submit() { loading.value = true; error.value = ''; try { await auth.login(form.organizationCode, form.username, form.password); await router.push('/dashboard') } catch (e) { error.value = e instanceof Error ? e.message : '登录失败' } finally { loading.value = false } }
</script>
<template><div class="login-page"><div class="login-card"><h1>ForgeCore</h1><div class="muted">企业内部 AI 研发流水线平台</div><a-form :model="form" layout="vertical" @finish="submit"><a-form-item label="组织编码"><a-input v-model:value="form.organizationCode" /></a-form-item><a-form-item label="用户名"><a-input v-model:value="form.username" /></a-form-item><a-form-item label="密码"><a-input-password v-model:value="form.password" /></a-form-item><a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom:16px" /><a-button type="primary" html-type="submit" block :loading="loading">登录</a-button></a-form></div></div></template>
