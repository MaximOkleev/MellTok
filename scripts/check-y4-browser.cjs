const { chromium } = require('playwright')
const { handler, video } = require('./shorts-bench.cjs')
const http = require('node:http')
const assert = require('node:assert/strict')
let pending, liked, favorite, progressStarted
const item = () => ({...video(44),historyGeneration:0,progressEventAtMs:0,likedByMe:liked,favoriteByMe:favorite,likes:liked?1:0})
const server = http.createServer((req,res)=>{
  const url = new URL(req.url,'http://127.0.0.1')
  const json = (body,status=200)=>{res.writeHead(status,{'Content-Type':'application/json','Cache-Control':'no-store'});res.end(JSON.stringify(body))}
  if(url.pathname==='/api/auth/me')return json({id:9,username:'synthetic',role:'USER',expiresAt:Math.floor(Date.now()/1000)+3600})
  if(url.pathname==='/api/videos/recommended/page')return json({items:[item()],sessionId:'207a624b-736a-4721-9ae2-6af67c140297',page:0,hasMore:false})
  if(url.pathname==='/api/videos/44')return json(item())
  if(url.pathname==='/api/videos/44/like'){assert.equal(url.searchParams.get('active'),'true');assert(Number(url.searchParams.get('eventAtMs'))>0);liked=true;return json(item())}
  if(url.pathname==='/api/videos/44/favorite'){assert.equal(url.searchParams.get('active'),'true');favorite=true;return json(item())}
  if(url.pathname==='/api/videos/44/progress' && req.method==='POST'){
    let body='';req.on('data',d=>body+=d);req.on('end',()=>{
      const p=JSON.parse(body);assert.equal(p.historyGeneration,0);assert(p.eventAtMs>0);
      if(!progressStarted){progressStarted=true;pending=()=>json({...video(44),historyGeneration:0,progressEventAtMs:p.eventAtMs,positionSec:p.positionSec,likedByMe:false,favoriteByMe:false,likes:0})}
      else json({...item(),positionSec:p.positionSec,progressEventAtMs:p.eventAtMs})
    });return
  }
  if(url.pathname==='/api/videos/44/impression')return json({})
  if(url.pathname==='/api/me/interests')return json(['игры'])
  handler(req,res)
})
async function main(){
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve))
  const browser=await chromium.launch({channel:process.env.CHROME_CHANNEL||'chrome',args:['--autoplay-policy=no-user-gesture-required','--mute-audio']})
  try {
    for(const viewport of [{width:1440,height:900},{width:390,height:844}]){
      liked=false;favorite=false;progressStarted=false;pending=null
      const context=await browser.newContext({viewport,isMobile:viewport.width<600,hasTouch:viewport.width<600})
      const page=await context.newPage();page.setDefaultTimeout(20000)
      await page.goto('http://127.0.0.1:'+server.address().port+'/shorts/44')
      const like=page.getByRole('button',{name:'Лайк',exact:true});const save=page.getByRole('button',{name:'В избранное',exact:true})
      await like.waitFor()
      await page.locator('.shorts-item.active video').evaluate(v=>v.play())
      for(let i=0;i<100&&!pending;i++) await new Promise(r=>setTimeout(r,100))
      assert(pending,'progress response must be held before reactions')
      await like.click();await save.click()
      await page.waitForFunction(()=>Array.from(document.querySelectorAll('button')).filter(b=>['Лайк','В избранное'].includes(b.getAttribute('aria-label'))).every(b=>b.getAttribute('aria-pressed')==='true'))
      assert(liked&&favorite)
      const received=page.waitForResponse(r=>r.url().endsWith('/api/videos/44/progress'))
      pending();await received;await page.waitForTimeout(500)
      assert.equal(await like.getAttribute('aria-pressed'),'true');assert.equal(await save.getAttribute('aria-pressed'),'true')
      console.log(viewport.width, 'late progress response preserved both reactions')
      await context.close()
    }
  }finally{await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1}).finally(()=>{server.close();server.closeAllConnections()})
