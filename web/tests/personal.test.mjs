import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { loadSource } from './load-source.mjs'

const { readRoute } = await loadSource('site/navigation.ts')
const { reorderVideos, afterMove, collectionResumeWriter } = await loadSource('feed/collection.ts')
test('collection filter keeps server order and accepts partial words in any order', async()=>{
  const {filterCollections}=await loadSource('feed/collection.ts')
  const rows=[{name:'Мой полёт'},{name:'Горы'},{name:'Полёты домой'}]
  assert.deepEqual(filterCollections(rows,'  ПОЛЕТ мой '),[rows[0],rows[2]])
  assert.equal(filterCollections(rows,' '),rows)
})

const route = path => readRoute(new URL(path, 'https://example.test'))
const asset = path => readFile(new URL('../public/'+path, import.meta.url))

test('collection and interest routes accept only valid identifiers', () => {
  assert.deepEqual(route('/collections/12'), {kind:'collection',id:12,resume:false})
  assert.deepEqual(route('/collections/12?resume=true'), {kind:'collection',id:12,resume:true})
  assert.equal(route('/collections/12?resume=anything').resume,false)
  assert.equal(route('/collections').dialog, 'collections')
  assert.equal(route('/interests').dialog, 'interests')
  for (const id of ['0','-1','1.5','9999999999999999999']) assert.equal(route('/collections/'+id).kind,'unknown')
})

test('collection order swaps only loaded neighbors without mutating saved pages',()=>{
  const videos=[{id:1},{id:2},{id:3}]
  assert.deepEqual(reorderVideos(videos,2,'up'),[{id:2},{id:1},{id:3}])
  assert.deepEqual(reorderVideos(videos,2,'down'),[{id:1},{id:3},{id:2}])
  for(const [id,direction] of [[1,'up'],[3,'down'],[4,'down']]){
    assert.equal(reorderVideos(videos,id,direction),videos)
  }
  assert.deepEqual(videos,[{id:1},{id:2},{id:3}])
})

test('moving the selected video chooses a neighbor or an empty collection',()=>{
  const videos=[{id:1},{id:2},{id:3}]
  assert.equal(afterMove(videos,2),3)
  assert.equal(afterMove(videos,3),2)
  assert.equal(afterMove([{id:1}],1),null)
  assert.equal(afterMove(videos,99),null)
})

test('resume writes stay in playback order, deduplicate repeats and retry a failed write',async()=>{
  const calls=[]
  const save=collectionResumeWriter(async (session,id,video)=>{
    calls.push([session,id,video])
    if(video===1)await new Promise(resolve=>setTimeout(resolve,10))
    if(video===2&&calls.length===2)throw new Error('offline')
  })
  await Promise.all([save('a',12,1),save('a',12,1),save('a',12,2)])
  await save('a',12,2)
  await save('a',12,2)
  await save('a',13,2)
  await save('b',13,2)
  assert.deepEqual(calls,[['a',12,1],['a',12,2],['a',12,2],['a',13,2],['b',13,2]])
})

test('standalone manifest references real square icons', async () => {
  const data=JSON.parse(await asset('manifest.webmanifest'))
  assert.equal(data.display,'standalone')
  assert.equal(data.start_url,'/')
  assert.ok(data.icons.some(i=>i.purpose==='maskable'))
  for(const icon of data.icons){
    const bytes=await asset(icon.src.slice(1))
    assert.equal(bytes.readUInt32BE(0),0x89504e47)
    assert.equal(bytes.readUInt32BE(16)+'x'+bytes.readUInt32BE(20),icon.sizes)
  }
})

test('service worker caches only static offline assets and bypasses API and ranges',async()=>{
  const events={}
  const origin='https://example.test'
  let added=[]
  const caches={open:async()=>({addAll:files=>{added=Array.from(files)}}),match:async path=>path}
  vm.runInNewContext(String(await asset('sw.js')),{
    self:{location:{origin},addEventListener:(name,fn)=>{events[name]=fn}},
    caches, URL, fetch:async()=>{throw Error('offline')}
  })
  let installing
  events.install({waitUntil:value=>{installing=value}})
  await installing
  assert.deepEqual(added,['/offline.html','/mell-192.png','/offline.js'])
  function handle(path,method='GET',range=false,mode='navigate'){
    let result
    const request={method,url:origin+path,mode,headers:{has:()=>range}}
    events.fetch({request,respondWith:p=>{result=p}})
    return result
  }
  assert.equal(handle('/api/me/collections'),undefined)
  assert.equal(handle('/api/videos/1/file'),undefined)
  assert.equal(handle('/media','GET',true),undefined)
  assert.equal(handle('/','POST'),undefined)
  assert.equal(await handle('/collections/42'),'/offline.html')
  assert.equal(await handle('/offline.js','GET',false,'no-cors'),'/offline.js')
})
