import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { nextFeedBatch: nextShortsBatch } = await loadSource('api/shorts-pagination.ts')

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

test('stops when two empty pages refer back to one another', async () => {
  const visited = []
  await assert.rejects(nextShortsBatch('a', new Set(), async page => {
    visited.push(page)
    if (visited.length > 2) throw Error('duplicate request')
    return { page, items: [], nextPage: page === 'a' ? 'b' : 'a', hasMore: true }
  }, new AbortController().signal), /не продвинул/)
  assert.deepEqual(visited, ['a', 'b'])
})

test('library cursors skip repeats without numeric conversion', async () => {
  const batch = await nextShortsBatch('at|42', new Set([42]), async page =>
    page === 'at|42'
      ? { items: [{ id: 42 }], page, nextPage: 'at|21', hasMore: true }
      : { items: [{ id: 20 }], page, hasMore: false }, new AbortController().signal)
  assert.deepEqual(batch.items, [{ id: 20 }])
  assert.equal(batch.hasMore, false)
  await assert.rejects(nextShortsBatch('at|42', new Set(), async page =>
    ({ items: [], page, hasMore: true }), new AbortController().signal))
})
