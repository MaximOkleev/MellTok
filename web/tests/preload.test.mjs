import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { preloadMode, hasHeadroom, releaseVideo, rememberRecent } = await loadSource('playback/preload.ts')

test('preload respects network hints and avoids full downloads for long or unknown durations', () => {
  assert.equal(preloadMode(undefined, 30), 'auto')
  for (const connection of [{ saveData: true }, { effectiveType: 'slow-2g' }, { effectiveType: '2g' }]) {
    assert.equal(preloadMode(connection, 30), 'none')
  }
  assert.equal(preloadMode({ effectiveType: '3g' }, 30), 'metadata')
  assert.equal(preloadMode({ downlink: 1.5 }, 30), 'metadata')
  assert.equal(preloadMode({}, 91), 'metadata')
  assert.equal(preloadMode({}, null), 'metadata')
})

test('only contiguous playback time at the chosen speed counts towards headroom', () => {
  const ranges = [[0, 5], [10, 20]]
  const buffered = { length: 2, start: i => ranges[i][0], end: i => ranges[i][1] }
  const ready = (currentTime, playbackRate = 1) => hasHeadroom({ currentTime, playbackRate, buffered, duration: 20 })
  assert.ok(ready(2))
  assert.ok(!ready(2, 2))
  assert.ok(!ready(3))
  assert.ok(!ready(7))
  assert.ok(ready(19, 2))
})

test('discarded slots stop and reset without requesting a blank URL', () => {
  const calls = []
  releaseVideo({ pause: () => calls.push('pause'), removeAttribute: key => calls.push(key), load: () => calls.push('load') })
  assert.deepEqual(calls, ['pause', 'src', 'load'])
})

test('transient progress maps stay bounded and retain recently updated entries', () => {
  const map = new Map()
  for (let i = 0; i < 128; i++) rememberRecent(map, i, i)
  rememberRecent(map, 0, 23)
  rememberRecent(map, 128, 128)
  assert.equal(map.size, 128)
  assert.equal(map.get(0), 23)
  assert.ok(!map.has(1))
})
