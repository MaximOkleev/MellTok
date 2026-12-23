import { useEffect, useState, type RefObject } from 'react'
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

  useEffect(() => {
    if (!selectedVideo) return
    setEditCaption(selectedVideo.caption ?? '')
    setEditCategory(selectedVideo.category ?? '')
    setEditTags(selectedVideo.tags ?? '')
  }, [selectedVideo?.id])

  async function saveVideoMeta(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN' || !selectedVideo) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      const updated = await updateVideoMetadata(auth.sessionKey, selectedVideo.id, {
        caption: editCaption,
        category: editCategory,
        tags: editTags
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

  const catalog = useCatalog({
    auth, videos, setVideos, setSelectedId, setBusy, setMessage, setError, adminActive, contentTab,
    sessionKeyRef, collectionVersion, selectedVideo, resetPagination, loadStats, showUndo, navigate
  })
  const moderation = useModeration({
    auth, setVideos, setSelectedId, setBusy, setMessage, setError, adminActive, setAdminPreview,
    sessionKeyRef, logout, loadStats
  })
  const tools = useStudioTools({
    auth, videos, setVideos, setBusy, setMessage, setError, selectedVideos: catalog.selectedVideos,
    selectedVideo, loadStats, loadLatestVideos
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
    ai: { ...tools.ai, busy },
    system: { ...tools.system, busy },
    stats: {
      auth, videos, busy, stats, loadStats, navigate, selectedVideos: catalog.selectedVideos,
      openReportedVideo: moderation.openReportedVideo, loadCatalogFilter: catalog.loadCatalogFilter
    }
  }
}

export type StudioModel = ReturnType<typeof useStudio>
