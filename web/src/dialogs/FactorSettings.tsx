import { useEffect, useState, type FormEvent } from 'react'
import { apiClient } from '../api/client'

type Setup = { secret: string; codes: string[] }
type Status = { enabled: boolean; available: boolean }

export function FactorSettings({sessionKey}: {sessionKey: string}) {
  const [status,setStatus] = useState<Status>()
  const [setup,setSetup] = useState<Setup>()
  const [message,setMessage] = useState('')
  const [busy,setBusy] = useState(false)
  useEffect(()=>{
    const request = new AbortController()
    apiClient.request<Status>('GET','/api/auth/factor',{sessionKey,signal:request.signal})
      .then(setStatus).catch(()=>{})
    return ()=>request.abort()
  },[sessionKey])
  useEffect(()=>{
    if (!setup) return
    const timeout = setTimeout(()=>{setSetup(undefined);setMessage('Срок настройки истёк. Начните заново.')},300000)
    return ()=>clearTimeout(timeout)
  },[setup])

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || !status?.available) return
    const form = event.currentTarget
    const body = Object.fromEntries(new FormData(form))
    setBusy(true)
    setMessage('')
    try {
      if (!setup) {
        const data = await apiClient.request<Setup>('POST','/api/auth/factor/setup',{sessionKey,body})
        form.reset()
        setSetup(data)
      } else {
        await apiClient.request('POST','/api/auth/factor/confirm',{sessionKey,body})
        setStatus({...status,enabled:true})
        setSetup(undefined)
        setMessage('Второй фактор включён. Для следующего входа дождитесь нового кода.')
      }
    } catch {
      setMessage('Не удалось подтвердить настройку. Проверьте данные и соединение.')
    } finally {setBusy(false)}
  }
  if (!status?.available) return null
  return <section>
    <h3>Второй фактор · {status.enabled?'включён':'выключен'}</h3>
    <form className="login-form" onSubmit={submit} key={setup?'confirm':'prepare'}>
      {setup ? <>
        <p>Добавьте MellTok в приложение-аутентификатор вручную. Ключ действует для настройки 5 минут.</p>
        <code style={{overflowWrap:'anywhere'}}>{setup.secret}</code>
        <p>Сохраните одноразовые резервные коды отдельно от телефона. После подтверждения они исчезнут с экрана.</p>
        {setup.codes.map(code=><code key={code}>{code}</code>)}
        <label>Код из приложения<input required pattern="[0-9]{6}" inputMode="numeric" name="factor" autoComplete="one-time-code"/></label>
        <label><input type="checkbox" required/> Коды сохранены. Завершить остальные сеансы.</label>
        <button className="hot" disabled={busy}>Подтвердить подключение</button>
        <button type="button" disabled={busy} onClick={()=>setSetup(undefined)}>Отмена</button>
      </> : <>
        <label>Пароль для настройки<input type="password" autoComplete="current-password" name="password" required/></label>
        {status.enabled && <label>Текущий или резервный код<input name="factor" required autoComplete="one-time-code" autoCapitalize="none"/></label>}
        <button className="soft" disabled={busy}>{status.enabled?'Заменить ключ и коды':'Подключить приложение'}</button>
      </>}
    </form>
    {message && <p role="status">{message}</p>}
  </section>
}
