export interface ApiFetchOptions extends RequestInit { skipAuth?: boolean }
export async function apiFetch<T = unknown>(path: string, options: ApiFetchOptions = {}): Promise<T> {
  const headers = new Headers(options.headers); if (!headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
  const token = localStorage.getItem('forgecore.accessToken'); if (!options.skipAuth && token) headers.set('Authorization', `Bearer ${token}`)
  let response = await fetch(path, { ...options, headers, credentials: 'include' })
  if (response.status === 401 && !options.skipAuth && path !== '/api/v1/auth/refresh') {
    const refreshed = await fetch('/api/v1/auth/refresh', { method: 'POST', credentials: 'include' })
    if (refreshed.ok) { const payload = await refreshed.json(); localStorage.setItem('forgecore.accessToken', payload.accessToken); headers.set('Authorization', `Bearer ${payload.accessToken}`); response = await fetch(path, { ...options, headers, credentials: 'include' }) }
  }
  if (!response.ok) throw new Error((await response.json().catch(() => ({}))).detail ?? `Request failed: ${response.status}`)
  if (response.status === 204) return undefined as T
  return response.json() as Promise<T>
}
