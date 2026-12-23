import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { loadSource } from './load-source.mjs'

const { readRoute } = await loadSource('site/navigation.ts')
const route = path => readRoute(new URL(path, 'https://example.test'))
const asset = path => readFile(new URL('../public/'+path, import.meta.url))

test('collection and interest routes accept only valid identifiers', () => {
  assert.deepEqual(route('/collections/12'), {kind:'collection',id:12})
  assert.equal(route('/collections').dialog, 'collections')
  assert.equal(route('/interests').dialog, 'interests')
  for (const id of ['0','-1','1.5','9999999999999999999']) assert.equal(route('/collections/'+id).kind,'unknown')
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
  assert.deepEqual(added,['/offline.html','/mell-192.png'])
  function handle(path,method='GET',range=false){
    let result
    const request={method,url:origin+path,mode:'navigate',headers:{has:()=>range}}
    events.fetch({request,respondWith:p=>{result=p}})
    return result
  }
  assert.equal(handle('/api/me/collections'),undefined)
  assert.equal(handle('/api/videos/1/file'),undefined)
  assert.equal(handle('/media','GET',true),undefined)
  assert.equal(handle('/','POST'),undefined)
  assert.equal(await handle('/collections/42'),'/offline.html')
})
