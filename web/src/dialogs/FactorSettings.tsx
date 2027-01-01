import { useEffect, useState, type FormEvent } from 'react'
import { apiClient } from '../api/client'
import qrcode from 'qrcode-generator'
import { factorUri } from '../app/factor-qr'

function SetupQr({username,secret}: {username:string;secret:string}) {
  const qr = qrcode(0,'M')
  qr.addData(factorUri(username,secret))
  qr.make()
  return <img alt="QR-код настройки второго фактора" src={qr.createDataURL(5,20)} style={{maxWidth:'min(100%,240px)',height:'auto',alignSelf:'center'}}/>
}

type Setup = { secret: string; codes: string[] }
type Status = { enabled: boolean; available: boolean }

export function FactorSettings({sessionKey,username}: {sessionKey: string;username:string}) {
  const [status,setStatus] = useState<Status>()
  const [setup,setSetup] = useState<Setup>()
  const [message,setMessage] = useState('')
  const [busy,setBusy] = useState(false)
  const [disabling,setDisabling] = useState(false)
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
    if (busy || !status || (!status.available && !disabling)) return
    const form = event.currentTarget
    const body = Object.fromEntries(new FormData(form))
    setBusy(true)
    setMessage('')
    try {
      if (disabling) {
        await apiClient.request('POST','/api/auth/factor/disable',{sessionKey,body})
        form.reset()
        setStatus({...status,enabled:false})
        setDisabling(false)
        setMessage('Второй фактор отключён. Остальные сеансы завершены.')
      } else if (!setup) {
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
  if (!status) return null
  if (!status.available && !status.enabled) return <section><h3>Двухфакторная аутентификация</h3><p>Настройка пока недоступна на сервере.</p></section>
  return <section>
    <h3>Второй фактор · {status.enabled?'включён':'выключен'}</h3>
    <p>Второй фактор защищает вход дополнительным кодом из приложения-аутентификатора. Это не SMS и не код приглашения.</p>
    <form className="login-form" onSubmit={submit} key={setup?'confirm':disabling?'disable':'prepare'}>
      {disabling ? <>
        <p>Отключение уменьшит защиту аккаунта. Подтвердите пароль и действующий или резервный код.</p>
        <label>Текущий пароль<input name="password" type="password" autoComplete="current-password" required/></label>
        <label>Текущий или резервный код<input name="factor" autoComplete="one-time-code" autoCapitalize="none" required/></label>
        <button className="hot" disabled={busy}>Подтвердить отключение</button>
        <button type="button" className="subtle" disabled={busy} onClick={()=>setDisabling(false)}>Отмена</button>
      </> : setup ? <>
        <p>Отсканируйте QR-код в приложении-аутентификаторе. Код создаётся только на устройстве. Ключ для настройки действует 5 минут.</p>
        <SetupQr username={username} secret={setup.secret}/>
        <details><summary>Ввести ключ вручную</summary><code style={{overflowWrap:'anywhere'}}>{setup.secret}</code></details>
        <p>Сохраните одноразовые резервные коды отдельно от телефона. После подтверждения они исчезнут с экрана.</p>
        {setup.codes.map(code=><code key={code}>{code}</code>)}
        <label>Код из приложения<input required pattern="[0-9]{6}" inputMode="numeric" name="factor" autoComplete="one-time-code"/></label>
        <label><input type="checkbox" required/> Коды сохранены. Завершить остальные сеансы.</label>
        <button className="hot" disabled={busy}>Подтвердить подключение</button>
        <button type="button" disabled={busy} onClick={()=>setSetup(undefined)}>Отмена</button>
      </> : <>
        <label>Пароль для настройки<input type="password" autoComplete="current-password" name="password" required/></label>
        {status.enabled && <label>Текущий или резервный код<input name="factor" required autoComplete="one-time-code" autoCapitalize="none"/></label>}
        <button className="soft" disabled={busy || !status.available}>{status.enabled?'Заменить ключ и коды':'Подключить приложение'}</button>
        {status.enabled && <button type="button" className="subtle danger" disabled={busy} onClick={()=>setDisabling(true)}>Отключить второй фактор</button>}
      </>}
    </form>
    {message && <p role="status">{message}</p>}
  </section>
}
