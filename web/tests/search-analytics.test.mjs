import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { searchVideos } = await loadSource('api/search-api.ts', source => source.replace("import { apiClient, type ApiRequestOptions } from './client'", 'const apiClient = {request: async (method, url) => ({method, url})}'))

test('search analytics distinguishes initial search, replay and continuation', async () => {
  const query = async params => new URL((await searchVideos(params)).url, 'https://test.invalid').searchParams
  const first = await query({q:'спорт'})
  const id = first.get('searchId')
  assert.match(id, /^[0-9a-f-]{36}$/)
  assert.equal((await query({q:'спорт',searchId:id})).get('searchId'),id)
  assert.notEqual((await query({q:'спорт'})).get('searchId'),id)
  assert.equal((await query({q:'спорт',page:7,searchId:id})).has('searchId'),false)
})
