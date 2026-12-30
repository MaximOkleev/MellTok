import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'
const { mergeProgress } = await loadSource('playback/mergeProgress.ts')

test('delayed playback preserves current reactions, position and maxima', () => {
  const current = {id: 1, likedByMe:true, favoriteByMe:true, likes:4, views: 10,
    historyGeneration: 1, progressEventAtMs: 200, progressSec: 20, watchedSec: 15, maxProgressSec: 20}
  const stale = {...current, likedByMe: false, favoriteByMe: false, likes: 3, views: 9,
    progressEventAtMs: 100, progressSec: 80, watchedSec: 60, maxProgressSec: 80}
  const merged = mergeProgress(current, stale)
  assert.equal(merged.likedByMe, true)
  assert.equal(merged.favoriteByMe, true)
  assert.equal(merged.likes, 4)
  assert.equal(merged.views, 10)
  assert.equal(merged.progressSec, 20)
  assert.equal(merged.maxProgressSec, 80)
  assert.equal(merged.watchedSec, 60)
  assert.equal(mergeProgress(current, {...stale,historyGeneration:0}), current)
})
