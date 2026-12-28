// Run from the repository root with the same Chrome, clip and NODE_PATH as shorts-bench.
const { chromium } = require('playwright')
const { handler, video } = require('./shorts-bench.cjs')
const http = require('node:http')
const fs = require('node:fs')
const assert = require('node:assert/strict')
const sessionId = '207a624b-736a-4721-9ae2-6af67c140297'
let revision = 1, expiresAt, loggedIn, impression, checks, retryIds
let failPart, starts
let closedOthers
const server = http.createServer((req, res) => {
  const url = new URL(req.url, 'http://localhost')
  const json = (body, status=200) => {
    res.writeHead(status, {'Content-Type':'application/json','Cache-Control':'no-store'})
    res.end(JSON.stringify(body))
  }
  switch(url.pathname) {
    case '/api/me/interests': return json(['игры'])
    case '/api/me/interests/learned': return json(['спорт','матч'])
    case '/api/me/collections': return json(['Полёт','Горы'].map((name,id)=>({id:id+1,name,count:1})))
    case '/api/auth/factor': return json({available:true,enabled:false})
    case '/api/auth/factor/setup': return json({secret:'TEST-ONLY',codes:['synthetic-backup']})
    case '/api/auth/factor/confirm': res.writeHead(204); return res.end()
    case '/api/auth/sessions':
      if (req.method==='DELETE') { closedOthers=true; res.writeHead(204); return res.end() }
      return json([true,false].map(current=>({current,id:current?'one':'two',device:current?'Chrome':'Other',
        createdAt:'2026-01-01T10:00:00Z',expiresAt:'2026-01-02T10:00:00Z'})))
    case '/api/videos/44/file':
      if (starts && req.headers.range) {
        starts.push(req.headers.range)
        if (failPart && req.headers.range.startsWith('bytes=1048576-')) {
          failPart=false
          return json({},503)
        }
      }
      break
    case '/api/admin/users': return json([])
    case '/api/admin/users/audit': return json([{id:1,actorId:9,targetId:9,action:'FACTOR_CONFIRMED',
      occurredAt:'2026-12-27T18:10:00Z'}])
    case '/admin/users':
    case '/interests':
    case '/collections':
    case '/admin/system': req.url = '/'; break
    case '/sw.js':
      res.writeHead(200, {'Content-Type':'application/javascript','Cache-Control':'no-store'})
      return res.end(fs.readFileSync('web/dist/sw.js','utf8') + '\n// revision ' + revision)
    case '/api/auth/me': return loggedIn ? json({id:9,username:'tester',role:'ADMIN',expiresAt}) : json({},401)
    case '/api/auth/logout': loggedIn=false; return json({})
    case '/api/admin/videos': return json({items:[],total:0,page:0})
    case '/api/videos/search': return json({items:[video(11)],page:0,size:20,total:1,hasMore:false})
    case '/api/admin/system': {
      checks++
      const up = {status:'UP',message:'Последний успех 2026-12-27T18:10:00Z'}
      return json({backend:up,database:up,importer:up,ollama:up,backup:up,
        integrity:checks===1?{status:'DOWN',message:'Обнаружены расхождения · Нет видео из каталога — 1'}:up,
        storage:{},observability:{frequentErrors:[]}})
    }
    case '/api/videos/recommended/page': return json({items:[{...video(44),recommendationReason:'Для разнообразия'}],sessionId,page:0,hasMore:false})
    case '/api/videos/44/impression':
      if (retryIds) {
        retryIds.push(url.searchParams.get('eventId'))
        if (retryIds.length === 1) return json({},503)
      }
      impression=url.searchParams.get('sessionId')
      return json({})
    case '/api/videos/44/progress': return json(video(44))
  }
  handler(req,res)
})

async function check(browser,width,height) {
  loggedIn=true
  expiresAt=Math.floor(Date.now()/1000)+120
  checks=0
  impression=null
  retryIds=null
  const context=await browser.newContext({viewport:{width,height},isMobile:width<600,hasTouch:width<600})
  const page=await context.newPage()
  const errors=[]
  page.on('pageerror', e=>errors.push(e.message))
  page.setDefaultTimeout(12000)
  const base='http://127.0.0.1:'+server.address().port
  await page.goto(base+'/interests')
  await page.getByText(/спорт, матч/).waitFor()
  await page.goto(base+'/collections')
  await page.getByLabel('Поиск по коллекциям').fill('полет')
  await page.locator('.personal-row').filter({hasText:'Полёт'}).waitFor()
  assert.equal(await page.locator('.personal-row').count(),1)
  await page.goto(base+'/admin/users')
  await page.getByText(/Журнал аккаунтов/).click()
  await page.getByText(/инициатор №9/).waitFor()
  assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
  await page.goto(base+'/admin/system')
  await page.getByText(/Нет видео из каталога/).waitFor()
  await page.screenshot({path:'build/shorts/system-'+width+'.png'})
  assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
  await page.getByRole('button',{name:'Обновить',exact:true}).click()
  await page.getByText(/Нет видео из каталога/).waitFor({state:'hidden'})
  assert(checks>=2)
  await page.evaluate(async()=>{ await navigator.serviceWorker.ready })
  closedOthers=false
  await page.goto(base)
  await page.getByRole('button',{name:'Меню профиля'}).click()
  await page.getByText('Настройки',{exact:true}).click()
  await page.getByText('Выйти на других устройствах').click()
  await page.getByText('Завершить остальные сеансы').click()
  await page.getByText(/Остальные сеансы завершены/).waitFor()
  assert(closedOthers)
  assert.equal(await page.locator('.session-row').count(),1)
  await page.getByLabel('Пароль для настройки').fill('synthetic-only')
  await page.getByRole('button',{name:'Подключить приложение'}).click()
  await page.getByText('synthetic-backup').waitFor()
  await page.getByLabel('Код из приложения').fill('123456')
  await page.getByLabel(/Коды сохранены/).check()
  await page.getByRole('button',{name:'Подтвердить подключение'}).click()
  await page.getByText(/Второй фактор включён/).waitFor()
  assert.equal(await page.getByText('synthetic-backup').count(),0)
  await page.goto(base)
  await page.getByLabel('Поиск видео').fill('лес')
  await page.getByLabel('Поиск видео').press('Enter')
  await page.getByRole('button',{name:'Фильтры',exact:true}).click()
  await page.getByLabel('Строже отбирать совпадения по кадрам').check()
  const search = page.waitForRequest(r=>r.url().includes('/api/videos/search?') && r.url().includes('strict=true'))
  await page.getByRole('button',{name:'Применить',exact:true}).click()
  await search
  await page.goto(base)
  await page.getByRole('button',{name:'Меню профиля'}).click()
  await page.getByText('Выйти',{exact:true}).click()
  await page.locator('.login-trigger').waitFor()
  assert(!loggedIn)
  loggedIn=true
  retryIds=[]
  impression=null
  expiresAt=Math.floor(Date.now()/1000)+9
  await page.reload()
  await page.getByText('Для разнообразия',{exact:true}).first().waitFor()
  await page.locator('video').first().evaluate(v=>v.play())
  await page.waitForFunction(()=>document.querySelector('video')?.currentTime>1.3)
  await context.setOffline(true)
  await page.waitForFunction(()=>!navigator.onLine)
  await context.setOffline(false)
  await page.locator('.login-trigger').waitFor()
  assert.equal(impression,sessionId)
  assert.match(retryIds[0], /^[a-f0-9-]{36}$/)
  assert.deepEqual(retryIds,[retryIds[0],retryIds[0]])
  assert.equal(await page.locator('.recommendation-reason').count(),0)
  assert.equal(await page.locator('video[src*="/44/"]').count(),0)
  revision++
  await page.evaluate(async()=>{const reg=await navigator.serviceWorker.ready;await reg.update()})
  await page.waitForFunction(async()=>!!(await navigator.serviceWorker.ready).waiting)
  await page.close()
  const next=await context.newPage()
  next.on('pageerror', e=>errors.push(e.message))
  next.setDefaultTimeout(10000)
  loggedIn=false
  await next.goto(base)
  await next.waitForFunction(async()=>!(await navigator.serviceWorker.ready).waiting && !!navigator.serviceWorker.controller)
  const paths=await next.evaluate(async()=> (await Promise.all((await caches.keys()).map(async key=>
    (await (await caches.open(key)).keys()).map(r=>new URL(r.url).pathname)))).flat())
  assert.deepEqual(paths.sort(),['/mell-192.png','/offline.html','/offline.js'])
  await next.goto(base+'/offline.html?save=44')
  await next.getByText('Загрузить в эту вкладку').waitFor()
  if (await next.getByLabel(/Сжать копию/).isVisible() || width>600) {
    await next.getByLabel(/Сжать копию/).check()
    await next.getByText('Загрузить в эту вкладку').click()
    await next.getByText('Доступно до закрытия вкладки').waitFor({timeout:65000})
    await next.waitForFunction(()=>document.querySelector('video').currentTime>0.1)
    assert(await next.evaluate(()=>Math.min(document.querySelector('video').videoWidth,document.querySelector('video').videoHeight)<=480))
    await next.reload()
  }
  await next.getByText('Загрузить в эту вкладку').click()
  await next.waitForFunction(()=>document.querySelector('video').readyState>=2)
  await next.reload()
  assert.equal(await next.locator('article').count(),0)
  loggedIn=true
  expiresAt=Math.floor(Date.now()/1000)+120
  starts=[]
  failPart=true
  await next.getByLabel('Оставить на устройстве').check()
  await next.getByText('Сохранить на устройстве').click()
  await next.getByText(/Загрузка не завершена/).waitFor()
  loggedIn=false
  await next.reload()
  await next.getByRole('button',{name:/Продолжить загрузку/}).click()
  await next.getByText(/Загрузку начал другой пользователь/).waitFor()
  loggedIn=true
  await next.reload()
  await next.getByRole('button',{name:/Продолжить загрузку/}).click()
  await next.getByText('Сохранено на устройстве').waitFor()
  assert.equal(starts.filter(s=>s.startsWith('bytes=0-')).length,1)
  starts=null
  await context.setOffline(true)
  await next.goto(base+'/settings')
  await next.getByText('Нет соединения с MellTok').waitFor()
  await next.getByRole('button',{name:/Synthetic clip 44/}).click()
  await next.waitForFunction(()=>document.querySelector('video').currentTime>0.2)
  await next.evaluate(()=>{ document.querySelector('video').currentTime=5 })
  await next.waitForFunction(()=>document.querySelector('video').currentTime>5)
  await context.setOffline(false)
  next.once('dialog',dialog=>dialog.accept())
  const resume=next.waitForRequest(request=>request.url()===base+'/api/videos/44/progress' && request.method()==='POST')
  await next.getByText('Передать позицию в аккаунт').click()
  assert.equal((await resume).postDataJSON().offlineResume,true)
  await next.getByText('Позиция передана').waitFor()
  await context.setOffline(true)
  assert(await next.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
  next.once('dialog',dialog=>dialog.accept())
  await next.getByRole('button',{name:'Удалить',exact:true}).click()
  await next.getByText('Копия удалена').waitFor()
  await next.reload()
  await next.getByText(/Здесь появятся ролики/).waitFor()
  assert.equal(await next.locator('article').count(),0)
  assert.deepEqual(errors,[])
  console.log(width,height,'diagnostics, logout, playback expiry, impression, service worker update, offline and cache passed')
  await context.close()
}

async function main(){
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve))
  const browser=await chromium.launch({channel:process.env.CHROME_CHANNEL||'chrome',args:['--autoplay-policy=no-user-gesture-required','--mute-audio']})
  try { await check(browser,1440,900);await check(browser,390,844) }
  finally {await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1}).finally(()=>{server.close();server.closeAllConnections()})
