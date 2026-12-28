// Standalone Chromium playback bench. Only ever serves the local build and a synthetic MP4.
// Node 20+, playwright, Chrome. See docs/performance.md for setup and reproducible commands.
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const http = require('node:http')
const { setTimeout: sleep } = require('node:timers/promises')
const { parseArgs } = require('node:util')
const { values: args } = parseArgs({options: {
  dist:{type:'string', default:'web/dist'}, clip:{type:'string', default:'build/shorts/synthetic.mp4'},
  output:{type:'string', default:'build/shorts/results.json'}, switches:{type:'string', default:'200'},
  seconds:{type:'string', default:'1800'}, desktop:{type:'boolean'}, watch:{type:'boolean'},
  kbps:{type:'string'}, latency:{type:'string', default:'0'}, steady:{type:'boolean'}, controls:{type:'boolean'}
}})
const switches = Number(args.switches), duration = Number(args.seconds) * 1000
if (!Number.isInteger(switches) || switches < 4 || switches >= 250 || !Number.isFinite(duration) || duration <= 0) {
  throw new Error('Use 4 to 249 switches and a positive duration')
}
const root = path.resolve(args.dist)
const clip = fs.readFileSync(args.clip)
const build = fs.readFileSync(path.join(root,'index.html'),'utf8').match(/\/assets\/index-[^"]+\.js/)[0]
const active = args.watch ? 'video.preview-video' : '.shorts-item.active video'
const next = args.watch ? 'button[aria-label="Следующее видео"]' : '.shorts-position button[aria-label="Следующее видео"]'
const viewport = args.desktop ? {width:1440,height:900} : {width:390,height:844}
const report = { build,viewport,watch:!!args.watch,requested:args.controls?{controls:true}:{switches,seconds:duration/1000},clipBytes:clip.length,
  rangeRequests:0, bytesServed:0, memory:[], failures:[], probes:[], switches:[], apiPages:[],errors:[] }
if (args.kbps) {
  const kbps = Number(args.kbps), latency = Number(args.latency)
  if (!args.steady || !(kbps > 0) || !Number.isFinite(kbps) || !Number.isFinite(latency) || latency < 0) {
    throw new Error('Use --steady with a positive --kbps and nonnegative --latency (ms)')
  }
  report.network = {kbps, latency}
}
const save = () => fs.writeFileSync(args.output, JSON.stringify(report,null,2))
const startingId = 250
const video = id => ({id, caption:'Synthetic clip '+id, durationSec:20, url:'/api/videos/'+id+'/file',
  views:0,likes:0,status:'ACTIVE',processingStatus:'READY',createdAt:'2026-01-01T00:00:00Z',
  previewUrl:null,telegramMessageId:null,category:'Тест',tags:'тест'})
const fault = {id:null, pending:new Set(), block:false}
const types = {'.js':'text/javascript','.html':'text/html','.css':'text/css','.svg':'image/svg+xml',
  '.png':'image/png','.woff2':'font/woff2','.webmanifest':'application/manifest+json'}
function handler(req,res) {
  const { pathname, searchParams } = new URL(req.url,'http://127.0.0.1')
  const json = (v,status=200) => { res.writeHead(status,{'Content-Type':'application/json'}); res.end(JSON.stringify(v)) }
  const file = pathname.match(/^\/api\/videos\/(\d+)\/file$/)
  if (file) {
    const id = Number(file[1])
    if (fault.id === id && fault.block) { res.writeHead(503); res.end(); return }
    const match = /^bytes=(\d+)-(\d*)$/.exec(req.headers.range || '')
    const from = match ? Number(match[1]) : 0
    const to = match && match[2] ? Math.min(Number(match[2]),clip.length-1) : clip.length-1
    if(from > to){ res.writeHead(416); res.end(); return }
    const headers={'Content-Type':'video/mp4','Accept-Ranges':'bytes','Content-Length':to-from+1,'ETag':'"synthetic-1"',
      'Cache-Control':'no-store'}
    if(match){ headers['Content-Range']='bytes '+from+'-'+to+'/'+clip.length; report.rangeRequests++ }
    res.writeHead(match?206:200,headers)
    const end = fault.id===id ? Math.min(to+1, 475000) : to+1
    if (end > from) { res.write(clip.subarray(from,end)); report.bytesServed += end-from }
    if (end===to+1) res.end()
    else { fault.pending.add(res); res.on('close',()=>fault.pending.delete(res)) }
    return
  }
  if(pathname==='/api/auth/me')return json({},401)
  if(/^\/api\/videos\/(feed|latest)$/.test(pathname)){
    const first = +(searchParams.get('afterId')||startingId+1)-1
    const limit = Math.min(20,first)
    report.apiPages.push(first)
    return json(Array.from({length:limit},(_,i)=>video(first-i)))
  }
  const byId=pathname.match(/^\/api\/videos\/(\d+)$/)
  if(byId)return json(video(+byId[1]))
  if(pathname.startsWith('/api/')){ res.writeHead(204); res.end();return }
  const resource=path.resolve(root,'.'+(pathname==='/' || /^\/(watch|shorts)\/\d+$/.test(pathname) ? '/index.html' : pathname))
  const mime=types[path.extname(resource)]
  if(!mime||!resource.startsWith(root+path.sep)||!fs.existsSync(resource)){ res.writeHead(404);res.end();return }
  res.writeHead(200,{'Content-Type':mime})
  fs.createReadStream(resource).pipe(res)
}

function probe(selector) {
  // Avoid keeping old media objects alive. Count even detached elements still holding a source.
  const refs = new Set(), seen = new WeakSet()
  let previous, clicked, frameAt, last=performance.now(), mode='idle'
  const metrics = window.bench={playing:0,waiting:0,peaks:{dom:0,sources:0,playing:0,cards:0},errors:0,loads:0,
    current:()=>document.querySelector(selector), frames:[], visibility:[]}
  const tick=()=>{
    const now=performance.now()
    if(mode!=='idle')metrics[mode]+=now-last
    const video=metrics.current()
    mode=(!video||document.hidden||video.paused||video.seeking||!frameAt)?'idle':video.readyState<3?'waiting':'playing'
    last=now
  }
  metrics.sample=()=>{
    tick()
    const videos=[...document.querySelectorAll('video')]
    for(const video of videos)if(!seen.has(video)){seen.add(video);refs.add(new WeakRef(video))}
    let loaded=0
    for(const ref of refs){
      const el=ref.deref()
      if(!el)refs.delete(ref)
      else if(el.getAttribute('src')||el.srcObject||el.readyState>0)loaded++
    }
    const sample={dom:videos.length, sources:loaded, playing:videos.filter(v=>!v.paused).length,
      cards:document.querySelectorAll('.video-list a.video-pill').length}
    for(const key of Object.keys(sample))metrics.peaks[key]=Math.max(metrics.peaks[key],sample[key])
    return {...sample,liveElements:refs.size}
  }
  document.addEventListener('visibilitychange',()=>{metrics.visibility.push(document.visibilityState);tick()})
  for(const name of ['playing','pause','waiting','seeking','seeked','error','loadstart']){
    document.addEventListener(name,e=>{
      if(e.target!==metrics.current())return
      if(name==='error')metrics.errors++
      if(name==='loadstart')metrics.loads++
      tick()
    },true)
  }
  document.addEventListener('click',e=>{
    if(e.target.closest('button[aria-label="Следующее видео"]')){clicked=performance.now();frameAt=0;tick()}
  },true)
  const observe=()=>{
    const video=metrics.current()
    if(!video||previous===video)return
    previous=video
    const start=clicked
    clicked=null
    frameAt=0
    video.requestVideoFrameCallback((now,metadata)=>{
      if(metrics.current()!==video)return
      frameAt=performance.now()
      const id=Number(video.src.split('/').at(-2))
      if(start!=null)metrics.frames.push({id,ms:Math.round((frameAt-start)*10)/10,mediaTime:metadata.mediaTime})
      tick()
    })
    metrics.sample()
  }
  new MutationObserver(observe).observe(document,{subtree:true,childList:true,attributes:true,attributeFilter:['class']})
  setInterval(metrics.sample,200)
}

async function run(browser, url) {
  const context=await browser.newContext({viewport,isMobile:!args.desktop,hasTouch:!args.desktop,serviceWorkers:'block'})
  const page=await context.newPage()
  const cdp=await context.newCDPSession(page)
  await cdp.send('Performance.enable')
  if (report.network) {
    await cdp.send('Network.enable')
    await cdp.send('Network.emulateNetworkConditions', {
      offline:false, latency:report.network.latency,
      downloadThroughput:report.network.kbps*1000/8, uploadThroughput:-1
    })
  }
  await page.addInitScript(probe,active)
  page.setDefaultTimeout(4500)
  page.on('pageerror',e=>report.errors.push(e.message))
  const state=()=>page.evaluate(()=>{
    const v=bench.current()
    return {t:+v.currentTime.toFixed(2), paused:v.paused, ready:v.readyState, error:v.error?.code,
      online:navigator.onLine, id:+v.src.split('/').at(-2), loads:bench.loads, errors:bench.errors}
  })
  const waitPlaying=async(min=0)=>page.waitForFunction(t=>{
    const v=bench.current()
    return v && !v.paused && v.readyState>=3 && v.currentTime>t
  },min)
  const memory=async()=>{
    const seen=await page.evaluate(()=>bench.sample())
    const {metrics}=await cdp.send('Performance.getMetrics')
    const get=key=>metrics.find(m=>m.name===key).value
    const row={seconds:elapsed()/1000, ...seen,jsMiB:+(get('JSHeapUsedSize')/1048576).toFixed(2),
      nodes:get('Nodes'),listeners:get('JSEventListeners')}
    report.memory.push(row)
    console.log(JSON.stringify({switched:report.switches.length,...row}))
    save()
  }
  async function visibility(){
    // Headless Chromium with Playwright can force visible tabs. Exercise real focus
    // first, then emulate Page Visibility only if the background tab stays visible.
    const other=await context.newPage()
    await other.bringToFront()
    await sleep(200)
    const synthetic=await page.evaluate(()=>{
      if(document.hidden)return false
      Object.defineProperties(document,{hidden:{value:true,configurable:true},visibilityState:{value:'hidden',configurable:true}})
      document.dispatchEvent(new Event('visibilitychange'))
      return true
    })
    await sleep(350)
    const during=await state()
    await page.bringToFront()
    if(synthetic)await page.evaluate(()=>{
      delete document.hidden; delete document.visibilityState
      document.dispatchEvent(new Event('visibilitychange'))
    })
    await other.close()
    await sleep(300)
    return { synthetic,during,after:await state() }
  }
  async function pause(paused){
    if((await state()).paused===paused)return
    const button=page.locator('.deck').getByRole('button',{name:paused?'Пауза':'Играть',exact:true})
    if(args.desktop)await button.click()
    else await button.tap()
    await page.waitForFunction(value=>bench.current().paused===value,paused)
  }
  async function controls(){
    const stage=page.locator(args.watch?'.screen':'.shorts-stage')
    const deck=stage.locator('.deck')
    const video=page.locator(active)
    const toggle=page.getByRole('switch',{name:'Автопереход'})
    const timeline=deck.getByRole('slider',{name:'Позиция видео'})
    const volume=deck.getByRole('slider',{name:'Громкость'})
    // Let the next slot warm up so promotion exercises the muted -> active transition.
    await page.locator('video[hidden]').waitFor({state:'attached'})
    await pause(true)
    await deck.getByRole('button',{name:'Играть'}).waitFor()
    assert.equal(await video.evaluate(v=>v.controls),false)
    if(!args.watch){
      assert.equal(await stage.getByRole('button',{name:/^(Играть|Пауза|Продолжить воспроизведение|Воспроизвести видео)$/}).count(),1)
    }
    assert.ok(await deck.locator('time span').isVisible())
    assert.ok(await timeline.isVisible() && await volume.isVisible())
    if(!args.watch && !args.desktop){
      // The finger leaves the track by more than the Shorts swipe threshold.
      const {x,y,width,height}=await timeline.boundingBox()
      const drag=(type,fraction,dy)=>cdp.send('Input.dispatchTouchEvent',{type,
        touchPoints:[{x:x+width*fraction,y:y+height/2+dy}]})
      await drag('touchStart',.1,0)
      await drag('touchMove',.35,-15)
      await drag('touchMove',.7,-65)
      await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]})
      await page.waitForFunction(()=>bench.current().currentTime>bench.current().duration/2)
      assert.equal((await state()).id,startingId)
    }
    await volume.press('Home')
    await volume.press('ArrowRight')
    await page.waitForFunction(()=>bench.current().volume===.01)
    await deck.getByRole('button',{name:'Выключить звук'}).click()
    assert.ok(await video.evaluate(v=>v.muted))
    await deck.getByRole('button',{name:'Включить звук'}).click()
    await deck.locator('.speed').click()
    await deck.getByRole('menuitemradio',{name:'1.25×',exact:true}).click()
    assert.ok(await video.evaluate(v=>!v.muted && v.paused && v.playbackRate===1.25))
    await toggle.uncheck()
    const end=()=>video.evaluate(v=>{v.currentTime=v.duration-.25;return v.play()})
    await end()
    await page.waitForFunction(()=>bench.current().ended)
    await deck.getByRole('button',{name:'Играть'}).waitFor()
    assert.equal((await state()).id,startingId)
    await toggle.check()
    await pause(false)
    await waitPlaying()
    await end()
    await page.waitForFunction(id=>bench.current().src.endsWith('/'+id+'/file'),startingId-1)
    await waitPlaying(.2)
    assert.ok(await video.evaluate(v=>!v.muted && v.volume===.01 && v.playbackRate===1.25))
    report.probes.push({kind:'controls',ok:true})
    console.log('Playback controls passed')
  }
  async function actions(){
    await pause(true)
    const before=await state()
    await page.evaluate(()=>{bench.current().currentTime=4.5})
    await sleep(250)
    const held=await visibility()
    await pause(false)
    await waitPlaying(4.5)
    const auto=await visibility()
    const result={kind:'pause-seek-background',before,held,auto,ok:before.paused&&held.during.paused&&held.after.paused&&
      Math.abs(held.after.t-4.5)<.2&&auto.during.paused&&!auto.after.paused}
    report.probes.push(result)
    console.log(JSON.stringify(result))
    if(!result.ok)report.failures.push('pause-seek-background')
    if(auto.after.paused)await page.evaluate(()=>bench.current().play())
  }
  async function offline(){
    await waitPlaying(.5)
    const before=await state()
    const pending=fault.pending.size
    fault.block=true
    await context.setOffline(true)
    for(const res of fault.pending)res.destroy()
    await page.evaluate(()=>{bench.current().currentTime=11})
    await sleep(1100)
    const during=await state()
    fault.id=null; fault.block=false
    await context.setOffline(false)
    await waitPlaying(11).catch(()=>{})
    const after=await state()
    const result={kind:'offline-seek',before,pending,during,after,ok:!!pending&&!during.online&&after.online&&
      after.t>=11&&after.t<13&&after.ready>=3&&!after.paused&&after.loads-before.loads<=3}
    report.probes.push(result)
    console.log(JSON.stringify(result))
    if(!result.ok)report.failures.push('offline-seek')
  }
  const offlineIndex = Math.min(7,switches-1)
  fault.id = args.steady || args.controls ? null : startingId-offlineIndex
  await page.goto(url+(args.watch?'/watch/':'/shorts/')+startingId)
  await page.waitForSelector(active)
  if(args.watch)await page.evaluate(()=>bench.current().play())
  await waitPlaying(.2)
  if(args.controls)return controls()
  const start = performance.now()
  report.startUTC=new Date().toISOString()
  const elapsed=()=>Math.round(performance.now()-start)
  const dwell=duration/(switches+1)
  let nextSample = 60000
  await memory()
  for(let n=1;n<=switches;n++){
    await sleep(Math.max(0,dwell*n-elapsed()))
    const id=startingId-n
    try {
      if(args.watch)await page.evaluate(s=>document.querySelector(s).click(),next)
      else await page.locator(next).click()
      await page.waitForFunction(id=>bench.frames.at(-1)?.id===id,id)
      report.switches.push(await page.evaluate(()=>bench.frames.at(-1)))
    }catch(error){
      const current=await state()
      report.failures.push({id,current,reason:error.message.slice(0,120)})
      if(current.id!==id)throw error
    }
    if(!args.steady && (n===2 || n===offlineIndex)){
      try{ if(n===2)await actions(); else await offline() }
      catch(error){
        if(n===offlineIndex){fault.id=null;fault.block=false;await context.setOffline(false)}
        report.failures.push({id,probe:error.message.slice(0,200),state:await state()})
        console.log(JSON.stringify(report.failures.at(-1)))
        await pause(false).catch(()=>{})
      }
    }
    if(elapsed()>=nextSample){
      await memory(); nextSample+=60000
    }
  }
  await sleep(Math.max(0,duration-elapsed()))
  await memory()
  const data = await page.evaluate(()=>{
    const {peaks,playing,waiting,errors,loads,visibility}=bench
    return {peaks,playingMs:Math.round(playing),waitingMs:Math.round(waiting),errors,loads,visibility,
      rebufferPct:+(100*waiting/(playing+waiting)).toFixed(3)}
  })
  const sorted=report.switches.map(s=>s.ms).sort((a,b)=>a-b)
  const quantile=q=>sorted[Math.ceil(q*sorted.length)-1]
  report.summary={seconds:elapsed()/1000, frames:sorted.length, p50ms:quantile(.5),p95ms:quantile(.95),
    distinct:new Set(report.switches.map(s=>s.id)).size, ...data}
  console.log(JSON.stringify(report.summary))
  console.log('Failures',JSON.stringify(report.failures),'Page errors',JSON.stringify(report.errors))
}

async function main(){
  const server=http.createServer(handler)
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve))
  let browser
  try {
    browser=await chromium.launch({channel:process.env.CHROME_CHANNEL||'chrome',headless:true,
      args:['--autoplay-policy=no-user-gesture-required','--mute-audio']})
    report.chrome=browser.version()
    console.log(report.chrome,build,viewport)
    await run(browser,'http://127.0.0.1:'+server.address().port)
    if(report.errors.length||report.failures.length||!args.controls&&(
       report.summary.distinct!==switches||report.summary.peaks.dom>2||report.summary.peaks.playing>1))process.exitCode=1
  }catch(error){
    report.failures.push(error.message)
    throw error
  }finally{
    save();await browser?.close();server.close();server.closeAllConnections()
  }
}
if (require.main === module) main().catch(e=>{console.error(e);process.exitCode=1})
else module.exports = { handler, video }
