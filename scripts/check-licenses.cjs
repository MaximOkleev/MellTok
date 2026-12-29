// Verify the served licenses page on a local MellTok demo, never a production site.
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs/promises')
const crypto = require('node:crypto')
const path = require('node:path')
const base = process.env.MELLTOK_LICENSES_URL || 'http://127.0.0.1:5174'
if (!['127.0.0.1', 'localhost', 'melltok-demo.localhost'].includes(new URL(base).hostname)) {
  throw new Error('Use a local demonstration instance')
}
const sha256 = value => crypto.createHash('sha256').update(value).digest('hex')
;(async () => {
  const { licenseEntries, notices } = await import('../web/scripts/notices.mjs')
  const { author, entries } = licenseEntries()
  const exact = Buffer.from(notices(), 'utf8')
  const browser = await chromium.launch({ channel: 'chrome', headless: true })
  try {
    await fs.mkdir('build', { recursive: true })
    for (const [width, height] of [[1440, 1100], [390, 844]]) {
      const context = await browser.newContext({ viewport: { width, height }, isMobile: width < 600,
        hasTouch: width < 600, colorScheme: 'dark', serviceWorkers: 'block', acceptDownloads: true })
      const page = await context.newPage()
      try {
        await page.goto(base)
        const link = page.locator('a[aria-label="Лицензии"]')
        await link.waitFor({ state: 'attached' })
        assert.equal(await link.getAttribute('href'), '/licenses/notices.html')
        const response = await page.goto(base + '/licenses/notices.html')
        assert.equal(response.status(), 200)
        assert.match(response.headers()['content-type'], /text\/html/)
        assert.equal(await page.locator('.rights').textContent(), author.replace(/\r\n/g, '\n'))
        assert.equal(await page.locator('details.license-card').count(), entries.length)
        for (const [index, entry] of entries.entries()) {
          assert.equal(await page.locator('details.license-card pre').nth(index).textContent(),
            entry.text.replace(/\r\n/g, '\n'))
        }
        assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true)
        const download = page.getByRole('link', {name:'Скачать TXT'})
        const [file] = await Promise.all([page.waitForEvent('download'), download.click()])
        assert.equal(sha256(await fs.readFile(await file.path())), sha256(exact))
        await page.screenshot({path: path.join('build','licenses-' + width + '.png'), fullPage:true})
        const last = page.locator('details.license-card').last()
        await last.locator('summary').click()
        assert.equal(await last.getAttribute('open'), '')
        assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true)
        console.log('PASS', width, 'HTML, all notices, accordion, original TXT download, responsive layout')
      } finally { await context.close() }
    }
  } finally { await browser.close() }
})().catch(error => { console.error(error); process.exitCode = 1 })
