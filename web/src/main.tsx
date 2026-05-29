import React, { useEffect, useMemo, useState } from 'react'
import { createRoot } from 'react-dom/client'
import './style.css'
import avatar from './assets/avatar.svg'

type Role = 'ADMIN' | 'USER'

type Auth = {
  token: string
  username: string
  role: Role
  expiresAt?: number
}

type Video = {
  id: number
  url: string
  telegramMessageId: number | null
  caption: string | null
  views: number
  likes: number
  durationSec: number | null
  createdAt: string
  likedByMe?: boolean
  viewedByMe?: boolean
  category?: string | null
  tags?: string | null
}

type AdminUser = {
  id: number
  username: string
  role: Role
  createdAt: string
}

const STORAGE_KEY = 'tgfeed_auth'

function readAuth(): Auth | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return null

    const auth = JSON.parse(raw) as Auth
    if (auth.expiresAt && Date.now() / 1000 > auth.expiresAt) {
      localStorage.removeItem(STORAGE_KEY)
      return null
    }

    return auth
  } catch {
    return null
  }
}

function saveAuth(auth: Auth | null): void {
  if (auth) localStorage.setItem(STORAGE_KEY, JSON.stringify(auth))
  else localStorage.removeItem(STORAGE_KEY)
}

async function readError(response: Response): Promise<string> {
  const text = await response.text()
  if (!text) return `${response.status} ${response.statusText}`

  try {
    const json = JSON.parse(text) as { error?: string; message?: string }
    return json.error || json.message || text
  } catch {
    return text
  }
}

function api(path: string, init: RequestInit = {}, token?: string): Promise<Response> {
  const headers = new Headers(init.headers)

  if (init.body !== undefined && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }

  if (token) headers.set('Authorization', `Bearer ${token}`)

  return fetch(path, { ...init, headers })
}

function formatDuration(value: number | null): string {
  if (value == null || Number.isNaN(value) || value <= 0) return '—'
  const minutes = Math.floor(value / 60)
  const seconds = value % 60
  return `${minutes}:${String(seconds).padStart(2, '0')}`
}

function getDuration(video: Video, localDurations: Record<number, number>): string {
  return formatDuration(localDurations[video.id] ?? video.durationSec)
}

function clip(text: string | null | undefined, size = 84): string {
  if (!text) return 'Без подписи'
  return text.length > size ? `${text.slice(0, size - 1)}…` : text
}

function smartTitle(video: Video): string {
  const text = video.caption?.trim()
  if (text && text.length > 3) return clip(text, 54)
  return `Видео #${video.telegramMessageId ?? video.id}`
}

function mediaUrl(source: string): string {
  if (/^https?:\/\//i.test(source)) return source
  if (source.startsWith('/')) return source
  return `/${source}`
}

function App() {
  const [auth, setAuth] = useState<Auth | null>(() => readAuth())
  const [mode, setMode] = useState<'login' | 'register'>('login')
  const [username, setUsername] = useState('admin')
  const [password, setPassword] = useState('admin123')
  const [oldPassword, setOldPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [videos, setVideos] = useState<Video[]>([])
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [localDurations, setLocalDurations] = useState<Record<number, number>>({})
  const [search, setSearch] = useState('')
  const [showUsers, setShowUsers] = useState(false)
  const [adminUsers, setAdminUsers] = useState<AdminUser[]>([])
  const [editCaption, setEditCaption] = useState('')
  const [editCategory, setEditCategory] = useState('')
  const [editTags, setEditTags] = useState('')

  const selectedVideo = useMemo(
    () => videos.find((video) => video.id === selectedId) ?? videos[0] ?? null,
    [videos, selectedId]
  )

  useEffect(() => {
    void loadFeed()
  }, [])

  useEffect(() => {
    if (!selectedVideo) return
    setEditCaption(selectedVideo.caption ?? '')
    setEditCategory(selectedVideo.category ?? '')
    setEditTags(selectedVideo.tags ?? '')
  }, [selectedVideo?.id])

  useEffect(() => {
    if (!selectedVideo || !auth?.token || selectedVideo.viewedByMe) return

    const id = selectedVideo.id

    setVideos((current) =>
      current.map((video) =>
        video.id === id ? { ...video, views: video.views + 1, viewedByMe: true } : video
      )
    )

    void api(`/api/videos/${id}/view`, { method: 'POST' }, auth.token)
      .then(async (response) => {
        if (!response.ok) return
        const updated = (await response.json()) as Video
        setVideos((current) =>
          current.map((video) => (video.id === id ? { ...video, ...updated } : video))
        )
      })
      .catch(() => undefined)
  }, [selectedVideo?.id, auth?.token])

  async function loadFeed(): Promise<void> {
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const endpoint = search.trim()
        ? `/api/videos/search?q=${encodeURIComponent(search.trim())}&limit=8`
        : '/api/videos/feed?limit=8'

      const response = await api(endpoint, {}, auth?.token)
      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)

      if (nextVideos.length === 0) {
        setMessage(auth?.role === 'ADMIN'
          ? 'Лента пока пустая. Нажмите «Загрузить из Telegram».'
          : 'Лента пока пустая.')
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить ленту')
    } finally {
      setBusy(false)
    }
  }

  async function submitAuth(event: React.FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault()
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const url = mode === 'register' ? '/api/auth/register' : '/api/auth/login'

      const response = await api(url, {
        method: 'POST',
        body: JSON.stringify({ username, password })
      })

      if (!response.ok) throw new Error(await readError(response))

      const nextAuth = (await response.json()) as Auth
      setAuth(nextAuth)
      saveAuth(nextAuth)

      await loadFeed()
      setMessage(mode === 'register' ? 'Регистрация выполнена.' : 'Вход выполнен.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Ошибка авторизации')
    } finally {
      setBusy(false)
    }
  }

  function logout(): void {
    saveAuth(null)
    setAuth(null)
    setMessage('Сессия очищена.')
    setError('')
  }

  async function changePassword(): Promise<void> {
    if (!auth?.token) {
      setError('Сначала войдите.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api('/api/auth/change-password', {
        method: 'POST',
        body: JSON.stringify({ oldPassword, newPassword })
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      const nextAuth = (await response.json()) as Auth
      setAuth(nextAuth)
      saveAuth(nextAuth)
      setOldPassword('')
      setNewPassword('')
      setMessage('Пароль изменён.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось изменить пароль')
    } finally {
      setBusy(false)
    }
  }

  async function importTelegram(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') {
      setError('Импорт доступен только администратору.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('Запускаю импорт из Telegram...')

    try {
      const response = await api('/api/admin/import/telegram', { method: 'POST' }, auth.token)
      if (!response.ok) throw new Error(await readError(response))

      const responseText = await response.text()
      await loadFeed()
      setMessage(responseText ? `Импорт выполнен: ${responseText}` : 'Импорт завершён.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Импорт не удался')
    } finally {
      setBusy(false)
    }
  }

  async function likeSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.token) {
      setError('Чтобы ставить лайки, войдите или зарегистрируйтесь.')
      return
    }

    const id = selectedVideo.id

    if (!selectedVideo.likedByMe) {
      setVideos((current) =>
        current.map((video) =>
          video.id === id ? { ...video, likes: video.likes + 1, likedByMe: true } : video
        )
      )
    }

    try {
      if (!selectedVideo.likedByMe) {
        const response = await api(`/api/videos/${id}/like`, { method: 'POST' }, auth.token)
        if (!response.ok) throw new Error(await readError(response))

        const updated = (await response.json()) as Video
        setVideos((current) =>
          current.map((video) => (video.id === id ? { ...video, ...updated } : video))
        )
      }

      const index = videos.findIndex((video) => video.id === id)
      const next = videos[index + 1] ?? videos[0]
      if (next) setSelectedId(next.id)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось поставить лайк')
    }
  }

  async function loadUsers(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    setBusy(true)
    setError('')

    try {
      const response = await api('/api/admin/users', {}, auth.token)
      if (!response.ok) throw new Error(await readError(response))

      const users = (await response.json()) as AdminUser[]
      setAdminUsers(users)
      setShowUsers(true)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить пользователей')
    } finally {
      setBusy(false)
    }
  }

  async function updateUserRole(userId: number, role: Role): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    try {
      const response = await api(`/api/admin/users/${userId}/role`, {
        method: 'PATCH',
        body: JSON.stringify({ role })
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      const updated = (await response.json()) as AdminUser
      setAdminUsers((current) =>
        current.map((user) => (user.id === updated.id ? updated : user))
      )
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось изменить роль')
    }
  }

  async function deleteUser(userId: number): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    const ok = window.confirm('Удалить пользователя?')
    if (!ok) return

    try {
      const response = await api(`/api/admin/users/${userId}`, {
        method: 'DELETE'
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      setAdminUsers((current) => current.filter((user) => user.id !== userId))
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось удалить пользователя')
    }
  }

  async function saveVideoMeta(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || !selectedVideo) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api(`/api/admin/videos/${selectedVideo.id}`, {
        method: 'PATCH',
        body: JSON.stringify({
          caption: editCaption,
          category: editCategory,
          tags: editTags
        })
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      const updated = (await response.json()) as Video
      setVideos((current) =>
        current.map((video) => (video.id === updated.id ? { ...video, ...updated } : video))
      )
      setMessage('Видео обновлено.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось обновить видео')
    } finally {
      setBusy(false)
    }
  }

  async function deleteSelectedVideo(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || !selectedVideo) return

    const ok = window.confirm('Удалить это видео из базы и с диска?')
    if (!ok) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api(`/api/admin/videos/${selectedVideo.id}`, {
        method: 'DELETE'
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      const nextVideos = videos.filter((video) => video.id !== selectedVideo.id)
      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setMessage('Видео удалено.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось удалить видео')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="page">
      <div className="shell">
        <section className="panel panel-left">
          <div className="brand">
            <img src={avatar} alt="TGFeed" />
            <div className="brand-copy">
              <h1>TGFeed</h1>
              <p>
                {auth
                  ? auth.role === 'ADMIN'
                    ? 'Админ-панель импорта и просмотра.'
                    : 'Публичный режим просмотра.'
                  : 'Войдите или зарегистрируйтесь.'}
              </p>
            </div>
          </div>

          {!auth ? (
            <form className="login-form" onSubmit={submitAuth}>
              <div className="auth-switch">
                <button type="button" onClick={() => setMode('login')}>
                  Вход
                </button>
                <button type="button" onClick={() => setMode('register')}>
                  Регистрация
                </button>
              </div>

              <label className="field">
                <span>Логин</span>
                <input
                  value={username}
                  onChange={(event: React.ChangeEvent<HTMLInputElement>) => setUsername(event.target.value)}
                  placeholder="admin"
                  autoComplete="username"
                />
              </label>

              <label className="field">
                <span>Пароль</span>
                <input
                  value={password}
                  onChange={(event: React.ChangeEvent<HTMLInputElement>) => setPassword(event.target.value)}
                  placeholder="admin123"
                  type="password"
                  autoComplete="current-password"
                />
              </label>

              <button className="btn btn-primary" type="submit" disabled={busy}>
                {busy ? 'Подождите...' : mode === 'register' ? 'Зарегистрироваться' : 'Войти'}
              </button>

              <button className="btn btn-secondary" type="button" onClick={() => void loadFeed()} disabled={busy}>
                Смотреть без входа
              </button>
            </form>
          ) : (
            <div className="admin-box">
              <div className="admin-chip">
                <span>{auth.username}</span>
                <small>{auth.role}</small>
              </div>

              <div className="actions">
                {auth.role === 'ADMIN' && (
                  <>
                    <button className="btn btn-primary" type="button" onClick={() => void importTelegram()} disabled={busy}>
                      Загрузить из Telegram
                    </button>

                    <button className="btn btn-secondary" type="button" onClick={() => void loadUsers()} disabled={busy}>
                      Пользователи
                    </button>
                  </>
                )}

                <button className="btn btn-secondary" type="button" onClick={() => void loadFeed()} disabled={busy}>
                  Обновить ленту
                </button>

                <button className="btn btn-ghost" type="button" onClick={logout}>
                  Выйти
                </button>
              </div>

              <div className="stats-grid">
                <div>
                  <span>Видео в ленте</span>
                  <strong>{videos.length}</strong>
                </div>
                <div>
                  <span>Состояние</span>
                  <strong>{busy ? 'Занят' : 'Готов'}</strong>
                </div>
              </div>

              <div className="mini-form">
                <strong>Смена пароля</strong>

                <input
                  value={oldPassword}
                  onChange={(event: React.ChangeEvent<HTMLInputElement>) => setOldPassword(event.target.value)}
                  placeholder="Старый пароль"
                  type="password"
                />

                <input
                  value={newPassword}
                  onChange={(event: React.ChangeEvent<HTMLInputElement>) => setNewPassword(event.target.value)}
                  placeholder="Новый пароль"
                  type="password"
                />

                <button className="btn btn-secondary" type="button" onClick={() => void changePassword()} disabled={busy}>
                  Изменить пароль
                </button>
              </div>
            </div>
          )}

          {(message || error) && (
            <div className={`notice ${error ? 'notice-error' : 'notice-ok'}`}>
              {error || message}
            </div>
          )}
        </section>

        <section className="panel panel-right">
          <div className="preview-card">
            {selectedVideo ? (
              <video
                key={selectedVideo.id}
                src={mediaUrl(selectedVideo.url)}
                className="preview-video"
                controls
                playsInline
                preload="metadata"
                onLoadedMetadata={(event: React.SyntheticEvent<HTMLVideoElement>) => {
                  const duration = Math.round(event.currentTarget.duration || 0)

                  if (duration > 0) {
                    setLocalDurations((current) => ({
                      ...current,
                      [selectedVideo.id]: duration
                    }))

                    setVideos((current) =>
                      current.map((video) =>
                        video.id === selectedVideo.id
                          ? { ...video, durationSec: video.durationSec ?? duration }
                          : video
                      )
                    )
                  }
                }}
              />
            ) : (
              <div className="empty-state">
                <img src={avatar} alt="" />
                <h2>Пока пусто</h2>
                <p>После импорта здесь появится первое видео из случайной ленты.</p>
              </div>
            )}
          </div>

          <div className="preview-meta">
            <div className="search-box">
              <input
                value={search}
                onChange={(event: React.ChangeEvent<HTMLInputElement>) => setSearch(event.target.value)}
                placeholder="Поиск по описанию, категории, тегам"
              />

              <button className="btn btn-secondary" type="button" onClick={() => void loadFeed()} disabled={busy}>
                Найти
              </button>
            </div>

            <div className="preview-copy">
              <strong>{selectedVideo ? smartTitle(selectedVideo) : 'Лента не загружена'}</strong>

              <span>
                {selectedVideo
                  ? `Просмотры: ${selectedVideo.views} · Лайки: ${selectedVideo.likes} · Длительность: ${getDuration(selectedVideo, localDurations)}`
                  : '—'}
              </span>

              {selectedVideo && (
                <span>
                  Категория: {selectedVideo.category || '—'} · Теги: {selectedVideo.tags || '—'}
                </span>
              )}
            </div>

            <div className="preview-actions">
              <button className="btn btn-secondary" type="button" onClick={() => void likeSelected()} disabled={!selectedVideo}>
                {selectedVideo?.likedByMe ? 'Лайк уже стоит' : 'Лайк'}
              </button>

              {auth?.role === 'ADMIN' && (
                <button className="btn btn-danger" type="button" onClick={() => void deleteSelectedVideo()} disabled={!selectedVideo || busy}>
                  Удалить
                </button>
              )}
            </div>

            {auth?.role === 'ADMIN' && selectedVideo && (
              <div className="admin-editor">
                <strong>Редактирование видео</strong>

                <input
                  value={editCaption}
                  onChange={(event: React.ChangeEvent<HTMLInputElement>) => setEditCaption(event.target.value)}
                  placeholder="Название / описание"
                />

                <input
                  value={editCategory}
                  onChange={(event: React.ChangeEvent<HTMLInputElement>) => setEditCategory(event.target.value)}
                  placeholder="Категория"
                />

                <input
                  value={editTags}
                  onChange={(event: React.ChangeEvent<HTMLInputElement>) => setEditTags(event.target.value)}
                  placeholder="Теги через запятую"
                />

                <button className="btn btn-secondary" type="button" onClick={() => void saveVideoMeta()} disabled={busy}>
                  Сохранить
                </button>
              </div>
            )}

            {auth?.role === 'ADMIN' && showUsers && (
              <div className="users-panel">
                <div className="users-head">
                  <strong>Пользователи</strong>

                  <button className="btn btn-ghost" type="button" onClick={() => setShowUsers(false)}>
                    Закрыть
                  </button>
                </div>

                {adminUsers.map((user) => (
                  <div className="user-row" key={user.id}>
                    <div>
                      <strong>{user.username}</strong>
                      <span>{user.role}</span>
                    </div>

                    <select
                      value={user.role}
                      onChange={(event: React.ChangeEvent<HTMLSelectElement>) =>
                        void updateUserRole(user.id, event.target.value as Role)
                      }
                    >
                      <option value="USER">USER</option>
                      <option value="ADMIN">ADMIN</option>
                    </select>

                    <button className="btn btn-danger" type="button" onClick={() => void deleteUser(user.id)}>
                      ✕
                    </button>
                  </div>
                ))}
              </div>
            )}

            <div className="video-list">
              {videos.map((video) => (
                <button
                  key={video.id}
                  type="button"
                  className={`video-pill ${selectedVideo?.id === video.id ? 'active' : ''}`}
                  onClick={() => setSelectedId(video.id)}
                >
                  <strong>{smartTitle(video)}</strong>
                  <span>
                    Просмотры: {video.views} · Лайки: {video.likes} · Длительность: {getDuration(video, localDurations)}
                  </span>
                </button>
              ))}

              {videos.length === 0 && (
                <div className="video-list-empty">
                  Лента пуста. Это нормально до первого импорта.
                </div>
              )}
            </div>
          </div>
        </section>
      </div>
    </div>
  )
}

createRoot(document.getElementById('root')!).render(<App />)
