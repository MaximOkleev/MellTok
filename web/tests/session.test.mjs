import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { readAuth, saveAuth } = await loadSource('api/session.ts')

test('session management uses the account marker and cannot revoke the current session by id', async () => {
  const { getSessions, revokeSession, logoutUser } = await loadSource('api/auth-api.ts', source =>
    source.replace("import { apiClient } from './client'", 'const apiClient = {request: (...args) => Promise.resolve(args)}'))
  const controller = new AbortController()
  const sessionKey = '17:3'
  assert.deepEqual(await getSessions(sessionKey, controller.signal),
    ['GET', '/api/auth/sessions', { sessionKey, signal: controller.signal }])
  assert.throws(() => revokeSession(sessionKey, { id: 'a', current: true }), /Выйти/)
  assert.deepEqual(await revokeSession(sessionKey, { id: 'a/b', current: false }),
    ['DELETE', '/api/auth/sessions/a%2Fb', { sessionKey }])
  assert.deepEqual(await logoutUser(sessionKey), ['POST', '/api/auth/logout', { sessionKey }])
})

function mockStorage(t) {
  const data = new Map()
  const original = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      getItem: key => data.get(key) ?? null,
      setItem: (key, value) => data.set(key, value),
      removeItem: key => data.delete(key)
    }
  })
  t.after(() => {
    if (original) Object.defineProperty(globalThis, 'localStorage', original)
    else delete globalThis.localStorage
  })
  return data
}

test('signing out clears the account and keeps player preferences', t => {
  const data = mockStorage(t)
  data.set('melltok_auto_next', 'false')
  const account = { username: 'test', role: 'USER', sessionKey: 'fixture' }
  saveAuth(account)
  assert.equal(data.has('melltok_auth'), false)
  assert.deepEqual(readAuth(), account)
  saveAuth(null)
  assert.equal(readAuth(), null)
  assert.equal(data.get('melltok_auto_next'), 'false')
})

test('expired accounts are removed and storage cannot establish a session', t => {
  const data = mockStorage(t)
  saveAuth({ username: 'test', role: 'USER', sessionKey: 'fixture', expiresAt: 1 })
  assert.equal(readAuth(), null)
  assert.equal(data.has('melltok_auth'), false)
  data.set('melltok_auth', '{')
  assert.equal(readAuth(), null)
})

test('migration removes both legacy credentials without copying them', async t => {
  const { migrateBrowserStorage } = await loadSource('api/browser-storage.ts')
  const data = mockStorage(t)
  data.set('tgfeed_auth', 'old')
  data.set('melltok_auth', 'new')
  migrateBrowserStorage(localStorage)
  assert.equal(data.size, 0)
})
