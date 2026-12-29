// Run against the disposable cloud smoke instance; no production credentials.
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const origin = new URL(process.argv[2] || 'http://127.0.0.1:5174')
assert.equal(origin.hostname, '127.0.0.1')
;(async () => {
  const browser = await chromium.launch({channel:'chrome',headless:true})
  try {
    for (const [width,height] of [[1440,900],[390,844]]) {
      const context=await browser.newContext({viewport:{width,height},isMobile:width<600,hasTouch:width<600,serviceWorkers:'block'})
      try {
        const page=await context.newPage()
        const errors=[]
        page.on('pageerror', e=>errors.push(e.message))
        const response=await page.goto(origin.origin+'/search?q='+encodeURIComponent('cloud smoke synthetic'))
        assert.equal(response.status(),200)
        const status=page.locator('.search-coverage')
        await status.getByText('Сейчас поиск по подписи, категории и тегам.',{exact:false}).waitFor()
        await page.locator('video').first().waitFor({state:'attached'})
        assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth <= innerWidth),true)
        await status.getByRole('button',{name:'Обновить'}).click()
        await status.waitFor()
        assert.deepEqual(errors,[])
        console.log('PASS',width,'metadata search, coverage banner, refresh, player')
      } finally { await context.close() }
    }
  } finally { await browser.close() }
})().catch(error=>{console.error(error);process.exitCode=1})
