import React, { useEffect, useMemo, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import '@fontsource-variable/manrope/index.css'
import { ArrowLeft, ArrowRight, Bookmark, ChevronLeft, ChevronRight, Flag, Heart, Maximize, Minimize,
  Pause, Play, RotateCw, Share2, ThumbsDown, X } from 'lucide-react'
import { Shell } from './site/Shell'
import { StudioCatalog, type CatalogPage } from './site/Studio'
import { Player } from './site/Player'
import { Dialog, ShareDialog, Queue, Details, canShare, caption } from './site/Library'
import { emptyFilters, readRoute, searchPath, titles, videoPath, type Filters, type FeedMode, type AdminTab } from './site/navigation'
import './style.css'
import './site/site.css'
import { AppearancePicker, AppearanceProvider, AppleButton } from './ui/Appearance'
import { AmbientLight, GlassSwitch, PlayLens, useGlass } from './ui/Glass'
import './ui/glass.css'
import { apiUrl } from './api/client'
import { migrateBrowserStorage } from './api/browser-storage'
import { acknowledgeProgress, enqueueProgress, readProgressQueue, type ProgressQueueItem } from './api/progress-queue'
import { isApiError } from './api/errors'
import {
  analyzeVideosWithAi,
  bulkDeleteVideos as bulkDeleteVideosRequest,
  bulkUpdateVideoMetadata,
  deleteUser as deleteUserRequest,
  deleteVideo as deleteVideoRequest,
  getAdminStats,
  getAdminMediaVideo,
  getVideoAiJob,
  getAdminUsers,
  getAdminVideos,
  getSystemDiagnostics,
  getTelegramImporterHealth,
  reprocessVideo,
  runTelegramImport,
  updateUserRole as updateUserRoleRequest,
  uploadVideo as uploadVideoRequest,
  updateVideoMetadata,
  updateVideoStatus
} from './api/admin-api'
import { deleteOwnAccount, changeUserPassword, loginUser, registerUser, saveOnboardingInterests } from './api/auth-api'
import { apiErrorFromResponse, getUserErrorMessage } from './api/errors'
import { getRecommendationPage } from './api/recommendation-api'
import { getVideoReports, reportVideo, resolveVideoReport, restoreReportedVideo as restoreReportedVideoRequest } from './api/report-api'
import { searchVideos, type SearchVideosParams } from './api/search-api'
import { nextFeedBatch } from './api/shorts-pagination'
import { readPlayerSettings, savePlayerSettings } from './api/player-settings'
import { advancePlayback, minimumWatchSeconds, playbackSample, type PlaybackSample } from './api/playback-tracker'
import {
  getFavoriteVideos,
  type VideoDto as Video,
  getContinueWatchingVideos,
  getLatestVideos,
  getPopularVideos,
  getVideoFeed,
  getVideoById,
  recordImpression,
  getWatchHistory,
  getVideosByCategory,
  getVideosByTag,
  removeVideoFromHistory,
  saveVideoProgress as saveVideoProgressRequest,
  toggleVideoFavorite,
  toggleVideoLike
} from './api/video-api'

type Role = 'ADMIN' | 'USER'

type DialogMode = 'login' | 'shortcuts' | 'share' | 'edit' | 'settings' | 'appearance'
type LoginIntent = 'like' | 'favorite' | 'report' | 'hide' | 'profile' | 'section'
type SavedPage = {
  videos: Video[]; id: number; mode: FeedMode; filters: Filters; cursor: FeedCursor | null
  scroll: number; top: number; time: number; shorts: boolean; path: string; token?: string
}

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
  qualityScore?: number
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
  topByQuality?: TopVideoStat[]
  controversialVideos?: TopVideoStat[]
  retention?: {
    averageProgressPercent: number
    completionRatePercent: number
    quickExitRatePercent: number
    d1Percent?: number
    d7Percent?: number
    d30Percent?: number
    cohorts?: { cohortDate: string; users: number; d1Percent: number; d7Percent: number; d30Percent: number }[]
  }
  activity?: { dau: number; wau: number; mau: number }
  sessions?: { sessions: number; averageDurationSec: number; videosPerSession: number }
  conversions?: {
    firstLikeUserPercent: number
    openedFavoritesUserPercent: number
    impressionToViewPercent: number
    viewToLikePercent: number
  }
  skips?: { first1Sec: number; first3Sec: number; first5Sec: number }
  funnel?: {
    shown: number
    playbackStarted: number
    watched25: number
    watched50: number
    watched90: number
    liked: number
    favorited: number
  }
  categoryWatchTime?: { name: string; averageWatchTimeSec: number; totalWatchTimeSec: number }[]
  recommendationQuality?: {
    newUserViewToLikePercent: number
    returningUserViewToLikePercent: number
    newUserCompletionPercent: number
    returningUserCompletionPercent: number
  }
  searchAnalytics?: {
    emptySearchPercent: number
    topZeroResultQueries: StatItem[]
  }
  importStats?: {
    downloaded: number
    registered: number
    duplicates: number
    errors: number
    previewed: number
    withoutPreview: number
    withoutCategory: number
    withoutTags: number
  }
  problems?: {
    withoutPreview: number
    withoutDuration: number
    withoutCategory: number
    withoutTags: number
    quarantined: number
    failedProcessing: number
  }
}


type SystemDiagnostics = {
  backend: { status: string; message?: string | null }
  database: { status: string; message?: string | null }
  importer: { status: string; message?: string | null }
  ollama: { status: string; message?: string | null }
  storage: {
    directory: string
    usableBytes: number
    totalBytes: number
    configuredMaxBytes: number
    fileCount: number
    databaseVideoCount: number
    orphanFiles: number
    missingFiles: number
  }
  observability: {
    avgImportSeconds: number
    avgFfmpegSeconds: number
    avgAiSeconds: number
    frequentErrors: StatItem[]
    diskFillBytesPerDay: number
    storageExhaustionDate: string | null
  }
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
  videoStatus?: string | null
  videoCategory?: string | null
  videoTags?: string | null
}

type AiJobResult = {
  id: string
  status: string
  updated: number
  attempts: number
  error?: string | null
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
  errors?: number
  errorDetails?: string[]
  error?: string
  type?: string
}

type UndoToast = {
  id: number
  message: string
  actionLabel: string
  onUndo: () => Promise<void> | void
}

type ApiInit = RequestInit & {
  retries?: number
  retryUnsafe?: boolean
}

type NetworkStatus = {
  online: boolean
  retrying: boolean
  message: string
}

type FeedCursor =
    | { kind: 'recommended'; sessionId: string; page: number }
    | { kind: 'latest'; page: number }
    | { kind: 'search'; filters: SearchVideosParams; page: number }
type VideoCollectionSource = (options: { token?: string; signal: AbortSignal }) =>
    Promise<Video[] | { items: Video[]; cursor: FeedCursor | null }>

const STORAGE_KEY = 'melltok_auth'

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
  return getUserErrorMessage(await apiErrorFromResponse(response))
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => window.setTimeout(resolve, ms))
}

async function waitForAiJob(token: string, initial: AiJobResult): Promise<AiJobResult> {
  let job = initial
  for (let attempt = 0; attempt < 180; attempt += 1) {
    if (job.status === 'READY') return job
    if (job.status === 'FAILED') throw new Error(job.error || 'AI-обработка завершилась с ошибкой')
    await sleep(1000)
    job = await getVideoAiJob<AiJobResult>(token, job.id)
  }
  throw new Error(`Задание ${job.id.slice(0, 8)} продолжает выполняться в фоне`)
}

function queuedProgress(token = readAuth()?.token): ProgressQueueItem[] {
  return readProgressQueue(localStorage, token)
}

function emitNetworkStatus(status: Partial<NetworkStatus>): void {
  window.dispatchEvent(new CustomEvent('melltok:network-status', { detail: status }))
}

function isRetryableStatus(status: number): boolean {
  return status === 408 || status === 429 || status >= 500
}

function shouldRetryRequest(method: string, init: ApiInit): boolean {
  if (init.keepalive) return false
  if (init.retryUnsafe) return true
  return method === 'GET' || method === 'HEAD'
}

async function api(path: string, init: ApiInit = {}, token?: string): Promise<Response> {
  const headers = new Headers(init.headers)
  const method = (init.method || 'GET').toUpperCase()
  const retries = init.retries ?? (shouldRetryRequest(method, init) ? 2 : 0)

  if (init.body !== undefined && !(init.body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }

  if (token) headers.set('Authorization', `Bearer ${token}`)

  for (let attempt = 0; attempt <= retries; attempt++) {
    try {
      if (!navigator.onLine) throw new TypeError('offline')
      const response = await fetch(apiUrl(path), { ...init, headers })
      if (attempt < retries && isRetryableStatus(response.status)) {
        emitNetworkStatus({ online: true, retrying: true, message: 'Повторная попытка...' })
        await sleep(Math.min(5000, 500 * 2 ** attempt))
        continue
      }
      emitNetworkStatus({ online: true, retrying: false, message: '' })
      return response
    } catch (err) {
      if ((err as Error).name === 'AbortError') throw err
      if (attempt >= retries) {
        emitNetworkStatus({
          online: navigator.onLine,
          retrying: false,
          message: navigator.onLine ? 'Видео временно недоступно' : 'Соединение потеряно'
        })
        throw err
      }
      emitNetworkStatus({
        online: navigator.onLine,
        retrying: true,
        message: navigator.onLine ? 'Повторная попытка...' : 'Соединение потеряно. Повторная попытка...'
      })
      await sleep(Math.min(5000, 500 * 2 ** attempt))
    }
  }

  throw new TypeError('Network request failed')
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

function formatBytes(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return '—'
  const units = ['Б', 'КБ', 'МБ', 'ГБ', 'ТБ']
  let size = Math.max(0, value)
  let unit = 0
  while (size >= 1024 && unit < units.length - 1) {
    size /= 1024
    unit += 1
  }
  return `${size.toFixed(unit === 0 ? 0 : 1)} ${units[unit]}`
}

function topVideoMeta(video: TopVideoStat, mode: 'views' | 'likes' | 'rating' | 'favorites' | 'quality' | 'reports'): string {
  if (mode === 'views') return `${video.views} просмотров · ${video.likes} лайков`
  if (mode === 'likes') return `${video.likes} лайков · ${video.views} просмотров`
  if (mode === 'favorites') return `${video.favorites ?? 0} в избранном · рейтинг ${video.rating ?? 0}`
  if (mode === 'reports') return `${video.reports ?? 0} жалоб · рейтинг ${video.rating ?? 0}`
  if (mode === 'rating') return `рейтинг ${video.rating ?? 0} · качество ${formatAverage(video.qualityScore, 1)}`
  if (mode === 'quality') return `качество ${formatAverage(video.qualityScore, 1)} · ${video.views} просмотров`
  return `рейтинг ${video.rating ?? 0} · ${video.views} просмотров`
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
  return source ? apiUrl(source) : ''
}


function App() {
  const [auth, setAuth] = useState<Auth | null>(() => readAuth())
  const [mode, setMode] = useState<'login' | 'register'>('login')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [oldPassword, setOldPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [videos, setVideos] = useState<Video[]>([])
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [feedMode, setFeedMode] = useState<FeedMode>('feed')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [undoToast, setUndoToast] = useState<UndoToast | null>(null)
  const [networkStatus, setNetworkStatus] = useState<NetworkStatus>(() => ({
    online: navigator.onLine,
    retrying: false,
    message: navigator.onLine ? '' : 'Соединение потеряно'
  }))
  const [localDurations, setLocalDurations] = useState<Record<number, number>>({})
  const [search, setSearch] = useState('')
  const [searchCategory, setSearchCategory] = useState('')
  const [searchTag, setSearchTag] = useState('')
  const [searchSort, setSearchSort] = useState('relevance')
  const searchTimerRef = useRef<number | undefined>(undefined)
  const [dialog,setDialog] = useState<DialogMode | null>(null)
  const [cinema,setCinema] = useState(false)
  const [shareTime,setShareTime] = useState(0)
  const [missing,setMissing] = useState(false)
  const [loadingFeed,setLoadingFeed] = useState(true)
  const loginIntent = useRef<LoginIntent>('profile')
  const loginPath = useRef('/')
  const pendingAction = useRef<{id:number; intent:LoginIntent} | null>(null)
  const pendingTime = useRef<{id:number;time:number;play:boolean} | null>(null)
  const savedPages = useRef(new Map<number,SavedPage>())
  const restoreRoute = useRef<() => void>(()=>{})
  const adminActive = useRef(false)
  const [videoError, setVideoError] = useState('')
  const [autoNext, setAutoNext] = useState(() => localStorage.getItem('melltok_auto_next') !== 'false')
  const [systemDiagnostics, setSystemDiagnostics] = useState<SystemDiagnostics | null>(null)
  const [catalog,setCatalog] = useState<CatalogPage|null>(null)
  const [adminPreview,setAdminPreview] = useState<Video|null>(null)
  const [adminUsers, setAdminUsers] = useState<AdminUser[]>([])
  const [userSearch, setUserSearch] = useState('')
  const [showReportDialog, setShowReportDialog] = useState(false)
  const [adminReports, setAdminReports] = useState<VideoReport[]>([])
  const [reportCustomReason, setReportCustomReason] = useState('')
  const [editCaption, setEditCaption] = useState('')
  const [editCategory, setEditCategory] = useState('')
  const [editTags, setEditTags] = useState('')
  const [stats, setStats] = useState<AdminStats | null>(null)
  const [selectedVideos, setSelectedVideos] = useState<number[]>([])
  const [bulkCategory, setBulkCategory] = useState('')
  const [bulkTag, setBulkTag] = useState('')
  const [bulkTagRemove, setBulkTagRemove] = useState('')
  const [bulkStatus, setBulkStatus] = useState('')
  const [adminIssue, setAdminIssue] = useState('')
  const [uploadFile, setUploadFile] = useState<File | null>(null)
  const [uploadCaption, setUploadCaption] = useState('')
  const [showBulk, setShowBulk] = useState(false)
  const [reportReason, setReportReason] = useState('Не тот тег')
  const [contentTab, setContentTab] = useState<AdminTab>('filters')
  const [bulkFilterCategory, setBulkFilterCategory] = useState('')
  const [bulkFilterTag, setBulkFilterTag] = useState('')
  const [aiStatus, setAiStatus] = useState('')
  const [aiLastUpdated, setAiLastUpdated] = useState(0)
  const [telegramStatus, setTelegramStatus] = useState<TelegramImportResult | null>(null)
  const [telegramStatusText, setTelegramStatusText] = useState('')
  const [initialPlayerSettings] = useState(() => readPlayerSettings(localStorage))
  const playerSettingsRef = useRef(initialPlayerSettings)
  const [playbackRate, setPlaybackRate] = useState(initialPlayerSettings.rate)
  const [shortsMode, setShortsMode] = useState(false)
  const [shortsFullscreen, setShortsFullscreen] = useState(false)
  const [shortsPausedByUser, setShortsPausedByUser] = useState(false)
  const [loadingMore, setLoadingMore] = useState(false)
  const [cursor, setCursor] = useState<FeedCursor | null>(null)
  const [loadMoreError, setLoadMoreError] = useState('')
  const moreRequestRef = useRef<AbortController | null>(null)
  const advanceFromRef = useRef<number | null>(null)
  const playNextRef = useRef<number | null>(null)
  const queueRef = useRef(videos)
  const listRef = useRef<HTMLDivElement | null>(null)
  const impressionRef = useRef<string | null>(null)
  queueRef.current = videos
  const [showOnboarding, setShowOnboarding] = useState(false)
  const [onboardingStep, setOnboardingStep] = useState<'topics' | 'cards'>('topics')
  const [selectedInterests, setSelectedInterests] = useState<string[]>([])
  const [onboardingCardIndex, setOnboardingCardIndex] = useState(0)
  const videoRef = useRef<HTMLVideoElement | null>(null)
  const shortsVideoRefs = useRef<Map<number, HTMLVideoElement>>(new Map())
  const shortsWheelAtRef = useRef(0)
  const shortsTouchStartRef = useRef<number | null>(null)
  const suppressShortsPauseRef = useRef(false)
  const selectedVideoRef = useRef<Video | null>(null)
  const authTokenRef = useRef<string | undefined>(auth?.token)
  const feedModeRef = useRef<FeedMode>(feedMode)
  const shortsModeRef = useRef(false)
  const progressSaveAtRef = useRef<Map<number, number>>(new Map())
  const progressPayloadRef = useRef<Map<number, string>>(new Map())
  const watchedSecondsRef = useRef<Map<number, number>>(new Map())
  const playbackSamplesRef = useRef<Map<number, PlaybackSample>>(new Map())
  const undoToastTimerRef = useRef<number | null>(null)
  const optimisticActionIdsRef = useRef<Set<string>>(new Set())
  const feedAbortRef = useRef<AbortController | null>(null)
  const collectionVersion = useRef(0)
  const progressSyncingRef = useRef(false)
  const pausedByVisibilityRef = useRef(false)

  const quickCategories = ['Мемы', 'Люди', 'Места', 'Быт', 'Еда', 'Игры', 'Животные', 'Транспорт', 'Спорт', 'Музыка', 'Другое']
  const onboardingInterests = ['Мемы', 'Игры', 'Животные', 'Музыка', 'Спорт', 'Еда', 'Транспорт', 'Путешествия', 'Люди', 'Места', 'Быт', 'Другое']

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

  const selectedIndex = useMemo(
      () => selectedVideo ? videos.findIndex((video) => video.id === selectedVideo.id) : -1,
      [videos, selectedVideo?.id]
  )

  const shortsPreloadCount = useMemo(() => {
    const connection = (navigator as Navigator & {
      connection?: { saveData?: boolean; effectiveType?: string }
    }).connection
    if (connection?.saveData) return 1
    if (connection?.effectiveType && /(^slow-2g$|^2g$|^3g$)/i.test(connection.effectiveType)) return 1
    return 2
  }, [])

  const shortsWindow = useMemo(() => {
    if (selectedIndex < 0) return []
    const start = Math.max(0, selectedIndex - 1)
    const end = Math.min(videos.length, selectedIndex + shortsPreloadCount + 1)
    return videos.slice(start, end)
  }, [videos, selectedIndex, shortsPreloadCount])

  const onboardingCards = useMemo(() => videos.slice(0, 15), [videos])
  const onboardingVideo = onboardingCards[onboardingCardIndex] ?? null

  const filteredUsers = useMemo(
      () =>
          adminUsers.filter((user) =>
              user.username.toLowerCase().includes(userSearch.trim().toLowerCase())
          ),
      [adminUsers, userSearch]
  )

  selectedVideoRef.current = selectedVideo
  authTokenRef.current = auth?.token

  useEffect(() => {
    const handleAuthExpired = (event: Event) => {
      const token = (event as CustomEvent<{ token?: string }>).detail?.token
      if (!token || token !== authTokenRef.current || token !== readAuth()?.token) return
      authTokenRef.current = undefined
      saveAuth(null)
      setAuth(null)
      clearPersonalFeed()
      void loadHome(null)
      setError('Сессия истекла. Войдите снова.')
    }

    window.addEventListener('melltok:auth-expired', handleAuthExpired)
    return () => window.removeEventListener('melltok:auth-expired', handleAuthExpired)
  }, [])
  feedModeRef.current = feedMode
  shortsModeRef.current = shortsMode

  useEffect(() => {
    window.history.scrollRestoration = 'manual'
    const restore = () => restoreRoute.current()
    window.addEventListener('popstate',restore)
    restore()
    return () => window.removeEventListener('popstate',restore)
  }, [])

  useEffect(() => {
    watchedSecondsRef.current.clear()
    playbackSamplesRef.current.clear()
    progressPayloadRef.current.clear()
    progressSaveAtRef.current.clear()
    if (auth?.token && navigator.onLine) void syncQueuedProgress()
  }, [auth?.token])

  useEffect(() => {
    if (auth?.role === 'ADMIN') {
      void loadStats(auth.token)
    } else {
      setStats(null)
    }
  }, [auth?.token, auth?.role])


  useEffect(() => {
    if (!selectedVideo) return
    setVideoError('')
    setEditCaption(selectedVideo.caption ?? '')
    setEditCategory(selectedVideo.category ?? '')
    setEditTags(selectedVideo.tags ?? '')
  }, [selectedVideo?.id])

  useEffect(() => {
    localStorage.setItem('melltok_auto_next', String(autoNext))
  }, [autoNext])

  useEffect(() => () => {
    if (undoToastTimerRef.current != null) window.clearTimeout(undoToastTimerRef.current)
  }, [])

  useEffect(() => {
    const handleOnline = (): void => {
      setNetworkStatus({ online: true, retrying: true, message: 'Повторная попытка...' })
      void syncQueuedProgress()
    }
    const handleOffline = (): void => {
      setNetworkStatus({ online: false, retrying: false, message: 'Соединение потеряно' })
    }
    const handleNetworkStatus = (event: Event): void => {
      const detail = (event as CustomEvent<Partial<NetworkStatus>>).detail
      setNetworkStatus((current) => ({ ...current, ...detail }))
    }

    window.addEventListener('online', handleOnline)
    window.addEventListener('offline', handleOffline)
    window.addEventListener('melltok:network-status', handleNetworkStatus)
    if (navigator.onLine) void syncQueuedProgress()
    return () => {
      window.removeEventListener('online', handleOnline)
      window.removeEventListener('offline', handleOffline)
      window.removeEventListener('melltok:network-status', handleNetworkStatus)
    }
  }, [])

  useEffect(() => {
    const handleKey = (event: KeyboardEvent): void => {
      if (dialog || showBulk || showOnboarding || event.ctrlKey || event.altKey || event.metaKey) return
      if (showReportDialog) {
        if (event.key === 'Escape') {
          event.preventDefault()
          setShowReportDialog(false)
        }
        return
      }
      if (shortsFullscreen && event.key === 'Escape') {
        event.preventDefault()
        setShortsFullscreen(false)
        return
      }
      const target = event.target as HTMLElement | null
      if (target?.closest('input, textarea, select, button, [contenteditable="true"]')) return
      const key = event.key.toLowerCase()
      if (key === 't' && !shortsMode) {setCinema(value=>!value); return}
      if (shortsMode && (key === 'arrowup' || key === 'arrowdown')) {
        event.preventDefault()
        moveShort(key === 'arrowup' ? -1 : 1)
        return
      }
      if (event.repeat && (event.code === 'Space' || key === 'm' || key === 'f' || key === 'l')) {
        event.preventDefault()
        return
      }
      if (event.code === 'Space') {
        event.preventDefault()
        const player = videoRef.current
        if (player) {
          if (player.paused) {
            if (shortsMode) setShortsPausedByUser(false)
            void player.play().catch(() => {
              if (shortsMode) setShortsPausedByUser(true)
            })
          } else {
            if (shortsMode) setShortsPausedByUser(true)
            player.pause()
          }
        }
      } else if (event.key === 'ArrowRight') {
        event.preventDefault()
        seekVideo(10)
      } else if (event.key === 'ArrowLeft') {
        event.preventDefault()
        seekVideo(-10)
      } else if (event.key === 'ArrowUp') {
        event.preventDefault()
        changeVolume(0.05)
      } else if (event.key === 'ArrowDown') {
        event.preventDefault()
        changeVolume(-0.05)
      } else if (key === 'm') {
        event.preventDefault()
        toggleMute()
      } else if (key === 'f') {
        event.preventDefault()
        openFullscreen()
      } else if (key === 'l') {
        void likeSelected()
      }
    }
    window.addEventListener('keydown', handleKey)
    return () => window.removeEventListener('keydown', handleKey)
  }, [videos, selectedVideo?.id, auth?.token, shortsMode, shortsFullscreen, showReportDialog, showBulk, dialog, showOnboarding, cursor])

  useEffect(() => {
    const flushProgress = (): void => {
      const player = videoRef.current
      const video = selectedVideoRef.current
      const token = authTokenRef.current
      if (!player || !video || !token || player.currentTime <= 0) return

      const positionSec = Math.max(0, Math.floor(player.currentTime))
      const durationSec = Number.isFinite(player.duration) && player.duration > 0
          ? Math.round(player.duration)
          : video.durationSec
      trackPlayback(video.id, player)
      const watchedSec = Math.min(86400, Math.max(0, watchedSecondsRef.current.get(video.id) ?? video.watchedSec ?? 0))

      void api(`/api/videos/${video.id}/progress`, {
        method: 'POST',
        body: JSON.stringify({ positionSec, durationSec, watchedSec }),
        keepalive: true
      }, token).catch(() => undefined)
    }

    const handleVisibilityChange = (): void => {
      const player = videoRef.current
      if (document.visibilityState === 'hidden') {
        if (player && selectedVideoRef.current) trackPlayback(selectedVideoRef.current.id, player)
        clearPlaybackTracking()
        if (player && !player.paused) {
          pausedByVisibilityRef.current = true
          if (shortsModeRef.current) suppressShortsPauseRef.current = true
          player.pause()
        }
        flushProgress()
      } else {
        pausedByVisibilityRef.current = false
      }
    }

    window.addEventListener('beforeunload', flushProgress)
    document.addEventListener('visibilitychange', handleVisibilityChange)

    return () => {
      window.removeEventListener('beforeunload', flushProgress)
      document.removeEventListener('visibilitychange', handleVisibilityChange)
    }
  }, [])

  useEffect(() => () => {
    feedAbortRef.current?.abort()
    moreRequestRef.current?.abort()
  }, [])

  useEffect(() => {
    if (!busy && !loadingMore && cursor && !loadMoreError &&
        (videos.length === 0 || selectedIndex >= videos.length - 3)) {
      void loadMore()
    }
  }, [selectedIndex, videos.length, busy, loadingMore, cursor, loadMoreError])

  useEffect(() => {
    if (!selectedVideo) setShortsFullscreen(false)
    if (shortsMode || !selectedVideo || playNextRef.current !== selectedVideo.id) return
    playNextRef.current = null
    if (document.visibilityState === 'visible') void videoRef.current?.play().catch(() => undefined)
  }, [shortsMode, selectedVideo?.id])

  useEffect(() => {
    const player = videoRef.current
    const id = selectedVideo?.id
    if (!player || !id || showBulk || showOnboarding || showReportDialog || dialog) return
    const impressionKey = JSON.stringify([auth?.username, feedMode, id])
    if (impressionRef.current === impressionKey) return
    let visible = false
    let timer: number | undefined
    let sent = false
    const schedule = () => {
      window.clearTimeout(timer)
      if (!visible || sent || document.hidden || player.readyState < 2) return
      timer = window.setTimeout(() => {
        if (document.hidden || videoRef.current !== player || player.error) return
        sent = true
        impressionRef.current = impressionKey
        void recordImpression(id, feedMode, auth?.token).catch(() => undefined)
      }, 1000)
    }
    const observer = new IntersectionObserver(([entry]) => {
      visible = entry.intersectionRatio >= 0.5
      schedule()
    }, { threshold: 0.5 })
    observer.observe(player)
    player.addEventListener('loadeddata', schedule)
    document.addEventListener('visibilitychange', schedule)
    return () => {
      window.clearTimeout(timer)
      observer.disconnect()
      player.removeEventListener('loadeddata', schedule)
      document.removeEventListener('visibilitychange', schedule)
    }
  }, [selectedVideo?.id, feedMode, auth?.token, shortsMode, showBulk, showOnboarding, showReportDialog, dialog])

  useEffect(() => {
    if (!shortsMode || !selectedVideo || dialog || showReportDialog || showBulk) return

    shortsVideoRefs.current.forEach((player, videoId) => {
      if (videoId === selectedVideo.id) {
        player.playbackRate = playbackRate
        player.volume = playerSettingsRef.current.volume
        player.muted = playerSettingsRef.current.muted
        if (document.visibilityState === 'hidden') {
          player.pause()
          return
        }
        if (shortsPausedByUser) {
          player.pause()
        } else {
          void player.play().then(() => beginPlaybackTracking(player)).catch(error => {
            if (error.name==='NotAllowedError' && videoRef.current===player) setShortsPausedByUser(true)
          })
        }
      } else {
        player.pause()
      }
    })
  }, [shortsMode, selectedVideo?.id, playbackRate, shortsPausedByUser, dialog, showReportDialog, showBulk])

  useEffect(() => {
    if (!shortsMode) return

    shortsWindow.forEach((video) => {
      if (!video.previewUrl) return
      const image = new Image()
      image.src = mediaUrl(video.previewUrl)
    })
  }, [shortsMode, shortsWindow])

  function resetPagination(): void {
    setCatalog(null)
    collectionVersion.current++
    setUndoToast(null)
    window.clearTimeout(searchTimerRef.current)
    moreRequestRef.current?.abort()
    moreRequestRef.current = null
    advanceFromRef.current = null
    playNextRef.current = null
    setLoadingMore(false)
    setCursor(null)
    setLoadMoreError('')
  }

  function clearPersonalFeed(): void {
    savedPages.current.clear()
    pendingAction.current=null
    pendingTime.current=null
    setAdminPreview(null)
    setAdminReports([])
    setAdminUsers([])
    setDialog(null)
    setShortsMode(false)
    setMissing(false)
    adminActive.current = false
    window.history.replaceState(null,'','/')
    feedAbortRef.current?.abort()
    resetPagination()
    setFeedMode('feed')
    setSearch('')
    setSearchCategory('')
    setSearchTag('')
    setSearchSort('relevance')
    setVideos([])
    setSelectedId(null)
    setSelectedVideos([])
    setShowOnboarding(false)
    setShowReportDialog(false)
    setShowBulk(false)
    setStats(null)
    setShortsFullscreen(false)
  }

  async function loadVideoCollection(
      source: VideoCollectionSource,
      nextMode: FeedMode,
      emptyMessage: string,
      tokenOverride?: string | null
  ): Promise<void> {
    flushCurrentVideo()
    resetPagination()
    feedAbortRef.current?.abort()
    const controller = new AbortController()
    feedAbortRef.current = controller
    setLoadingFeed(true)
    setMissing(false)
    const token = tokenOverride === null ? undefined : tokenOverride ?? authTokenRef.current
    setBusy(true)
    setError('')
    setMessage('')
    try {
      const data = await source({ token, signal: controller.signal })
      if (controller.signal.aborted || token !== authTokenRef.current) return
      const nextVideos = Array.isArray(data) ? data : data.items
      impressionRef.current = null
      if (listRef.current) listRef.current.scrollTop = 0
      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      setSelectedVideos([])
      setFeedMode(nextMode)
      setCursor(Array.isArray(data) ? null : data.cursor)
      setShortsPausedByUser(false)
      if (nextMode !== 'search') {
        setSearch('')
        setSearchCategory('')
        setSearchTag('')
        setSearchSort('relevance')
      }
      if (!nextVideos.length) setMessage(emptyMessage)
    } catch (err) {
      if (!controller.signal.aborted && token === authTokenRef.current) {
        setError(getUserErrorMessage(err, 'Не удалось загрузить видео'))
      }
    } finally {
      if (feedAbortRef.current === controller) {
        setLoadingFeed(false)
        feedAbortRef.current = null
        setBusy(false)
      }
    }
  }

  async function loadMore(): Promise<void> {
    if (!cursor || moreRequestRef.current || busy || feedAbortRef.current) return
    const controller = new AbortController()
    moreRequestRef.current = controller
    const token = authTokenRef.current
    const options = { token, signal: controller.signal }
    setLoadingMore(true)
    setLoadMoreError('')
    try {
      const knownIds = new Set(queueRef.current.map(({ id }) => id))
      const batch = await nextFeedBatch<Video>(cursor.page, knownIds, async (page) => {
        if (cursor.kind === 'recommended') return getRecommendationPage(options, cursor.sessionId, page)
        if (cursor.kind === 'search') return searchVideos({ ...cursor.filters, page }, options)
        const items = await getLatestVideos(20, options, page || undefined)
        return { items, page, nextPage: items[items.length - 1]?.id, hasMore: items.length === 20 }
      }, controller.signal)
      if (moreRequestRef.current !== controller || authTokenRef.current !== token) return
      setCursor(batch.hasMore ? { ...cursor, page: batch.nextPage } : null)
      setVideos((current) => {
        const ids = new Set(current.map(({ id }) => id))
        return [...current, ...batch.items.filter(({ id }) => !ids.has(id))]
      })
      const advanceFrom = advanceFromRef.current
      if (batch.items.length && advanceFrom != null && selectedVideoRef.current?.id === advanceFrom) {
        if (!shortsModeRef.current) playNextRef.current = batch.items[0].id
        setShortsPausedByUser(false)
        setSelectedId(batch.items[0].id)
      }
      advanceFromRef.current = null
    } catch (err) {
      if (!controller.signal.aborted && authTokenRef.current === token) {
        setLoadMoreError(getUserErrorMessage(err, 'Не удалось загрузить следующие видео'))
      }
    } finally {
      if (moreRequestRef.current === controller) {
        moreRequestRef.current = null
        setLoadingMore(false)
      }
    }
  }

  async function loadHome(tokenOverride?: string | null): Promise<void> {
    const token = tokenOverride === null ? undefined : tokenOverride ?? authTokenRef.current
    if (token) {
      await loadVideoCollection(async (options) => {
        const data = await getRecommendationPage(options)
        return {
          items: data.items,
          cursor: data.hasMore ? { kind: 'recommended', sessionId: data.sessionId, page: data.page + 1 } : null
        }
      }, 'recommended', 'Новых рекомендаций пока нет. Попробуйте «Популярное» или «История».', token)
    } else {
      await loadVideoCollection(async (options) => {
        const items = await getVideoFeed(20, options)
        return { items, cursor: items.length === 20 ? { kind: 'latest', page: 0 } : null }
      }, 'feed', 'Лента пока пустая.', null)
    }
  }

  async function loadFeed(input: Filters = currentFilters()): Promise<void> {
    const filters = { ...input, size: 20 }
    if (!filters.q && !filters.category && !filters.tag && filters.sort === 'relevance') return loadHome()
    await loadVideoCollection(async (options) => {
      const data = await searchVideos({ ...filters, page: 0 }, options)
      return { items: data.items, cursor: data.hasMore ? { kind: 'search', filters, page: 1 } : null }
    }, 'search', 'Ничего не найдено. Измените запрос или сбросьте фильтры.')
  }

  async function syncQueuedProgress(): Promise<void> {
    const token = authTokenRef.current
    if (!token || progressSyncingRef.current || !navigator.onLine) return
    const queue = queuedProgress(token)
    if (queue.length === 0) {
      setNetworkStatus((current) => current.online ? { ...current, retrying: false, message: '' } : current)
      return
    }

    progressSyncingRef.current = true
    setNetworkStatus({ online: true, retrying: true, message: 'Повторная попытка...' })
    try {
      for (const item of queue) {
        if (authTokenRef.current !== token) return
        const current = queuedProgress(token).find((row) => row.videoId === item.videoId)
        if (current?.revision !== item.revision) continue
        try {
          await saveVideoProgressRequest(item.videoId, token, item.positionSec, item.durationSec, item.watchedSec ?? null)
        } catch (err) {
          // Deleted/unavailable videos must not block every later queue item.
          if (!isApiError(err) || ![400, 403, 404].includes(err.status)) throw err
        }
        acknowledgeProgress(localStorage, token, item)
        if (authTokenRef.current !== token) return
      }
      setNetworkStatus({ online: true, retrying: false, message: 'Прогресс синхронизирован' })
      window.setTimeout(() => {
        setNetworkStatus((current) =>
            current.message === 'Прогресс синхронизирован' ? { ...current, message: '' } : current
        )
      }, 2200)
    } catch {
      setNetworkStatus({ online: navigator.onLine, retrying: false, message: navigator.onLine ? 'Видео временно недоступно' : 'Соединение потеряно' })
    } finally {
      progressSyncingRef.current = false
      if (authTokenRef.current && authTokenRef.current !== token) void syncQueuedProgress()
    }
  }

  async function saveVideoProgress(
      videoId: number,
      position: number,
      duration: number | null,
      force = false
  ): Promise<void> {
    const token = authTokenRef.current
    if (!token || !Number.isFinite(position) || position <= 0) return

    const positionSec = Math.max(0, Math.floor(position))
    const durationSec = duration != null && Number.isFinite(duration) && duration > 0
        ? Math.round(duration)
        : null
    const selectedWatchedSec = selectedVideoRef.current?.id === videoId
        ? selectedVideoRef.current.watchedSec ?? 0
        : 0
    const watchedSec = Math.min(86400, Math.max(0, watchedSecondsRef.current.get(videoId) ?? selectedWatchedSec))
    const now = Date.now()
    const previousSaveAt = progressSaveAtRef.current.get(videoId) ?? 0
    const payloadKey = `${positionSec}:${durationSec ?? ''}:${watchedSec}`

    if (!force && now - previousSaveAt < 5000) return
    if (force && progressPayloadRef.current.get(videoId) === payloadKey) return

    progressSaveAtRef.current.set(videoId, now)
    progressPayloadRef.current.set(videoId, payloadKey)

    const queueItem = { videoId, positionSec, durationSec, watchedSec, updatedAt: now, revision: `${now}-${Math.random()}` }
    const queued = enqueueProgress(localStorage, token, queueItem)
    if (!navigator.onLine) {
      setNetworkStatus({ online: false, retrying: false, message: queued ? 'Соединение потеряно. Прогресс сохранён локально.' : 'Не удалось сохранить прогресс: сеть и локальное хранилище недоступны.' })
      return
    }

    try {
      const updated = await saveVideoProgressRequest(videoId, token, positionSec, durationSec, watchedSec)
      acknowledgeProgress(localStorage, token, queueItem)
      if (authTokenRef.current !== token) return
      watchedSecondsRef.current.set(videoId, Math.max(watchedSec, updated.watchedSec ?? 0))

      setVideos((current) => {
        if (feedModeRef.current === 'continue' && updated.completed) {
          return current.filter((video) => video.id !== videoId)
        }

        return current.map((video) =>
            video.id === videoId ? { ...video, ...updated } : video
        )
      })
    } catch (err) {
      if (isApiError(err) && [400, 403, 404].includes(err.status)) {
        acknowledgeProgress(localStorage, token, queueItem)
      }
      if (authTokenRef.current !== token) return
      progressPayloadRef.current.delete(videoId)
      if (force) {
        setMessage('Продолжить с места остановки можно будет после восстановления сети.')
      }
    }
  }

  function clearPlaybackTracking(videoId = selectedVideoRef.current?.id): void {
    if (videoId != null) playbackSamplesRef.current.delete(videoId)
  }

  function beginPlaybackTracking(player: HTMLVideoElement): void {
    const video = selectedVideoRef.current
    if (document.visibilityState === 'hidden') return
    if (!video || !authTokenRef.current) return
    if (!watchedSecondsRef.current.has(video.id)) {
      watchedSecondsRef.current.set(video.id, video.watchedSec ?? 0)
    }
    playbackSamplesRef.current.set(video.id, playbackSample(player.currentTime))
  }

  function trackPlayback(videoId: number, player: HTMLVideoElement): { before: number; after: number } {
    const previous = playbackSamplesRef.current.get(videoId)
    const advanced = advancePlayback(previous, player.currentTime, performance.now(), player.playbackRate)
    playbackSamplesRef.current.set(videoId, advanced.sample)
    const baseline = watchedSecondsRef.current.get(videoId) ?? selectedVideoRef.current?.watchedSec ?? 0
    if (advanced.watchedDeltaSec <= 0) return { before: baseline, after: baseline }
    const after = baseline + advanced.watchedDeltaSec
    watchedSecondsRef.current.set(videoId, after)
    return { before: baseline, after }
  }

  function resetPlaybackAfterSeek(videoId: number, player: HTMLVideoElement): void {
    playbackSamplesRef.current.set(videoId, playbackSample(player.currentTime))
  }

  function flushCurrentVideo(): void {
    const player = videoRef.current
    const currentVideo = selectedVideoRef.current

    if (!player || !currentVideo) return
    if (document.visibilityState === 'visible') trackPlayback(currentVideo.id, player)
    clearPlaybackTracking(currentVideo.id)

    if (shortsMode) suppressShortsPauseRef.current = true
    player.pause()
    void saveVideoProgress(currentVideo.id, player.currentTime, player.duration, true)
  }

  function selectVideo(videoId: number): void {
    if (videoId === selectedVideoRef.current?.id) return

    flushCurrentVideo()
    advanceFromRef.current = null
    setSelectedId(videoId)
  }

  function moveSelection(offset: number): void {
    const currentId = selectedVideoRef.current?.id
    const queue = queueRef.current
    const current = queue.findIndex((video) => video.id === currentId)
    if (current < 0) return
    const next = queue[current + offset]
    if (next) {
      if (!shortsModeRef.current) playNextRef.current = next.id
      setShortsPausedByUser(false)
      selectVideo(next.id)
    } else if (offset > 0 && cursor) {
      advanceFromRef.current = currentId ?? null
      void loadMore()
    }
  }

  function moveShort(offset: number): void {
    if (shortsModeRef.current) moveSelection(offset)
  }

  function handleShortsWheel(event: React.WheelEvent<HTMLDivElement>): void {
    if (Math.abs(event.deltaY) < 28) return
    // The fullscreen stage locks page scrolling in CSS. React wheel events are passive.
    const now = Date.now()
    if (now - shortsWheelAtRef.current < 520) return
    shortsWheelAtRef.current = now
    moveShort(event.deltaY > 0 ? 1 : -1)
  }

  function handleShortsTouchStart(event: React.TouchEvent<HTMLDivElement>): void {
    shortsTouchStartRef.current = event.touches[0]?.clientY ?? null
  }

  function handleShortsTouchEnd(event: React.TouchEvent<HTMLDivElement>): void {
    const start = shortsTouchStartRef.current
    shortsTouchStartRef.current = null
    const end = event.changedTouches[0]?.clientY
    if (start == null || end == null || Math.abs(start - end) < 48) return
    moveShort(start > end ? 1 : -1)
  }

  function seekVideo(seconds: number): void {
    const player = videoRef.current
    const video = selectedVideoRef.current
    if (!player || !video) return

    const duration = Number.isFinite(player.duration) && player.duration > 0
        ? player.duration
        : video.durationSec
    const upperBound = duration ? Math.max(0, duration - 0.2) : Number.MAX_SAFE_INTEGER
    player.currentTime = Math.max(0, Math.min(upperBound, player.currentTime + seconds))
    void saveVideoProgress(video.id, player.currentTime, duration ?? null, true)
  }

  function handleVideoDoubleClick(event: React.MouseEvent<HTMLVideoElement>): void {
    const rect = event.currentTarget.getBoundingClientRect()
    const isRightSide = event.clientX - rect.left >= rect.width / 2
    seekVideo(isRightSide ? 10 : -10)
  }

  function changeVolume(delta: number): void {
    const player = videoRef.current
    if (!player) return

    player.volume = Math.max(0, Math.min(1, player.volume + delta))
    player.muted = player.volume === 0
  }

  function toggleMute(): void {
    const player = videoRef.current
    if (!player) return
    if (player.volume === 0) {
      player.volume = 0.6
      player.muted = false
    } else {
      player.muted = !player.muted
    }
  }

  function changePlaybackRate(rate: number): void {
    const player = videoRef.current
    setPlaybackRate(rate)
    playerSettingsRef.current = { ...playerSettingsRef.current, rate }
    savePlayerSettings(localStorage, playerSettingsRef.current)
    if (player) player.playbackRate = rate
  }

  function rememberVolume(player: HTMLVideoElement): void {
    if (player !== videoRef.current) return
    playerSettingsRef.current = { ...playerSettingsRef.current, volume: player.volume, muted: player.muted }
    savePlayerSettings(localStorage, playerSettingsRef.current)
  }

  function openFullscreen(): void {
    if (shortsMode) {
      setShortsFullscreen((current) => !current)
      return
    }
    const player = videoRef.current
    if (document.fullscreenElement) {void document.exitFullscreen();return}
    const frame = player?.closest('.screen')
    if (frame?.requestFullscreen) void frame.requestFullscreen().catch(()=>setError('Полноэкранный режим недоступен.'))
    else (player as (HTMLVideoElement & { webkitEnterFullscreen?:()=>void }) | null)?.webkitEnterFullscreen?.()
  }

  async function togglePictureInPicture(): Promise<void> {
    const player = videoRef.current
    if (!player) return

    try {
      if (document.pictureInPictureElement) {
        await document.exitPictureInPicture()
      } else if (document.pictureInPictureEnabled && !player.disablePictureInPicture) {
        await player.requestPictureInPicture()
      }
    } catch (err) {
      setError(getUserErrorMessage(err, 'Picture in Picture недоступен'))
    }
  }

  async function submitAuth(event: React.FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault()
    setBusy(true)
    setError('')
    setMessage('')

    try {
      const nextAuth = mode === 'register'
          ? await registerUser(username, password)
          : await loginUser(username, password)
      flushCurrentVideo()
      selectedVideoRef.current = null
      clearPersonalFeed()
      authTokenRef.current = nextAuth.token
      setAuth(nextAuth)
      saveAuth(nextAuth)
      const intent=loginIntent.current
      const video=selectedVideo
      if(intent==='section') {
        window.history.replaceState(null,'',loginPath.current)
        // Route handlers use the newly rendered account.
        requestAnimationFrame(()=>restoreRoute.current())
      } else if(video && intent!=='profile') {
        const time=videoRef.current?.currentTime || 0
        pendingAction.current={id:video.id,intent}
        window.history.replaceState(null,'',videoPath(video.id,shortsMode))
        await openVideo(video.id,shortsMode,time,nextAuth.token)
      } else await loadHome(nextAuth.token)
      setPassword('')
      if (mode === 'register' && intent==='profile') {
        setSelectedInterests([])
        setOnboardingStep('topics')
        setOnboardingCardIndex(0)
        setShowOnboarding(true)
      }
      setMessage(mode === 'register' ? 'Регистрация выполнена.' : 'Вход выполнен.')
    } catch (err) {
      setError(mode === 'login' && isApiError(err) && err.status === 401
          ? 'Неверный логин или пароль.'
          : getUserErrorMessage(err, 'Ошибка авторизации'))
    } finally {
      setBusy(false)
    }
  }

  function logout(): void {
    flushCurrentVideo()

    authTokenRef.current = undefined
    saveAuth(null)
    setAuth(null)
    clearPersonalFeed()
    watchedSecondsRef.current.clear()
    playbackSamplesRef.current.clear()
    setMessage('Сессия очищена.')
    setError('')
    void loadHome(null)
  }

  async function deleteMyAccount(): Promise<void> {
    if (!auth?.token || busy) return
    if (!window.confirm('Удалить свой аккаунт навсегда? История, избранное и настройки будут удалены. Отменить это действие нельзя.')) return
    const token = auth.token
    setBusy(true)
    setError('')
    try {
      await deleteOwnAccount(token)
      if (authTokenRef.current !== token) return
      authTokenRef.current = undefined
      logout()
      setMessage('Ваш аккаунт удалён.')
    } catch (err) {
      setError(isApiError(err) && err.status === 409
        ? 'Нельзя удалить последнего администратора. Сначала назначьте другого администратора.'
        : getUserErrorMessage(err, 'Не удалось удалить аккаунт'))
    } finally {
      setBusy(false)
    }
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
      const nextAuth = await changeUserPassword(auth.token, oldPassword, newPassword)
      setAuth(nextAuth)
      saveAuth(nextAuth)
      setOldPassword('')
      setNewPassword('')
      setMessage('Пароль изменён.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось изменить пароль'))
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
      const result = await getTelegramImporterHealth(auth.token) as TelegramImportResult
      setTelegramStatus(result)
      setTelegramStatusText(result.chatConfigured ? 'Importer работает, чат настроен.' : 'Importer работает, но чат не настроен.')
    } catch (err) {
      const text = getUserErrorMessage(err, 'Не удалось проверить importer')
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
      const result = await runTelegramImport(auth.token, { limit, mode }) as TelegramImportResult
      setTelegramStatus(result)
      if (result.status === 'busy') {
        setTelegramStatusText('Импорт уже выполняется. Дождитесь окончания текущей загрузки.')
        return
      }

      await loadLatestVideos()
      await loadStats(auth.token)

      const summary = `Импорт завершён: скачано ${result.downloaded ?? 0}, добавлено ${result.registered ?? 0}, пропущено ${result.skipped ?? 0}, ошибок ${result.errors ?? 0}`
      setTelegramStatusText(summary)
      setMessage(summary)
    } catch (err) {
      const text = getUserErrorMessage(err, 'Импорт не удался')
      setTelegramStatusText(text)
      setError(text)
    } finally {
      setBusy(false)
    }
  }

  async function likeSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.token) {
      askLogin('like')
      return
    }

    const id = selectedVideo.id
    const actionKey = `like:${id}`
    if (optimisticActionIdsRef.current.has(actionKey)) return
    const nextLiked = !selectedVideo.likedByMe

    const previousVideo = selectedVideo
    optimisticActionIdsRef.current.add(actionKey)
    setError('')
    setVideos((current) =>
        current.map((video) =>
            video.id === id ? { ...video, likes: Math.max(0, video.likes + (nextLiked ? 1 : -1)), likedByMe: nextLiked } : video
        )
    )

    try {
      const updated = await toggleVideoLike(id, auth.token)
      setVideos((current) =>
          current.map((video) => (video.id === id ? { ...video, ...updated } : video))
      )
    } catch (err) {
      setVideos((current) =>
          current.map((video) => video.id === id ? previousVideo : video)
      )
      setError(getUserErrorMessage(err, 'Не удалось изменить лайк'))
    } finally {
      optimisticActionIdsRef.current.delete(actionKey)
    }
  }

  async function favoriteSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.token) {
      askLogin('favorite')
      return
    }

    const id = selectedVideo.id
    const nextFavorite = !selectedVideo.favoriteByMe
    const previousVideo = selectedVideo
    const actionKey = `favorite:${id}`
    if (optimisticActionIdsRef.current.has(actionKey)) return

    optimisticActionIdsRef.current.add(actionKey)
    setError('')
    setVideos((current) =>
        current.map((video) =>
            video.id === id ? { ...video, favoriteByMe: nextFavorite } : video
        )
    )

    try {
      const updated = await toggleVideoFavorite(id, auth.token)
      setVideos((current) =>
          current.map((video) => (video.id === id ? { ...video, ...updated } : video))
      )
      if (!nextFavorite) {
        showUndo('Видео удалено из избранного', async () => {
          if (!authTokenRef.current) throw new Error('Сессия истекла.')
          const restored = await toggleVideoFavorite(id, authTokenRef.current)
          setVideos((current) =>
              current.some((video) => video.id === id)
                  ? current.map((video) => video.id === id ? { ...video, ...restored } : video)
                  : [restored, ...current]
          )
          setSelectedId(id)
          setMessage('Видео возвращено в избранное.')
        })
      } else if (previousVideo.favoriteByMe !== updated.favoriteByMe) {
        setMessage('Видео добавлено в избранное.')
      }
      await loadStats(auth.token)
    } catch (err) {
      setVideos((current) =>
          current.map((video) => video.id === id ? previousVideo : video)
      )
      setError(getUserErrorMessage(err, 'Не удалось изменить избранное'))
    } finally {
      optimisticActionIdsRef.current.delete(actionKey)
    }
  }

  async function notInterestedSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.token) {
      askLogin('hide')
      return
    }

    const id = selectedVideo.id
    const hiddenVideo = selectedVideo
    const actionKey = `hide:${id}`
    if (optimisticActionIdsRef.current.has(actionKey)) return
    const version = collectionVersion.current
    const isCurrent = () => version === collectionVersion.current && authTokenRef.current === auth.token
    const nextVideos = videos.filter((video) => video.id !== id)
    const removedIndex = videos.findIndex((video) => video.id === id)
    const nextVideo = nextVideos[Math.min(removedIndex, nextVideos.length - 1)]
    const restore = () => {
      if (!isCurrent()) return
      setVideos((current) => current.some((video) => video.id === id) ? current :
          [...current.slice(0, removedIndex), hiddenVideo, ...current.slice(removedIndex)])
      setSelectedId(id)
    }

    optimisticActionIdsRef.current.add(actionKey)
    setError('')
    if (nextVideo) selectVideo(nextVideo.id)
    else setSelectedId(null)
    setVideos(nextVideos)
    setSelectedVideos((current) => current.filter((videoId) => videoId !== id))
    try {
      const response = await api(`/api/videos/${id}/not-interested`, {
        method: 'POST'
      }, auth.token)

      if (!response.ok) throw new Error(await readError(response))

      if (!isCurrent()) return
      showUndo('Видео скрыто как неинтересное', async () => {
        if (!isCurrent()) return
        const undoResponse = await api(`/api/videos/${id}/not-interested`, { method: 'DELETE' }, auth.token)
        if (!undoResponse.ok) throw new Error(await readError(undoResponse))
        if (!isCurrent()) return
        restore()
        setMessage('Видео снова будет появляться в ленте.')
      })
    } catch (err) {
      if (!isCurrent()) return
      restore()
      setError(getUserErrorMessage(err, 'Не удалось скрыть видео'))
    } finally {
      optimisticActionIdsRef.current.delete(actionKey)
    }
  }

  async function removeSelectedFromHistory(): Promise<void> {
    if (!selectedVideo || !auth?.token) return
    if (feedMode !== 'history' && feedMode !== 'continue') return

    const removedVideo = selectedVideo
    const id = removedVideo.id
    const actionKey = `history:${id}`
    const version = collectionVersion.current
    if (optimisticActionIdsRef.current.has(actionKey)) return
    const previousVideos = videos
    const previousSelectedId = selectedId
    const nextVideos = videos.filter((video) => video.id !== id)

    optimisticActionIdsRef.current.add(actionKey)
    setError('')
    setVideos(nextVideos)
    setSelectedVideos((current) => current.filter((videoId) => videoId !== id))
    setSelectedId(nextVideos[0]?.id ?? null)
    try {
      await removeVideoFromHistory(id, auth.token)
      if (version !== collectionVersion.current) return

      showUndo('Видео удалено из истории', () => {
        setVideos((current) => current.some((video) => video.id === id) ? current : [removedVideo, ...current])
        setSelectedId(id)
        setMessage('Видео возвращено в текущий список.')
      })
    } catch (err) {
      if (version !== collectionVersion.current) return
      setVideos(previousVideos)
      setSelectedId(previousSelectedId)
      setError(getUserErrorMessage(err, 'Не удалось удалить видео из истории'))
    } finally {
      optimisticActionIdsRef.current.delete(actionKey)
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
      await reportVideo(selectedVideo.id, auth.token, reason)
      if (authTokenRef.current !== auth.token) return
      setVideos((current) => current.filter(({ id }) => id !== selectedVideo.id))

      setShowReportDialog(false)
      setReportCustomReason('')
      setReportReason('Не тот тег')
      setMessage('Жалоба отправлена.')
      await loadStats(auth.token)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось отправить жалобу'))
    }
  }

  function toggleOnboardingInterest(interest: string): void {
    setSelectedInterests((current) =>
        current.includes(interest)
            ? current.filter((item) => item !== interest)
            : [...current, interest]
    )
  }

  async function submitOnboardingInterests(): Promise<void> {
    if (!auth?.token || selectedInterests.length < 3) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      await saveOnboardingInterests(auth.token, selectedInterests)

      setOnboardingStep('cards')
      setOnboardingCardIndex(0)
      await loadHome()
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось сохранить интересы'))
    } finally {
      setBusy(false)
    }
  }

  async function finishOnboarding(): Promise<void> {
    setShowOnboarding(false)
    setOnboardingStep('topics')
    setOnboardingCardIndex(0)
    if (auth?.token) await loadHome()
    setMessage('Готово. Персональная лента уже подстроилась под первые сигналы.')
  }

  async function rateOnboardingVideo(action: 'like' | 'dislike' | 'skip'): Promise<void> {
    if (!auth?.token || !onboardingVideo) {
      await finishOnboarding()
      return
    }

    setBusy(true)
    setError('')

    try {
      if (action === 'like') {
        const updated = await toggleVideoLike(onboardingVideo.id, auth.token)
        setVideos((current) => current.map((video) => video.id === updated.id ? { ...video, ...updated } : video))
      } else if (action === 'dislike') {
        const response = await api(`/api/videos/${onboardingVideo.id}/not-interested`, { method: 'POST' }, auth.token)
        if (!response.ok) throw new Error(await readError(response))
      }

      const nextIndex = onboardingCardIndex + 1
      if (nextIndex >= Math.min(15, onboardingCards.length)) {
        await finishOnboarding()
      } else {
        setOnboardingCardIndex(nextIndex)
      }
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось сохранить реакцию'))
    } finally {
      setBusy(false)
    }
  }

  async function loadFavorites(): Promise<void> {
    if (!auth?.token) {
      setError('Избранное доступно только после входа.')
      return
    }

    await loadVideoCollection(
        (options) => getFavoriteVideos(50, options),
        'favorites',
        'В избранном пока ничего нет.'
    )
  }


  async function loadPopular(): Promise<void> {
    await loadVideoCollection(
        (options) => getPopularVideos(20, options),
        'popular',
        'Популярных видео пока нет.'
    )
  }

  async function loadHistory(): Promise<void> {
    if (!auth?.token) {
      setError('История доступна только после входа.')
      return
    }

    await loadVideoCollection(
        (options) => getWatchHistory(50, options),
        'history',
        'История пока пуста.'
    )
  }

  async function loadContinueWatching(): Promise<void> {
    if (!auth?.token) {
      setError('Продолжение просмотра доступно только после входа.')
      return
    }

    await loadVideoCollection(
        (options) => getContinueWatchingVideos(50, options),
        'continue',
        'Нет незавершённых видео.'
    )
  }

  async function loadReports(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    setBusy(true)
    setError('')

    try {
      const reports = await getVideoReports(auth.token)
      setAdminReports(Array.isArray(reports) ? reports : [])
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить жалобы'))
    } finally {
      setBusy(false)
    }
  }

  async function closeReport(reportId: number): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    try {
      await resolveVideoReport(reportId, auth.token, 'close')

      setAdminReports((current) => current.filter((report) => report.id !== reportId))
      await loadStats(auth.token)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось закрыть жалобу'))
    }
  }

  async function openReportedVideo(videoId: number): Promise<void> {

    setBusy(true)
    setError('')
    setMessage('')

    try {
      if (!auth?.token || auth.role !== 'ADMIN') return
      const video = await getAdminMediaVideo(auth.token, videoId)
      if(authTokenRef.current===auth.token && adminActive.current)setAdminPreview(video)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось открыть видео из жалобы'))
    } finally {
      setBusy(false)
    }
  }

  async function restoreReportedVideo(report: VideoReport): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return
    const ok = window.confirm(`Вернуть видео #${report.videoId} в публичную ленту и отклонить все открытые жалобы на него?`)
    if (!ok) return

    try {
      await restoreReportedVideoRequest(report.id, auth.token)
      setAdminReports((current) => current.filter((item) => item.videoId !== report.videoId))
      setVideos((current) => current.map((video) => video.id === report.videoId ? { ...video, status: 'ACTIVE' } : video))
      setMessage(`Видео #${report.videoId} возвращено в ленту.`)
      await loadStats(auth.token)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось вернуть видео в ленту'))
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
      await deleteVideoRequest(auth.token, report.videoId)

      // Deletion removes all reports for this video on the backend.
      setAdminReports((current) => current.filter((item) => item.videoId !== report.videoId))
      setVideos((current) => current.filter((video) => video.id !== report.videoId))
      setSelectedId((current) => current === report.videoId ? null : current)

      await loadStats(auth.token)
      setMessage('Видео и связанные жалобы удалены.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить видео из жалобы'))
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
      const queued = await analyzeVideosWithAi<AiJobResult>(auth.token, uniqueIds)
      setAiStatus(`Задание ${queued.id.slice(0, 8)} поставлено в очередь...`)
      const result = await waitForAiJob(auth.token, queued)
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
      const text = getUserErrorMessage(err, 'AI-анализ не удался')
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
      const users = await getAdminUsers(auth.token) as AdminUser[]
      setAdminUsers(users)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить пользователей'))
    } finally {
      setBusy(false)
    }
  }

  async function loadStats(token?: string): Promise<void> {
    const currentToken = token ?? auth?.token
    const currentAuth = readAuth()
    if (!currentToken || currentAuth?.role !== 'ADMIN' || currentAuth.token !== currentToken) return

    try {
      const nextStats = await getAdminStats<AdminStats>(currentToken)
      if (readAuth()?.token === currentToken) setStats(nextStats)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить статистику'))
    }
  }

  async function loadSystemDiagnostics(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return
    setBusy(true)
    setError('')
    try {
      setSystemDiagnostics(await getSystemDiagnostics<SystemDiagnostics>(auth.token))
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить диагностику'))
    } finally {
      setBusy(false)
    }
  }

  async function updateUserRole(userId: number, role: Role): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    try {
      const updated = await updateUserRoleRequest(auth.token, userId, role) as AdminUser
      setAdminUsers((current) =>
          current.map((user) => (user.id === updated.id ? updated : user))
      )
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось изменить роль'))
    }
  }

  async function deleteUser(userId: number): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    const ok = window.confirm('Удалить пользователя?')
    if (!ok) return

    try {
      const deletingSelf = adminUsers.find((user) => user.id === userId)?.username === auth.username
      await deleteUserRequest(auth.token, userId)
      if (deletingSelf) {
        authTokenRef.current = undefined
        logout()
        setMessage('Ваш аккаунт удалён.')
        return
      }

      setAdminUsers((current) => current.filter((user) => user.id !== userId))
      await loadStats(auth.token)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить пользователя'))
    }
  }

  async function saveVideoMeta(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || !selectedVideo) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const updated = await updateVideoMetadata(auth.token, selectedVideo.id, {
        caption: editCaption,
        category: editCategory,
        tags: editTags
      })
      setVideos((current) =>
          current.map((video) => (video.id === updated.id ? { ...video, ...updated } : video))
      )
      await loadStats(auth.token)
      setMessage('Видео обновлено.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось обновить видео'))
    } finally {
      setBusy(false)
    }
  }

  async function loadAdminVideos(issue = adminIssue, status = '', number = 0): Promise<void> {
    resetPagination()
    const version=collectionVersion.current
    if (!auth?.token || auth.role !== 'ADMIN') return
    setBusy(true)
    setError('')
    try {
      const page = await getAdminVideos(auth.token, { issue, status, page: number, size: 50 })
      if (!adminActive.current || authTokenRef.current!==auth.token || version!==collectionVersion.current) return
      setCatalog({issue,status,page:page.page,size:page.size,total:page.total})
      setBulkFilterCategory('')
      setBulkFilterTag('')
      setVideos(page.items)
      setSelectedId(page.items[0]?.id ?? null)
      setSelectedVideos([])
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить административную выборку'))
    } finally {
      setBusy(false)
    }
  }

  async function uploadVideo(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || !uploadFile) return
    setBusy(true)
    setError('')
    try {
      const uploaded = await uploadVideoRequest(auth.token, uploadFile, { caption: uploadCaption }) as Video
      setVideos((current) => [uploaded, ...current])
      setSelectedId(uploaded.id)
      setUploadFile(null)
      setUploadCaption('')
      setMessage('Видео загружено.')
      await loadStats(auth.token)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить видео'))
    } finally {
      setBusy(false)
    }
  }

  async function reprocessSelected(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || !selectedVideo) return
    setBusy(true)
    setError('')
    try {
      const queued = await reprocessVideo<AiJobResult>(auth.token, selectedVideo.id)
      setMessage(`Повторная обработка поставлена в очередь: ${queued.id.slice(0, 8)}`)
      const result = await waitForAiJob(auth.token, queued)
      setVideos((current) => current.map((video) => result.videos.find((item) => item.id === video.id) ?? video))
      setMessage('Повторная обработка завершена.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Повторная обработка не удалась'))
    } finally {
      setBusy(false)
    }
  }

  async function loadLatestVideos(): Promise<void> {
    setBulkFilterCategory('')
    setBulkFilterTag('')
    await loadVideoCollection(
        async (options) => {
          const items = await getLatestVideos(20, options)
          return { items, cursor: items.length === 20 ? { kind: 'latest', page: items[items.length - 1].id } : null }
        },
        'latest',
        'Новых видео пока нет.'
    )
  }

  async function loadCatalogFilter(kind: 'category' | 'tag', raw: string): Promise<void> {
    const value = raw.trim()
    if (!value) {
      setError(kind === 'category' ? 'Введите категорию для поиска.' : 'Введите тег для поиска.')
      return
    }
    if (contentTab !== 'filters') navigate('/admin/filters')
    resetPagination()
    const version = collectionVersion.current
    setBulkFilterCategory(kind === 'category' ? value : '')
    setBulkFilterTag(kind === 'tag' ? value : '')
    setAdminIssue('')
    setBusy(true)
    setError('')
    setMessage('')
    try {
      const request = kind === 'category' ? getVideosByCategory : getVideosByTag
      const items = await request(value, 50, { token: auth?.token })
      if (!adminActive.current || version !== collectionVersion.current) return
      setVideos(items)
      setSelectedId(items[0]?.id ?? null)
      setSelectedVideos([])
    } catch (err) {
      if (version === collectionVersion.current) setError(getUserErrorMessage(err, 'Не удалось загрузить подборку'))
    } finally {
      if (version === collectionVersion.current) setBusy(false)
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

  function showUndo(message: string, onUndo: UndoToast['onUndo'], actionLabel = 'Отменить'): void {
    if (undoToastTimerRef.current != null) window.clearTimeout(undoToastTimerRef.current)
    const id = Date.now()
    setUndoToast({ id, message, actionLabel, onUndo })
    setMessage('')
    setError('')
    undoToastTimerRef.current = window.setTimeout(() => {
      setUndoToast((current) => current?.id === id ? null : current)
    }, 7000)
  }

  async function runUndo(): Promise<void> {
    const toast = undoToast
    if (!toast) return
    if (undoToastTimerRef.current != null) window.clearTimeout(undoToastTimerRef.current)
    setUndoToast(null)
    try {
      await toast.onUndo()
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось отменить действие'))
    }
  }

  async function bulkDeleteVideos(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || selectedVideos.length === 0) return

    const ok = window.confirm(`Удалить выбранные видео: ${selectedVideos.length}?`)
    if (!ok) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      await bulkDeleteVideosRequest(auth.token, selectedVideos)

      const deletedIds = new Set(selectedVideos)
      const nextVideos = videos.filter((video) => !deletedIds.has(video.id))

      setVideos(nextVideos)
      setSelectedVideos([])
      setSelectedId((current) => {
        if (current && !deletedIds.has(current)) return current
        return nextVideos[0]?.id ?? null
      })

      await loadStats(auth.token)
      setMessage('Выбранные видео удалены.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить выбранные видео'))
    } finally {
      setBusy(false)
    }
  }

  async function bulkUpdateVideos(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN' || selectedVideos.length === 0) return

    if (!bulkCategory.trim() && !bulkTag.trim() && !bulkTagRemove.trim() && !bulkStatus) {
      setError('Укажите хотя бы одно массовое изменение.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')
    const snapshot = videos
        .filter((video) => selectedVideos.includes(video.id))
        .map((video) => ({
          id: video.id,
          caption: video.caption,
          category: video.category,
          tags: video.tags,
          status: video.status
        }))

    try {
      await bulkUpdateVideoMetadata(auth.token, {
        ids: selectedVideos,
        category: bulkCategory.trim() || null,
        tagToAdd: bulkTag.trim() || null,
        tagToRemove: bulkTagRemove.trim() || null,
        status: bulkStatus || null
      })

      setBulkTag('')
      setBulkTagRemove('')
      setBulkStatus('')
      setSelectedVideos([])
      await loadAdminVideos(catalog?.issue||'',catalog?.status||'',catalog?.page||0)
      await loadStats(auth.token)
      showUndo('Выбранные видео обновлены', async () => {
        if (!authTokenRef.current) throw new Error('Сессия истекла.')
        await Promise.all(snapshot.map(async (video) => {
          await updateVideoMetadata(authTokenRef.current!, video.id, {
            caption: video.caption,
            category: video.category,
            tags: video.tags
          })
          if (video.status) {
            await updateVideoStatus(authTokenRef.current!, video.id, video.status)
          }
        }))
        await loadAdminVideos()
        await loadStats(authTokenRef.current)
        setMessage('Массовое изменение отменено.')
      })
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось обновить выбранные видео'))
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
      await deleteVideoRequest(auth.token, selectedVideo.id)

      const nextVideos = videos.filter((video) => video.id !== selectedVideo.id)
      setVideos(nextVideos)
      setSelectedVideos((current) => current.filter((id) => id !== selectedVideo.id))
      setSelectedId(nextVideos[0]?.id ?? null)
      await loadStats(auth.token)
      setMessage('Видео удалено.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить видео'))
    } finally {
      setBusy(false)
    }
  }

  useEffect(()=>{
    const pending=pendingAction.current
    if(!pending || !auth || loadingFeed || dialog || !selectedVideo || pending.id!==selectedVideo.id)return
    pendingAction.current=null
    if(pending.intent==='favorite' && !selectedVideo.favoriteByMe)void favoriteSelected()
    if(pending.intent==='like' && !selectedVideo.likedByMe)void likeSelected()
    if(pending.intent==='report')setShowReportDialog(true)
    if(pending.intent==='hide')setMessage('Теперь можно скрыть ролик в меню дополнительных действий.')
  },[auth,loadingFeed,dialog,selectedVideo?.id])

  function currentFilters(): Filters {
    return {q:search, tag:searchTag, category:searchCategory, sort:searchSort}
  }

  function applyFilters(filters: Filters) {
    setSearch(filters.q)
    setSearchCategory(filters.category)
    setSearchTag(filters.tag)
    setSearchSort(filters.sort)
  }

  function editSearch(filters: Filters) {
    applyFilters(filters)
    window.clearTimeout(searchTimerRef.current)
    searchTimerRef.current = window.setTimeout(()=>navigate(searchPath(filters),location.pathname==='/search'),400)
  }

  function askLogin(intent: LoginIntent='profile', path='/') {
    window.clearTimeout(searchTimerRef.current)
    loginIntent.current=intent
    loginPath.current=path
    setMode('login')
    setPassword('')
    setError('')
    setMessage('')
    setDialog('login')
  }

  function closeDialog(){
    setError('')
    setDialog(null)
    setPassword('')
    setOldPassword('')
    setNewPassword('')
    if(location.pathname==='/settings') leaveSection()
  }

  function share(){
    if(!selectedVideo || !canShare(selectedVideo)) return
    setShareTime(Math.floor(videoRef.current?.currentTime || 0))
    setDialog('share')
  }

  function rememberPage() {
    if(!selectedVideo || !canShare(selectedVideo) || showBulk || dialog==='settings' || missing) return
    const key=performance.now()
    const path=location.pathname+location.search
    const saved=savedPages.current
    const current=readRoute(new URL(location.href))
    const filters=current.kind==='search'?current.filters:feedMode==='search'?currentFilters():emptyFilters
    saved.set(key,{path,token:auth?.token,mode:feedMode,filters,videos,id:selectedVideo.id,
      shorts:shortsMode,cursor,time:videoRef.current?.currentTime || 0,scroll:listRef.current?.scrollTop || 0,top:window.scrollY})
    if(saved.size>12) saved.delete(saved.keys().next().value!)
    window.history.replaceState({...window.history.state,key},'',path)
  }

  function restoreTime(player: HTMLVideoElement, id: number){
    const pending=pendingTime.current
    if(!pending || pending.id!==id || player.readyState<1) return false
    const duration = Number.isFinite(player.duration) ? player.duration : selectedVideoRef.current?.durationSec
    if(!duration && pending.time>0)return true
    pendingTime.current=null
    if(duration) player.currentTime=Math.max(0,Math.min(pending.time,duration-0.1))
    if(pending.play && !document.hidden) void player.play().catch(()=>undefined)
    return true
  }

  function jumpTo(video: Video, shorts: boolean, replace=false, play=false) {
    if(!replace) rememberPage()
    if(canShare(video)){
      const path=videoPath(video.id,shorts)
      if(replace) window.history.replaceState(null,'',path)
      else window.history.pushState(null,'',path)
    }
    const active=videoRef.current
    const same=video.id===selectedVideo?.id
    if(same && shorts!==shortsMode && active) {
      pendingTime.current={id:video.id,time:active.currentTime,play:!active.paused}
      flushCurrentVideo()
    }
    if(!same) {
      pendingTime.current=null
      if(play && !shorts) playNextRef.current=video.id
      selectVideo(video.id)
    }
    setShortsPausedByUser(false)
    setShortsMode(shorts)
    setShortsFullscreen(false)
    if(!shorts) window.scrollTo(0,0)
  }

  async function openVideo(id:number, shorts:boolean, time:number|null, token=authTokenRef.current) {
    setShortsMode(shorts)
    setShortsPausedByUser(false)
    pendingTime.current=time==null?null:{id,time,play:shorts}
    await loadVideoCollection(async options=>{
      let video:Video
      try {
        video=await getVideoById(id,options)
      } catch(err) {
        if(!options.signal.aborted){
          setVideos([])
          setSelectedId(null)
          setMissing(true)
        }
        throw err
      }
      // A failure in the surrounding feed must not prevent a direct link from opening.
      try {
        if(token){
          const page=await getRecommendationPage(options)
          return {items:[video,...page.items.filter(v=>v.id!==id)],cursor:page.hasMore
              ? {kind:'recommended',sessionId:page.sessionId,page:1} : null}
        }
        const items=await getVideoFeed(20,options)
        return {items:[video,...items.filter(v=>v.id!==id)],cursor:items.length===20?{kind:'latest',page:0}:null}
      }catch(err){
        if(options.signal.aborted)throw err
        return [video]
      }
    },token?'recommended':'feed','Видео недоступно.',token)
  }

  function leaveSection(){
    if(window.history.state?.overlay) window.history.back()
    else navigate('/',true)
  }

  function navigate(path:string, replace=false) {
    window.clearTimeout(searchTimerRef.current)
    const route=readRoute(new URL(path,location.origin))
    const restricted=route.kind==='admin'||route.kind==='settings'||(route.kind==='section'&&['history','favorites','continue'].includes(route.section))
    if(restricted&&!authTokenRef.current){askLogin('section',path);return}
    const overlay=route.kind==='admin'||route.kind==='settings'
    if(!replace && path!==location.pathname+location.search && !(adminActive.current && route.kind==='admin')) {
      rememberPage()
      window.history.pushState(overlay?{overlay:true}:null,'',path)
    }else window.history.replaceState(overlay && window.history.state?.overlay ? {overlay:true}:null,'',path)
    window.scrollTo(0,0)
    restoreRoute.current()
  }

  restoreRoute.current=()=>{
    window.clearTimeout(searchTimerRef.current)
    const route=readRoute(new URL(location.href))
    const saved=savedPages.current.get(window.history.state?.key)
    const token=authTokenRef.current
    const isAdmin=readAuth()?.role==='ADMIN'
    const wasAdmin=adminActive.current
    adminActive.current=route.kind==='admin' && isAdmin
    setShowBulk(false)
    setAdminPreview(null)
    setShowReportDialog(false)
    setShortsFullscreen(false)
    setDialog(null)
    setMissing(false)
    setMessage('')
    setError('')
    if(wasAdmin && !adminActive.current){
      setVideos([])
      setSelectedId(null)
      setSelectedVideos([])
    }
    if(saved && saved.token===token && saved.path===location.pathname+location.search && !wasAdmin) {
      flushCurrentVideo()
      resetPagination()
      feedAbortRef.current?.abort()
      setLoadingFeed(false)
      setBusy(false)
      setFeedMode(saved.mode)
      applyFilters(saved.filters)
      setShortsMode(saved.shorts)
      setShortsPausedByUser(false)
      const latest=new Map(queueRef.current.map(item=>[item.id,item]))
      setVideos(saved.videos.map(item=>latest.get(item.id)??item))
      setCursor(saved.cursor)
      setSelectedId(saved.id)
      pendingTime.current={id:saved.id,time:saved.time,play:saved.shorts}
      requestAnimationFrame(()=>{
        if(listRef.current)listRef.current.scrollTop=saved.scroll
        window.scrollTo(0,saved.top)
        if(videoRef.current)restoreTime(videoRef.current,saved.id)
      })
      return
    }
    if(route.kind==='admin' && isAdmin) {
      if(!wasAdmin) {
        flushCurrentVideo()
        feedAbortRef.current?.abort()
        resetPagination()
        setShortsMode(false)
        setLoadingFeed(false)
        setAdminIssue('')
        void loadAdminVideos('')
      }
      setShowBulk(true)
      setContentTab(route.tab)
      if(route.tab==='system') void loadSystemDiagnostics()
      if(route.tab==='reports') void loadReports()
      if(route.tab==='users') void loadUsers()
      return
    }
    if(route.kind==='settings' && token) {
      if(wasAdmin || !queueRef.current.length)void loadHome()
      setDialog('settings')
      return
    }
    if(route.kind==='video') {
      void openVideo(route.id,route.shorts,route.time)
      return
    }
    setShortsMode(false)
    pendingTime.current=null
    if(route.kind==='search') {applyFilters(route.filters);void loadFeed(route.filters);return}
    if(route.kind==='section'){
      if(route.section==='latest'){void loadLatestVideos();return}
      if(route.section==='popular'){void loadPopular();return}
      if(token) {
        if(route.section==='favorites')void loadFavorites()
        if(route.section==='history')void loadHistory()
        if(route.section==='continue')void loadContinueWatching()
        return
      }
    }
    if(route.kind!=='home') {
      const path=location.pathname+location.search
      window.history.replaceState(null,'','/')
      if(!token && route.kind!=='unknown')askLogin('section',path)
    }
    void loadHome()
  }

  useEffect(()=>{
    if(dialog || showOnboarding || showReportDialog || showBulk){
      videoRef.current?.pause()
      window.clearTimeout(searchTimerRef.current)
    }
  },[dialog,showOnboarding,showReportDialog,showBulk])

  useEffect(()=>{
    const route=readRoute(new URL(location.href))
    if(selectedVideo && !loadingFeed && route.kind==='video' && route.id!==selectedVideo.id && canShare(selectedVideo)){
      window.history.replaceState(null,'',videoPath(selectedVideo.id,shortsMode))
    }
    document.title=showBulk?'Управление · MellTok':dialog==='settings'?'Настройки · MellTok':
      (selectedVideo && route.kind==='video'?smartTitle(selectedVideo):titles[feedMode])+' · MellTok'
  },[selectedVideo?.id,loadingFeed,feedMode,shortsMode,showBulk,dialog])

  useEffect(()=>{
    if(!message && !error) return
    const id=window.setTimeout(()=>{setMessage('');setError('')},6000)
    return ()=>window.clearTimeout(id)
  },[message,error])

  const pageTitle=feedMode==='search' ? (search.trim()? 'Поиск по «'+search.trim()+'»':searchCategory || (searchTag?'#'+searchTag:'Результаты поиска')) : titles[feedMode]
  const hasNext=selectedIndex<videos.length-1 || Boolean(cursor)
  const openReport=()=> auth ? setShowReportDialog(true) : askLogin('report')
  const goBack=()=>{if(selectedIndex>0)jumpTo(videos[selectedIndex-1],shortsMode,true,true)}
  const goForward=()=>moveSelection(1)
  const switchMode=()=>{if(selectedVideo)jumpTo(selectedVideo,!shortsMode);else setShortsMode(false)}
  const shortsPanel=useGlass('shorts',selectedVideo?.id)
  const authTabs=useGlass('tabs')
  const stepper=useGlass('selection')
  function toggleShortPlayback() {
    const player=videoRef.current
    if (!player) return
    if (player.paused) {
      void player.play().catch(()=>{if(videoRef.current===player) setShortsPausedByUser(true)})
    } else {
      setShortsPausedByUser(true)
      player.pause()
    }
  }
  const retry=()=>navigate(location.pathname+location.search,true)
  const emptyView=<div className="empty-feed">
    <div className="empty-art"><img src="/mell.svg" alt=""/></div>
    <h2>{loadingFeed?'Загружаем видео…':missing?'Видео недоступно':error?'Не удалось загрузить видео':
      feedMode==='search'?'Ничего не найдено':feedMode==='favorites'?'В избранном пока пусто':
      feedMode==='history'?'История пуста':feedMode==='continue'?'Нет незавершённых видео':feedMode==='recommended'?'Вы посмотрели все рекомендации':'Здесь появятся видео'}</h2>
    {!loadingFeed&&<><p>{missing?'Возможно, ролик удалён или скрыт.':error || (feedMode==='search'?'Попробуйте другой запрос или сбросьте фильтры.':
        feedMode==='favorites'?'Сохраняйте понравившиеся ролики с помощью закладки.':
        feedMode==='feed'?'Загляните сюда чуть позже.':'Выберите другую подборку для просмотра.')}</p>
      <AppleButton className="hot" onClick={()=>missing?navigate('/'):error?retry():feedMode==='feed'&&auth?.role==='ADMIN'?navigate('/admin/telegram'):
        feedMode==='recommended'?navigate('/popular'):navigate('/')}>
        {missing?'К ленте':error?'Повторить':feedMode==='search'?'Сбросить фильтры':feedMode==='recommended'?'К популярному':feedMode==='feed'?'Обновить':'На главную'}</AppleButton>
    </>}
  </div>

  return (
    <>
      {!showBulk && <AmbientLight poster={selectedVideo?.previewUrl ? mediaUrl(selectedVideo.previewUrl) : undefined}/>}
      {!showBulk && <Shell auth={auth} mode={feedMode} filters={currentFilters()} setFilters={editSearch}
        shorts={shortsMode} canSwitch={!!selectedVideo} toggleShorts={switchMode} navigate={navigate}
        login={()=>askLogin()} logout={logout} shortcuts={()=>setDialog('shortcuts')} appearance={()=>setDialog('appearance')}>
        <main className={'watch-area'+(cinema&&!shortsMode?' theater':'')+(shortsMode?' is-shorts':'')}>
          <div className="now">
            <div className="section-head">
              <h2>{shortsMode?'Shorts':missing?'Видео':pageTitle}</h2>
              {feedMode==='search' ? <button className="reset-link" onClick={()=>navigate('/')}>Сбросить <X/></button> :
                <AppleButton className="refresh" title="Обновить ленту" aria-label="Обновить ленту" onClick={()=>navigate(feedMode==='recommended'||feedMode==='feed'?'/':'/'+feedMode)} disabled={busy}><RotateCw/></AppleButton>}
              {!shortsMode && selectedVideo && <div className="stepper" ref={stepper}>
                <span>{selectedIndex+1} <i>/</i> {videos.length}</span>
                <AppleButton onClick={goBack} disabled={selectedIndex<1} aria-label="Предыдущее видео"><ChevronLeft/></AppleButton>
                <AppleButton onClick={goForward} disabled={!hasNext} aria-label="Следующий ролик"><ChevronRight/></AppleButton>
              </div>}
            </div>
            {shortsMode ? (
                <div
                    className={`shorts-stage ${shortsFullscreen ? 'shorts-stage-fullscreen' : ''}`}
                    onWheel={shortsFullscreen ? handleShortsWheel : undefined}
                    onTouchStart={handleShortsTouchStart}
                    onTouchEnd={handleShortsTouchEnd}
                    onTouchCancel={() => { shortsTouchStartRef.current = null }}
                >
                  {selectedVideo ? (
                      <>
                        {selectedVideo.previewUrl && <img className="shorts-aura" src={mediaUrl(selectedVideo.previewUrl)} alt=""/>}
                        <div className="shorts-stack">
                          {shortsWindow.map((video) => {
                            const isActive = video.id === selectedVideo.id
                            return (
                                <article
                                    key={video.id}
                                    className={`shorts-item ${isActive ? 'active' : ''}`}
                                    aria-hidden={!isActive}
                                >
                                  <video
                                      ref={(node) => {
                                        if (node) shortsVideoRefs.current.set(video.id, node)
                                        else shortsVideoRefs.current.delete(video.id)
                                        if (isActive) videoRef.current = node
                                      }}
                                      src={mediaUrl(video.url)}
                                      poster={video.previewUrl ? mediaUrl(video.previewUrl) : undefined}
                                      className="shorts-video"
                                      controls={isActive}
                                      muted={!isActive || playerSettingsRef.current.muted}
                                      onVolumeChange={(event) => { if (isActive) rememberVolume(event.currentTarget) }}
                                      playsInline
                                      preload={isActive ? 'auto' : 'metadata'}
                                      tabIndex={isActive ? 0 : -1}
                                      onLoadedMetadata={(event) => {
                                        const duration = Number.isFinite(event.currentTarget.duration) ? Math.round(event.currentTarget.duration) : video.durationSec || 0
                                        if(isActive) restoreTime(event.currentTarget, video.id)
                                        event.currentTarget.playbackRate = playbackRate
                                        if (duration > 0) {
                                          setLocalDurations((current) => ({ ...current, [video.id]: duration }))
                                        }
                                      }}
                                      onPlay={(event) => {
                                        if (!isActive) return
                                        if (document.visibilityState === 'hidden') {
                                          event.currentTarget.pause()
                                          return
                                        }
                                        setShortsPausedByUser(false)
                                        beginPlaybackTracking(event.currentTarget)
                                      }}
                                      onSeeking={(event) => {
                                        if (isActive) resetPlaybackAfterSeek(video.id, event.currentTarget)
                                      }}
                                      onTimeUpdate={(event) => {
                                        if (!isActive) return
                                        if (document.visibilityState === 'hidden') return
                                        const player = event.currentTarget
                                        const duration = Number.isFinite(player.duration) && player.duration > 0
                                            ? player.duration
                                            : video.durationSec
                                        const tracked = trackPlayback(video.id, player)
                                        if (player.currentTime > 0) {
                                          const threshold = minimumWatchSeconds(duration)
                                          const crossedViewThreshold = tracked.before < threshold && tracked.after >= threshold
                                          void saveVideoProgress(video.id, player.currentTime, duration, crossedViewThreshold)
                                        }
                                      }}
                                      onPause={(event) => {
                                        if (!isActive) return
                                        trackPlayback(video.id, event.currentTarget)
                                        if (suppressShortsPauseRef.current) {
                                          suppressShortsPauseRef.current = false
                                        } else if (pausedByVisibilityRef.current) {
                                          // Visibility handling resumes playback without marking a user pause.
                                        } else if (!event.currentTarget.ended) {
                                          setShortsPausedByUser(true)
                                        }
                                        clearPlaybackTracking(video.id)
                                        if (document.visibilityState === 'visible') {
                                          void saveVideoProgress(video.id, event.currentTarget.currentTime, event.currentTarget.duration, true)
                                        }
                                      }}
                                      onEnded={(event) => {
                                        if (!isActive) return
                                        if (document.visibilityState === 'hidden') return
                                        trackPlayback(video.id, event.currentTarget)
                                        clearPlaybackTracking(video.id)
                                        void saveVideoProgress(video.id, event.currentTarget.duration, event.currentTarget.duration, true)
                                        moveShort(1)
                                      }}
                                  />
                                </article>
                            )
                          })}
                        </div>

                        {shortsPausedByUser && <PlayLens key={selectedVideo.id} shorts resume={toggleShortPlayback}/>}
                        <div className="shorts-side-actions">
                          {canShare(selectedVideo)&&<AppleButton onClick={share} aria-label="Поделиться"><Share2/><span>Ссылка</span></AppleButton>}
                          <AppleButton
                              type="button"
                              aria-label={shortsFullscreen ? 'Выйти из полноэкранного режима' : 'На весь экран'}
                              onClick={openFullscreen}
                          >
                            {shortsFullscreen?<Minimize/>:<Maximize/>}<span>{shortsFullscreen ? 'Свернуть' : 'Экран'}</span>
                          </AppleButton>
                          <AppleButton
                              type="button"
                              aria-label={shortsPausedByUser ? 'Продолжить воспроизведение' : 'Пауза'}
                              onClick={toggleShortPlayback}
                          >
                            {shortsPausedByUser ? <Play/> : <Pause/>}<span>{shortsPausedByUser ? 'Играть' : 'Пауза'}</span>
                          </AppleButton>
                          <AppleButton type="button" className={selectedVideo.likedByMe ? 'is-liked' : ''} aria-pressed={Boolean(selectedVideo.likedByMe)} onClick={() => void likeSelected()} disabled={!selectedVideo} aria-label="Лайк" title={selectedVideo.likedByMe ? 'Убрать лайк' : 'Лайк'}>
                            <Heart fill={selectedVideo.likedByMe?'currentColor':'none'}/><span>{selectedVideo.likes}</span>
                          </AppleButton>
                          <AppleButton type="button" onClick={() => void favoriteSelected()} disabled={!selectedVideo} aria-pressed={!!selectedVideo.favoriteByMe} aria-label="В избранное" title="В избранное">
                            <Bookmark fill={selectedVideo.favoriteByMe?'currentColor':'none'}/><span>{selectedVideo.favoriteByMe ? 'Да' : 'Сохр.'}</span>
                          </AppleButton>
                          <AppleButton type="button" onClick={openReport} disabled={!selectedVideo} title="Пожаловаться">
                            <Flag/><span>Жалоба</span>
                          </AppleButton>
                          <AppleButton type="button" onClick={() => void notInterestedSelected()} disabled={!selectedVideo} title="Не интересно">
                            <ThumbsDown/><span>Скрыть</span>
                          </AppleButton>
                        </div>

                        <div className="shorts-bottom">
                          <strong>{smartTitle(selectedVideo)}</strong>

                          <div className="shorts-meta-line">
                            <span>{selectedVideo.category || 'Без категории'}</span>
                            {(selectedVideo.tags || '').split(',').map((tag) => tag.trim()).filter(Boolean).slice(0, 5).map((tag) => (
                                <span key={tag}>#{tag}</span>
                            ))}
                          </div>
                        </div>

                        <div className="shorts-position" ref={shortsPanel}>
                          <button className="shorts-back" type="button" onClick={() => moveShort(-1)} disabled={selectedIndex <= 0} aria-label="Предыдущее видео">
                            <ChevronLeft/>
                          </button>
                          {selectedIndex + 1} / {videos.length}
                          <button className="shorts-back" onClick={()=>moveShort(1)} aria-label="Следующее видео" disabled={!hasNext}><ChevronRight/></button>
                          {loadingMore && <span role="status"> · Загружаем ещё видео…</span>}
                          {!cursor && !busy && selectedIndex === videos.length - 1 && (
                              feedMode === 'recommended'
                                  ? <button className="shorts-back" type="button" onClick={()=>navigate('/popular')}>К популярному</button>
                                  : <span> · Конец ленты</span>
                          )}
                          {loadMoreError && (
                              <button type="button" onClick={() => void loadMore()} disabled={loadingMore}>
                                Повторить загрузку
                              </button>
                          )}
                        </div>
                      </>
                  ) : (
                      emptyView
                  )}
                </div>
            ) : selectedVideo ? <>
              <Player key={selectedVideo.id} player={videoRef}
                poster={selectedVideo.previewUrl ? mediaUrl(selectedVideo.previewUrl) : undefined}
                sheet={selectedVideo.thumbnailSheetUrl ? mediaUrl(selectedVideo.thumbnailSheetUrl) : undefined}
                columns={selectedVideo.thumbnailSheetColumns} seconds={selectedVideo.durationSec}
                cinema={cinema} onCinema={()=>setCinema(!cinema)} error={videoError} speed={playbackRate}
                onMute={toggleMute} onSpeed={changePlaybackRate} hasNext={hasNext} next={goForward}
                onPiP={()=>void togglePictureInPicture()} onFullscreen={openFullscreen}>
                    <video
                        key={selectedVideo.id}
                        ref={videoRef}
                        src={mediaUrl(selectedVideo.url)}
                        className="preview-video"
                        poster={selectedVideo.previewUrl ? mediaUrl(selectedVideo.previewUrl) : undefined}
                        aria-label={caption(selectedVideo)}
                        playsInline
                        preload="metadata"
                        onDoubleClick={handleVideoDoubleClick}
                        onVolumeChange={(event) => rememberVolume(event.currentTarget)}
                        onLoadStart={() => {
                          setVideoError('')
                        }}
                        onCanPlay={event=>restoreTime(event.currentTarget,selectedVideo.id)}
                        onError={() => {
                          setVideoError('Видео временно недоступно')
                        }}
                        onLoadedMetadata={(event: React.SyntheticEvent<HTMLVideoElement>) => {
                          const duration = Number.isFinite(event.currentTarget.duration) ? Math.round(event.currentTarget.duration) : selectedVideo.durationSec || 0
                          event.currentTarget.playbackRate = playbackRate
                          event.currentTarget.volume = playerSettingsRef.current.volume
                          event.currentTarget.muted = playerSettingsRef.current.muted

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

                            const resumeAt = selectedVideo.progressSec ?? 0
                            if (!restoreTime(event.currentTarget, selectedVideo.id) && resumeAt >= 5 && resumeAt < duration * 0.9 && duration - resumeAt > 5) {
                              event.currentTarget.currentTime = Math.min(resumeAt, duration - 1)
                            }

                            progressSaveAtRef.current.set(selectedVideo.id, Date.now())
                          }
                        }}
                        onPlay={(event: React.SyntheticEvent<HTMLVideoElement>) => {
                          if (document.visibilityState === 'hidden') {
                            event.currentTarget.pause()
                            return
                          }
                          beginPlaybackTracking(event.currentTarget)
                        }}
                        onSeeking={(event: React.SyntheticEvent<HTMLVideoElement>) => {
                          resetPlaybackAfterSeek(selectedVideo.id, event.currentTarget)
                        }}
                        onTimeUpdate={(event: React.SyntheticEvent<HTMLVideoElement>) => {
                          if (document.visibilityState === 'hidden') return
                          const player = event.currentTarget
                          const duration = Number.isFinite(player.duration) && player.duration > 0
                              ? player.duration
                              : selectedVideo.durationSec
                          const position = player.currentTime
                          const tracked = trackPlayback(selectedVideo.id, player)

                          if (position > 0) {
                            const threshold = minimumWatchSeconds(duration)
                            const crossedViewThreshold = tracked.before < threshold && tracked.after >= threshold
                            void saveVideoProgress(selectedVideo.id, position, duration, crossedViewThreshold)

                            if (duration && duration > 0) {
                              const progressPercent = Math.min(100, Math.floor((position / duration) * 100))
                              setVideos((current) =>
                                  current.map((video) =>
                                      video.id === selectedVideo.id && video.progressPercent !== progressPercent
                                          ? { ...video, progressSec: Math.floor(position), progressPercent }
                                          : video
                                  )
                              )
                            }
                          }
                        }}
                        onPause={(event: React.SyntheticEvent<HTMLVideoElement>) => {
                          trackPlayback(selectedVideo.id, event.currentTarget)
                          clearPlaybackTracking(selectedVideo.id)
                          if (document.visibilityState === 'visible') {
                            void saveVideoProgress(
                                selectedVideo.id,
                                event.currentTarget.currentTime,
                                event.currentTarget.duration,
                                true
                            )
                          }
                        }}
                        onEnded={(event: React.SyntheticEvent<HTMLVideoElement>) => {
                          if (document.visibilityState === 'hidden') return
                          trackPlayback(selectedVideo.id, event.currentTarget)
                          clearPlaybackTracking(selectedVideo.id)
                          void saveVideoProgress(
                              selectedVideo.id,
                              event.currentTarget.duration,
                              event.currentTarget.duration,
                              true
                          )
                          if (autoNext) {
                            const endedPlayer = event.currentTarget
                            const endedId = selectedVideo.id
                            window.setTimeout(() => {
                              if (selectedVideoRef.current?.id === endedId && videoRef.current === endedPlayer &&
                                  endedPlayer.ended && document.visibilityState === 'visible') {
                                moveSelection(1)
                              }
                            }, 150)
                          }
                        }}
                    />
              </Player>
              <Details key={'details'+selectedVideo.id} video={selectedVideo} mode={feedMode} admin={auth?.role==='ADMIN'}
                like={()=>void likeSelected()} save={()=>void favoriteSelected()} share={share} hide={()=>void notInterestedSelected()}
                remove={()=>void removeSelectedFromHistory()} report={openReport} destroy={()=>void deleteSelectedVideo()}
                edit={()=>setDialog('edit')} filter={(key,value)=>navigate(searchPath({...emptyFilters,[key]:value}))}/>
            </> : emptyView}
          </div>
          <Queue videos={videos} id={selectedVideo?.id} durations={localDurations} list={listRef} auto={autoNext}
            toggle={()=>setAutoNext(!autoNext)} select={id=>{const video=videos.find(v=>v.id===id);if(video)jumpTo(video,shortsMode,false,true)}}
            scroll={()=>{if(!loadMoreError)void loadMore()}}>
            {loadMoreError && <p role="alert">{loadMoreError}</p>}
            {cursor && <AppleButton className="soft load-more" onClick={()=>void loadMore()} disabled={busy || loadingMore}>
              {loadingMore?'Загрузка…':loadMoreError?'Повторить загрузку':'Загрузить ещё'}</AppleButton>}
            {!busy && !cursor && videos.length>0 && feedMode==='recommended' &&
              <AppleButton className="soft load-more" onClick={()=>navigate('/popular')}>Открыть популярное <ArrowRight/></AppleButton>}
          </Queue>
        </main>
      </Shell>}

      {undoToast && <div className="toast" role="status">{undoToast.message}<button onClick={()=>void runUndo()}>{undoToast.actionLabel}</button></div>}
      {!dialog && (error || (message && (selectedVideo || showBulk)) || networkStatus.message) &&
        <div className={'toast'+(error?' warning':'')} role="status">{error || message || networkStatus.message}
          <button aria-label="Скрыть уведомление" onClick={()=>{setMessage('');setError('');setNetworkStatus(current=>({...current,message:''}))}}><X/></button>
        </div>}
      {dialog==='login' && <Dialog title={mode==='login'?'Вход в MellTok':'Регистрация'} close={closeDialog}>
        <form className="login-form" onSubmit={submitAuth}>
          <div className="auth-switch" ref={authTabs}>
            <button type="button" aria-pressed={mode==='login'} className={mode==='login'?'active':''} onClick={()=>{setMode('login');setError('')}}>Вход</button>
            <button type="button" aria-pressed={mode==='register'} className={mode==='register'?'active':''} onClick={()=>{setMode('register');setError('')}}>Регистрация</button>
          </div>
          <label>Логин<input autoFocus required value={username} onChange={e=>setUsername(e.target.value)} placeholder="Ваш логин" autoComplete="username"/></label>
          <label>Пароль<input required value={password} onChange={e=>setPassword(e.target.value)} type="password" placeholder="Пароль" autoComplete={mode==='login'?'current-password':'new-password'}/></label>
          {error && <p role="alert">{error}</p>}
          <AppleButton className="hot" disabled={busy}>{busy?'Подождите…':mode==='login'?'Войти':'Зарегистрироваться'}</AppleButton>
          <button type="button" className="subtle" onClick={closeDialog}>Смотреть без входа</button>
        </form>
      </Dialog>}
      {dialog==='appearance' && <Dialog title="Оформление" close={closeDialog}><AppearancePicker standalone/></Dialog>}
      {dialog==='settings' && auth && <Dialog title="Настройки" close={closeDialog}>
        <strong>{auth.username}</strong>
        <AppearancePicker/>
        <GlassSwitch label="Автопереход к следующему видео" checked={autoNext} toggle={()=>setAutoNext(!autoNext)}/>
        <h3>Смена пароля</h3>
        <label>Текущий пароль<input value={oldPassword} type="password" autoComplete="current-password" onChange={e=>setOldPassword(e.target.value)}/></label>
        <label>Новый пароль<input value={newPassword} type="password" autoComplete="new-password" onChange={e=>setNewPassword(e.target.value)}/></label>
        {(error||message)&&<p role="status">{error||message}</p>}
        <AppleButton className="hot" onClick={()=>void changePassword()} disabled={busy||!oldPassword||!newPassword}>Изменить пароль</AppleButton>
        <button className="subtle danger" onClick={()=>void deleteMyAccount()} disabled={busy}>Удалить мой аккаунт</button>
      </Dialog>}
      {dialog==='share' && selectedVideo && <ShareDialog id={selectedVideo.id} seconds={shareTime} close={closeDialog}/>}
      {dialog==='shortcuts' && <Dialog title="Горячие клавиши" close={closeDialog}>
        {Object.entries({'Поиск':'/','Воспроизведение и пауза':'Пробел','Перемотка на 10 секунд':'← →','Громкость или смена Shorts':'↑ ↓','Звук':'M','На весь экран':'F','Кинозал':'T','Лайк':'L','Закрыть':'Esc'}).map(([label,key])=>
          <div className="shortcut" key={key}>{label}<kbd>{key}</kbd></div>)}
      </Dialog>}
      {dialog==='edit' && auth?.role==='ADMIN' && <Dialog title="Редактировать видео" close={closeDialog}>
        <label>Подпись<textarea value={editCaption} onChange={e=>setEditCaption(e.target.value)}/></label>
        <label>Категория<select value={editCategory} onChange={e=>setEditCategory(e.target.value)}><option value="">Без категории</option>{quickCategories.map(c=><option key={c}>{c}</option>)}</select></label>
        <label>Теги<input value={editTags} onChange={e=>setEditTags(e.target.value)}/></label>
        <p role="status">{error || message}</p>
        <AppleButton className="hot" disabled={busy} onClick={()=>void saveVideoMeta()}>Сохранить</AppleButton>
      </Dialog>}
      {showBulk && auth?.role==='ADMIN' && adminPreview && <Dialog title="Просмотр видео" close={()=>setAdminPreview(null)}>
        <video className="studio-video" src={mediaUrl(adminPreview.url)} controls playsInline autoPlay/>
        <p>{caption(adminPreview)}</p>
      </Dialog>}
        {showOnboarding && (
            <div className="modal-backdrop" onClick={() => setShowOnboarding(false)}>
              <div className="onboarding-modal" onClick={(event) => event.stopPropagation()}>
                {onboardingStep === 'topics' ? (
                    <>
                      <div className="users-modal-head">
                        <div>
                          <h2>Выберите интересы</h2>
                          <p>Минимум три темы для первой персональной ленты</p>
                        </div>

                        <button className="btn btn-ghost" type="button" onClick={() => setShowOnboarding(false)}>
                          Позже
                        </button>
                      </div>

                      <div className="onboarding-topic-grid">
                        {onboardingInterests.map((interest) => (
                            <button
                                key={interest}
                                type="button"
                                className={selectedInterests.includes(interest) ? 'active' : ''}
                                aria-pressed={selectedInterests.includes(interest)}
                                onClick={() => toggleOnboardingInterest(interest)}
                            >
                              {interest}
                            </button>
                        ))}
                      </div>

                      <div className="onboarding-footer">
                        <span>{selectedInterests.length} / 3 выбрано</span>
                        <button
                            className="btn btn-primary"
                            type="button"
                            onClick={() => void submitOnboardingInterests()}
                            disabled={busy || selectedInterests.length < 3}
                        >
                          Продолжить
                        </button>
                      </div>
                    </>
                ) : (
                    <>
                      <div className="users-modal-head">
                        <div>
                          <h2>Быстрая настройка</h2>
                          <p>{Math.min(onboardingCardIndex + 1, onboardingCards.length)} / {Math.min(15, onboardingCards.length)} карточек</p>
                        </div>

                        <button className="btn btn-ghost" type="button" onClick={() => void finishOnboarding()}>
                          Готово
                        </button>
                      </div>

                      {onboardingVideo ? (
                          <div className="onboarding-card">
                            <video
                                key={onboardingVideo.id}
                                className="onboarding-card-video"
                                src={mediaUrl(onboardingVideo.url)}
                                poster={onboardingVideo.previewUrl ? mediaUrl(onboardingVideo.previewUrl) : undefined}
                                controls
                                playsInline
                                preload="auto"
                                autoPlay
                                onLoadedMetadata={(event) => {
                                  const duration = Math.round(event.currentTarget.duration || 0)
                                  if (duration > 0) {
                                    setLocalDurations((current) => ({ ...current, [onboardingVideo.id]: duration }))
                                  }
                                }}
                                onError={() => setError('Видео в onboarding недоступно')}
                            />

                            <div className="onboarding-card-copy">
                              <strong>{smartTitle(onboardingVideo)}</strong>
                              <span>{onboardingVideo.category || 'Без категории'} · {onboardingVideo.tags || 'Без тегов'}</span>
                            </div>

                            <div className="onboarding-card-actions">
                              <button className="btn btn-secondary" type="button" onClick={() => void rateOnboardingVideo('dislike')} disabled={busy}>
                                Не нравится
                              </button>
                              <button className="btn btn-ghost" type="button" onClick={() => void rateOnboardingVideo('skip')} disabled={busy}>
                                Пропустить
                              </button>
                              <button className="btn btn-primary" type="button" onClick={() => void rateOnboardingVideo('like')} disabled={busy}>
                                Нравится
                              </button>
                            </div>
                          </div>
                      ) : (
                          <div className="empty-state">
                            <img src="/mell.svg" alt="" />
                            <h2>Карточек пока нет</h2>
                            <p>Интересы уже сохранены, лента начнёт подстраиваться сразу.</p>
                            <button className="btn btn-primary" type="button" onClick={() => void finishOnboarding()}>
                              Открыть ленту
                            </button>
                          </div>
                      )}
                    </>
                )}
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
                          aria-pressed={reportReason === reason}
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

        {auth?.role === 'ADMIN' && showBulk && (
          <div className="studio">
            <div className="bulk-modal content-center-modal">
              <div className="studio-head">
                <a className="wordmark" href="/" onClick={e=>{e.preventDefault();navigate('/')}}><img src="/mell.svg" alt=""/>MellTok</a>
                <span>Управление</span>
                <AppleButton className="soft" onClick={leaveSection}><ArrowLeft/>К просмотру</AppleButton>
              </div>
              <nav className="content-tabs" aria-label="Управление">
                {Object.entries({filters:'Каталог',editor:'Редактор',telegram:'Telegram',ai:'AI',stats:'Статистика',reports:'Жалобы',users:'Пользователи',system:'Система'}).map(([key,label])=>
                  <button key={key} type="button" className={contentTab===key?'active':''} onClick={()=>navigate('/admin/'+key)}>{label}</button>)}
              </nav>
              {contentTab==='users' && <div className="content-tab-panel">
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
              </div>}
              {contentTab==='reports' && <div className="content-tab-panel">
                <h2>Жалобы</h2>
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

                          {report.videoStatus === 'QUARANTINED' && (
                              <button className="btn btn-primary" type="button" onClick={() => void restoreReportedVideo(report)}>
                                Вернуть в ленту
                              </button>
                          )}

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
              </div>}

                {contentTab === 'filters' && (
                    <div className="content-tab-panel">
                      <div className="content-section-title">
                        <strong>Фильтры каталога</strong>
                        <span>В подборке · {videos.length}</span>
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
                                  onClick={() => void loadCatalogFilter('category',category)}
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
                                  onClick={() => void loadCatalogFilter('tag',tag)}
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

                        <button className="btn btn-secondary" type="button" onClick={() => void loadCatalogFilter('category',bulkFilterCategory)} disabled={busy}>
                          Категория
                        </button>

                        <input
                            value={bulkFilterTag}
                            onChange={(event: React.ChangeEvent<HTMLInputElement>) => setBulkFilterTag(event.target.value)}
                            placeholder="Найти по тегу"
                        />

                        <button className="btn btn-secondary" type="button" onClick={() => void loadCatalogFilter('tag',bulkFilterTag)} disabled={busy}>
                          Тег
                        </button>

                        <select aria-label="Фильтр видео" value={adminIssue} onChange={(event) => setAdminIssue(event.target.value)}>
                          <option value="">Все административные видео</option>
                          <option value="no_preview">Без превью</option>
                          <option value="no_duration">Без длительности</option>
                          <option value="no_category">Без категории</option>
                          <option value="no_tags">Без тегов</option>
                          <option value="ai_review">AI не уверен</option>
                          <option value="failed">Ошибка обработки</option>
                          <option value="quarantined">Карантин</option>
                        </select>

                        <button className="btn btn-secondary" type="button" onClick={() => void loadAdminVideos()} disabled={busy}>
                          Применить
                        </button>
                      </div>

                      <div className="content-actions-row">
                        <button
                            className="btn btn-secondary"
                            type="button"
                            onClick={() => {setAdminIssue('');void loadAdminVideos('')}}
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
                              setAdminIssue('')
                              void loadAdminVideos('')
                            }}
                            disabled={busy}
                        >
                          Сбросить фильтры
                        </button>
                      </div>
                      <StudioCatalog videos={videos} page={catalog} busy={busy} preview={id=>void openReportedVideo(id)}
                        switchPage={page=>void loadAdminVideos(catalog?.issue,catalog?.status,page)}
                        edit={id=>{setSelectedId(id);setDialog('edit')}}/>
                    </div>
                )}

                {contentTab === 'editor' && (
                    <div className="content-tab-panel">
                      <div className="upload-panel">
                        <div className="upload-panel-head">
                          <div>
                            <strong>Ручная загрузка</strong>
                            <span>Добавьте видео с компьютера</span>
                          </div>

                          <small>MP4, MOV, WEBM</small>
                        </div>

                        <div className="upload-panel-body">
                          <label className={`upload-picker ${uploadFile ? 'has-file' : ''}`}>
                            <input
                                className="upload-native-input"
                                type="file"
                                accept="video/*"
                                onChange={(event) => setUploadFile(event.target.files?.[0] ?? null)}
                            />

                            <span className="upload-picker-icon" aria-hidden="true">+</span>

                            <span className="upload-picker-copy">
                        <strong>{uploadFile ? uploadFile.name : 'Выберите видео'}</strong>
                        <small>
                          {uploadFile
                              ? `${(uploadFile.size / 1024 / 1024).toFixed(1)} МБ`
                              : 'Нажмите, чтобы выбрать файл'}
                        </small>
                      </span>

                            <span className="upload-picker-button">
                        {uploadFile ? 'Заменить' : 'Выбрать'}
                      </span>
                          </label>

                          <input
                              className="upload-caption-input"
                              value={uploadCaption}
                              onChange={(event) => setUploadCaption(event.target.value)}
                              placeholder="Название или описание видео"
                          />

                          <button
                              className="btn btn-primary upload-submit"
                              type="button"
                              onClick={() => void uploadVideo()}
                              disabled={busy || !uploadFile}
                          >
                            {busy ? 'Загрузка…' : 'Загрузить'}
                          </button>
                        </div>
                      </div>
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

                          <input
                              value={bulkTagRemove}
                              onChange={(event) => setBulkTagRemove(event.target.value)}
                              placeholder="Удалить тег"
                          />

                          <select aria-label="Статус выбранных видео" value={bulkStatus} onChange={(event) => setBulkStatus(event.target.value)}>
                            <option value="">Не менять статус</option>
                            <option value="ACTIVE">Показывать</option>
                            <option value="HIDDEN">Скрыть</option>
                            <option value="QUARANTINED">Карантин</option>
                          </select>
                        </div>

                        <div className="bulk-actions">
                          <button
                              className="btn btn-secondary"
                              type="button"
                              onClick={() => void bulkUpdateVideos()}
                              disabled={busy || selectedVideos.length === 0 || (!bulkCategory.trim() && !bulkTag.trim() && !bulkTagRemove.trim() && !bulkStatus)}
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

                        <button className="btn btn-secondary" type="button" onClick={() => void reprocessSelected()} disabled={busy || !selectedVideo}>
                          Повторно обработать текущее
                        </button>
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
                              <div><span>Ошибки</span><strong>{telegramStatus.errors ?? 0}</strong></div>
                            </div>
                        )}

                        {telegramStatus?.errorDetails && telegramStatus.errorDetails.length > 0 && (
                            <div className="telegram-errors">
                              {telegramStatus.errorDetails.slice(0, 5).map((item, index) => (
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

                {contentTab === 'system' && (
                    <div className="content-tab-panel">
                      <div className="content-section-title">
                        <strong>Состояние системы</strong>
                        <button className="btn btn-secondary" type="button" onClick={() => void loadSystemDiagnostics()} disabled={busy}>Обновить</button>
                      </div>
                      <div className="system-health-grid">
                        {(['backend', 'database', 'importer', 'ollama'] as const).map((name) => (
                            <div key={name} className={`system-health-card status-${systemDiagnostics?.[name].status?.toLowerCase() ?? 'unknown'}`}>
                              <span>{name}</span>
                              <strong>{systemDiagnostics?.[name].status ?? '—'}</strong>
                              <small>{systemDiagnostics?.[name].message || 'Без ошибок'}</small>
                            </div>
                        ))}
                      </div>
                      <div className="content-stats-grid stats-grid-extra">
                        <div><span>Свободно</span><strong>{formatBytes(systemDiagnostics?.storage.usableBytes)}</strong></div>
                        <div><span>Объём диска</span><strong>{formatBytes(systemDiagnostics?.storage.totalBytes)}</strong></div>
                        <div><span>Лимит хранилища</span><strong>{formatBytes(systemDiagnostics?.storage.configuredMaxBytes || systemDiagnostics?.storage.totalBytes)}</strong></div>
                        <div><span>Файлов</span><strong>{systemDiagnostics?.storage.fileCount ?? '—'}</strong></div>
                        <div><span>Видео в БД</span><strong>{systemDiagnostics?.storage.databaseVideoCount ?? '—'}</strong></div>
                        <div><span>Файлы без БД</span><strong>{systemDiagnostics?.storage.orphanFiles ?? '—'}</strong></div>
                        <div><span>Записи без файлов</span><strong>{systemDiagnostics?.storage.missingFiles ?? '—'}</strong></div>
                      </div>
                      <div className="content-hint">{systemDiagnostics?.storage.directory || 'Каталог хранилища ещё не проверен.'}</div>

                      <div className="content-section-title">
                        <strong>Наблюдаемость</strong>
                        <span>Prometheus: /actuator/prometheus</span>
                      </div>
                      <div className="content-stats-grid stats-grid-extra">
                        <div><span>Средний импорт</span><strong>{formatStatDuration(systemDiagnostics?.observability.avgImportSeconds)}</strong></div>
                        <div><span>Средний FFmpeg</span><strong>{formatStatDuration(systemDiagnostics?.observability.avgFfmpegSeconds)}</strong></div>
                        <div><span>Средний AI</span><strong>{formatStatDuration(systemDiagnostics?.observability.avgAiSeconds)}</strong></div>
                        <div><span>Прирост диска / день</span><strong>{formatBytes(systemDiagnostics?.observability.diskFillBytesPerDay)}</strong></div>
                        <div><span>Диск закончится</span><strong>{systemDiagnostics?.observability.storageExhaustionDate ?? 'Нет данных'}</strong></div>
                        <div><span>HTTP ошибок</span><strong>{systemDiagnostics?.observability.frequentErrors.reduce((sum, item) => sum + item.total, 0) ?? '—'}</strong></div>
                      </div>
                      <div className="top-stat-box">
                        <strong>Частые ошибки</strong>
                        {(systemDiagnostics?.observability.frequentErrors ?? []).map((item) => (
                            <div key={item.name} className="analytics-row">
                              <span>{item.name}</span>
                              <b>{item.total}</b>
                            </div>
                        ))}
                        {(systemDiagnostics?.observability.frequentErrors ?? []).length === 0 && <p>Пока нет ошибок.</p>}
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
                            onClick={() => navigate('/admin/reports')}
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

                      <div className="content-stats-grid stats-grid-extra">
                        <div><span>Средний прогресс</span><strong>{formatAverage(stats?.retention?.averageProgressPercent)}%</strong></div>
                        <div><span>Досмотры</span><strong>{formatAverage(stats?.retention?.completionRatePercent)}%</strong></div>
                        <div><span>Быстрые выходы</span><strong>{formatAverage(stats?.retention?.quickExitRatePercent)}%</strong></div>
                        <div><span>Ошибки импорта</span><strong>{stats?.importStats?.errors ?? '—'}</strong></div>
                        <div><span>Без превью</span><strong>{stats?.problems?.withoutPreview ?? '—'}</strong></div>
                        <div><span>В карантине</span><strong>{stats?.problems?.quarantined ?? '—'}</strong></div>
                      </div>

                      <div className="content-section-title">
                        <strong>Продуктовые метрики</strong>
                        <span>За последние 30 дней, где применимо</span>
                      </div>

                      <div className="content-stats-grid stats-grid-extra">
                        <div><span>DAU</span><strong>{stats?.activity?.dau ?? '—'}</strong></div>
                        <div><span>WAU</span><strong>{stats?.activity?.wau ?? '—'}</strong></div>
                        <div><span>MAU</span><strong>{stats?.activity?.mau ?? '—'}</strong></div>
                        <div><span>Средняя сессия</span><strong>{formatStatDuration(stats?.sessions?.averageDurationSec)}</strong></div>
                        <div><span>Видео / сессия</span><strong>{formatAverage(stats?.sessions?.videosPerSession)}</strong></div>
                        <div><span>Сессии</span><strong>{stats?.sessions?.sessions ?? '—'}</strong></div>
                      </div>

                      <div className="content-stats-grid stats-grid-extra">
                        <div><span>Retention D1</span><strong>{formatAverage(stats?.retention?.d1Percent)}%</strong></div>
                        <div><span>Retention D7</span><strong>{formatAverage(stats?.retention?.d7Percent)}%</strong></div>
                        <div><span>Retention D30</span><strong>{formatAverage(stats?.retention?.d30Percent)}%</strong></div>
                        <div><span>Первый лайк</span><strong>{formatAverage(stats?.conversions?.firstLikeUserPercent)}%</strong></div>
                        <div><span>Открыли избранное</span><strong>{formatAverage(stats?.conversions?.openedFavoritesUserPercent)}%</strong></div>
                        <div><span>Показ → просмотр</span><strong>{formatAverage(stats?.conversions?.impressionToViewPercent)}%</strong></div>
                      </div>

                      <div className="content-stats-grid stats-grid-extra">
                        <div><span>Просмотр → лайк</span><strong>{formatAverage(stats?.conversions?.viewToLikePercent)}%</strong></div>
                        <div><span>Пропуск ≤1с</span><strong>{stats?.skips?.first1Sec ?? '—'}</strong></div>
                        <div><span>Пропуск ≤3с</span><strong>{stats?.skips?.first3Sec ?? '—'}</strong></div>
                        <div><span>Пропуск ≤5с</span><strong>{stats?.skips?.first5Sec ?? '—'}</strong></div>
                        <div><span>Пустые поиски</span><strong>{formatAverage(stats?.searchAnalytics?.emptySearchPercent)}%</strong></div>
                        <div><span>Новые: просмотр → лайк</span><strong>{formatAverage(stats?.recommendationQuality?.newUserViewToLikePercent)}%</strong></div>
                      </div>

                      <div className="top-stats-grid">
                        <div className="top-stat-box">
                          <strong>Воронка видео</strong>
                          {[
                            ['Показано', stats?.funnel?.shown],
                            ['Старт воспроизведения', stats?.funnel?.playbackStarted],
                            ['Просмотрено 25%', stats?.funnel?.watched25],
                            ['Просмотрено 50%', stats?.funnel?.watched50],
                            ['Просмотрено 90%', stats?.funnel?.watched90],
                            ['Лайк', stats?.funnel?.liked],
                            ['Избранное', stats?.funnel?.favorited]
                          ].map(([name, total]) => (
                              <div key={name} className="analytics-row">
                                <span>{name}</span>
                                <b>{total ?? '—'}</b>
                              </div>
                          ))}
                        </div>

                        <div className="top-stat-box">
                          <strong>Поиск без результатов</strong>
                          {(stats?.searchAnalytics?.topZeroResultQueries ?? []).map((item) => (
                              <div key={item.name} className="analytics-row">
                                <span>{item.name || 'Пустой запрос'}</span>
                                <b>{item.total}</b>
                              </div>
                          ))}
                          {(stats?.searchAnalytics?.topZeroResultQueries ?? []).length === 0 && <p>Пока нет данных.</p>}
                        </div>
                      </div>

                      <div className="top-stats-grid">
                        <div className="top-stat-box">
                          <strong>Watch time по категориям</strong>
                          {(stats?.categoryWatchTime ?? []).map((item) => (
                              <div key={item.name} className="analytics-row">
                                <span>{item.name}</span>
                                <b>{formatStatDuration(item.averageWatchTimeSec)}</b>
                              </div>
                          ))}
                          {(stats?.categoryWatchTime ?? []).length === 0 && <p>Пока нет данных.</p>}
                        </div>

                        <div className="top-stat-box">
                          <strong>Качество рекомендаций</strong>
                          <div className="analytics-row"><span>Новые: досмотры 90%</span><b>{formatAverage(stats?.recommendationQuality?.newUserCompletionPercent)}%</b></div>
                          <div className="analytics-row"><span>Старые: просмотр → лайк</span><b>{formatAverage(stats?.recommendationQuality?.returningUserViewToLikePercent)}%</b></div>
                          <div className="analytics-row"><span>Старые: досмотры 90%</span><b>{formatAverage(stats?.recommendationQuality?.returningUserCompletionPercent)}%</b></div>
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
                                  onClick={() => void loadCatalogFilter('category',item.name)}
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
                                  onClick={() => void loadCatalogFilter('tag',item.name)}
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
                                    void openReportedVideo(video.id)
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
                                    void openReportedVideo(video.id)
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
                                    void openReportedVideo(video.id)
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
                                    void openReportedVideo(video.id)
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
                        <div className="top-video-box">
                          <strong>Топ по качеству</strong>

                          {(stats?.topByQuality ?? []).map((video) => (
                              <button
                                  key={video.id}
                                  type="button"
                                  className="top-video-row"
                                  onClick={() => {
                                    void openReportedVideo(video.id)
                                  }}
                              >
                                {video.previewUrl ? (
                                    <img src={mediaUrl(video.previewUrl)} alt="" />
                                ) : (
                                    <div className="top-video-empty">—</div>
                                )}

                                <div>
                                  <span>{clip(video.caption || `Видео #${video.id}`, 48)}</span>
                                  <small>{topVideoMeta(video, 'quality')}</small>
                                </div>
                              </button>
                          ))}

                          {(stats?.topByQuality ?? []).length === 0 && (
                              <p>Пока нет данных.</p>
                          )}
                        </div>

                        <div className="top-video-box top-video-box-danger">
                          <strong>Спорные видео</strong>

                          {(stats?.controversialVideos ?? []).map((video) => (
                              <button
                                  key={video.id}
                                  type="button"
                                  className="top-video-row"
                                  onClick={() => {
                                    void openReportedVideo(video.id)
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

    </>
  )
}

try { migrateBrowserStorage(window.localStorage) } catch { /* Storage may be unavailable. */ }

createRoot(document.getElementById('root')!).render(<AppearanceProvider><App /></AppearanceProvider>)
