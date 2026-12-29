// Run from the worktree root after npm run build. All requests stay inside Playwright.
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')

async function check(browser, width, height) {
  const context = await browser.newContext({viewport:{width,height},isMobile:width<600,hasTouch:width<600,
    serviceWorkers:'block'})
  const page = await context.newPage()
  const errors = [], writes = [], selections = []
  page.on('pageerror', e => errors.push(e.message))
  page.setDefaultTimeout(9000)
  const queue = {unprocessed:105, ready:127, unknown:14, modelFailures:3, fileFailures:2, otherFailures:0,
    waiting:0,running:0,retryable:3,paused:false,online:false,batchDone:0,batchTotal:0}
  const job = {id:'synthetic-1',status:'QUEUED',videoIds:Array.from({length:105},(_,i)=>i+1),updated:0,videos:[]}
  const video = {id:1,url:'/api/videos/1/file',previewUrl:null,telegramMessageId:null,caption:'Synthetic',durationSec:10,status:'ACTIVE',processingStatus:'READY',
    views:0,likes:0,createdAt:'2026-01-01T00:00:00Z'}
  let reviewed = false
  const review = {...video,id:2,status:'QUARANTINED',uploadReview:'PENDING',similarVideoId:1,publicationRights:'UNKNOWN',sourceAuthor:'Synthetic creator'}
  await page.route('**/*', route => {
    const req = route.request()
    const {pathname:p,searchParams:q} = new URL(req.url())
    const json = (body,status=200) => route.fulfill({status,json:body})
    if (p === '/api/auth/me') return json({id:9,username:'tester',role:'ADMIN',expiresAt:Math.floor(Date.now()/1000)+3600})
    if (p === '/api/admin/videos') return json({items:[video,review],total:105,page:0,size:50,hasMore:true})
    if (p === '/api/admin/videos/2/media-access') return json({...review,url:'/api/admin/media/2/file?grant=synthetic'})
    if (p === '/api/admin/videos/2/upload-approval') {
      assert.deepEqual(req.postDataJSON(), {reviewed:true,acceptWarnings:true,publicationAuthorized:true})
      reviewed = true
      return json({...review,status:'ACTIVE',uploadReview:'UNCERTAIN',uploadApprovedAt:'2026-01-01T00:00:00Z'})
    }
    if (p === '/api/admin/ai/status') return json({totalVideos:254,unknown:14,available:false,clipReady:false})
    if (p === '/api/admin/ai/queue') {
      if (req.method() === 'GET') return json(queue)
      assert.equal(req.method(),'PUT')
      queue.paused = q.get('paused') === 'true'
      writes.push('pause='+queue.paused)
      return route.fulfill({status:204})
    }
    if (p.startsWith('/api/admin/videos/ai-jobs/')) return json(job)
    if (p.startsWith('/api/admin/videos/ai-analyze')) {
      assert.equal(req.method(),'POST')
      writes.push(p.split('/').pop())
      if (p.endsWith('unprocessed')) {
        assert.equal(req.postData(), null)
        Object.assign(queue,{unprocessed:0,waiting:105,batchTotal:105})
      }
      if (p.endsWith('ai-analyze')) {
        const ids = req.postDataJSON().ids
        selections.push(ids)
        return json({...job,status:'READY',videoIds:ids,updated:ids.length},202)
      }
      if (p.endsWith('retry-failed')) queue.retryable=0
      return json([job],202)
    }
    if (p.startsWith('/api/videos/')) return json([])
    if (p.startsWith('/api/')) return json({})
    const file = p === '/admin/ai' ? 'index.html' : p.slice(1)
    if (!/^(assets\/[\w.-]+|[\w.-]+)$/.test(file)) return route.abort()
    const target = path.join('web/dist',file)
    return fs.existsSync(target) ? route.fulfill({path:target}) : route.abort()
  })
  const button = name => page.getByRole('button',{name})
  const text = value => page.getByText(value,{exact:true}).waitFor()
  try {
    await page.goto('https://studio.invalid/admin/ai')
    await text('Очередь пуста')
    const bulk = button(/Поставить в очередь все необработанные/)
    page.once('dialog', d=>d.dismiss())
    await bulk.click()
    assert.deepEqual(writes,[])
    page.once('dialog', d=>d.accept())
    await bulk.click()
    await text('Ожидает исполнителя')
    assert.equal(await bulk.isDisabled(),true)
    await page.reload()
    await text('0 / 105')
    assert.deepEqual(writes,['unprocessed'])
    await button('Приостановить очередь').click()
    await text('Очередь на паузе')
    await button('Возобновить очередь').click()
    await text('Ожидает исполнителя')
    Object.assign(queue,{online:true,workerVersion:'1.2.0',modelAvailable:true,lastSeenAt:new Date().toISOString(),
      waiting:68,running:1,batchDone:36,lastError:'MODEL_ERROR'})
    await text('36 / 105')
    await text('Модель доступна')
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth <= innerWidth),true)
    await page.screenshot({path:'build/ai-studio-'+width+'.png',fullPage:true})
    Object.assign(queue,{waiting:0,running:0,batchDone:105,lastError:null})
    await text('Обработка завершена')
    await button(/Повторить после сбоя ИИ/).click()
    await text('Повторить после сбоя ИИ (0)')
    assert.deepEqual(writes,['unprocessed','pause=true','pause=false','retry-failed'])
    await button('Анализ текущего видео').click()
    await page.locator('.analysis-controls').getByText(/Тема определена — 1\./).waitFor()
    await button('Редактор').click()
    await button('Все в ленте').click()
    await button(/^AI$/).click()
    await button('Анализ выбранных (2)').click()
    await page.locator('.analysis-controls').getByText(/Тема определена — 2\./).waitFor()
    assert.deepEqual(selections,[[1],[1,2]])
    await button('Редактор').click()
    await button('Проверить загрузку #2').click()
    await text('Ручная проверка видео #2')
    await page.getByText('Возможный визуальный дубль видео #1.').waitFor()
    page.once('dialog', d=>d.dismiss())
    await button('Просмотрено: одобрить публикацию').click()
    assert.equal(reviewed,false)
    page.once('dialog', d=>d.accept())
    await button('Просмотрено: одобрить публикацию').click()
    await page.getByText('Видео одобрено и опубликовано.',{exact:true}).waitFor()
    assert.equal(reviewed,true)
    await button('К просмотру').click()
    await page.locator('.sidebar').waitFor({state:'attached'})
    assert.equal(await page.locator('.sidebar button[title="Управление"]').count(), 0)
    await button('Меню профиля').click()
    await page.locator('.account-menu button').filter({hasText:'Контент-центр'}).click()
    await page.waitForURL('**/admin')
    assert.deepEqual(errors,[])
    console.log('PASS',width,'queue, reload, pause, heartbeat, completion, retry, selected and manual approval')
  } catch (error) {
    console.error((await page.locator('body').innerText()).slice(0,800), errors)
    throw error
  } finally { await context.close() }
}

;(async()=>{
  fs.mkdirSync('build',{recursive:true})
  const browser=await chromium.launch({channel:process.env.CHROME_CHANNEL||'chrome',headless:true})
  try { await check(browser,1440,900); await check(browser,390,844) }
  finally { await browser.close() }
})().catch(error=>{console.error(error);process.exitCode=1})
