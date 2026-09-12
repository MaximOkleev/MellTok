import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

function moduleUrl(source) {
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020 }
  })
  return `data:text/javascript;base64,${Buffer.from(outputText).toString('base64')}`
}
const errorsUrl = moduleUrl(await readFile(new URL('../src/api/errors.ts', import.meta.url), 'utf8'))
const source = await readFile(new URL('../src/generated/api-client.ts', import.meta.url), 'utf8')
const { ApiClient } = await import(moduleUrl(source.replace("'../api/errors'", JSON.stringify(errorsUrl))))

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
