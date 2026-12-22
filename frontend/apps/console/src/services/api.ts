export interface ApiFetchOptions extends RequestInit { skipAuth?: boolean }
export class ApiError extends Error {
  status: number; code?: string
  constructor(status: number, message: string, code?: string) { super(message); this.name = 'ApiError'; this.status = status; this.code = code }
}
async function errorFrom(response: Response, fallback: string): Promise<ApiError> {
  let body: Record<string, unknown> = {}
  try { body = await response.json() as Record<string, unknown> } catch { /* non-JSON error */ }
  return new ApiError(response.status, String(body.detail ?? body.message ?? (fallback + ': ' + response.status)), body.code == null ? undefined : String(body.code))
}
async function refreshAccessToken(): Promise<string | null> {
  const refreshed = await fetch('/api/v1/auth/refresh', { method: 'POST', credentials: 'include' })
  if (!refreshed.ok) return null
  const payload = await refreshed.json() as { accessToken?: string }
  if (!payload.accessToken) return null
  localStorage.setItem('forgecore.accessToken', payload.accessToken)
  return payload.accessToken
}
export async function apiFetch<T = unknown>(path: string, options: ApiFetchOptions = {}): Promise<T> {
  const headers = new Headers(options.headers)
  if (!(options.body instanceof FormData) && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
  const method = (options.method ?? 'GET').toUpperCase()
  if (['POST','PUT','PATCH','DELETE'].includes(method) && !headers.has('Idempotency-Key')) headers.set('Idempotency-Key', crypto.randomUUID())
  const token = localStorage.getItem('forgecore.accessToken'); if (!options.skipAuth && token) headers.set('Authorization', 'Bearer ' + token)
  let response = await fetch(path, { ...options, headers, credentials: 'include' })
  if (response.status === 401 && !options.skipAuth && path !== '/api/v1/auth/refresh') {
    const refreshed = await refreshAccessToken()
    if (refreshed) { headers.set('Authorization', 'Bearer ' + refreshed); response = await fetch(path, { ...options, headers, credentials: 'include' }) }
  }
  if (!response.ok) throw await errorFrom(response, 'Request failed')
  if (response.status === 204) return undefined as T
  const text = await response.text()
  return (text.length === 0 ? undefined : JSON.parse(text)) as T
}
export async function apiUpload<T>(path: string, form: FormData): Promise<T> {
  const headers = new Headers(); headers.set('Idempotency-Key', crypto.randomUUID())
  const token = localStorage.getItem('forgecore.accessToken'); if (token) headers.set('Authorization', 'Bearer ' + token)
  let response = await fetch(path, { method: 'POST', headers, body: form, credentials: 'include' })
  if (response.status === 401) { const refreshed = await refreshAccessToken(); if (refreshed) { headers.set('Authorization', 'Bearer ' + refreshed); response = await fetch(path, { method: 'POST', headers, body: form, credentials: 'include' }) } }
  if (!response.ok) throw await errorFrom(response, 'Upload failed')
  return response.json() as Promise<T>
}
export async function apiBlob(path: string): Promise<{ blob: Blob; contentType: string; disposition: string }> {
  const headers = new Headers(); const token = localStorage.getItem('forgecore.accessToken'); if (token) headers.set('Authorization', 'Bearer ' + token)
  let response = await fetch(path, { headers, credentials: 'include' })
  if (response.status === 401) { const refreshed = await refreshAccessToken(); if (refreshed) { headers.set('Authorization', 'Bearer ' + refreshed); response = await fetch(path, { headers, credentials: 'include' }) } }
  if (!response.ok) throw await errorFrom(response, 'Download failed')
  return { blob: await response.blob(), contentType: response.headers.get('content-type') ?? 'application/octet-stream', disposition: response.headers.get('content-disposition') ?? '' }
}
