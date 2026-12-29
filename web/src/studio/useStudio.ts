import { useEffect, useRef, useState, type RefObject } from 'react'
import { type AdminTab } from '../site/navigation'
import { getAdminStats, updateVideoMetadata } from '../api/admin-api'
import { getUserErrorMessage } from '../api/errors'
import { type VideoDto as Video } from '../api/video-api'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter, type DialogMode, type UndoToast } from '../app/types'
import { readAuth } from '../api/session'
import { type AdminStats } from './types'
import { useCatalog } from './useCatalog'
import { useModeration } from './useModeration'
import { useStudioTools } from './useStudioTools'
import { aiJobProgress, analysisResult, combineAnalysisJobs, isTerminalAiJob, waitForAiJob, type RunAnalysis } from './jobs'

type Options = {
  auth: Auth | null
  sessionKeyRef: RefObject<string | undefined>
  adminActive: RefObject<boolean>
  videos: Video[]
  setVideos: Setter<Video[]>
  selectedVideo: Video | null
  setSelectedId: Setter<number | null>
  setDialog: Setter<DialogMode | null>
  busy: boolean
  setBusy: Setter<boolean>
  error: string
  setError: Setter<string>
  setMessage: Setter<string>
  collectionVersion: RefObject<number>
  resetPagination: () => void
  loadLatestVideos: () => Promise<void>
  showUndo: (message: string, onUndo: UndoToast['onUndo'], actionLabel?: string) => void
  logout: () => void
  navigate: (path: string, replace?: boolean) => void
}

export function useStudio({
  auth, sessionKeyRef, adminActive, videos, setVideos, selectedVideo, setSelectedId, setDialog,
  busy, setBusy, error, setError, setMessage, collectionVersion, resetPagination,
  loadLatestVideos, showUndo, logout, navigate
}: Options) {
  async function loadStats(sessionKey?: string): Promise<void> {
    const currentSessionKey = sessionKey ?? auth?.sessionKey
    const currentAuth = readAuth()
    if (!currentSessionKey || currentAuth?.role !== 'ADMIN' || currentAuth.sessionKey !== currentSessionKey) return

    try {
      const nextStats = await getAdminStats<AdminStats>(currentSessionKey)
      if (readAuth()?.sessionKey === currentSessionKey) setStats(nextStats)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить статистику'))
    }
  }

  const [adminPreview,setAdminPreview] = useState<Video|null>(null)

  const [editCaption, setEditCaption] = useState('')
  const [editCategory, setEditCategory] = useState('')
  const [editTags, setEditTags] = useState('')
  const [stats, setStats] = useState<AdminStats | null>(null)

  const [contentTab, setContentTab] = useState<AdminTab>('filters')

  useEffect(() => {
    if (auth?.role === 'ADMIN') {
      void loadStats(auth.sessionKey)
    } else {
      setStats(null)
    }
  }, [auth?.sessionKey, auth?.role])

  const previous = useRef<Video | null>(null)
  useEffect(() => {
    const old = previous.current
    previous.current = selectedVideo
    if (!selectedVideo) return
    // Follow completed AI jobs without overwriting an unsaved edit in this tab.
    const refresh = (field: 'caption' | 'category' | 'tags') => (draft: string) =>
        old?.id === selectedVideo.id && draft !== (old[field] ?? '') ? draft : selectedVideo[field] ?? ''
    setEditCaption(refresh('caption'))
    setEditCategory(refresh('category'))
    setEditTags(refresh('tags'))
  }, [selectedVideo])

  async function saveVideoMeta(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN' || !selectedVideo) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const updated = await updateVideoMetadata(auth.sessionKey, selectedVideo.id, {
        caption: editCaption !== (selectedVideo.caption ?? '') ? editCaption : undefined,
        category: editCategory !== (selectedVideo.category ?? '') ? editCategory : undefined,
        tags: editTags !== (selectedVideo.tags ?? '') ? editTags : undefined
      })
      setVideos((current) =>
          current.map((video) => (video.id === updated.id ? { ...video, ...updated } : video))
      )
      await loadStats(auth.sessionKey)
      setMessage('Видео обновлено.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось обновить видео'))
    } finally {
      setBusy(false)
    }
  }

  const [analysis, setAnalysis] = useState<{ sessionKey: string; version: number; text: string } | null>(null)
  const submission = useRef(0)
  const runAnalysis: RunAnalysis = async (enqueue, action) => {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return
    const { sessionKey } = auth
    const version = collectionVersion.current
    const request = ++submission.current
    let released = false
    const isCurrent = () => request === submission.current && adminActive.current &&
      sessionKeyRef.current === sessionKey && version === collectionVersion.current
    if (!isCurrent()) return
    setBusy(true)
    setError('')
    setMessage('')
    setAnalysis({ sessionKey, version, text: 'Запускаем анализ…' })
    try {
      const queued = await enqueue(sessionKey)
      if (!isCurrent()) return
      const jobs = Array.isArray(queued) ? queued : [queued]
      if (!jobs.length) {
        setAnalysis({ sessionKey, version, text: action === 'unprocessed'
          ? 'Все подходящие видео уже обработаны или стоят в очереди.'
          : 'Нет видео с ошибками ИИ, доступных для повторной обработки.' })
        return
      }
      if (action) {
        const count = jobs.reduce((sum, job) => sum + job.videoIds.length, 0)
        setAnalysis({ sessionKey, version, text: `Задание сохранено на сервере. Видео в партии — ${count}.` })
        // A sleeping laptop must not lock the entire studio. The queue panel polls its own snapshot.
        setBusy(false)
        released = true
        if (action === 'unprocessed') return
      }
      const results = []
      for (const [index, job] of jobs.entries()) {
        const prefix = jobs.length > 1 ? `Задание ${index + 1} из ${jobs.length}. ` : ''
        const result = await waitForAiJob(sessionKey, job, isCurrent, progress => {
          if (!action && isCurrent()) setAnalysis({ sessionKey, version, text: prefix + aiJobProgress(progress) })
        })
        if (!result || !isCurrent()) return
        if (!isTerminalAiJob(result)) {
          if (action) return
          const text = prefix + aiJobProgress(result) + '. Задание сохранено на сервере.'
          setAnalysis({ sessionKey, version, text })
          setMessage(text)
          return
        }
        results.push(result)
        setVideos(analysisResult(result).merge)
      }
      const { summary, hasErrors } = analysisResult(combineAnalysisJobs(results))
      setAnalysis({ sessionKey, version, text: summary })
      if (hasErrors) setError(summary)
      else setMessage(summary)
      await loadStats(sessionKey)
    } catch (err) {
      if (!isCurrent()) return
      const text = getUserErrorMessage(err, 'Не удалось получить результаты анализа')
      setAnalysis({ sessionKey, version, text })
      setError(text)
    } finally {
      if (!released && isCurrent()) setBusy(false)
    }
  }

  const catalog = useCatalog({
    auth, videos, setVideos, setSelectedId, setBusy, setMessage, setError, adminActive, contentTab,
    sessionKeyRef, collectionVersion, selectedVideo, resetPagination, loadStats, showUndo, navigate, runAnalysis
  })
  const moderation = useModeration({
    auth, setVideos, setSelectedId, setBusy, setMessage, setError, adminActive, setAdminPreview,
    sessionKeyRef, logout, loadStats
  })
  const tools = useStudioTools({
    auth, sessionKeyRef, setBusy, setMessage, setError, selectedVideos: catalog.selectedVideos,
    selectedVideo, loadStats, loadLatestVideos, runAnalysis
  })

  return {
    ...catalog,
    ...moderation,
    setAdminPreview, setStats, setContentTab, loadStats, contentTab, adminPreview,
    loadSystemDiagnostics: tools.loadSystemDiagnostics,
    edit: { editCaption, setEditCaption, editCategory, setEditCategory, editTags, setEditTags, saveVideoMeta },
    filters: {
      ...catalog.filters, videos, setSelectedId, busy, setDialog, openReportedVideo: moderation.openReportedVideo
    },
    editor: { ...catalog.editor, busy },
    telegram: { ...tools.telegram, busy, error },
    ai: { ...tools.ai, busy, sessionKey: auth?.sessionKey,
      aiStatus: analysis && analysis.sessionKey === auth?.sessionKey && analysis.version === collectionVersion.current ? analysis.text : '' },
    system: { ...tools.system, busy },
    stats: {
      auth, videos, busy, stats, loadStats, navigate, selectedVideos: catalog.selectedVideos,
      openReportedVideo: moderation.openReportedVideo, loadCatalogFilter: catalog.loadCatalogFilter
    }
  }
}

export type StudioModel = ReturnType<typeof useStudio>
