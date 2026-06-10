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

type StatItem = {
  name: string
  total: number
}

type TopVideoStat = {
  id: number
  caption: string | null
  previewUrl: string | null
  views: number
  likes: number
  favorites?: number
  reports?: number
  rating?: number
  category: string | null
  tags: string | null
}

type AdminStats = {
  videos: number
  users: number
  views: number
  likes: number
  favorites?: number
  reports?: number
  newVideosToday?: number
  newVideosWeek?: number
  avgDurationSec?: number
  avgLikesPerVideo?: number
  topCategories?: StatItem[]
  topTags?: StatItem[]
  topByViews?: TopVideoStat[]
  topByLikes?: TopVideoStat[]
  topByRating?: TopVideoStat[]
  topByFavorites?: TopVideoStat[]
  controversialVideos?: TopVideoStat[]
}

type Video = {
  id: number
  url: string
  previewUrl: string | null
  telegramMessageId: number | null
  caption: string | null
  views: number
  likes: number
  durationSec: number | null
  createdAt: string
  likedByMe?: boolean
  viewedByMe?: boolean
  favoriteByMe?: boolean
  category?: string | null
  tags?: string | null
}

type AdminUser = {
  id: number
  username: string
  role: Role
  createdAt: string
}

type VideoReport = {
  id: number
  videoId: number
  userId: number
  reason: string
  status: string
  createdAt: string
  videoCaption?: string | null
  videoPreviewUrl?: string | null
  videoCategory?: string | null
  videoTags?: string | null
}

type AiAnalyzeResult = {
  status: string
  updated: number
  videos: Video[]
}

type TelegramImportResult = {
  status?: string
  chatConfigured?: boolean
  mode?: string
  limit?: number
  downloaded?: number
  registered?: number
  skipped?: number
  previewed?: number
  errors?: string[]
  errorsCount?: number
  error?: string
  type?: string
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

function formatStatDuration(value: number | null | undefined): string {
  if (value == null || Number.isNaN(value)) return '—'
  const safeValue = Math.max(0, Math.round(value))
  const minutes = Math.floor(safeValue / 60)
  const seconds = safeValue % 60
  return `${minutes}:${String(seconds).padStart(2, '0')}`
}

function formatAverage(value: number | null | undefined, digits = 1): string {
  if (value == null || Number.isNaN(value)) return '—'
  return value.toFixed(digits)
}

function topVideoMeta(video: TopVideoStat, mode: 'views' | 'likes' | 'rating' | 'favorites' | 'reports'): string {
  if (mode === 'views') return `${video.views} просмотров · ${video.likes} лайков`
  if (mode === 'likes') return `${video.likes} лайков · ${video.views} просмотров`
  if (mode === 'favorites') return `${video.favorites ?? 0} в избранном · рейтинг ${video.rating ?? 0}`
  if (mode === 'reports') return `${video.reports ?? 0} жалоб · рейтинг ${video.rating ?? 0}`
  return `рейтинг ${video.rating ?? 0} · ${video.views} просмотров`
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
  const [userSearch, setUserSearch] = useState('')
  const [showReportDialog, setShowReportDialog] = useState(false)
  const [showReports, setShowReports] = useState(false)
  const [adminReports, setAdminReports] = useState<VideoReport[]>([])
  const [reportCustomReason, setReportCustomReason] = useState('')
  const [editCaption, setEditCaption] = useState('')
  const [editCategory, setEditCategory] = useState('')
  const [editTags, setEditTags] = useState('')
  const [stats, setStats] = useState<AdminStats | null>(null)
  const [selectedVideos, setSelectedVideos] = useState<number[]>([])
  const [bulkCategory, setBulkCategory] = useState('')
  const [bulkTag, setBulkTag] = useState('')
  const [showBulk, setShowBulk] = useState(false)
  const [reportReason, setReportReason] = useState('Не тот тег')
  const [contentTab, setContentTab] = useState<'filters' | 'editor' | 'telegram' | 'ai' | 'stats'>('filters')
  const [bulkFilterCategory, setBulkFilterCategory] = useState('')
  const [bulkFilterTag, setBulkFilterTag] = useState('')
  const [aiStatus, setAiStatus] = useState('')
  const [aiLastUpdated, setAiLastUpdated] = useState(0)
  const [telegramStatus, setTelegramStatus] = useState<TelegramImportResult | null>(null)
  const [telegramStatusText, setTelegramStatusText] = useState('')

  const quickCategories = ['Мемы', 'Места', 'Люди', 'Быт', 'Еда', 'Другое']

  const quickTags = [
    'мемы',
    'платформа',
    'общага',
    'мурино',
    'баня',
    'молочное',
    'мытищи',
    'мем-нарезка',
    'плохое качество'
  ]

  const reportReasons = [
    'Спам',
    'Плохое качество',
    'Дубликат',
    'Не тот тег',
    'Не та категория',
    'Неподходящее видео',
    'Проблема со звуком'
  ]

  const selectedVideo = useMemo(
    () => videos.find((video) => video.id === selectedId) ?? videos[0] ?? null,
    [videos, selectedId]
  )

  const filteredUsers = useMemo(
      () =>
          adminUsers.filter((user) =>
              user.username.toLowerCase().includes(userSearch.trim().toLowerCase())
          ),
      [adminUsers, userSearch]
  )

  useEffect(() => {
    void loadFeed()
  }, [])

  useEffect(() => {
    if (auth?.role === 'ADMIN') {
      void loadStats(auth.token)
    } else {
      setStats(null)
    }
  }, [auth?.token, auth?.role])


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

      if (nextAuth.role === 'ADMIN') {
        await loadStats(nextAuth.token)
      }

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
    setStats(null)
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

  async function checkTelegramImporter(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') {
      setError('Telegram-статус доступен только администратору.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')
    setTelegramStatusText('Проверяю importer...')

    try {
      const response = await api('/api/admin/import/telegram/health', {}, auth.token)
      if (!response.ok) throw new Error(await readError(response))

      const result = (await response.json()) as TelegramImportResult
      setTelegramStatus(result)
      setTelegramStatusText(result.chatConfigured ? 'Importer работает, чат настроен.' : 'Importer работает, но чат не настроен.')
    } catch (err) {
      const text = err instanceof Error ? err.message : 'Не удалось проверить importer'
      setTelegramStatusText(text)
      setError(text)
    } finally {
      setBusy(false)
    }
  }

  async function importTelegram(limit = 20, mode: 'incremental' | 'full' = 'incremental'): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') {
      setError('Импорт доступен только администратору.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')
    setTelegramStatusText(`Запускаю импорт: ${mode}, limit=${limit}...`)

    try {
      const response = await api('/api/admin/import/telegram', {
        method: 'POST',
        body: JSON.stringify({ limit, mode })
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      const result = (await response.json()) as TelegramImportResult
      setTelegramStatus(result)

      await loadLatestVideos()
      await loadStats(auth.token)

      const summary = `Импорт завершён: скачано ${result.downloaded ?? 0}, добавлено ${result.registered ?? 0}, пропущено ${result.skipped ?? 0}, ошибок ${result.errorsCount ?? 0}`
      setTelegramStatusText(summary)
      setMessage(summary)
    } catch (err) {
      const text = err instanceof Error ? err.message : 'Импорт не удался'
      setTelegramStatusText(text)
      setError(text)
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

  async function favoriteSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.token) {
      setError('Чтобы добавлять в избранное, войдите или зарегистрируйтесь.')
      return
    }

    const id = selectedVideo.id
    const nextFavorite = !selectedVideo.favoriteByMe

    setVideos((current) =>
      current.map((video) =>
        video.id === id ? { ...video, favoriteByMe: nextFavorite } : video
      )
    )

    try {
      const response = await api(`/api/videos/${id}/favorite`, { method: 'POST' }, auth.token)
      if (!response.ok) throw new Error(await readError(response))

      const updated = (await response.json()) as Video
      setVideos((current) =>
        current.map((video) => (video.id === id ? { ...video, ...updated } : video))
      )
      await loadStats(auth.token)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось изменить избранное')
    }
  }

  async function notInterestedSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.token) {
      setError('Чтобы скрывать неинтересное, войдите или зарегистрируйтесь.')
      return
    }

    const id = selectedVideo.id

    try {
      const response = await api(`/api/videos/${id}/not-interested`, {
        method: 'POST'
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      const nextVideos = videos.filter((video) => video.id !== id)
      setVideos(nextVideos)
      setSelectedVideos((current) => current.filter((videoId) => videoId !== id))
      setSelectedId(nextVideos[0]?.id ?? null)
      setMessage('Ок, похожее будет показываться реже.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось скрыть видео')
    }
  }

  async function reportSelected(reasonFromDialog?: string): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.token) {
      setError('Чтобы отправить жалобу, войдите или зарегистрируйтесь.')
      return
    }

    const reason = (reasonFromDialog ?? reportReason).trim() || 'Другое'

    try {
      const response = await api(`/api/videos/${selectedVideo.id}/report`, {
        method: 'POST',
        body: JSON.stringify({ reason })
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      setShowReportDialog(false)
      setReportCustomReason('')
      setReportReason('Не тот тег')
      setMessage('Жалоба отправлена.')
      await loadStats(auth.token)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось отправить жалобу')
    }
  }

  async function loadFavorites(): Promise<void> {
    if (!auth?.token) {
      setError('Избранное доступно только после входа.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api('/api/videos/favorites?limit=50', {}, auth.token)
      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])
      setMessage(`Избранное: ${nextVideos.length}`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить избранное')
    } finally {
      setBusy(false)
    }
  }

  async function loadRecommended(): Promise<void> {
    if (!auth?.token) {
      setError('Рекомендации доступны только после входа.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api('/api/videos/recommended?limit=20', {}, auth.token)
      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])
      setMessage(`Рекомендации: ${nextVideos.length}`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить рекомендации')
    } finally {
      setBusy(false)
    }
  }

  async function loadPopular(): Promise<void> {
    setBusy(true)
    setError('')
    setMessage('Загружаю популярное...')

    try {
      const response = await api('/api/videos/popular?limit=20', {}, auth?.token)
      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])

      if (nextVideos.length === 0) {
        setMessage('Популярных видео пока нет.')
      } else {
        setMessage(`Популярное: ${nextVideos.length}`)
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить популярное')
    } finally {
      setBusy(false)
    }
  }

  async function loadReports(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    setBusy(true)
    setError('')

    try {
      const response = await api('/api/admin/reports', {}, auth.token)
      if (!response.ok) throw new Error(await readError(response))

      const reports = (await response.json()) as VideoReport[]
      setAdminReports(Array.isArray(reports) ? reports : [])
      setShowReports(true)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить жалобы')
    } finally {
      setBusy(false)
    }
  }

  async function closeReport(reportId: number): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    try {
      const response = await api(`/api/admin/reports/${reportId}/close`, {
        method: 'POST'
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      setAdminReports((current) => current.filter((report) => report.id !== reportId))
      await loadStats(auth.token)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось закрыть жалобу')
    }
  }

  async function openReportedVideo(videoId: number): Promise<void> {
    setShowReports(false)

    const alreadyLoaded = videos.find((video) => video.id === videoId)
    if (alreadyLoaded) {
      setSelectedId(videoId)
      return
    }

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api(`/api/videos/latest?limit=200`, {}, auth?.token)
      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(videoId)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось открыть видео из жалобы')
    } finally {
      setBusy(false)
    }
  }

  async function deleteReportedVideo(report: VideoReport): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    const ok = window.confirm(`Удалить видео #${report.videoId} и закрыть жалобу?`)
    if (!ok) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const deleteResponse = await api(`/api/admin/videos/${report.videoId}`, {
        method: 'DELETE'
      }, auth.token)

      if (!deleteResponse.ok) throw new Error(await readError(deleteResponse))

      const closeResponse = await api(`/api/admin/reports/${report.id}/close`, {
        method: 'POST'
      }, auth.token)

      if (!closeResponse.ok) throw new Error(await readError(closeResponse))

      setAdminReports((current) => current.filter((item) => item.id !== report.id))
      setVideos((current) => current.filter((video) => video.id !== report.videoId))
      setSelectedId((current) => current === report.videoId ? null : current)

      await loadStats(auth.token)
      setMessage('Видео удалено, жалоба закрыта.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось удалить видео из жалобы')
    } finally {
      setBusy(false)
    }
  }

  async function runAiAnalyze(ids: number[]): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') {
      setError('AI-анализ доступен только администратору.')
      return
    }

    const uniqueIds = Array.from(new Set(ids)).filter((id) => Number.isFinite(id))

    if (uniqueIds.length === 0) {
      setError('Нет видео для анализа.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')
    setAiStatus(`AI анализирует видео: ${uniqueIds.length}...`)
    setAiLastUpdated(0)

    try {
      const response = await api('/api/admin/videos/ai-analyze', {
        method: 'POST',
        body: JSON.stringify({ ids: uniqueIds })
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      const result = (await response.json()) as AiAnalyzeResult
      const updatedVideos = Array.isArray(result.videos) ? result.videos : []

      if (updatedVideos.length > 0) {
        const updatedMap = new Map(updatedVideos.map((video) => [video.id, video]))

        setVideos((current) =>
          current.map((video) =>
            updatedMap.has(video.id)
              ? { ...video, ...updatedMap.get(video.id)! }
              : video
          )
        )
      }

      const updatedCount = result.updated ?? updatedVideos.length
      setAiLastUpdated(updatedCount)
      setAiStatus(`Готово. Обновлено видео: ${updatedCount}`)
      setMessage(`AI-анализ завершён. Обновлено: ${updatedCount}`)
      await loadStats(auth.token)
    } catch (err) {
      const text = err instanceof Error ? err.message : 'AI-анализ не удался'
      setAiStatus(text)
      setError(text)
    } finally {
      setBusy(false)
    }
  }

  async function analyzeSelectedVideos(): Promise<void> {
    const ids = selectedVideos.length > 0
      ? selectedVideos
      : selectedVideo
        ? [selectedVideo.id]
        : []

    await runAiAnalyze(ids)
  }

  async function analyzeVisibleVideos(): Promise<void> {
    await runAiAnalyze(videos.map((video) => video.id))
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

  async function loadStats(token?: string): Promise<void> {
    const currentToken = token ?? auth?.token
    if (!currentToken) return

    try {
      const response = await api('/api/admin/stats', {}, currentToken)
      if (!response.ok) throw new Error(await readError(response))

      setStats((await response.json()) as AdminStats)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить статистику')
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
      await loadStats(auth.token)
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
      await loadStats(auth.token)
      setMessage('Видео обновлено.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось обновить видео')
    } finally {
      setBusy(false)
    }
  }

  async function loadLatestVideos(): Promise<void> {
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api('/api/videos/latest?limit=50', {}, auth?.token)
      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])
      setSearch('')
      setBulkFilterCategory('')
      setBulkFilterTag('')
      setMessage(`Загружены последние видео: ${nextVideos.length}`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить последние видео')
    } finally {
      setBusy(false)
    }
  }

  async function loadQuickCategory(category: string): Promise<void> {
    setBulkFilterCategory(category)
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api(
        `/api/videos/category?category=${encodeURIComponent(category)}&limit=50`,
        {},
        auth?.token
      )

      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])
      setMessage(`Категория «${category}»: ${nextVideos.length}`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить категорию')
    } finally {
      setBusy(false)
    }
  }

  async function loadQuickTag(tag: string): Promise<void> {
    setBulkFilterTag(tag)
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api(
        `/api/videos/tag?tag=${encodeURIComponent(tag)}&limit=50`,
        {},
        auth?.token
      )

      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])
      setMessage(`Тег «${tag}»: ${nextVideos.length}`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить тег')
    } finally {
      setBusy(false)
    }
  }

  async function loadVideosByCategory(): Promise<void> {
    const category = bulkFilterCategory.trim()
    if (!category) {
      setError('Введите категорию для поиска.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api(
        `/api/videos/category?category=${encodeURIComponent(category)}&limit=50`,
        {},
        auth?.token
      )

      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])
      setMessage(`Найдено по категории: ${nextVideos.length}`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить категорию')
    } finally {
      setBusy(false)
    }
  }

  async function loadVideosByTag(): Promise<void> {
    const tag = bulkFilterTag.trim()
    if (!tag) {
      setError('Введите тег для поиска.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api(
        `/api/videos/tag?tag=${encodeURIComponent(tag)}&limit=50`,
        {},
        auth?.token
      )

      if (!response.ok) throw new Error(await readError(response))

      const data = (await response.json()) as Video[]
      const nextVideos = Array.isArray(data) ? data : []

      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])
      setMessage(`Найдено по тегу: ${nextVideos.length}`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить тег')
    } finally {
      setBusy(false)
    }
  }

  function toggleVideoSelection(videoId: number): void {
    setSelectedVideos((current) =>
      current.includes(videoId)
        ? current.filter((id) => id !== videoId)
        : [...current, videoId]
    )
  }

  function clearSelectedVideos(): void {
    setSelectedVideos([])
  }

  function selectVisibleVideos(): void {
    setSelectedVideos(videos.map((video) => video.id))
  }

  function selectCurrentVideo(): void {
    if (!selectedVideo) return

    setSelectedVideos((current) =>
      current.includes(selectedVideo.id)
        ? current
        : [...current, selectedVideo.id]
    )
  }

  async function bulkDeleteVideos(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || selectedVideos.length === 0) return

    const ok = window.confirm(`Удалить выбранные видео: ${selectedVideos.length}?`)
    if (!ok) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api('/api/admin/videos/bulk-delete', {
        method: 'POST',
        body: JSON.stringify({ ids: selectedVideos })
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      const deletedIds = new Set(selectedVideos)
      const nextVideos = videos.filter((video) => !deletedIds.has(video.id))

      setVideos(nextVideos)
      setSelectedVideos([])
      setSelectedId((current) => {
        if (current && !deletedIds.has(current)) return current
        return nextVideos[0]?.id ?? null
      })

      await loadStats(auth.token)
      setShowBulk(false)
      setMessage('Выбранные видео удалены.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось удалить выбранные видео')
    } finally {
      setBusy(false)
    }
  }

  async function bulkUpdateVideos(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || selectedVideos.length === 0) return

    if (!bulkCategory.trim() && !bulkTag.trim()) {
      setError('Введите категорию или тег для массового изменения.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const response = await api('/api/admin/videos/bulk-meta', {
        method: 'PATCH',
        body: JSON.stringify({
          ids: selectedVideos,
          category: bulkCategory.trim() || null,
          tagToAdd: bulkTag.trim() || null
        })
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      setBulkTag('')
      setSelectedVideos([])
      await loadFeed()
      await loadStats(auth.token)
      setShowBulk(false)
      setMessage('Выбранные видео обновлены.')
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось обновить выбранные видео')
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
      setSelectedVideos((current) => current.filter((id) => id !== selectedVideo.id))
      setSelectedId(nextVideos[0]?.id ?? null)
      await loadStats(auth.token)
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
                <button className={mode === 'login' ? 'active' : ''} type="button" onClick={() => setMode('login')}>
                  Вход
                </button>
                <button className={mode === 'register' ? 'active' : ''} type="button" onClick={() => setMode('register')}>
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
                    <button className="btn btn-primary" type="button" onClick={() => setShowBulk(true)} disabled={busy}>
                      Контент-центр
                    </button>

                    <button className="btn btn-secondary" type="button" onClick={() => void loadUsers()} disabled={busy}>
                      Пользователи
                    </button>
                  </>
                )}

                <button className="btn btn-secondary" type="button" onClick={() => void loadRecommended()} disabled={busy}>
                  Для тебя
                </button>

                <button className="btn btn-secondary" type="button" onClick={() => void loadPopular()} disabled={busy}>
                  Популярное
                </button>

                <button className="btn btn-secondary" type="button" onClick={() => void loadFavorites()} disabled={busy}>
                  Избранное
                </button>

                <button className="btn btn-ghost" type="button" onClick={logout}>
                  Выйти
                </button>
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

              <button className="btn btn-secondary" type="button" onClick={() => void favoriteSelected()} disabled={!selectedVideo}>
                {selectedVideo?.favoriteByMe ? 'В избранном' : 'В избранное'}
              </button>

              <button className="btn btn-ghost btn-not-interested" type="button" onClick={() => void notInterestedSelected()} disabled={!selectedVideo}>
                Не интересно
              </button>

              <button className="btn btn-ghost" type="button" onClick={() => setShowReportDialog(true)} disabled={!selectedVideo}>
                Пожаловаться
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

            <div className="video-list">
              {videos.map((video) => (
                <button
                  key={video.id}
                  type="button"
                  className={`video-pill ${selectedVideo?.id === video.id ? 'active' : ''}`}
                  onClick={() => setSelectedId(video.id)}
                >
                  {video.previewUrl && (
                    <img
                      className="video-thumb"
                      src={mediaUrl(video.previewUrl)}
                      alt=""
                    />
                  )}

                  <div className="video-pill-text">
                    <strong>{smartTitle(video)}</strong>
                    <span>
                      Просмотры: {video.views} · Лайки: {video.likes} · Длительность: {getDuration(video, localDurations)}
                    </span>
                  </div>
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
      {auth?.role === 'ADMIN' && showUsers && (
          <div className="modal-backdrop" onClick={() => setShowUsers(false)}>
            <div className="users-modal" onClick={(event) => event.stopPropagation()}>
              <div className="users-modal-head">
                <div>
                  <h2>Пользователи</h2>
                  <p>Управление ролями и удаление аккаунтов</p>
                </div>

                <button className="btn btn-danger" type="button" onClick={() => setShowUsers(false)}>
                  Закрыть
                </button>
              </div>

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
          </div>
      )}
      {showReportDialog && selectedVideo && (
        <div className="modal-backdrop" onClick={() => setShowReportDialog(false)}>
          <div className="report-modal" onClick={(event) => event.stopPropagation()}>
            <div className="users-modal-head">
              <div>
                <h2>Пожаловаться</h2>
                <p>{smartTitle(selectedVideo)}</p>
              </div>

              <button className="btn btn-danger" type="button" onClick={() => setShowReportDialog(false)}>
                Закрыть
              </button>
            </div>

            <div className="report-reasons">
              {reportReasons.map((reason) => (
                <button
                  key={reason}
                  type="button"
                  className={reportReason === reason ? 'active' : ''}
                  onClick={() => setReportReason(reason)}
                >
                  {reason}
                </button>
              ))}
            </div>

            <input
              value={reportCustomReason}
              onChange={(event: React.ChangeEvent<HTMLInputElement>) => {
                setReportCustomReason(event.target.value)
                setReportReason('Другое')
              }}
              placeholder="Другое: напишите причину"
            />

            <button
              className="btn btn-primary"
              type="button"
              onClick={() => void reportSelected(reportCustomReason.trim() || reportReason)}
            >
              Отправить жалобу
            </button>
          </div>
        </div>
      )}

      {auth?.role === 'ADMIN' && showReports && (
        <div className="modal-backdrop" onClick={() => setShowReports(false)}>
          <div className="reports-modal" onClick={(event) => event.stopPropagation()}>
            <div className="users-modal-head">
              <div>
                <h2>Жалобы</h2>
                <p>Видео, на которые пользователи отправили жалобы</p>
              </div>

              <button className="btn btn-danger" type="button" onClick={() => setShowReports(false)}>
                Закрыть
              </button>
            </div>

            <div className="reports-list">
              {adminReports.map((report) => (
                <div className="report-card" key={report.id}>
                  <button
                    className="report-preview"
                    type="button"
                    onClick={() => void openReportedVideo(report.videoId)}
                  >
                    {report.videoPreviewUrl ? (
                      <img src={mediaUrl(report.videoPreviewUrl)} alt="" />
                    ) : (
                      <div className="report-preview-empty">Нет превью</div>
                    )}
                  </button>

                  <div className="report-body">
                    <div className="report-title-row">
                      <div>
                        <strong>{report.videoCaption || `Видео #${report.videoId}`}</strong>
                        <span>
                          Видео #{report.videoId} · Пользователь #{report.userId}
                        </span>
                      </div>

                      <small>{report.status}</small>
                    </div>

                    <div className="report-reason-box">
                      <span>Причина жалобы</span>
                      <p>{report.reason}</p>
                    </div>

                    <div className="report-meta-line">
                      <span>Категория: {report.videoCategory || '—'}</span>
                      <span>Теги: {report.videoTags || '—'}</span>
                    </div>

                    <div className="report-date">
                      {report.createdAt}
                    </div>
                  </div>

                  <div className="report-actions">
                    <button className="btn btn-secondary" type="button" onClick={() => void openReportedVideo(report.videoId)}>
                      Открыть
                    </button>

                    <button className="btn btn-secondary" type="button" onClick={() => void closeReport(report.id)}>
                      Закрыть
                    </button>

                    <button className="btn btn-danger" type="button" onClick={() => void deleteReportedVideo(report)}>
                      Удалить видео
                    </button>
                  </div>
                </div>
              ))}

              {adminReports.length === 0 && (
                <div className="users-empty">
                  Открытых жалоб нет.
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {auth?.role === 'ADMIN' && showBulk && (
        <div className="modal-backdrop" onClick={() => setShowBulk(false)}>
          <div className="bulk-modal content-center-modal" onClick={(event) => event.stopPropagation()}>
            <div className="users-modal-head">
              <div>
                <h2>Контент-центр</h2>
                <p>Управление видео, фильтрами, импортом и пакетным редактированием</p>
              </div>

              <button className="btn btn-danger" type="button" onClick={() => setShowBulk(false)}>
                Закрыть
              </button>
            </div>

            <div className="content-tabs">
              <button
                type="button"
                className={contentTab === 'filters' ? 'active' : ''}
                onClick={() => setContentTab('filters')}
              >
                Фильтры
              </button>

              <button
                type="button"
                className={contentTab === 'editor' ? 'active' : ''}
                onClick={() => setContentTab('editor')}
              >
                Редактор
              </button>

              <button
                type="button"
                className={contentTab === 'telegram' ? 'active' : ''}
                onClick={() => setContentTab('telegram')}
              >
                Telegram
              </button>

              <button
                type="button"
                className={contentTab === 'ai' ? 'active' : ''}
                onClick={() => setContentTab('ai')}
              >
                AI
              </button>

              <button
                type="button"
                className={contentTab === 'stats' ? 'active' : ''}
                onClick={() => setContentTab('stats')}
              >
                Статистика
              </button>
            </div>

            {contentTab === 'filters' && (
              <div className="content-tab-panel">
                <div className="content-section-title">
                  <strong>Фильтрация ленты</strong>
                  <span>Сейчас в ленте: {videos.length}</span>
                </div>

                <div className="content-block">
                  <div className="content-block-head">
                    <strong>Категории</strong>
                    <span>Крупные группы видео</span>
                  </div>

                  <div className="quick-categories">
                    {quickCategories.map((category) => (
                      <button
                        key={category}
                        type="button"
                        className={bulkFilterCategory === category ? 'active' : ''}
                        onClick={() => void loadQuickCategory(category)}
                        disabled={busy}
                      >
                        {category}
                      </button>
                    ))}
                  </div>
                </div>

                <div className="content-block">
                  <div className="content-block-head">
                    <strong>Быстрые теги</strong>
                    <span>Твои основные метки</span>
                  </div>

                  <div className="quick-tags">
                    {quickTags.map((tag) => (
                      <button
                        key={tag}
                        type="button"
                        className={bulkFilterTag === tag ? 'active' : ''}
                        onClick={() => void loadQuickTag(tag)}
                        disabled={busy}
                      >
                        {tag}
                      </button>
                    ))}
                  </div>
                </div>

                <div className="bulk-filter-grid">
                  <input
                    value={bulkFilterCategory}
                    onChange={(event: React.ChangeEvent<HTMLInputElement>) => setBulkFilterCategory(event.target.value)}
                    placeholder="Найти по категории"
                  />

                  <button className="btn btn-secondary" type="button" onClick={() => void loadVideosByCategory()} disabled={busy}>
                    Категория
                  </button>

                  <input
                    value={bulkFilterTag}
                    onChange={(event: React.ChangeEvent<HTMLInputElement>) => setBulkFilterTag(event.target.value)}
                    placeholder="Найти по тегу"
                  />

                  <button className="btn btn-secondary" type="button" onClick={() => void loadVideosByTag()} disabled={busy}>
                    Тег
                  </button>
                </div>

                <div className="content-actions-row">
                  <button
                    className="btn btn-secondary"
                    type="button"
                    onClick={() => void loadLatestVideos()}
                    disabled={busy}
                  >
                    Последние 50 видео
                  </button>

                  <button
                    className="btn btn-ghost"
                    type="button"
                    onClick={() => {
                      setBulkFilterCategory('')
                      setBulkFilterTag('')
                      setSearch('')
                      void loadFeed()
                    }}
                    disabled={busy}
                  >
                    Сбросить фильтры
                  </button>
                </div>
              </div>
            )}

            {contentTab === 'editor' && (
              <div className="content-tab-panel">
                <div className="bulk-panel bulk-modal-panel">
                  <div className="bulk-head">
                    <div>
                      <strong>Выбор видео</strong>
                      <span>Выбрано: {selectedVideos.length}</span>
                    </div>

                    <div className="bulk-mini-actions">
                      <button className="bulk-link" type="button" onClick={selectCurrentVideo} disabled={!selectedVideo}>
                        Текущее
                      </button>

                      <button className="bulk-link" type="button" onClick={selectVisibleVideos} disabled={videos.length === 0}>
                        Все в ленте
                      </button>

                      <button className="bulk-link" type="button" onClick={clearSelectedVideos} disabled={selectedVideos.length === 0}>
                        Сброс
                      </button>
                    </div>
                  </div>

                  <div className="bulk-fields">
                    <input
                      value={bulkCategory}
                      onChange={(event: React.ChangeEvent<HTMLInputElement>) => setBulkCategory(event.target.value)}
                      placeholder="Новая категория"
                    />

                    <input
                      value={bulkTag}
                      onChange={(event: React.ChangeEvent<HTMLInputElement>) => setBulkTag(event.target.value)}
                      placeholder="Добавить тег"
                    />
                  </div>

                  <div className="bulk-actions">
                    <button
                      className="btn btn-secondary"
                      type="button"
                      onClick={() => void bulkUpdateVideos()}
                      disabled={busy || selectedVideos.length === 0 || (!bulkCategory.trim() && !bulkTag.trim())}
                    >
                      Применить
                    </button>

                    <button
                      className="btn btn-danger"
                      type="button"
                      onClick={() => void bulkDeleteVideos()}
                      disabled={busy || selectedVideos.length === 0}
                    >
                      Удалить выбранные
                    </button>
                  </div>
                </div>

                <div className="bulk-video-list">
                  {videos.map((video) => (
                    <label className={`bulk-video-row ${selectedVideos.includes(video.id) ? 'selected' : ''}`} key={video.id}>
                      <input
                        type="checkbox"
                        checked={selectedVideos.includes(video.id)}
                        onChange={() => toggleVideoSelection(video.id)}
                      />

                      {video.previewUrl && (
                        <img src={mediaUrl(video.previewUrl)} alt="" />
                      )}

                      <div>
                        <strong>{smartTitle(video)}</strong>
                        <span>
                          {video.category || 'Без категории'} · {video.tags || 'без тегов'}
                        </span>
                      </div>
                    </label>
                  ))}

                  {videos.length === 0 && (
                    <div className="users-empty">
                      В ленте нет видео.
                    </div>
                  )}
                </div>
              </div>
            )}

            {contentTab === 'telegram' && (
              <div className="content-tab-panel">
                <div className="telegram-center-card telegram-live-card">
                  <div>
                    <strong>Импорт из Telegram</strong>
                    <span>
                      Управление importer прямо из админки: проверка статуса, быстрый импорт и полная синхронизация.
                    </span>
                  </div>

                  <div className="telegram-actions-grid">
                    <button className="btn btn-secondary" type="button" onClick={() => void checkTelegramImporter()} disabled={busy}>
                      Проверить
                    </button>

                    <button className="btn btn-secondary" type="button" onClick={() => void importTelegram(20, 'incremental')} disabled={busy}>
                      Импорт 20
                    </button>

                    <button className="btn btn-secondary" type="button" onClick={() => void importTelegram(100, 'incremental')} disabled={busy}>
                      Импорт 100
                    </button>

                    <button className="btn btn-primary" type="button" onClick={() => void importTelegram(500, 'full')} disabled={busy}>
                      Полная синхронизация
                    </button>
                  </div>

                  {telegramStatusText && (
                    <div className={`telegram-status ${error ? 'telegram-status-error' : ''}`}>
                      {telegramStatusText}
                    </div>
                  )}

                  {telegramStatus && (
                    <div className="telegram-result-grid">
                      <div><span>Статус</span><strong>{telegramStatus.status ?? '—'}</strong></div>
                      <div><span>Скачано</span><strong>{telegramStatus.downloaded ?? '—'}</strong></div>
                      <div><span>Добавлено</span><strong>{telegramStatus.registered ?? '—'}</strong></div>
                      <div><span>Пропущено</span><strong>{telegramStatus.skipped ?? '—'}</strong></div>
                      <div><span>Превью</span><strong>{telegramStatus.previewed ?? '—'}</strong></div>
                      <div><span>Ошибки</span><strong>{telegramStatus.errorsCount ?? 0}</strong></div>
                    </div>
                  )}

                  {telegramStatus?.errors && telegramStatus.errors.length > 0 && (
                    <div className="telegram-errors">
                      {telegramStatus.errors.slice(0, 5).map((item, index) => (
                        <p key={`${item}-${index}`}>{item}</p>
                      ))}
                    </div>
                  )}
                </div>

                <div className="content-hint">
                  Если importer просит телефон или bot token, значит Telegram-сессия не авторизована. Уже загруженные видео при этом остаются доступными.
                </div>
              </div>
            )}

            {contentTab === 'ai' && (
              <div className="content-tab-panel">
                <div className="ai-center-card ai-live-card">
                  <div>
                    <strong>AI-анализ видео</strong>
                    <span>
                      Анализирует превью уже загруженных видео и обновляет название, категорию и теги.
                    </span>
                  </div>

                  <div className="ai-stats-row">
                    <div>
                      <span>Видео в ленте</span>
                      <strong>{videos.length}</strong>
                    </div>

                    <div>
                      <span>Выбрано</span>
                      <strong>{selectedVideos.length}</strong>
                    </div>

                    <div>
                      <span>Обновлено последним запуском</span>
                      <strong>{aiLastUpdated}</strong>
                    </div>
                  </div>

                  <div className="ai-actions-grid">
                    <button
                      className="btn btn-secondary"
                      type="button"
                      onClick={() => void analyzeSelectedVideos()}
                      disabled={busy || (!selectedVideo && selectedVideos.length === 0)}
                    >
                      Анализ выбранных
                    </button>

                    <button
                      className="btn btn-secondary"
                      type="button"
                      onClick={() => void analyzeVisibleVideos()}
                      disabled={busy || videos.length === 0}
                    >
                      Анализ всей ленты
                    </button>
                  </div>

                  {aiStatus && (
                    <div className="ai-status">
                      {aiStatus}
                    </div>
                  )}
                </div>

                <div className="content-hint">
                  Если выбрано несколько видео во вкладке «Редактор», AI обработает их. Если ничего не выбрано, кнопка «Анализ выбранных» обработает текущее открытое видео.
                </div>
              </div>
            )}

            {contentTab === 'stats' && (
              <div className="content-tab-panel">
                <div className="content-section-title">
                  <strong>Статистика проекта</strong>
                  <span>Обновляется из backend</span>
                </div>

                <div className="content-stats-grid stats-grid-main">
                  <div>
                    <span>Всего видео</span>
                    <strong>{stats?.videos ?? '—'}</strong>
                  </div>

                  <div>
                    <span>Пользователи</span>
                    <strong>{stats?.users ?? '—'}</strong>
                  </div>

                  <div>
                    <span>Просмотры</span>
                    <strong>{stats?.views ?? '—'}</strong>
                  </div>

                  <div>
                    <span>Лайки</span>
                    <strong>{stats?.likes ?? '—'}</strong>
                  </div>

                  <div>
                    <span>Избранное</span>
                    <strong>{stats?.favorites ?? '—'}</strong>
                  </div>

                  <button
                    className="content-stat-button"
                    type="button"
                    onClick={() => void loadReports()}
                    disabled={busy}
                  >
                    <span>Жалобы</span>
                    <strong>{stats?.reports ?? '—'}</strong>
                  </button>
                </div>

                <div className="content-stats-grid stats-grid-extra">
                  <div>
                    <span>Видео в ленте</span>
                    <strong>{videos.length}</strong>
                  </div>

                  <div>
                    <span>Выбрано</span>
                    <strong>{selectedVideos.length}</strong>
                  </div>

                  <div>
                    <span>Новых сегодня</span>
                    <strong>{stats?.newVideosToday ?? '—'}</strong>
                  </div>

                  <div>
                    <span>Новых за неделю</span>
                    <strong>{stats?.newVideosWeek ?? '—'}</strong>
                  </div>

                  <div>
                    <span>Средняя длительность</span>
                    <strong>{formatStatDuration(stats?.avgDurationSec)}</strong>
                  </div>

                  <div>
                    <span>Лайков на видео</span>
                    <strong>{formatAverage(stats?.avgLikesPerVideo)}</strong>
                  </div>
                </div>

                <div className="top-stats-grid">
                  <div className="top-stat-box">
                    <strong>Топ категорий</strong>

                    {(stats?.topCategories ?? []).map((item) => (
                      <button
                        key={item.name}
                        type="button"
                        className="top-stat-row"
                        onClick={() => void loadQuickCategory(item.name)}
                      >
                        <span>{item.name}</span>
                        <b>{item.total}</b>
                      </button>
                    ))}

                    {(stats?.topCategories ?? []).length === 0 && (
                      <p>Пока нет данных.</p>
                    )}
                  </div>

                  <div className="top-stat-box">
                    <strong>Топ тегов</strong>

                    {(stats?.topTags ?? []).map((item) => (
                      <button
                        key={item.name}
                        type="button"
                        className="top-stat-row"
                        onClick={() => void loadQuickTag(item.name)}
                      >
                        <span>{item.name}</span>
                        <b>{item.total}</b>
                      </button>
                    ))}

                    {(stats?.topTags ?? []).length === 0 && (
                      <p>Пока нет данных.</p>
                    )}
                  </div>
                </div>

                <div className="top-videos-grid">
                  <div className="top-video-box">
                    <strong>Топ видео по просмотрам</strong>

                    {(stats?.topByViews ?? []).map((video) => (
                      <button
                        key={video.id}
                        type="button"
                        className="top-video-row"
                        onClick={() => {
                          setShowBulk(false)
                          setSelectedId(video.id)
                        }}
                      >
                        {video.previewUrl ? (
                          <img src={mediaUrl(video.previewUrl)} alt="" />
                        ) : (
                          <div className="top-video-empty">—</div>
                        )}

                        <div>
                          <span>{clip(video.caption || `Видео #${video.id}`, 48)}</span>
                          <small>{video.views} просмотров · {video.likes} лайков</small>
                        </div>
                      </button>
                    ))}

                    {(stats?.topByViews ?? []).length === 0 && (
                      <p>Пока нет данных.</p>
                    )}
                  </div>

                  <div className="top-video-box">
                    <strong>Топ видео по лайкам</strong>

                    {(stats?.topByLikes ?? []).map((video) => (
                      <button
                        key={video.id}
                        type="button"
                        className="top-video-row"
                        onClick={() => {
                          setShowBulk(false)
                          setSelectedId(video.id)
                        }}
                      >
                        {video.previewUrl ? (
                          <img src={mediaUrl(video.previewUrl)} alt="" />
                        ) : (
                          <div className="top-video-empty">—</div>
                        )}

                        <div>
                          <span>{clip(video.caption || `Видео #${video.id}`, 48)}</span>
                          <small>{video.likes} лайков · {video.views} просмотров</small>
                        </div>
                      </button>
                    ))}

                    {(stats?.topByLikes ?? []).length === 0 && (
                      <p>Пока нет данных.</p>
                    )}
                  </div>
                </div>

                <div className="top-videos-grid top-videos-grid-wide">
                  <div className="top-video-box">
                    <strong>Топ видео по рейтингу</strong>

                    {(stats?.topByRating ?? []).map((video) => (
                      <button
                        key={video.id}
                        type="button"
                        className="top-video-row"
                        onClick={() => {
                          setShowBulk(false)
                          setSelectedId(video.id)
                        }}
                      >
                        {video.previewUrl ? (
                          <img src={mediaUrl(video.previewUrl)} alt="" />
                        ) : (
                          <div className="top-video-empty">—</div>
                        )}

                        <div>
                          <span>{clip(video.caption || `Видео #${video.id}`, 48)}</span>
                          <small>{topVideoMeta(video, 'rating')}</small>
                        </div>
                      </button>
                    ))}

                    {(stats?.topByRating ?? []).length === 0 && (
                      <p>Пока нет данных.</p>
                    )}
                  </div>

                  <div className="top-video-box">
                    <strong>Топ по избранному</strong>

                    {(stats?.topByFavorites ?? []).map((video) => (
                      <button
                        key={video.id}
                        type="button"
                        className="top-video-row"
                        onClick={() => {
                          setShowBulk(false)
                          setSelectedId(video.id)
                        }}
                      >
                        {video.previewUrl ? (
                          <img src={mediaUrl(video.previewUrl)} alt="" />
                        ) : (
                          <div className="top-video-empty">—</div>
                        )}

                        <div>
                          <span>{clip(video.caption || `Видео #${video.id}`, 48)}</span>
                          <small>{topVideoMeta(video, 'favorites')}</small>
                        </div>
                      </button>
                    ))}

                    {(stats?.topByFavorites ?? []).length === 0 && (
                      <p>Пока нет данных.</p>
                    )}
                  </div>
                </div>

                <div className="top-videos-grid top-videos-grid-wide">
                  <div className="top-video-box top-video-box-danger">
                    <strong>Спорные видео</strong>

                    {(stats?.controversialVideos ?? []).map((video) => (
                      <button
                        key={video.id}
                        type="button"
                        className="top-video-row"
                        onClick={() => {
                          setShowBulk(false)
                          setSelectedId(video.id)
                        }}
                      >
                        {video.previewUrl ? (
                          <img src={mediaUrl(video.previewUrl)} alt="" />
                        ) : (
                          <div className="top-video-empty">—</div>
                        )}

                        <div>
                          <span>{clip(video.caption || `Видео #${video.id}`, 48)}</span>
                          <small>{topVideoMeta(video, 'reports')}</small>
                        </div>
                      </button>
                    ))}

                    {(stats?.controversialVideos ?? []).length === 0 && (
                      <p>Пока нет жалоб.</p>
                    )}
                  </div>

                  <div className="rating-info-box">
                    <strong>Как считается рейтинг</strong>
                    <span>Просмотр: +1</span>
                    <span>Лайк: +3</span>
                    <span>Избранное: +5</span>
                    <span>Жалоба: -10</span>
                  </div>
                </div>

                <button
                  className="btn btn-secondary"
                  type="button"
                  onClick={() => auth?.token && void loadStats(auth.token)}
                  disabled={busy}
                >
                  Обновить статистику
                </button>
              </div>
            )}

          </div>
        </div>
      )}

    </div>
  )
}

createRoot(document.getElementById('root')!).render(<App />)