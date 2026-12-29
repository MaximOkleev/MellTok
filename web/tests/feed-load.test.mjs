import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { updateFeedLoad } = await loadSource('feed/loadState.ts')
const idle = { loading: false, error: '' }

test('a failed feed keeps its retry message after request cleanup until a new load', () => {
  const pending = updateFeedLoad(idle, { type: 'start' })
  const failure = updateFeedLoad(pending, { type: 'failure', message: 'Сервер недоступен' })
  const settled = updateFeedLoad(failure, { type: 'finish' })
  assert.deepEqual(settled, { loading: false, error: 'Сервер недоступен' })

  const retry = updateFeedLoad(settled, { type: 'start' })
  assert.deepEqual(retry, { loading: true, error: '' })
  assert.deepEqual(updateFeedLoad(retry, { type: 'finish' }), idle)
  assert.deepEqual(updateFeedLoad(settled, { type: 'reset' }), idle)
})
