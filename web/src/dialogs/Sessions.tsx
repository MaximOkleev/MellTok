import { useEffect, useState } from 'react'
import { RefreshCw } from 'lucide-react'
import { type AccountSession, getSessions, revokeSession, revokeOtherSessions } from '../api/auth-api'
import { getUserErrorMessage } from '../api/errors'

const date = new Intl.DateTimeFormat('ru-RU', {
  day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit'
})

export function Sessions({ sessionKey, busy }: { sessionKey: string; busy: boolean }) {
  const [rows, setRows] = useState<AccountSession[]>([])
  const [refresh, setRefresh] = useState(0)
  const [loading, setLoading] = useState(true)
  const [target, setTarget] = useState<string>()
  const [revoking, setRevoking] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const disabled = busy || loading || revoking

  useEffect(() => {
    const request = new AbortController()
    setLoading(true)
    setTarget(undefined)
    setError('')
    setNotice('')
    getSessions(sessionKey, request.signal).then(result => {
      if (!request.signal.aborted) setRows(result)
    }).catch(err => {
      if (!request.signal.aborted) setError(getUserErrorMessage(err, 'Не удалось загрузить список сеансов.'))
    }).finally(() => {
      if (!request.signal.aborted) setLoading(false)
    })
    return () => request.abort()
  }, [sessionKey, refresh])

  async function end(session?: AccountSession) {
    if (disabled || session?.current || (session?.id ?? 'others') !== target) return
    setRevoking(true)
    setError('')
    setNotice('')
    try {
      if (session) await revokeSession(sessionKey, session)
      else await revokeOtherSessions(sessionKey)
      setRows(items => items.filter(item => session ? item.id !== session.id : item.current))
      setNotice(session ? 'Сеанс завершён.' : 'Остальные сеансы завершены. Вы остались в аккаунте.')
      setTarget(undefined)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось завершить сеанс. Обновите список.'))
    } finally {
      setRevoking(false)
    }
  }

  return <section className="account-sessions" aria-label="Активные сеансы">
    <header>
      <h3>Активные сеансы</h3>
      <button className="icon-btn" type="button" onClick={() => setRefresh(n => n + 1)}
        disabled={disabled} aria-label="Обновить список сеансов"><RefreshCw size={17}/></button>
    </header>
    {loading && <p role="status">Обновляем список…</p>}
    {error && <p role="alert">{error}</p>}
    {notice && <p role="status">{notice}</p>}
    {rows.length > 1 && (target !== 'others'
      ? <button type="button" className="soft" disabled={disabled} onClick={()=>setTarget('others')}>Выйти на других устройствах</button>
      : <div className="session-confirm">
          <p>Оставить только текущий сеанс? На остальных устройствах потребуется войти заново.</p>
          <button type="button" className="soft" disabled={disabled} onClick={()=>setTarget(undefined)}>Отмена</button>
          <button type="button" className="hot" disabled={disabled} onClick={()=>void end()}>Завершить остальные сеансы</button>
        </div>)}
    {rows.map(session => <div key={session.id} className="session-row">
      <div>
        <strong>{session.device || 'Неизвестное устройство'}</strong>
        {session.current && <small>Текущий сеанс</small>}
        <p>Вход {date.format(new Date(session.createdAt))}</p>
        <p>До {date.format(new Date(session.expiresAt))}</p>
      </div>
      {!session.current && (target !== session.id
        ? <button className="soft" type="button" disabled={disabled} onClick={() => setTarget(session.id)}
            aria-label={'Завершить сеанс ' + session.device}>Завершить</button>
        : <div className="session-confirm">
            <p>Завершить этот сеанс?</p>
            <button type="button" className="soft" disabled={disabled} onClick={() => setTarget(undefined)}>Отмена</button>
            <button type="button" className="hot" disabled={disabled} onClick={() => void end(session)}>
              {revoking ? 'Завершаем…' : 'Завершить сеанс'}
            </button>
          </div>)}
    </div>)}
  </section>
}
