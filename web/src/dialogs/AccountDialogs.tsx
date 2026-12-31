import { Dialog } from './Dialog'
import { ProjectLinks, ProjectHelpLink } from './ProjectLinks'
import { isClosedAccess } from '../api/access-mode'
import { Sessions } from './Sessions'
import { FactorSettings } from './FactorSettings'
import { AppearancePicker, AppleButton } from '../ui/Appearance'
import { GlassSwitch, useGlass } from '../ui/Glass'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter, type DialogMode } from '../app/types'
import { type AccountForm } from '../app/useAccountForm'

type Props = {
  auth: Auth | null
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
  auth, busy, message, error, setError, dialog, autoNext, setAutoNext, closeDialog, form
}: Props) {
  const {
    mode, setMode, username, setUsername, password, setPassword, oldPassword, setOldPassword,
    newPassword, setNewPassword, submitAuth, deleteMyAccount, changePassword
  } = form
  const authTabs=useGlass('tabs')

  return (
    <>
      {dialog==='login' && <Dialog title={mode==='login'?'Вход в MellTok':'Регистрация'} close={closeDialog} dismissible={!isClosedAccess() || !!auth}>
        <form className="login-form" onSubmit={submitAuth}>
          <div className="auth-switch" ref={authTabs}>
            <button type="button" aria-pressed={mode==='login'} className={mode==='login'?'active':''} onClick={()=>{setMode('login');setError('')}}>Вход</button>
            <button type="button" aria-pressed={mode==='register'} className={mode==='register'?'active':''} onClick={()=>{setMode('register');setError('')}}>Регистрация</button>
          </div>
          <label>Логин<input autoFocus required value={username} onChange={e=>setUsername(e.target.value)} placeholder="Ваш логин" autoComplete="username"/></label>
          <label>Пароль<input required value={password} onChange={e=>setPassword(e.target.value)} type="password" placeholder="Пароль" autoComplete={mode==='login'?'current-password':'new-password'}/></label>
          {mode==='register' && isClosedAccess() && <label>Код приглашения<input name="invitation" required maxLength={64} autoComplete="off" autoCapitalize="none" spellCheck={false} placeholder="Код от администратора"/></label>}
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
        <AppearancePicker/>
        <GlassSwitch label="Автопереход к следующему видео" checked={autoNext} toggle={()=>setAutoNext(!autoNext)}/>
        <Sessions key={auth.sessionKey} sessionKey={auth.sessionKey} busy={busy}/>
        {auth.role==='ADMIN' && <FactorSettings key={'factor'+auth.sessionKey} sessionKey={auth.sessionKey}/>}
        <h3>Смена пароля</h3>
        <p>После смены пароля вход сохранится только на этом устройстве.</p>
        <label>Текущий пароль<input value={oldPassword} type="password" autoComplete="current-password" onChange={e=>setOldPassword(e.target.value)}/></label>
        <label>Новый пароль<input value={newPassword} type="password" autoComplete="new-password" onChange={e=>setNewPassword(e.target.value)}/></label>
        {(error||message)&&<p role="status">{error||message}</p>}
        <AppleButton className="hot" onClick={()=>void changePassword()} disabled={busy||!oldPassword||!newPassword}>Изменить пароль</AppleButton>
        <button className="subtle danger" onClick={()=>void deleteMyAccount()} disabled={busy}>Удалить мой аккаунт</button>
      </Dialog>}
      {dialog==='shortcuts' && <Dialog title="Горячие клавиши" close={closeDialog}>
        {Object.entries({'Поиск':'/','Воспроизведение и пауза':'Пробел','Перемотка на 10 секунд':'← →','Громкость или смена Shorts':'↑ ↓','Звук':'M','На весь экран':'F','Кинозал':'T','Лайк':'L','Закрыть':'Esc'}).map(([label,key])=>
          <div className="shortcut" key={key}>{label}<kbd>{key}</kbd></div>)}
      </Dialog>}
    </>
  )
}
