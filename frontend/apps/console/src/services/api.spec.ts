import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, apiFetch, apiUpload } from './api'
afterEach(() => { vi.unstubAllGlobals(); localStorage.clear() })
describe('api service', () => {
  it('adds an Idempotency-Key to JSON mutations and an Authorization header', async () => {
    localStorage.setItem('forgecore.accessToken', 'token-1')
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({ id: 'p1' }), { status: 200, headers: { 'Content-Type': 'application/json' } }))
    vi.stubGlobal('fetch', fetchMock)
    await expect(apiFetch<{ id: string }>('/api/v1/projects', { method: 'POST', body: '{}' })).resolves.toEqual({ id: 'p1' })
    const init = fetchMock.mock.calls[0][1] as RequestInit
    const headers = new Headers(init.headers)
    expect(headers.get('Authorization')).toBe('Bearer token-1')
    expect(headers.get('Content-Type')).toBe('application/json')
    expect(headers.get('Idempotency-Key')).toMatch(/[0-9a-f-]{8,}/)
  })
  it('adds an Idempotency-Key to multipart uploads without forcing JSON content type', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({ id: 'a1' }), { status: 200, headers: { 'Content-Type': 'application/json' } }))
    vi.stubGlobal('fetch', fetchMock)
    const form = new FormData(); form.append('name', 'demo')
    await apiUpload('/api/v1/artifacts', form)
    const init = fetchMock.mock.calls[0][1] as RequestInit
    const headers = new Headers(init.headers)
    expect(headers.get('Idempotency-Key')).toBeTruthy()
    expect(headers.get('Content-Type')).toBeNull()
  })
  it('accepts empty successful responses', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 200 })))
    await expect(apiFetch('/api/v1/auth/logout', { method: 'POST' })).resolves.toBeUndefined()
  })
  it('accepts 204 responses', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })))
    await expect(apiFetch('/api/v1/auth/logout', { method: 'POST' })).resolves.toBeUndefined()
  })
  it('maps problem responses to a typed ApiError', async () => {
    vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => new Response(JSON.stringify({ code: 'PERMISSION_DENIED', detail: 'No access' }), { status: 403, headers: { 'Content-Type': 'application/problem+json' } })))
    await expect(apiFetch('/api/v1/projects')).rejects.toEqual(expect.objectContaining({ status: 403, code: 'PERMISSION_DENIED', message: 'No access' }))
    await expect(apiFetch('/api/v1/projects')).rejects.toBeInstanceOf(ApiError)
  })
})
