import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { notices } from '../scripts/notices.mjs'

test('site notices preserve author, font, icon and vendored attributions', () => {
  const text = notices()
  for (const fragment of [
    'Все права сохранены', 'The Manrope Project Authors', 'SIL OPEN FONT LICENSE Version 1.1',
    'Lucide Contributors', '2013-present Cole Bemis', 'Meta Platforms', 'millkivey',
    'Copyright 2025 Kyant', 'END OF TERMS AND CONDITIONS'
  ]) assert.ok(text.includes(fragment), fragment)
})

test('review font credits when replacing the Manrope files', () => {
  const pkg = JSON.parse(readFileSync(new URL('../node_modules/@fontsource-variable/manrope/package.json',
    import.meta.url), 'utf8'))
  assert.equal(pkg.version, '5.2.5', 'Check the copyright field in all WOFF2 subsets before updating notices')
})
