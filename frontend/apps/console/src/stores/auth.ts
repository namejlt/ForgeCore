import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { apiFetch } from '../services/api'
export interface UserView { id: string; organizationId: string; username: string; displayName: string; roles: string[] }
export const useAuthStore = defineStore('auth', () => {
  const token = ref(localStorage.getItem('forgecore.accessToken') ?? '')
  const user = ref<UserView | null>(JSON.parse(localStorage.getItem('forgecore.user') ?? 'null'))
  const authenticated = computed(() => Boolean(token.value))
  async function login(organizationCode: string, username: string, password: string) {
    const body = await apiFetch<{ accessToken: string; user: UserView }>('/api/v1/auth/login', { method: 'POST', body: JSON.stringify({ organizationCode, username, password }), skipAuth: true } as RequestInit)
    token.value = body.accessToken; user.value = body.user
    localStorage.setItem('forgecore.accessToken', token.value); localStorage.setItem('forgecore.user', JSON.stringify(body.user))
  }
  async function logout() { try { await apiFetch('/api/v1/auth/logout', { method: 'POST' }) } catch { /* local logout must complete even if the API is unavailable */ } finally { token.value = ''; user.value = null; localStorage.removeItem('forgecore.accessToken'); localStorage.removeItem('forgecore.user') } }
  return { token, user, authenticated, login, logout }
})
