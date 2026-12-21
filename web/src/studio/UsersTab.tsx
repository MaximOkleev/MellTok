import { type StudioModel } from './useStudio'
import React from 'react'

export function UsersTab({ userSearch, setUserSearch, filteredUsers, updateUserRole, deleteUser }: StudioModel['users']) {
  return (
    <div className="content-tab-panel">
      <h2>Пользователи</h2>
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
