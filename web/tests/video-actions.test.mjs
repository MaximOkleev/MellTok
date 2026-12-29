import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

// Exercise the real async action handlers with controlled responses.
const { useVideoActions } = await loadSource('feed/useVideoActions.ts', source => source
  .replace(/^[\s\S]*?type Options =/, `
    const useRef = current => ({current})
    const useState = initial => [initial, () => {}]
    const getUserErrorMessage = () => 'failed'
    const toggleVideoLike = () => globalThis.actions.like()
    const toggleVideoFavorite = () => globalThis.actions.favorite()
    type Options =`))

function setup(t, favoriteByMe = false) {
  const video = {id: 1, likes: 0, likedByMe: false, favoriteByMe}
  const state = { videos: [video], session: {current: '1:1'}, errors: [] }
  globalThis.actions = state
  t.after(() => { delete globalThis.actions })
  state.handlers = useVideoActions({
    selectedVideo: video, auth: {sessionKey: '1:1'}, sessionKeyRef: state.session,
    collectionVersion: {current: 1}, setVideos: update => { state.videos = update(state.videos) },
    setError: e => { if (e) state.errors.push(e) }, setMessage() {}, loadStats: async () => {},
    showUndo: (_, undo) => { state.undo = undo }
  })
  return state
}

test('a late like response or rollback preserves a completed favorite change', async t => {
  for (const failed of [false, true]) {
    const s = setup(t)
    let finish
    s.like = () => new Promise((resolve, reject) => {
      finish = () => failed ? reject(Error()) : resolve({ likes: 1, likedByMe: true, favoriteByMe: false })
    })
    s.favorite = async () => ({ favoriteByMe: true, likes: 0 })
    const pending = s.handlers.likeSelected()
    await s.handlers.favoriteSelected()
    assert.equal(s.videos[0].likes, 1)
    finish()
    await pending
    assert.equal(s.videos[0].favoriteByMe, true)
    assert.equal(s.videos[0].likes, failed ? 0 : 1)
  }
})

test('a previous account’s undo action is ignored after switching accounts', async t => {
  const s = setup(t, true)
  let calls = 0
  s.favorite = async () => { calls++; return { favoriteByMe: false } }
  await s.handlers.favoriteSelected()
  s.session.current = '2:1'
  await s.undo()
  assert.equal(calls, 1)
  assert.deepEqual(s.errors, [])
})
