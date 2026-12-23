import { defineStore } from 'pinia'
import { ref } from 'vue'
import { apiFetch } from '../services/api'

export const useApprovalStore = defineStore('approvals', () => {
  const pendingCount = ref(0)
  const loaded = ref(false)
  let inflight: Promise<void> | null = null

  function setPendingCount(count: number) {
    pendingCount.value = Math.max(0, count)
    loaded.value = true
  }

  async function refresh() {
    if (typeof localStorage !== 'undefined' && !localStorage.getItem('forgecore.accessToken')) {
      pendingCount.value = 0
      return
    }
    if (inflight) return inflight
    inflight = (async () => {
      try {
        const rows = await apiFetch<unknown[]>('/api/v1/approvals/pending')
        pendingCount.value = rows.length
        loaded.value = true
      } catch {
        // Keep the last known count when a transient request fails; the next poll retries.
      } finally {
        inflight = null
      }
    })()
    return inflight
  }

  return { pendingCount, loaded, setPendingCount, refresh }
})
