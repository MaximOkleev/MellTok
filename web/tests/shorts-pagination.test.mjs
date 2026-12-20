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
    fileURLToPath(new URL('../src/api/shorts-pagination.ts', import.meta.url)),
    '--module', 'esnext', '--target', 'es2020', '--skipLibCheck', '--outDir', output], { cwd: output, stdio: 'pipe' })
  compiled = await readFile(join(output, 'shorts-pagination.js'), 'utf8')
} finally {
  await rm(output, { recursive: true, force: true })
}
const { nextFeedBatch: nextShortsBatch } = await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`)

test('skips already loaded pages and appends only unseen videos', async () => {
  const requested = []
  const batch = await nextShortsBatch(0, new Set([1, 2, 3]), async (page) => {
    requested.push(page)
    return { page, items: page === 0 ? [{ id: 1 }, { id: 2 }] : [{ id: 3 }, { id: 4 }], hasMore: true }
  }, new AbortController().signal)
  assert.deepEqual(requested, [0, 1])
  assert.deepEqual(batch, { items: [{ id: 4 }], nextPage: 2, hasMore: true })
})

test('stops at the end even when every item is already loaded', async () => {
  const batch = await nextShortsBatch(3, new Set([1]), async (page) => ({ page, items: [{ id: 1 }], hasMore: false }), new AbortController().signal)
  assert.deepEqual(batch, { items: [], nextPage: 4, hasMore: false })
})

test('discards a late response after the collection was cancelled', async () => {
  const controller = new AbortController()
  await assert.rejects(nextShortsBatch(0, new Set(), async (page) => {
    controller.abort()
    return { page, items: [{ id: 1 }], hasMore: true }
  }, controller.signal), { name: 'AbortError' })
})

test('propagates request failure so the caller can retry the same page', async () => {
  await assert.rejects(nextShortsBatch(2, new Set(), async () => { throw new Error('offline') }, new AbortController().signal), /offline/)
})

test('skips the whole guest opening selection with descending ID cursors', async () => {
  const requested = []
  const batch = await nextShortsBatch(0, new Set([10, 9]), async (page) => {
    requested.push(page)
    return page === 0
      ? { items: [{ id: 10 }, { id: 9 }], page, nextPage: 9, hasMore: true }
      : { items: [{ id: 8 }, { id: 8 }], page, nextPage: 8, hasMore: true }
  }, new AbortController().signal)
  assert.deepEqual(requested, [0, 9])
  assert.deepEqual(batch, { items: [{ id: 8 }], nextPage: 8, hasMore: true })
})

test('does not request the same cursor in a loop', async () => {
  await assert.rejects(nextShortsBatch(4, new Set(), async (page) =>
    ({ page, nextPage: page, items: [], hasMore: true }), new AbortController().signal))
})
