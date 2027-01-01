import test from 'node:test'
import assert from 'node:assert/strict'
import qrcode from 'qrcode-generator'
import { loadSource } from './load-source.mjs'
const {factorUri}=await loadSource('app/factor-qr.ts')
test('TOTP QR is created locally and percent encodes account identity',()=>{
  const uri=factorUri('Максим/тест?x','ABCDEF234567')
  const parsed=new URL(uri)
  assert.equal(parsed.protocol,'otpauth:')
  assert.equal(decodeURIComponent(parsed.pathname),'/MellTok:Максим/тест?x')
  assert.equal(parsed.searchParams.get('secret'),'ABCDEF234567')
  assert.equal(parsed.searchParams.get('period'),'30')
  const qr=qrcode(0,'M')
  qr.addData(uri);qr.make()
  assert.match(qr.createDataURL(5,20),/^data:image\/gif;base64,/)
})
