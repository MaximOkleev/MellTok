import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile, mkdtemp, rm } from 'node:fs/promises'
import { execFileSync } from 'node:child_process'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const output = await mkdtemp(join(tmpdir(), 'melltok-queue-test-'))
let compiled
try {
  execFileSync(process.execPath, [fileURLToPath(new URL('../node_modules/typescript/bin/tsc', import.meta.url)),
    fileURLToPath(new URL('../src/api/progress-queue.ts', import.meta.url)),
    '--module', 'esnext', '--target', 'es2020', '--skipLibCheck', '--outDir', output], { cwd: output, stdio: 'pipe' })
  compiled = await readFile(join(output, 'progress-queue.js'), 'utf8')
} finally {
  await rm(output, { recursive: true, force: true })
}
const { progressQueueKey, readProgressQueue, enqueueProgress, acknowledgeProgress } =
  await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`)
const token = (id, exp = 100) => `header.${Buffer.from(JSON.stringify({ userId: id, exp })).toString('base64url')}.signature`
const item = (videoId = 1, updatedAt = 1) => ({ videoId, updatedAt, positionSec: 10, durationSec: 60, watchedSec: 5, revision: `${videoId}:${updatedAt}` })
function storage() {
  const data = new Map()
  return { getItem: (key) => data.get(key) ?? null, setItem: (key, value) => data.set(key, value) }
}

test('progress is isolated between accounts and unavailable to guests', () => {
  const s = storage()
  enqueueProgress(s, token(1), item())
  assert.equal(readProgressQueue(s, token(1)).length, 1)
  assert.deepEqual(readProgressQueue(s, token(2)), [])
  assert.deepEqual(readProgressQueue(s), [])
})
test('renewing a token preserves the same account queue', () => {
  const s = storage()
  enqueueProgress(s, token(1, 100), item())
  assert.deepEqual(readProgressQueue(s, token(1, 200)), [item()])
})
test('acknowledging an old request preserves newer positions and other videos', () => {
  const s = storage(), t = token(1)
  enqueueProgress(s, t, item(1, 1))
  enqueueProgress(s, t, item(1, 2))
  enqueueProgress(s, t, item(2, 3))
  acknowledgeProgress(s, t, item(1, 1))
  assert.deepEqual(readProgressQueue(s, t), [item(1, 2), item(2, 3)])
  acknowledgeProgress(s, t, item(1, 2))
  assert.deepEqual(readProgressQueue(s, t), [item(2, 3)])
})
test('late failures cannot overwrite newer positions, including seeking backwards', () => {
  const s = storage(), t = token(1)
  const newer = { ...item(1, 20), positionSec: 2 }
  enqueueProgress(s, t, newer)
  enqueueProgress(s, t, item(1, 10))
  assert.deepEqual(readProgressQueue(s, t), [newer])
})
test('malformed and legacy unowned data are not replayed', () => {
  const s = storage(), t = token(1)
  s.setItem('tgfeed_progress_queue', JSON.stringify([item()]))
  assert.deepEqual(readProgressQueue(s, t), [])
  for (const value of ['null', '{}', 'broken', '[null,{},1]']) {
    s.setItem(progressQueueKey(t), value)
    assert.deepEqual(readProgressQueue(s, t), [])
  }
  assert.equal(progressQueueKey('broken'), null)
})
test('owned queue entries from before watched-time tracking remain replayable', () => {
  const s = storage(), t = token(1)
  const legacy = { ...item() }
  delete legacy.watchedSec
  s.setItem(progressQueueKey(t), JSON.stringify([legacy]))
  assert.deepEqual(readProgressQueue(s, t), [legacy])
})
test('queue is bounded and stores the latest item per video', () => {
  const s = storage(), t = token(1)
  for (let id = 1; id <= 205; id++) enqueueProgress(s, t, item(id, id))
  assert.equal(readProgressQueue(s, t).length, 200)
  assert.equal(readProgressQueue(s, t)[0].videoId, 6)
  enqueueProgress(s, t, item(205, 300))
  assert.equal(readProgressQueue(s, t).length, 200)
  assert.equal(readProgressQueue(s, t).at(-1).updatedAt, 300)
})

test('queue operations report storage quota failures without throwing', () => {
  const broken = { getItem: () => null, setItem: () => { throw new DOMException('Full', 'QuotaExceededError') } }
  assert.equal(enqueueProgress(broken, token(1), item()), false)
  assert.equal(acknowledgeProgress(broken, token(1), item()), false)
})
