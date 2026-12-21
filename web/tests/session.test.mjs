import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { readAuth, saveAuth } = await loadSource('api/session.ts')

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
  const account = { username: 'test', role: 'USER', token: 'fixture' }
  saveAuth(account)
  assert.deepEqual(readAuth(), account)
  saveAuth(null)
  assert.equal(readAuth(), null)
  assert.equal(data.get('melltok_auto_next'), 'false')
})

test('expired accounts are removed and invalid JSON falls back to guest mode', t => {
  const data = mockStorage(t)
  saveAuth({ username: 'test', role: 'USER', token: 'fixture', expiresAt: 1 })
  assert.equal(readAuth(), null)
  assert.equal(data.has('melltok_auth'), false)
  data.set('melltok_auth', '{')
  assert.equal(readAuth(), null)
})
