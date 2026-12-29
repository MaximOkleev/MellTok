import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { progressQueueKey, readProgressQueue, enqueueProgress, acknowledgeProgress, shouldRemoveProgress } = await loadSource('api/progress-queue.ts')

test('keepalive keeps progress on temporary failure or session expiry', () => {
  for (const status of [0, 401, 408, 429, 500, 503]) assert.equal(shouldRemoveProgress(status), false)
  for (const status of [200, 204, 400, 403, 404, 409]) assert.equal(shouldRemoveProgress(status), true)
})

test('blocked storage getter leaves playback usable without promising persistence', async t => {
  const { playerStorage, readAutoNext, saveAutoNext } = await loadSource('api/browser-storage.ts')
  const { readPlayerSettings, defaultPlayerSettings } = await loadSource('api/player-settings.ts')
  const previous = globalThis.window
  t.after(() => { globalThis.window = previous })
  globalThis.window = { get localStorage() { throw new DOMException('unavailable', 'SecurityError') } }
  assert.equal(readAutoNext(), true)
  assert.doesNotThrow(() => saveAutoNext(false))
  assert.deepEqual(readPlayerSettings(playerStorage), defaultPlayerSettings)
  assert.equal(enqueueProgress(playerStorage, sessionKey(1), item()), false)
})
const sessionKey = (id, generation = 1) => `${id}:${generation}`
const item = (videoId = 1, updatedAt = 1) => ({ videoId, updatedAt, positionSec: 10, durationSec: 60, watchedSec: 5, revision: `${videoId}:${updatedAt}` })
function storage() {
  const data = new Map()
  return { getItem: (key) => data.get(key) ?? null, setItem: (key, value) => data.set(key, value) }
}

test('progress is isolated between accounts and unavailable to guests', () => {
  const s = storage()
  enqueueProgress(s, sessionKey(1), item())
  assert.equal(readProgressQueue(s, sessionKey(1)).length, 1)
  assert.deepEqual(readProgressQueue(s, sessionKey(2)), [])
  assert.deepEqual(readProgressQueue(s), [])
})
test('renewing a session preserves the same account queue', () => {
  const s = storage()
  enqueueProgress(s, sessionKey(1, 100), item())
  assert.deepEqual(readProgressQueue(s, sessionKey(1, 200)), [item()])
})
test('acknowledging an old request preserves newer positions and other videos', () => {
  const s = storage(), t = sessionKey(1)
  enqueueProgress(s, t, item(1, 1))
  enqueueProgress(s, t, item(1, 2))
  enqueueProgress(s, t, item(2, 3))
  acknowledgeProgress(s, t, item(1, 1))
  assert.deepEqual(readProgressQueue(s, t), [item(1, 2), item(2, 3)])
  acknowledgeProgress(s, t, item(1, 2))
  assert.deepEqual(readProgressQueue(s, t), [item(2, 3)])
})
test('late failures cannot overwrite newer positions, including seeking backwards', () => {
  const s = storage(), t = sessionKey(1)
  const newer = { ...item(1, 20), positionSec: 2 }
  enqueueProgress(s, t, newer)
  enqueueProgress(s, t, item(1, 10))
  assert.deepEqual(readProgressQueue(s, t), [newer])
})
test('malformed and legacy unowned data are not replayed', () => {
  const s = storage(), t = sessionKey(1)
  s.setItem('tgfeed_progress_queue', JSON.stringify([item()]))
  assert.deepEqual(readProgressQueue(s, t), [])
  for (const value of ['null', '{}', 'broken', '[null,{},1]']) {
    s.setItem(progressQueueKey(t), value)
    assert.deepEqual(readProgressQueue(s, t), [])
  }
  assert.equal(progressQueueKey('broken'), null)
})
test('owned queue entries from before watched-time tracking remain replayable', () => {
  const s = storage(), t = sessionKey(1)
  const legacy = { ...item() }
  delete legacy.watchedSec
  s.setItem(progressQueueKey(t), JSON.stringify([legacy]))
  assert.deepEqual(readProgressQueue(s, t), [legacy])
})
test('queue is bounded and stores the latest item per video', () => {
  const s = storage(), t = sessionKey(1)
  for (let id = 1; id <= 205; id++) enqueueProgress(s, t, item(id, id))
  assert.equal(readProgressQueue(s, t).length, 200)
  assert.equal(readProgressQueue(s, t)[0].videoId, 6)
  enqueueProgress(s, t, item(205, 300))
  assert.equal(readProgressQueue(s, t).length, 200)
  assert.equal(readProgressQueue(s, t).at(-1).updatedAt, 300)
})

test('queue operations report storage quota failures without throwing', () => {
  const broken = { getItem: () => null, setItem: () => { throw new DOMException('Full', 'QuotaExceededError') } }
  assert.equal(enqueueProgress(broken, sessionKey(1), item()), false)
  assert.equal(acknowledgeProgress(broken, sessionKey(1), item()), false)
})
