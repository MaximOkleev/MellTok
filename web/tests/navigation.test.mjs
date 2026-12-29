import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { readRoute, videoPath, emptyFilters, searchPath, searchMoment, clock } = await loadSource('site/navigation.ts')
const route = path => readRoute(new URL(path, 'https://test.invalid'))

test('short captions preserve complete emoji at the cutoff', async () => {
  const { clip } = await loadSource('site/video.ts', source =>
    source.replace("import { apiUrl } from '../api/client'", 'const apiUrl = path => path'))
  assert.equal(clip('А🎬БВ', 3), 'А🎬…')
  assert.equal(clip('А🎬Б', 3), 'А🎬Б')
})

test('strict visual search survives navigation with other filters', () => {
  const filters = {...emptyFilters,q:'море',strict:true,sort:'latest'}
  assert.deepEqual(route(searchPath(filters)).filters,filters)
  assert.equal(route('/search?q=test&strict=false').filters.strict,undefined)
})

test('video and Shorts URLs contain only ID and an optional playback time', () => {
  assert.equal(videoPath(42, false, 12.9), '/watch/42?t=12')
  assert.deepEqual(route(videoPath(42, true)), {kind:'video', id:42, shorts:true, time:null})
  assert.equal(route('/watch/42?t=0').time, 0)
  assert.equal(route('/watch/42?t=-3').time, null)
  for(const path of ['/watch/0','/shorts/foo','/watch/9007199254740992','/watch/1/other']) {
    assert.equal(route(path).kind,'unknown')
  }
})

test('search moments use a real link, including the first second and fractions', () => {
  const video = {id:42, durationSec:7, progressSec:5, matchSource:'frame', matchTimeSec:7.5}
  const frame = searchMoment(video)
  assert.deepEqual(frame,{time:7.5,source:'В кадре',href:'/watch/42?t=7.5'})
  assert.equal(route(frame.href).time, frame.time)
  const speech = searchMoment({...video, matchSource:'speech', matchTimeSec:0}, true)
  assert.deepEqual(speech,{time:0,source:'В речи',href:'/shorts/42?t=0'})
  assert.deepEqual(route(speech.href), {kind:'video', id:42, shorts:true, time:0})
  const both = searchMoment({...video, matchSource:'both', matchTimeSec:3.45678})
  assert.equal(both.source,'В кадре и речи')
  assert.equal(route(both.href).time,3.457)
  assert.equal(searchMoment({...video, matchTimeSec:1.001}).time,1.001)
})

test('ordinary videos and malformed search data never override saved progress', () => {
  assert.equal(searchMoment({id:42, progressSec:8}),null)
  for(const matchTimeSec of [null,undefined,-1,NaN,Infinity,100000,'0']) {
    assert.equal(searchMoment({id:42, matchTimeSec, matchSource:'speech'}),null)
  }
  for(const matchSource of [undefined,null,'unknown']) {
    assert.equal(searchMoment({id:42, matchTimeSec:0, matchSource}),null)
  }
  for(const value of ['1.','0.0001','1e2','100000','-0.1']) {
    assert.equal(route('/watch/42?t='+value).time,null)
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
