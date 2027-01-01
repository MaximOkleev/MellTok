import test from 'node:test'
import assert from 'node:assert/strict'
import { moduleUrl, loadSource } from './load-source.mjs'

const errorsUrl = await moduleUrl('api/errors.ts')
const errors = await import(errorsUrl)
const v = await loadSource('app/account-validation.ts', source => source.replace('../api/errors',errorsUrl))

test('registration mirrors login syntax and UTF-8 bcrypt limit', () => {
  assert.equal(v.validateUsername('Максим_1'), undefined)
  assert.ok(v.validateUsername('abc xyz'))
  assert.ok(v.validateUsername('xx'))
  assert.ok(v.validatePassword('я'.repeat(37)))
  assert.equal(v.validatePassword('я'.repeat(36)), undefined)
  assert.ok(v.validatePassword('short'))
  assert.deepEqual(v.validateRegistration('user_1','password123','password123','a'.repeat(43),true),{})
  assert.ok(v.validateRegistration('user_1','password123','different','',true).confirmation)
  assert.ok(v.validateRegistration('user_1','password123','password123','x',true).invitation)
  assert.deepEqual(v.validateRegistration('user_1','password123','password123','',false),{})
})
test('maps distinct registration errors without revealing login identity', () => {
  const err=(status,code,message,details)=>new errors.ApiError(status,code,message,details)
  assert.ok(v.accountError(err(409,'USERNAME_TAKEN',''),'register').fields.username)
  assert.ok(v.accountError(err(403,'INVITATION_INVALID',''),'register').fields.invitation)
  assert.ok(v.accountError(err(400,'VALIDATION_ERROR','',{username:'invalid'}),'register').fields.username)
  assert.deepEqual(v.accountError(err(401,'UNAUTHORIZED','Bad username'),'login'),v.accountError(err(401,'UNAUTHORIZED','Invalid login'),'login'))
  assert.ok(v.accountError(err(400,'OLD_PASSWORD_INVALID',''),'password').fields.oldPassword)
})
test('password change requires confirmation and a different password', () => {
  assert.ok(v.validatePasswordChange('password123','password123','password123').newPassword)
  assert.ok(v.validatePasswordChange('password123','different123','mismatch').confirmation)
  assert.deepEqual(v.validatePasswordChange('password123','different123','different123'),{})
})
