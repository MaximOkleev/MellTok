import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { attachRecovery, retryMedia } = await loadSource('playback/recovery.ts')
const emit = (target, type) => target.dispatchEvent(new Event(type))

function media(t) {
  const pending = new Map()
  let serial = 0
  const env = {
    window: Object.assign(new EventTarget(), {
      setTimeout(run, delay) { pending.set(++serial, {run, delay}); return serial },
      clearTimeout(id) { pending.delete(id) }
    }),
    document: Object.assign(new EventTarget(), {hidden: false}),
    navigator: {onLine: true}
  }
  for (const [name, value] of Object.entries(env)) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, name)
    Object.defineProperty(globalThis, name, {value, configurable:true})
    t.after(() => previous ? Object.defineProperty(globalThis, name, previous) : delete globalThis[name])
  }
  const node = Object.assign(new EventTarget(), {
    paused: true, ended: false, readyState: 4, duration: 30, currentTime: 9.25, loads: 0,
    blocked: false, failed: false, error: null,
    async play() { this.paused = false; emit(this, 'play') },
    pause() { this.paused = true; emit(this, 'pause') },
    load() {
      this.loads++
      this.readyState = 0
      this.paused = true
      this.error = null
      this.currentTime = 0
      emit(this, 'timeupdate')
    },
    fail(code=2) {
      this.error = {code}
      this.pause()
      emit(this, 'error')
    },
    ready() {
      this.readyState = 4
      const restored = controller.restore()
      emit(this, 'canplay')
      return restored
    },
    online(value) { navigator.onLine = value; emit(window, value ? 'online' : 'offline') },
    hide(value) { document.hidden = value; emit(document, 'visibilitychange') },
    tick(delay) {
      assert.equal(pending.size, 1, 'one timer per active video')
      const [id, timer] = pending.entries().next().value
      assert.equal(timer.delay, delay)
      pending.delete(id)
      timer.run()
    },
    pending,
    dispose() { controller.dispose() }
  })
  const controller = attachRecovery(node, () => node.blocked, failed => { node.failed = failed })
  return node
}

test('a range failure waits for connectivity and restores the last seek exactly once', async t => {
  const video = media(t)
  await video.play()
  video.online(false)
  video.currentTime = 11.125
  emit(video, 'seeking')
  video.readyState = 0
  video.currentTime = 0
  video.fail()
  assert.equal(video.pending.size, 0)
  video.online(true)
  video.online(true)
  video.tick(500)
  assert.equal(video.loads, 1)
  assert.equal(video.ready(), true)
  assert.equal(video.currentTime, 11.125)
  assert.equal(video.paused, false)
  assert.equal(video.ready(), false)
  assert.equal(video.pending.size, 0)
})

test('repeated metadata and network failures cannot restart the retry budget', async t => {
  const video = media(t)
  await video.play()
  for (const delay of [500, 1500, 3000]) {
    video.fail(4)
    video.fail(4)
    video.tick(delay)
    video.ready()
  }
  video.fail()
  video.online(true)
  assert.equal(video.loads, 3)
  assert.equal(video.failed, true)
  assert.equal(video.pending.size, 0)
  retryMedia(video)
  assert.equal(video.loads, 4)
  assert.equal(video.failed, false)
  video.ready()
  assert.equal(video.currentTime, 9.25)
})

test('no autoplay on network recovery after manual pause or while a dialog is open', async t => {
  const video = media(t)
  await video.play()
  video.pause()
  video.fail()
  video.tick(500)
  video.ready()
  assert.ok(video.paused)
  await video.play()
  video.blocked = true
  video.fail()
  video.tick(1500)
  video.ready()
  assert.ok(video.paused)
})

test('only the foreground video that was playing resumes on visibility change', async t => {
  const video = media(t)
  await video.play()
  video.hide(true)
  assert.ok(video.paused)
  video.hide(false)
  assert.ok(!video.paused)
  video.pause()
  video.hide(true)
  video.hide(false)
  assert.ok(video.paused)
  await video.play()
  video.fail()
  video.hide(true)
  video.online(true)
  assert.equal(video.pending.size, 0)
  video.hide(false)
  video.tick(500)
  video.ready()
  assert.ok(!video.paused)
})

test('healthy buffering, seeks and short waits do not reload the source', async t => {
  const video = media(t)
  await video.play()
  emit(video, 'stalled')
  assert.equal(video.pending.size, 0)
  video.readyState = 2
  emit(video, 'waiting')
  video.ready()
  assert.equal(video.pending.size, 0)
  video.readyState = 2
  emit(video, 'waiting')
  video.tick(8000)
  video.tick(500)
  video.duration = 8
  video.ready()
  assert.equal(video.currentTime, 7.9)
  assert.equal(video.loads, 1)
})

test('codec errors require user action, unmount cancels timers and detaches listeners', async t => {
  const video = media(t)
  await video.play()
  video.fail(3)
  assert.equal(video.failed, true)
  assert.equal(video.pending.size, 0)
  retryMedia(video)
  video.fail()
  video.dispose()
  video.online(true)
  video.hide(false)
  video.fail()
  retryMedia(video)
  assert.equal(video.pending.size, 0)
  assert.equal(video.loads, 1)
})

test('a pause before the retry receives metadata also governs later attempts', async t => {
  const video = media(t)
  await video.play()
  video.fail()
  video.tick(500)
  video.pause()
  video.fail()
  video.tick(1500)
  video.ready()
  assert.ok(video.paused)
  assert.equal(video.currentTime, 9.25)
})

test('a failed initial request leaves the original deep link or progress seek to onReady', t => {
  const video = media(t)
  video.currentTime = 0
  video.readyState = 0
  video.fail(4)
  video.tick(500)
  assert.equal(video.ready(), false)
})
