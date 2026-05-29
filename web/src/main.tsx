import React, { useEffect, useMemo, useState } from 'react'
import { createRoot } from 'react-dom/client'
import './style.css'
import avatar from './assets/avatar.svg'

type Auth = {
  token: string
  username: string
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
}

const STORAGE_KEY = 'tgfeed_auth'
const LIKED_KEY = 'tgfeed_liked_ids'
const VIEWED_KEY = 'tgfeed_viewed_ids'

function readAuth(): Auth | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    return raw ? (JSON.parse(raw) as Auth) : null
  } catch {
    return null
  }
}

function saveAuth(auth: Auth | null): void {
  if (auth) {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(auth))
  } else {
    localStorage.removeItem(STORAGE_KEY)
  }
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

function readLikedIds(): Set<number> {
  try {
    return new Set(JSON.parse(localStorage.getItem(LIKED_KEY) || '[]'))
  } catch {
    return new Set()
  }
}

function saveLikedIds(ids: Set<number>) {
  localStorage.setItem(LIKED_KEY, JSON.stringify([...ids]))
}

function readViewedIds(): Set<number> {
  try {
    return new Set(JSON.parse(localStorage.getItem(VIEWED_KEY) || '[]'))
  } catch {
    return new Set()
  }
}

function saveViewedIds(ids: Set<number>) {
  localStorage.setItem(VIEWED_KEY, JSON.stringify([...ids]))
}

function smartTitle(video: Video): string {
  const text = video.caption?.trim()
  if (text && text.length > 3) return clip(text, 54)
  return `Видео #${video.telegramMessageId ?? video.id}`
}

function api(path: string, init: RequestInit = {}, token?: string): Promise<Response> {
  const headers = new Headers(init.headers)

  if (init.body !== undefined && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }

  if (token) {
    headers.set('Authorization', `Bearer ${token}`)
  }

  return fetch(path, { ...init, headers })
}

function formatDate(value: string): string {
  try {
    return new Date(value).toLocaleString('ru-RU')
  } catch {
    return value
  }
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

function clip(text: string | null, size = 84): string {
  if (!text) return 'Без подписи'
  return text.length > size ? `${text.slice(0, size - 1)}…` : text
}

function mediaUrl(source: string): string {
  if (/^https?:\/\//i.test(source)) return source
  if (source.startsWith('/')) return source
  return `/${source}`
}

function App() {
  const [auth, setAuth] = useState<Auth | null>(() => readAuth())
  const [username, setUsername] = useState('admin')
  const [password, setPassword] = useState('admin123')
  const [videos, setVideos] = useState<Video[]>([])
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [likedIds, setLikedIds] = useState<Set<number>>(() => readLikedIds())
  const [viewedIds, setViewedIds] = useState<Set<number>>(() => readViewedIds())
  const [localDurations, setLocalDurations] = useState<Record<number, number>>({})

  const selectedVideo = useMemo(
    () => videos.find((video) => video.id === selectedId) ?? videos[0] ?? null,
    [videos, selectedId]
  )

  useEffect(() => {
    void loadFeed()
  }, [])

  useEffect(() => {
    if (!selectedVideo) return

    const id = selectedVideo.id
    if (viewedIds.has(id)) return

    const nextViewed = new Set(viewedIds)
    nextViewed.add(id)
    setViewedIds(nextViewed)
    saveViewedIds(nextViewed)

    setVideos((current) =>
      current.map((video) =>
        video.id === id ? { ...video, views: video.views + 1 } : video
      )
    )

    void api(
      `/api/videos/${id}/view`,
      {
        method: 'POST',
        body: JSON.stringify({ userKey: auth?.username ?? 'web' })
      },
      auth?.token
    ).catch(() => undefined)
  }, [selectedVideo?.id, auth?.token, auth?.username, viewedIds])

  async function loadFeed(): Promise<void> {
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api('/api/videos/feed?limit=8', {}, auth?.token)
      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []
      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)

      if (nextVideos.length === 0) {
        setMessage('Лента пока пустая. Нажмите «Загрузить из Telegram».')
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить ленту')
    } finally {
      setBusy(false)
    }
  }

  async function login(event: React.FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault()
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({ username, password })
      })
      if (!response.ok) throw new Error(await readError(response))

      const nextAuth = (await response.json()) as Auth
      setAuth(nextAuth)
      saveAuth(nextAuth)

      await loadFeed()
      setMessage('Вход выполнен. Кнопка импорта активна.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Ошибка входа')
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

  async function importTelegram(): Promise<void> {
    if (!auth?.token) {
      setError('Сначала войдите как администратор.')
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

    try {
      const response = await api(`/api/videos/${selectedVideo.id}/like`, { method: 'POST' }, auth?.token)
      if (!response.ok) throw new Error(await readError(response))

      setVideos((current) =>
        current.map((video) =>
          video.id === selectedVideo.id ? { ...video, likes: video.likes + 1 } : video
        )
      )
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось поставить лайк')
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
              <p>{auth ? 'Админ-панель импорта и просмотра.' : 'Войдите, чтобы запустить импорт из Telegram.'}</p>
            </div>
          </div>

          {!auth ? (
            <form className="login-form" onSubmit={login}>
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
                {busy ? 'Входим...' : 'Войти'}
              </button>

              <p className="small-note">
                Регистрации в текущем backend нет: используйте <code>ADMIN_USERNAME</code> и <code>ADMIN_PASSWORD</code>.
              </p>
            </form>
          ) : (
            <div className="admin-box">
              <div className="admin-chip">
                <span>{auth.username}</span>
                <small>ADMIN</small>
              </div>

              <div className="actions">
                <button className="btn btn-primary" type="button" onClick={() => void importTelegram()} disabled={busy}>
                  Загрузить из Telegram
                </button>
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
                    onLoadedMetadata={(event) => {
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
            <div className="preview-copy">
              <strong>{selectedVideo ? smartTitle(selectedVideo) : 'Лента не загружена'}</strong>
              <span>
                {selectedVideo
                  ? `Просмотры: ${selectedVideo.views} · Лайки: ${selectedVideo.likes} · Длительность: ${getDuration(selectedVideo, localDurations)}`
                  : '—'}
              </span>
            </div>

            <div className="preview-actions">
              <button className="btn btn-secondary" type="button" onClick={() => void likeSelected()} disabled={!selectedVideo}>
                Лайк
              </button>
            </div>
          </div>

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

            {videos.length === 0 && <div className="video-list-empty">Лента пуста. Это нормально до первого импорта.</div>}
          </div>
        </section>
      </div>
    </div>
  )
}

createRoot(document.getElementById('root')!).render(<App />)