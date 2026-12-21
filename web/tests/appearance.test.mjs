import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource } from './load-source.mjs'

const { readAppearance, saveAppearance, effectiveAppearance } = await loadSource('ui/preferences.ts')

test('appearance survives reloads and ignores unknown saved values', t=>{
  const data = new Map()
  globalThis.window = {localStorage:{getItem:key=>data.get(key),setItem:(key,value)=>data.set(key,value)}}
  t.after(()=>{delete globalThis.window})
  assert.equal(readAppearance(),'glass')
  for (const mode of ['classic','light','glass']) {
    saveAppearance(mode)
    assert.equal(readAppearance(),mode)
  }
  data.set('melltok_appearance','invalid')
  assert.equal(readAppearance(),'glass')
})

test('blocked browser storage leaves the interface usable', t=>{
  globalThis.window = {get localStorage(){throw new Error('disabled')}}
  t.after(()=>{delete globalThis.window})
  assert.doesNotThrow(()=>saveAppearance('classic'))
  assert.equal(readAppearance(),'glass')
})

test('system preferences limit effects without upgrading a lighter choice', ()=>{
  for (const mode of ['classic','light','glass']) {
    assert.equal(effectiveAppearance(mode,false,false),mode)
    assert.equal(effectiveAppearance(mode,true,false),'classic')
    assert.equal(effectiveAppearance(mode,true,true),'classic')
    assert.equal(effectiveAppearance(mode,false,true),mode==='glass'?'light':mode)
  }
})
