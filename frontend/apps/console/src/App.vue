<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from './stores/auth'
const auth = useAuthStore(); const route = useRoute(); const router = useRouter()
const showShell = computed(() => route.path !== '/login' && auth.authenticated)
const nav = [
  ['/dashboard','工作台'],['/projects','项目'],['/requirements','需求'],['/artifacts','产物'],
  ['/agents','Agent'],['/workflows','SOP 编排'],['/runs','运行'],['/approvals','审批'],
  ['/quality','质量'],['/reviews','评审'],['/delivery','交付'],['/knowledge','知识库'],['/audit','审计与分析'],
]
async function logout() { await auth.logout(); await router.push('/login') }
</script>
<template>
  <a-layout v-if="showShell" class="app-shell">
    <a-layout-sider theme="dark" width="220">
      <div class="brand">ForgeCore</div>
      <a-menu theme="dark" mode="inline" :selected-keys="[route.path]">
        <a-menu-item v-for="item in nav" :key="item[0]"><router-link :to="item[0]">{{ item[1] }}</router-link></a-menu-item>
      </a-menu>
    </a-layout-sider>
    <a-layout>
      <a-layout-header class="topbar"><span>{{ auth.user?.displayName ?? auth.user?.username }}</span><a-button type="link" @click="logout">退出</a-button></a-layout-header>
      <a-layout-content class="content"><router-view /></a-layout-content>
    </a-layout>
  </a-layout>
  <router-view v-else />
</template>
