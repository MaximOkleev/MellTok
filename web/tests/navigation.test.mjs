import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/site/navigation.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020 }
})
const { readRoute, videoPath, emptyFilters, searchPath, clock } =
  await import('data:text/javascript;base64,' + Buffer.from(outputText).toString('base64'))
const route = path => readRoute(new URL(path, 'https://test.invalid'))

test('video and Shorts URLs contain only ID and an optional playback time', () => {
  assert.equal(videoPath(42, false, 12.9), '/watch/42?t=12')
  assert.deepEqual(route(videoPath(42, true)), {kind:'video', id:42, shorts:true, time:null})
  assert.equal(route('/watch/42?t=0').time, 0)
  assert.equal(route('/watch/42?t=-3').time, null)
  for(const path of ['/watch/0','/shorts/foo','/watch/9007199254740992','/watch/1/other']) {
    assert.equal(route(path).kind,'unknown')
  }
})

test('filters round trip including Russian, spaces and reserved characters', () => {
  const filters = {q:'Кот & пёс', tag:'a+b', category:'Животные', sort:'oldest'}
  assert.deepEqual(route(searchPath(filters)), {kind:'search',filters})
  assert.equal(searchPath(emptyFilters),'/')
  assert.equal(route('/search?sort=bad').filters.sort, 'relevance')
})

test('recognizes library, settings and administration routes', () => {
  assert.deepEqual(route('/history/'), {kind:'section',section:'history'})
  assert.equal(route('/settings').kind, 'settings')
  assert.deepEqual(route('/admin/users'), {kind:'admin',tab:'users'})
  assert.deepEqual(route('/admin'), {kind:'admin',tab:'filters'})
  assert.equal(route('/administrator').kind, 'unknown')
})

test('timeline handles long videos, unset time and fractions', () => {
  assert.equal(clock(3671.42),'1:01:11')
  assert.equal(clock(NaN),'0:00')
  assert.equal(clock(65.9),'1:05')
})
