import test from 'node:test'
import assert from 'node:assert/strict'
import {loadSource} from './load-source.mjs'

const {searchMetadataOnly,stableSearchPage} = await loadSource('feed/searchCoverage.ts')
test('metadata fallback stays in metadata mode for subsequent pages', () => {
  assert.equal(searchMetadataOnly('METADATA'),true)
  assert.equal(searchMetadataOnly('UNAVAILABLE'),true)
  assert.equal(searchMetadataOnly('EXTENDED'),false)
  const page={items:[],searchCoverage:'METADATA'}
  assert.equal(stableSearchPage('UNAVAILABLE',page),page)
  assert.throws(()=>stableSearchPage('UNAVAILABLE',{items:[],searchCoverage:'EXTENDED'}), /Режим поиска изменился/)
})
test('do not mix partial, extended or unavailable search pages', () => {
  for (const coverage of ['PARTIAL','EXTENDED']) {
    assert.equal(stableSearchPage(coverage,{searchCoverage:coverage}).searchCoverage,coverage)
    assert.throws(()=>stableSearchPage(coverage,{searchCoverage:'UNAVAILABLE'}), /Обновите результаты/)
    assert.throws(()=>stableSearchPage(coverage,{searchCoverage:coverage==='PARTIAL'?'EXTENDED':'PARTIAL'}))
  }
})
