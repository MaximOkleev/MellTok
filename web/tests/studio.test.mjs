import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { formatBytes, formatStatDuration, topVideoMeta } = await loadSource('studio/format.ts')

test('statistics distinguish missing data from zero', () => {
  assert.equal(formatBytes(undefined), '—')
  assert.equal(formatBytes(0), '0 Б')
  assert.equal(formatBytes(1536), '1.5 КБ')
  assert.equal(formatStatDuration(null), '—')
  assert.equal(formatStatDuration(0), '0:00')
  assert.equal(formatStatDuration(59.9), '1:00')
})

test('ranking rows show the metric for the selected list first', () => {
  const video = { views: 15, likes: 8, reports: 5, qualityScore: 4.25, rating: 7 }
  assert.equal(topVideoMeta(video, 'views'), '15 просмотров · 8 лайков')
  assert.equal(topVideoMeta(video, 'likes'), '8 лайков · 15 просмотров')
  assert.equal(topVideoMeta(video, 'favorites'), '0 в избранном · рейтинг 7')
  assert.equal(topVideoMeta(video, 'reports'), '5 жалоб · рейтинг 7')
  assert.equal(topVideoMeta(video, 'rating'), 'рейтинг 7 · качество 4.3')
  assert.equal(topVideoMeta(video, 'quality'), 'качество 4.3 · 15 просмотров')
})
