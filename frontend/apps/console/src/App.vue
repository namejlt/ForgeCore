<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from './stores/auth'
const auth = useAuthStore(); const route = useRoute(); const router = useRouter()
const showShell = computed(() => route.path !== '/login' && auth.authenticated)
async function logout() { await auth.logout(); await router.push('/login') }
</script>
<template>
  <a-layout v-if="showShell" class="app-shell">
    <a-layout-sider theme="dark" width="220">
      <div class="brand">ForgeCore</div>
      <a-menu theme="dark" mode="inline" :selected-keys="[route.path]">
        <a-menu-item key="/dashboard"><router-link to="/dashboard">工作台</router-link></a-menu-item>
        <a-menu-item key="/projects"><router-link to="/projects">项目</router-link></a-menu-item>
        <a-menu-item key="/runs"><router-link to="/runs">运行</router-link></a-menu-item>
        <a-menu-item key="/approvals"><router-link to="/approvals">审批</router-link></a-menu-item>
      </a-menu>
    </a-layout-sider>
    <a-layout>
      <a-layout-header class="topbar"><span>{{ auth.user?.displayName ?? auth.user?.username }}</span><a-button type="link" @click="logout">退出</a-button></a-layout-header>
      <a-layout-content class="content"><router-view /></a-layout-content>
    </a-layout>
  </a-layout>
  <router-view v-else />
</template>
