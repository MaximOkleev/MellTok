import { useEffect, useState } from 'react'
import { apiClient } from '../api/client'
import { readAuth } from '../api/session'
import { getUserErrorMessage } from '../api/errors'

type Invitation = { id: number; createdBy: number; createdAt: string; expiresAt: string; maxUses: number;
  usedCount: number; revokedAt?: string | null; revokedBy?: number | null; active: boolean }
type Created = { invitation: Invitation; code: string }

export function InvitationPanel() {
  const sessionKey = readAuth()?.sessionKey
  const [rows, setRows] = useState<Invitation[]>([])
  const [code, setCode] = useState('')
  const [validHours, setValidHours] = useState(24)
  const [maxUses, setMaxUses] = useState(1)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [opened, setOpened] = useState(false)
  const [copied, setCopied] = useState(false)
  function alive() { return !!sessionKey && readAuth()?.sessionKey === sessionKey }
  useEffect(() => {
    setCode(''); setRows([]); setError(''); setCopied(false)
    if (!sessionKey || !opened) return
    const controller = new AbortController()
    void apiClient.request<Invitation[]>('GET', '/api/admin/invitations', { sessionKey, signal: controller.signal })
      .then(result => { if (!controller.signal.aborted && alive()) setRows(result) })
      .catch(err => { if (!controller.signal.aborted && alive()) setError(getUserErrorMessage(err, 'Не удалось получить приглашения')) })
    return () => controller.abort()
  }, [sessionKey, opened])
  async function create() {
    if (!sessionKey || busy) return
    setBusy(true);setError('');setCode('');setCopied(false)
    try {
      const result = await apiClient.request<Created>('POST', '/api/admin/invitations', { sessionKey, body: { validHours, maxUses } })
      if (alive()) { setRows(old => [result.invitation, ...old].slice(0,200));setCode(result.code) }
    } catch (err) { if (alive()) setError(getUserErrorMessage(err, 'Не удалось создать приглашение')) }
    finally { setBusy(false) }
  }
  async function revoke(id: number) {
    if (!sessionKey || busy) return
    setBusy(true);setError('');setCode('');setCopied(false)
    try {
      const result = await apiClient.request<Invitation>('POST', `/api/admin/invitations/${id}/revoke`, { sessionKey })
      if (alive()) setRows(old => old.map(row => row.id === id ? result : row))
    } catch (err) { if (alive()) setError(getUserErrorMessage(err, 'Не удалось отозвать приглашение')) }
    finally { setBusy(false) }
  }
  return <details onToggle={event=>setOpened(event.currentTarget.open)}>
    <summary>Приглашения в закрытую группу</summary>
    <p>Код отображается только при создании. Передавайте его лично. Отзыв кода не завершает уже зарегистрированные сеансы.</p>
    <label>Срок (часов) <input aria-label="Срок приглашения" type="number" min="1" max="168" value={validHours} onChange={e=>setValidHours(Number(e.target.value))}/></label>
    <label>Использований <input aria-label="Использований приглашения" type="number" min="1" max="20" value={maxUses} onChange={e=>setMaxUses(Number(e.target.value))}/></label>
    <button className="btn btn-primary" disabled={busy || !Number.isInteger(validHours) || validHours < 1 || validHours > 168 || !Number.isInteger(maxUses) || maxUses < 1 || maxUses > 20} onClick={()=>void create()}>Создать приглашение</button>
    {code && <div><label>Новый код <input aria-label="Новый код приглашения" readOnly value={code} onFocus={e=>e.currentTarget.select()}/></label>
      <button className="btn" onClick={()=>void navigator.clipboard.writeText(code).then(()=>setCopied(true)).catch(()=>setError('Скопируйте код вручную'))}>{copied?'Скопировано':'Копировать код'}</button>
      <button className="btn" onClick={()=>setCode('')}>Скрыть код</button></div>}
    {error && <p role="alert">{error}</p>}
    {rows.map(row=><p key={row.id}>№{row.id} · {row.usedCount}/{row.maxUses} · до {new Date(row.expiresAt).toLocaleString('ru-RU')} · {row.active?'Активно':row.revokedAt?'Отозвано':'Неактивно'} {row.active && <button className="btn btn-danger" disabled={busy} onClick={()=>void revoke(row.id)}>Отозвать</button>}</p>)}
  </details>
}
