import test from 'node:test'
import assert from 'node:assert/strict'
import { tsType } from '../scripts/generate-api-client.mjs'

test('OpenAPI 3.1 nullable types and 3.0 schemas retain concrete client types', () => {
  assert.equal(tsType({ type: ['string', 'null'] }), 'string | null')
  assert.equal(tsType({ type: ['integer', 'null'] }), 'number | null')
  assert.equal(tsType({ type: ['array', 'null'], items: { type: 'string' } }), 'Array<string> | null')
  assert.equal(tsType({ type: ['string', 'null'], enum: ['READY', null] }), '"READY" | null')
  assert.equal(tsType({ type: 'string', nullable: true }), 'string | null')
  assert.equal(tsType({ type: 'null' }), 'null')
})
