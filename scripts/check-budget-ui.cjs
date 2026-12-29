// Run only with the disposable stage 39 Compose project name.
const {execFileSync} = require('node:child_process')
const {chromium} = require('playwright')
const assert = require('node:assert/strict')
const project = process.argv[2]
assert.match(project, /^mt39_[a-f0-9]{14}$/)
const docker = (...args) => execFileSync('docker',args,{encoding:'utf8'}).trim()
const id = docker('ps','-q','--filter','label=com.docker.compose.project='+project,
  '--filter','label=com.docker.compose.service=web')
assert.match(id,/^[a-f0-9]{12}$/)
const port = docker('port',id,'80/tcp')
assert.match(port,/^127\.0\.0\.1:\d+$/)
const origin = 'http://'+port
;(async()=>{
  const browser = await chromium.launch({channel:'chrome',args:['--mute-audio']})
  try {
    for(const [width,height] of [[1440,900],[390,844]]){
      const ctx = await browser.newContext({viewport:{width,height},isMobile:width<600,hasTouch:width<600})
      const errors = []
      let page = await ctx.newPage()
      page.on('pageerror',e=>errors.push(e.message))
      await page.goto(origin+'/shorts/1')
      const video = '.shorts-item.active video'
      const ready = async old=>page.waitForFunction(({video,old})=>{
        const el=document.querySelector(video)
        return el && el.currentSrc && el.currentSrc!==old && el.readyState>=2
      },{video,old},{timeout:20000})
      await ready('')
      await page.waitForFunction(()=>navigator.serviceWorker.controller!==null)
      // Change bytes only in this disposable web container. No production files or host mounts.
      assert.equal(docker('inspect','-f','{{len .Mounts}}',id),'0')
      docker('exec',id,'sh','-ec','echo "// stage 39 '+width+'" >> /usr/share/nginx/html/sw.js')
      await page.evaluate(async()=>{await (await navigator.serviceWorker.ready).update()})
      await page.waitForFunction(async()=>!!(await navigator.serviceWorker.ready).waiting,null,{timeout:15000})
      await page.close()
      page=await ctx.newPage()
      page.on('pageerror',e=>errors.push(e.message))
      await page.goto(origin+'/shorts/1')
      await ready('')
      await page.waitForFunction(async()=>{
        const r=await navigator.serviceWorker.ready
        return navigator.serviceWorker.controller===r.active && r.active.state==='activated' && !r.waiting
      },null,{timeout:15000})
      const times = []
      for(let i=0;i<5;i++){
        const old=await page.locator(video).evaluate(v=>v.currentSrc)
        const start=Date.now()
        await page.locator('.shorts-position button[aria-label="Следующее видео"]').click()
        await ready(old)
        times.push(Date.now()-start)
      }
      await page.reload()
      await ready('')
      await ctx.setOffline(true)
      await page.goto(origin+'/watch/2')
      assert.match(await page.locator('body').innerText(),/Нет соединения с MellTok/)
      await ctx.setOffline(false)
      await page.goto(origin+'/search?q=synthetic')
      await page.locator('.search-coverage').waitFor()
      await page.locator('video').first().waitFor({state:'attached'})
      assert.deepEqual(errors,[])
      console.log(JSON.stringify({width,height,switchMs:times,updateActivated:true,offline:true,search:true}))
      await ctx.close()
    }
  } finally {await browser.close()}
})().catch(err=>{console.error(err);process.exitCode=1})
