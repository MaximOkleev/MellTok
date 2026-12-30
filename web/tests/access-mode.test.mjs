import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const policy = await loadSource('api/access-mode.ts', source => source.replace("import { apiClient } from './client'", 'const apiClient={request:(...args)=>globalThis.__accessRequest(...args)}'))

test('closed policy defaults to deny and only a verified open configuration enables offline access', async t => {
  const saved = new Map()
  const previous = Object.getOwnPropertyDescriptors(globalThis)
  for (const [name,value] of Object.entries({window:{setTimeout,clearTimeout},localStorage:{setItem:(k,v)=>saved.set(k,v)}})) {
    Object.defineProperty(globalThis,name,{value,configurable:true})
    t.after(()=>previous[name]?Object.defineProperty(globalThis,name,previous[name]):delete globalThis[name])
  }
  t.after(()=>delete globalThis.__accessRequest)
  assert.equal(policy.offlineAllowed(),false)
  globalThis.__accessRequest=async()=>({closedAccess:false,offlineAllowed:true})
  await policy.loadAccessMode()
  assert.equal(policy.offlineAllowed(),true)
  assert.equal(saved.get('melltok_access_mode'),'open')
  globalThis.__accessRequest=async()=>({closedAccess:true,offlineAllowed:false})
  await policy.loadAccessMode()
  assert.equal(policy.isClosedAccess(),true)
  assert.equal(saved.get('melltok_access_mode'),'closed')
  globalThis.__accessRequest=async()=>({closedAccess:false})
  await policy.loadAccessMode()
  assert.equal(policy.offlineAllowed(),false)
  globalThis.__accessRequest=async()=>{throw Error('offline')}
  await policy.loadAccessMode()
  assert.equal(policy.isClosedAccess(),true)
})
