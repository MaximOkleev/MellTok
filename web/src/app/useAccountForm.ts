import React, { useEffect, useRef, useState, type RefObject } from 'react'
import { isApiError, getUserErrorMessage } from '../api/errors'
import {
  deleteOwnAccount, changeUserPassword, loginUser, registerUser, type AuthResponse as Auth
} from '../api/auth-api'
import { type Setter, type DialogMode, type LoginIntent } from './types'
import { saveAuth } from '../api/session'
import { isClosedAccess } from '../api/access-mode'
import { accountError, validateRegistration, validatePasswordChange, type FieldErrors } from './account-validation'

type Options = {
  auth: Auth | null
  setAuth: Setter<Auth | null>
  sessionKeyRef: RefObject<string | undefined>
  busy: boolean
  setBusy: Setter<boolean>
  setMessage: Setter<string>
  setError: Setter<string>
  setDialog: Setter<DialogMode | null>
  searchTimerRef: RefObject<number | undefined>
  leaveSection: () => void
  logout: () => void
  onSignedIn: (account: Auth, intent: LoginIntent, path: string, register: boolean) => Promise<void>
}

export function useAccountForm({
  auth, setAuth, sessionKeyRef, busy, setBusy, setMessage, setError, setDialog, searchTimerRef,
  leaveSection, logout, onSignedIn
}: Options) {
  const [mode, setMode] = useState<'login' | 'register'>('login')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [oldPassword, setOldPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({})

  useEffect(() => {
    setFieldErrors({})
    setConfirmation('')
  }, [mode, auth?.sessionKey])

  const loginIntent = useRef<LoginIntent>('profile')
  const loginPath = useRef('/')

  useEffect(() => {
    setOldPassword('')
    setNewPassword('')
    setPassword('')
  }, [auth?.sessionKey])

  async function submitAuth(event: React.FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault()
    const invitation = String(new FormData(event.currentTarget).get('invitation') || '').trim()
    setFieldErrors({})
    if (mode === 'register') {
      const validation = validateRegistration(username, password, confirmation, invitation, isClosedAccess())
      if (Object.keys(validation).length) {
        setFieldErrors(validation)
        setError('Проверьте отмеченные поля.')
        return
      }
    }
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const nextAuth = mode === 'register'
          ? await registerUser(username, password, invitation || undefined)
          : await loginUser(username, password, String(new FormData(event.currentTarget).get('factor') || '').trim() || undefined)
      await onSignedIn(nextAuth, loginIntent.current, loginPath.current, mode === 'register')
      setPassword('')
      setConfirmation('')

      setMessage(mode === 'register' ? 'Регистрация выполнена.' : 'Вход выполнен.')
    } catch (err) {
      const failure = accountError(err, mode)
      setFieldErrors(failure.fields)
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  async function deleteMyAccount(): Promise<void> {
    if (!auth?.sessionKey || busy) return
    if (!window.confirm('Удалить свой аккаунт навсегда? История, избранное и настройки будут удалены. Отменить это действие нельзя.')) return
    const sessionKey = auth.sessionKey
    setBusy(true)
    setError('')
    try {
      await deleteOwnAccount(sessionKey)
      if (sessionKeyRef.current !== sessionKey) return
      sessionKeyRef.current = undefined
      logout()
      setMessage('Ваш аккаунт удалён.')
    } catch (err) {
      setError(isApiError(err) && err.status === 409
        ? 'Нельзя удалить последнего администратора. Сначала назначьте другого администратора.'
        : getUserErrorMessage(err, 'Не удалось удалить аккаунт'))
    } finally {
      setBusy(false)
    }
  }

  async function changePassword(): Promise<void> {
    if (!auth?.sessionKey) {
      setError('Сначала войдите.')
      return
    }

    const validation = validatePasswordChange(oldPassword, newPassword, confirmation)
    setFieldErrors(validation)
    if (Object.keys(validation).length) {
      setError('Проверьте отмеченные поля.')
      return
    }
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const nextAuth = await changeUserPassword(auth.sessionKey, oldPassword, newPassword)
      if (sessionKeyRef.current !== auth.sessionKey) return
      sessionKeyRef.current = nextAuth.sessionKey
      setAuth(nextAuth)
      saveAuth(nextAuth)
      setOldPassword('')
      setNewPassword('')
      setConfirmation('')
      setMessage('Пароль изменён. Все прежние сеансы завершены. На этом устройстве начат новый сеанс.')
    } catch (err) {
      const failure = accountError(err, 'password')
      setFieldErrors(failure.fields)
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  function askLogin(intent: LoginIntent='profile', path='/') {
    window.clearTimeout(searchTimerRef.current)
    loginIntent.current=intent
    loginPath.current=path
    setMode('login')
    setPassword('')
    setError('')
    setMessage('')
    setDialog('login')
  }

  function closeDialog(){
    setError('')
    setDialog(null)
    setPassword('')
    setOldPassword('')
    setNewPassword('')
    setConfirmation('')
    setFieldErrors({})
    if(location.pathname==='/settings') leaveSection()
  }

  return {
    askLogin, closeDialog,
    form: {
      mode, setMode, username, setUsername, password, setPassword, oldPassword, setOldPassword,
      newPassword, setNewPassword, confirmation, setConfirmation, fieldErrors, setFieldErrors,
      submitAuth, deleteMyAccount, changePassword
    }
  }
}

export type AccountForm = ReturnType<typeof useAccountForm>['form']
