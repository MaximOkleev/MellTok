const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const http = require('node:http')
const fs = require('node:fs')
const path = require('node:path')

const root = path.resolve('web/dist')
const output = path.resolve('docs/screenshots')
const samples = [
  { title: 'На закате', category: 'Места', tags: 'горы, закат', palette: ['#20154c','#f5a85c','#f0d7b2'] },
  { title: 'Городские огни', category: 'Места', tags: 'город, ночь', palette: ['#131747','#643da5','#85dafa'] },
  { title: 'Морской горизонт', category: 'Места', tags: 'море, природа', palette: ['#132f52','#278e8b','#e6e5a0'] },
  { title: 'Свет и форма', category: 'Другое', tags: 'абстракция, дизайн', palette: ['#3b214c','#bf6784','#fae3c9'] },
  { title: 'Зелёные холмы', category: 'Места', tags: 'холмы, природа', palette: ['#163d3f','#78a66a','#d9e8a4'] },
  { title: 'Северное сияние', category: 'Места', tags: 'ночь, природа', palette: ['#13213f','#278e89','#b6edd1'] }
]
const records = samples.map((sample, index) => {
  const id = index + 1
  return { id, caption: sample.title, category: sample.category, tags: sample.tags, durationSec: 3,
    url: '/api/videos/' + id + '/file', previewUrl: '/demo/' + id + '.png',
    views: 0, likes: 0, status: 'ACTIVE', processingStatus: 'READY', createdAt: '2026-01-01T00:00:00Z' }
})
const assets = new Map()
const mime = { '.js':'text/javascript', '.html':'text/html', '.css':'text/css', '.svg':'image/svg+xml',
  '.png':'image/png', '.woff2':'font/woff2', '.webmanifest':'application/manifest+json', '.txt':'text/plain' }

function serve(req, res) {
  const url = new URL(req.url, 'http://127.0.0.1')
  const json = (v, status=200) => {
    res.writeHead(status, {'Content-Type':'application/json','Cache-Control':'no-store'})
    res.end(JSON.stringify(v))
  }
  if (url.pathname === '/api/auth/me') return json({},401)
  if (url.pathname === '/api/videos/feed' || url.pathname === '/api/videos/latest') return json(records)
  if (url.pathname === '/api/videos/search') {
    const items = records.filter(v => (v.caption+' '+v.tags).toLowerCase().includes((url.searchParams.get('q') || '').toLowerCase()))
    return json({items,page:0,size:20,total:items.length,hasMore:false})
  }
  const byId = /^\/api\/videos\/(\d+)$/.exec(url.pathname)
  if (byId) return json(records.find(v => v.id===Number(byId[1])) || {},records.some(v => v.id===Number(byId[1]))?200:404)
  const preview = /^\/demo\/(\d+)\.png$/.exec(url.pathname)
  if (preview) {
    const item=assets.get(Number(preview[1]))
    if (!item) { res.writeHead(404); return res.end() }
    res.writeHead(200,{'Content-Type':'image/png'})
    return res.end(item.poster)
  }
  const file = /^\/api\/videos\/(\d+)\/file$/.exec(url.pathname)
  if (file) {
    const item=assets.get(Number(file[1]))
    if (!item) { res.writeHead(404); return res.end() }
    const bytes=item.video
    const asked=req.headers.range && /^bytes=(\d+)-(\d*)$/.exec(req.headers.range)
    const start=asked?Number(asked[1]):0
    const end=asked&&asked[2]?Math.min(Number(asked[2]),bytes.length-1):bytes.length-1
    if (start>end) { res.writeHead(416,{'Content-Range':'bytes */'+bytes.length}); return res.end() }
    const headers={'Content-Type':'video/webm','Accept-Ranges':'bytes','Content-Length':end-start+1}
    if (asked) headers['Content-Range']='bytes '+start+'-'+end+'/'+bytes.length
    res.writeHead(asked?206:200,headers)
    return res.end(req.method==='HEAD'?undefined:bytes.subarray(start,end+1))
  }
  if (url.pathname.startsWith('/api/')) return json([])
  const requested = url.pathname==='/' || /^\/(watch|shorts)\/\d+$/.test(url.pathname) || url.pathname==='/search'
    ? 'index.html' : url.pathname.slice(1)
  const resource=path.resolve(root,requested)
  if (!resource.startsWith(root+path.sep) || !mime[path.extname(resource)] || !fs.existsSync(resource)) {
    res.writeHead(404); return res.end()
  }
  res.writeHead(200,{'Content-Type':mime[path.extname(resource)]})
  fs.createReadStream(resource).pipe(res)
}

async function makeDemo(page, palette, index) {
  const result = await page.evaluate(async ({palette,index}) => {
    const canvas=document.createElement('canvas')
    canvas.width=360;canvas.height=640
    const ctx=canvas.getContext('2d')
    const draw=(time=0) => {
      const w=canvas.width,h=canvas.height
      const sky=ctx.createLinearGradient(0,0,w,h)
      sky.addColorStop(0,palette[0]);sky.addColorStop(.64,palette[1]);sky.addColorStop(1,palette[0])
      ctx.fillStyle=sky;ctx.fillRect(0,0,w,h)
      ctx.fillStyle=palette[2];ctx.globalAlpha=.95
      ctx.beginPath();ctx.arc(w*.68,h*.27,62+2*Math.sin(time),0,Math.PI*2);ctx.fill()
      ctx.globalAlpha=1
      for (let layer=0;layer<4;layer++) {
        ctx.fillStyle=layer%2?palette[0]:palette[1]
        ctx.globalAlpha=.6+layer*.1
        ctx.beginPath();ctx.moveTo(-20,h*(.58+layer*.09))
        for(let x=0;x<=w+20;x+=36) {
          const y=h*(.52+layer*.1)+Math.sin(x*.022+layer*2+index+time*.15)*(45-layer*3)
          ctx.lineTo(x,y)
        }
        ctx.lineTo(w+20,h);ctx.lineTo(-20,h);ctx.closePath();ctx.fill()
      }
      ctx.globalAlpha=1
      ctx.strokeStyle=palette[2];ctx.lineWidth=1.5
      for(let j=0;j<4;j++) {
        ctx.globalAlpha=.45-j*.07
        ctx.beginPath();ctx.moveTo(20,h*.76+j*9);ctx.quadraticCurveTo(w*.5,h*.7+j*12,w-20,h*.74+j*9);ctx.stroke()
      }
      ctx.globalAlpha=1
    }
    draw()
    const poster=canvas.toDataURL('image/png').split(',')[1]
    const stream=canvas.captureStream(24)
    const recorder=new MediaRecorder(stream,{mimeType:'video/webm;codecs=vp8'})
    const chunks=[]
    recorder.ondataavailable=event=>{if(event.data.size)chunks.push(event.data)}
    const stopped=new Promise((resolve,reject)=>{
      recorder.onstop=resolve
      recorder.onerror=()=>reject(new Error('Cannot create demo clip'))
    })
    recorder.start()
    const start=performance.now()
    const interval=setInterval(()=>draw((performance.now()-start)/1000),1000/24)
    await new Promise(resolve=>setTimeout(resolve,3000))
    clearInterval(interval);recorder.stop();await stopped
    stream.getTracks().forEach(track=>track.stop())
    const blob=new Blob(chunks,{type:'video/webm'})
    const video=await new Promise(resolve=>{const reader=new FileReader();reader.onload=()=>resolve(reader.result.split(',')[1]);reader.readAsDataURL(blob)})
    return {poster,video}
  },{palette,index})
  return {poster:Buffer.from(result.poster,'base64'),video:Buffer.from(result.video,'base64')}
}

async function main() {
  assert(fs.existsSync(path.join(root,'index.html')), 'Build the web client first')
  fs.mkdirSync(output,{recursive:true})
  const browser=await chromium.launch({channel:process.env.CHROME_CHANNEL||'chrome',args:['--autoplay-policy=no-user-gesture-required','--mute-audio']})
  const server=http.createServer(serve)
  try {
    const fixture=await browser.newPage()
    for (let index=0;index<samples.length;index++) assets.set(index+1,await makeDemo(fixture,samples[index].palette,index))
    await fixture.close()
    await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve))
    const base='http://127.0.0.1:'+server.address().port
    async function capture(viewport, route, file, selector) {
      const context=await browser.newContext({viewport,deviceScaleFactor:1,isMobile:viewport.width<600,hasTouch:viewport.width<600})
      const page=await context.newPage()
      const errors=[]
      page.on('pageerror',error=>errors.push(error.message))
      await page.goto(base+route)
      await page.locator(selector).first().waitFor({state:'visible'})
      await page.waitForFunction(()=>[...document.querySelectorAll('video')].some(v=>v.readyState>=2))
      await page.evaluate(()=>document.fonts.ready)
      await page.waitForTimeout(500)
      assert.deepEqual(errors,[])
      await page.screenshot({path:path.join(output,file),animations:'disabled'})
      if (route === '/') {
        await page.locator('.queue a[href="/watch/2"]').click()
        await page.waitForURL(base+'/watch/2')
        await page.waitForFunction(()=>document.querySelector('video.preview-video')?.getAttribute('aria-label')==='Городские огни')
        await page.goBack()
        await page.waitForURL(base+'/')
        await page.waitForFunction(()=>document.querySelector('video.preview-video')?.getAttribute('aria-label')==='На закате')
        await page.goForward()
        await page.waitForURL(base+'/watch/2')
        await page.waitForFunction(()=>document.querySelector('video.preview-video')?.getAttribute('aria-label')==='Городские огни')
        assert.deepEqual(errors,[])
      }
      await context.close()
    }
    await capture({width:1440,height:900},'/','desktop-brand-v2.png','video.preview-video')
    await capture({width:390,height:844},'/shorts/1','shorts-brand-v2.png','.shorts-item.active video')
    await capture({width:1440,height:900},'/search?q='+encodeURIComponent('природа'),'search-brand-v2.png','video.preview-video')
    console.log('Captured desktop, Shorts and search with procedurally generated silent demo clips')
  } finally { await browser.close(); server.close();server.closeAllConnections() }
}
main().catch(error=>{console.error(error);process.exitCode=1})
