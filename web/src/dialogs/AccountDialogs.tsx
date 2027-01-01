import { useState, useEffect } from 'react'
import { Dialog } from './Dialog'
import { passwordRecommendation, usernameHint, type Field } from '../app/account-validation'
import { ProjectLinks, ProjectHelpLink } from './ProjectLinks'
import { isClosedAccess } from '../api/access-mode'
import { Sessions } from './Sessions'
import { FactorSettings } from './FactorSettings'
import { AvatarSettings } from './AvatarSettings'
import { AppearancePicker, AppleButton } from '../ui/Appearance'
import { GlassSwitch, useGlass } from '../ui/Glass'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter, type DialogMode } from '../app/types'
import { type AccountForm } from '../app/useAccountForm'

type Props = {
  auth: Auth | null
  avatar: string | null
  updateAvatar: (file:File|null)=>Promise<void>
  busy: boolean
  message: string
  error: string
  setError: Setter<string>
  dialog: DialogMode | null
  autoNext: boolean
  setAutoNext: Setter<boolean>
  closeDialog: () => void
  form: AccountForm
}

export function AccountDialogs({
  auth, avatar, updateAvatar, busy, message, error, setError, dialog, autoNext, setAutoNext, closeDialog, form
}: Props) {
  const {
    mode, setMode, username, setUsername, password, setPassword, oldPassword, setOldPassword,
    newPassword, setNewPassword, confirmation, setConfirmation, fieldErrors, setFieldErrors,
    submitAuth, deleteMyAccount, changePassword
  } = form
  const [visible, setVisible] = useState(false)
  const authTabs=useGlass('tabs')
  useEffect(()=>setVisible(false), [dialog, mode])
  function clearField(field: Field) {
    setFieldErrors(previous => ({...previous, [field]: undefined}))
  }
  function fieldError(field: Field) {
    return fieldErrors[field] ? <small id={'account-error-'+field} className="account-field-error" role="alert">{fieldErrors[field]}</small> : null
  }
  function fieldA11y(field: Field, hint?: string) {
    return {
      'aria-invalid': Boolean(fieldErrors[field]),
      'aria-describedby': [hint, fieldErrors[field] ? 'account-error-'+field : undefined].filter(Boolean).join(' ') || undefined
    }
  }

  return (
    <>
      {dialog==='login' && <Dialog title={mode==='login'?'Вход в MellTok':'Регистрация'} close={closeDialog} dismissible={!isClosedAccess() || !!auth}>
        <form className="login-form" onSubmit={submitAuth} noValidate={mode==='register'}>
          <div className="auth-switch" ref={authTabs}>
            <button type="button" aria-pressed={mode==='login'} className={mode==='login'?'active':''} onClick={()=>{setMode('login');setError('')}}>Вход</button>
            <button type="button" aria-pressed={mode==='register'} className={mode==='register'?'active':''} onClick={()=>{setMode('register');setError('')}}>Регистрация</button>
          </div>
          <label>Логин<input autoFocus required value={username} onChange={e=>{setUsername(e.target.value);clearField('username')}} placeholder="Ваш логин" autoComplete="username" autoCapitalize="none" spellCheck={false} {...fieldA11y('username', mode==='register'?'username-hint':undefined)}/>
            {mode==='register' && <small id="username-hint">{usernameHint}</small>}
            {fieldError('username')}
          </label>
          <label>Пароль<input required value={password} onChange={e=>{setPassword(e.target.value);clearField('password')}} type={visible?'text':'password'} placeholder="Пароль" autoComplete={mode==='login'?'current-password':'new-password'} {...fieldA11y('password',mode==='register'?'password-hint':undefined)}/>
            {mode==='register' && <small id="password-hint">{passwordRecommendation(password)}</small>}
            {fieldError('password')}
          </label>
          {mode==='register' && <label>Повторите пароль<input required value={confirmation} onChange={e=>{setConfirmation(e.target.value);clearField('confirmation')}} type={visible?'text':'password'} autoComplete="new-password" {...fieldA11y('confirmation')}/>{fieldError('confirmation')}</label>}
          <button type="button" className="subtle" aria-pressed={visible} onClick={()=>setVisible(!visible)}>{visible?'Скрыть пароль':'Показать пароль'}</button>
          {mode==='register' && isClosedAccess() && <label>Код приглашения<input name="invitation" required maxLength={64} autoComplete="off" autoCapitalize="none" spellCheck={false} placeholder="Код от администратора" onChange={()=>clearField('invitation')} {...fieldA11y('invitation')}/>{fieldError('invitation')}</label>}
          {mode==='login' && <label>Код, если подключён второй фактор
            <input name="factor" autoComplete="one-time-code" maxLength={64} autoCapitalize="none" spellCheck={false} placeholder="Из приложения или резервный"/>
          </label>}
          {error && <p role="alert">{error}</p>}
          <AppleButton className="hot" disabled={busy}>{busy?'Подождите…':mode==='login'?'Войти':'Зарегистрироваться'}</AppleButton>
          {!isClosedAccess() && <button type="button" className="subtle" onClick={closeDialog}>Смотреть без входа</button>}
        </form>
        <ProjectHelpLink/>
      </Dialog>}
      {dialog==='about' && <Dialog title="О MellTok" close={closeDialog}><ProjectLinks/></Dialog>}
      {dialog==='appearance' && <Dialog title="Оформление" close={closeDialog}><AppearancePicker standalone/></Dialog>}
      {dialog==='settings' && auth && <Dialog title="Настройки" close={closeDialog}>
        <strong>{auth.username}</strong>
        <AvatarSettings key={'avatar'+auth.sessionKey} username={auth.username} avatar={avatar} updateAvatar={updateAvatar}/>
        <AppearancePicker/>
        <GlassSwitch label="Автопереход к следующему видео" checked={autoNext} toggle={()=>setAutoNext(!autoNext)}/>
        <Sessions key={auth.sessionKey} sessionKey={auth.sessionKey} busy={busy}/>
        {<FactorSettings key={'factor'+auth.sessionKey} sessionKey={auth.sessionKey} username={auth.username}/>}
        <h3>Смена пароля</h3>
        <p>После смены пароля вход сохранится только на этом устройстве.</p>
        <label>Текущий пароль<input value={oldPassword} type={visible?'text':'password'} autoComplete="current-password" onChange={e=>{setOldPassword(e.target.value);clearField('oldPassword')}} {...fieldA11y('oldPassword')}/>{fieldError('oldPassword')}</label>
        <label>Новый пароль<input value={newPassword} type={visible?'text':'password'} autoComplete="new-password" onChange={e=>{setNewPassword(e.target.value);clearField('newPassword')}} {...fieldA11y('newPassword','new-password-hint')}/><small id="new-password-hint">{passwordRecommendation(newPassword)}</small>{fieldError('newPassword')}</label>
        <label>Повторите новый пароль<input value={confirmation} type={visible?'text':'password'} autoComplete="new-password" onChange={e=>{setConfirmation(e.target.value);clearField('confirmation')}} {...fieldA11y('confirmation')}/>{fieldError('confirmation')}</label>
        <button type="button" className="subtle" aria-pressed={visible} onClick={()=>setVisible(!visible)}>{visible?'Скрыть пароли':'Показать пароли'}</button>
        {(error||message)&&<p role="status">{error||message}</p>}
        <AppleButton className="hot" onClick={()=>void changePassword()} disabled={busy}>Изменить пароль</AppleButton>
        <button className="subtle danger" onClick={()=>void deleteMyAccount()} disabled={busy}>Удалить мой аккаунт</button>
      </Dialog>}
      {dialog==='shortcuts' && <Dialog title="Горячие клавиши" close={closeDialog}>
        {Object.entries({'Поиск':'/','Воспроизведение и пауза':'Пробел','Перемотка на 10 секунд':'← →','Громкость или смена Shorts':'↑ ↓','Звук':'M','На весь экран':'F','Кинозал':'T','Лайк':'L','Закрыть':'Esc'}).map(([label,key])=>
          <div className="shortcut" key={key}>{label}<kbd>{key}</kbd></div>)}
      </Dialog>}
    </>
  )
}
