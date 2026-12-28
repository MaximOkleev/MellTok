import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { createQueue } = await loadSource('api/event-queue.ts')

test('offline replay after reload keeps latest collection, retries same event and isolates users', async () => {
  const storage = new Map()
  globalThis.localStorage = { getItem: key => storage.get(key), setItem: (key,v) => storage.set(key,v) }
  Object.defineProperty(globalThis, 'navigator', { value: { onLine: false }, configurable: true })
  const calls = []
  const send = async (session,item) => {
    calls.push([session,item.eventId])
    if (calls.length === 1) throw { status: 503 }
  }
  const queue = createQueue(send)
  await queue.enqueue('1:1',{ videoId: 1, surface: 'recommended', eventId: 'a' })
  for (const id of [1,2]) await queue.enqueue('1:1',{ videoId: id, collectionId: 3, eventId: String(id) })
  assert.equal(calls.length, 0)
  navigator.onLine = true
  const next = createQueue(send)
  await next.flush('2:1')
  await next.flush('1:2')
  await next.flush('1:2')
  await next.flush('1:2')
  assert.deepEqual(calls, [['1:2','a'],['1:2','a'],['1:2','2']])
})

test('a late acknowledgement cannot discard a newer collection position', async () => {
  const storage = new Map()
  globalThis.localStorage = { getItem: key => storage.get(key), setItem: (key,v) => storage.set(key,v) }
  Object.defineProperty(globalThis, 'navigator', { value: { onLine: true }, configurable: true })
  const calls = []
  let release
  const gate = new Promise(resolve => { release = resolve })
  const queue = createQueue(async (_, item) => {
    calls.push(item.videoId)
    if (item.videoId === 1) await gate
  })
  const save = id => queue.enqueue('7:1', { videoId: id, collectionId: 3, eventId: String(id) })
  const first = save(1)
  await Promise.resolve()
  const next = save(2)
  assert.equal(JSON.parse(storage.get('melltok_events:7'))[0].videoId, 2)
  release()
  await Promise.all([first, next])
  assert.deepEqual(calls, [1, 2])
  assert.deepEqual(JSON.parse(storage.get('melltok_events:7')), [])
})

test('blocked storage keeps transient failures in memory and skips deleted videos', async () => {
  globalThis.localStorage = { getItem() { throw Error() }, setItem() { throw Error() } }
  Object.defineProperty(globalThis, 'navigator', { value: { onLine: true }, configurable: true })
  const calls = []
  const queue = createQueue(async (_, item) => {
    calls.push(item.videoId)
    if (item.videoId === 1) throw { status: calls.length === 1 ? 503 : 404 }
  })
  await queue.enqueue('7:1', { videoId: 1, surface: 'feed', eventId: 'old' })
  await queue.enqueue('7:1', { videoId: 2, surface: 'feed', eventId: 'new' })
  await queue.flush('7:1')
  assert.deepEqual(calls, [1, 1, 2])
})
