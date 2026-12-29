import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource, moduleUrl } from './load-source.mjs'

const errorsUrl = await moduleUrl('api/errors.ts')
test('inconsistent error bodies cannot change HTTP retry status or supply a non-text message', async () => {
  const { apiErrorFromResponse } = await import(errorsUrl)
  const error = await apiErrorFromResponse(new Response(JSON.stringify({
    status: 404, code: {}, message: ['unavailable']
  }), { status: 503 }))
  assert.equal(error.status, 503)
  assert.equal(error.code, 'HTTP_503')
  assert.equal(error.message, 'HTTP 503')
})
const { ApiClient } = await loadSource('generated/api-client.ts', source =>
  source.replace("'../api/errors'", JSON.stringify(errorsUrl)))

test('a delayed 401 identifies the previous session', async () => {
  const originalFetch = globalThis.fetch
  const originalWindow = globalThis.window
  const events = []
  let finish
  try {
    globalThis.window = { dispatchEvent: event => events.push(event) }
    globalThis.fetch = () => new Promise(resolve => { finish = resolve })
    const request = new ApiClient().request('GET', '/api/auth/me', { sessionKey: 'old-sessionKey' })
    const rejection = assert.rejects(request, { status: 401 })
    finish(new Response('{}', { status: 401 }))
    await rejection
    assert.equal(events.length, 1)
    assert.equal(events[0].detail.sessionKey, 'old-sessionKey')
  } finally {
    globalThis.fetch = originalFetch
    globalThis.window = originalWindow
  }
})

test('a failed login does not broadcast session expiry', async () => {
  const originalFetch = globalThis.fetch
  const originalWindow = globalThis.window
  const events = []
  try {
    globalThis.window = { dispatchEvent: event => events.push(event) }
    globalThis.fetch = async () => new Response('{}', { status: 401 })
    await assert.rejects(new ApiClient().request('POST', '/api/auth/login'), { status: 401 })
    assert.equal(events.length, 0)
  } finally {
    globalThis.fetch = originalFetch
    globalThis.window = originalWindow
  }
})

test('cookie requests include the CSRF header but never a bearer credential', async t => {
  const savedFetch = globalThis.fetch
  t.after(() => { globalThis.fetch = savedFetch })
  const requests = []
  globalThis.fetch = async (_, options) => {
    requests.push(options)
    return new Response(null, { status: 204 })
  }
  const client = new ApiClient()
  await client.request('POST', '/api/auth/login')
  await client.request('DELETE', '/api/auth/me', { sessionKey: '42:3' })
  for (const request of requests) {
    assert.equal(request.credentials, 'include')
    assert.equal(request.headers.get('X-MellTok-Request'), '1')
    assert.equal(request.headers.has('Authorization'), false)
  }
  assert.equal(requests[1].headers.get('X-MellTok-User'), '42')
})
