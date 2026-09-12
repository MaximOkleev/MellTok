import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/api/playback-tracker.ts', import.meta.url), 'utf8')
const compiled = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020 }
}).outputText
const { advancePlayback, minimumWatchSeconds, playbackSample } = await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`)

test('view thresholds cover short medium and long clips', () => {
  assert.deepEqual([2, 10, 45, 120].map(minimumWatchSeconds), [2, 3, 5, 8])
})

test('normal playback accumulates media time at the selected rate', () => {
  const result = advancePlayback(playbackSample(4, 1_000), 6, 2_100, 2)
  assert.equal(result.watchedDeltaSec, 2)
})

test('seeking forward or backward never adds watched time', () => {
  assert.equal(advancePlayback(playbackSample(4, 1_000), 40, 1_100, 1).watchedDeltaSec, 0)
  assert.equal(advancePlayback(playbackSample(40, 1_000), 4, 1_100, 1).watchedDeltaSec, 0)
})

test('buffering and paused wall time do not invent playback time', () => {
  assert.equal(advancePlayback(playbackSample(4, 1_000), 4, 20_000, 1).watchedDeltaSec, 0)
  assert.equal(advancePlayback(undefined, 4, 20_000, 1).watchedDeltaSec, 0)
})
