import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { notices, noticesPage, licenseEntries, escapeHtml } from '../scripts/notices.mjs'

test('site notices preserve author, font, icon and vendored attributions', () => {
  const text = notices()
  for (const fragment of [
    'Все права сохранены', 'The Manrope Project Authors', 'SIL OPEN FONT LICENSE Version 1.1',
    'Lucide Contributors', '2013-present Cole Bemis', 'Meta Platforms', 'millkivey',
    'Copyright 2025 Kyant', 'END OF TERMS AND CONDITIONS', 'qrcode-generator 2.0.4',
    'Copyright (c) 2009 Kazuhiko Arase'
  ]) assert.ok(text.includes(fragment), fragment)
})

test('formatted notices contain every original text and offer the plain text download', () => {
  const html = noticesPage()
  const { author, entries } = licenseEntries()
  assert.ok(html.includes('lang="ru"'))
  assert.ok(html.includes('/licenses/notices.txt" download='))
  assert.ok(html.includes(escapeHtml(author)))
  assert.equal((html.match(/<details class="license-card"/g) || []).length, entries.length)
  for (const entry of entries) {
    assert.ok(html.includes(escapeHtml(entry.text)), entry.heading)
    assert.ok(notices().includes(entry.heading + '\n' + entry.text), entry.heading)
  }
  assert.equal(escapeHtml('<script>&"\''), '&lt;script&gt;&amp;&quot;&#39;')
})

test('review font credits when replacing the Manrope files', () => {
  const pkg = JSON.parse(readFileSync(new URL('../node_modules/@fontsource-variable/manrope/package.json',
    import.meta.url), 'utf8'))
  assert.equal(pkg.version, '5.2.5', 'Check the copyright field in all WOFF2 subsets before updating notices')
})
