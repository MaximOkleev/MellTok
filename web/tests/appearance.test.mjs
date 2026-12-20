import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const source = await readFile(new URL('../src/ui/preferences.ts', import.meta.url), 'utf8')
const {outputText} = ts.transpileModule(source, {
  compilerOptions:{module:ts.ModuleKind.ESNext, target:ts.ScriptTarget.ES2020}
})
const {readAppearance,saveAppearance,effectiveAppearance} =
  await import('data:text/javascript;base64,'+Buffer.from(outputText).toString('base64'))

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
