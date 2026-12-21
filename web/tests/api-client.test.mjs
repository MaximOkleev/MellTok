import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource, moduleUrl } from './load-source.mjs'

const errorsUrl = await moduleUrl('api/errors.ts')
const { ApiClient } = await loadSource('generated/api-client.ts', source =>
  source.replace("'../api/errors'", JSON.stringify(errorsUrl)))

test('a delayed 401 identifies the old request token', async () => {
  const originalFetch = globalThis.fetch
  const originalWindow = globalThis.window
  const events = []
  let finish
  try {
    globalThis.window = { dispatchEvent: event => events.push(event) }
    globalThis.fetch = () => new Promise(resolve => { finish = resolve })
    const request = new ApiClient().request('GET', '/api/auth/me', { token: 'old-token' })
    const rejection = assert.rejects(request, { status: 401 })
    finish(new Response('{}', { status: 401 }))
    await rejection
    assert.equal(events.length, 1)
    assert.equal(events[0].detail.token, 'old-token')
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
