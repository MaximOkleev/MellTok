import { type StudioModel } from './useStudio'
import React, { useEffect, useState } from 'react'
import { apiClient } from '../api/client'
import { readAuth } from '../api/session'

import { InvitationPanel } from './InvitationPanel'
import { isClosedAccess } from '../api/access-mode'

const labels = {
  VIDEO_UPLOAD:'Загрузка видео', VIDEO_EDIT:'Правка видео', VIDEO_ACTIVE:'Публикация видео',
  VIDEO_QUARANTINED:'Карантин видео', VIDEO_HIDDEN:'Скрытие видео', VIDEO_DELETE:'Удаление видео',
  ROLE_ADMIN:'Назначение администратора', ROLE_USER:'Назначение пользователя',
  DELETE_ACCOUNT:'Удаление аккаунта', FACTOR_CONFIRMED:'Подключение второго фактора',
  REVOKE_OTHERS:'Завершение остальных сеансов'
}
type Audit = { id:number, actorId:number, targetId:number, action:keyof typeof labels, occurredAt:string }

function AuditLog() {
  const [rows,setRows] = useState<Audit[]>()
  const [error,setError] = useState(false)
  const [open,setOpen] = useState(false)
  useEffect(()=>{
    const sessionKey = readAuth()?.sessionKey
    if (!sessionKey || !open) return
    const request = new AbortController()
    setRows(undefined)
    setError(false)
    apiClient.request<Audit[]>('GET','/api/admin/users/audit',{sessionKey,signal:request.signal})
      .then(data=>{if(!request.signal.aborted && sessionKey===readAuth()?.sessionKey)setRows(data)})
      .catch(()=>{if(!request.signal.aborted)setError(true)})
    return ()=>request.abort()
  },[open])
  return <details onToggle={event=>setOpen(event.currentTarget.open)}>
    <summary>Журнал аккаунтов и видео · последние 100 действий</summary>
    {error ? <p role="alert">Не удалось загрузить журнал</p> : !rows ? <p>Загрузка…</p> :
      !rows.length ? <p>Событий пока нет</p> : rows.map(row=><p key={row.id}>
        {new Date(row.occurredAt).toLocaleString('ru-RU')} · {labels[row.action]} · инициатор №{row.actorId} · {row.action.startsWith('VIDEO_')?'видео':'аккаунт'} №{row.targetId}
      </p>)}
  </details>
}

export function UsersTab({ userSearch, setUserSearch, filteredUsers, updateUserRole, deleteUser }: StudioModel['users']) {
  return (
    <div className="content-tab-panel">
      <h2>Пользователи</h2>
      <AuditLog/>
      {isClosedAccess() && <InvitationPanel/>}
      <input
          className="users-search"
          value={userSearch}
          onChange={(event: React.ChangeEvent<HTMLInputElement>) => setUserSearch(event.target.value)}
          placeholder="Поиск по username"
      />

      <div className="users-modal-list">
        {filteredUsers.map((user) => (
            <div className="user-modal-row" key={user.id}>
              <div className="user-modal-info">
                <strong>{user.username}</strong>
                <span>{user.role}</span>
              </div>

              <div className="role-switch">
                <button
                    type="button"
                    className={user.role === 'USER' ? 'active' : ''}
                    onClick={() => void updateUserRole(user.id, 'USER')}
                >
                  USER
                </button>

                <button
                    type="button"
                    className={user.role === 'ADMIN' ? 'active' : ''}
                    onClick={() => void updateUserRole(user.id, 'ADMIN')}
                >
                  ADMIN
                </button>
              </div>

              <button className="btn btn-danger" type="button" onClick={() => void deleteUser(user.id)}>
                Удалить
              </button>
            </div>
        ))}

        {filteredUsers.length === 0 && (
            <div className="users-empty">
              Пользователи не найдены.
            </div>
        )}
      </div>
    </div>
  )
}
