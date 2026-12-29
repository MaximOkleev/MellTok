import { useEffect, useState, type RefObject } from 'react'
import { type CatalogPage } from './Catalog'
import { type AdminTab } from '../site/navigation'
import {
  bulkDeleteVideos as bulkDeleteVideosRequest, bulkUpdateVideoMetadata,
  deleteVideo as deleteVideoRequest, getAdminVideos, reprocessVideo,
  uploadVideo as uploadVideoRequest, updateVideoMetadata, updateVideoStatus, approveManualUpload, getAdminMediaVideo
} from '../api/admin-api'
import { getUserErrorMessage, isApiError } from '../api/errors'
import { type VideoDto as Video, getVideosByCategory, getVideosByTag } from '../api/video-api'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter, type UndoToast } from '../app/types'
import { type AiJobResult } from './types'
import type { RunAnalysis } from './jobs'

type Options = {
  runAnalysis: RunAnalysis
  auth: Auth | null
  videos: Video[]
  setVideos: Setter<Video[]>
  setSelectedId: Setter<number | null>
  setBusy: Setter<boolean>
  setMessage: Setter<string>
  setError: Setter<string>
  adminActive: RefObject<boolean>
  contentTab: AdminTab
  sessionKeyRef: RefObject<string | undefined>
  collectionVersion: RefObject<number>
  selectedVideo: Video | null
  resetPagination: () => void
  loadStats: (sessionKey?: string) => Promise<void>
  showUndo: (message: string, onUndo: UndoToast['onUndo'], actionLabel?: string) => void
  navigate: (path: string, replace?: boolean) => void
}

export function useCatalog({
  auth, videos, setVideos, setSelectedId, setBusy, setMessage, setError, adminActive, contentTab,
  sessionKeyRef, collectionVersion, selectedVideo, resetPagination, loadStats, showUndo, navigate, runAnalysis
}: Options) {
  const [catalog,setCatalog] = useState<CatalogPage|null>(null)

  const [selectedVideos, setSelectedVideos] = useState<number[]>([])
  const [bulkCategory, setBulkCategory] = useState('')
  const [bulkTag, setBulkTag] = useState('')
  const [bulkTagRemove, setBulkTagRemove] = useState('')
  const [bulkStatus, setBulkStatus] = useState('')
  const [adminIssue, setAdminIssue] = useState('')
  const [uploadFile, setUploadFile] = useState<File | null>(null)
  const [uploadCaption, setUploadCaption] = useState('')
  const [uploadPause, setUploadPause] = useState('')
  const [reviewMedia, setReviewMedia] = useState<Video | null>(null)

  useEffect(() => {
    setUploadFile(null)
    setUploadCaption('')
    setUploadPause('')
    setReviewMedia(null)
  }, [auth?.sessionKey])

  const [bulkFilterCategory, setBulkFilterCategory] = useState('')
  const [bulkFilterTag, setBulkFilterTag] = useState('')

  async function loadAdminVideos(issue = adminIssue, status = '', number = 0): Promise<void> {
    resetPagination()
    const version=collectionVersion.current
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return
    setBusy(true)
    setError('')
    try {
      const page = await getAdminVideos(auth.sessionKey, { issue, status, page: number, size: 50 })
      if (!adminActive.current || sessionKeyRef.current!==auth.sessionKey || version!==collectionVersion.current) return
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
    if (!auth?.sessionKey || auth.role !== 'ADMIN' || !uploadFile) return
    setUploadPause('')
    setBusy(true)
    setError('')
    try {
      const uploaded = await uploadVideoRequest(auth.sessionKey, uploadFile, { caption: uploadCaption }) as Video
      if (sessionKeyRef.current !== auth.sessionKey || !adminActive.current) return
      setVideos((current) => [uploaded, ...current])
      setSelectedId(uploaded.id)
      setUploadFile(null)
      setUploadCaption('')
      setMessage(uploaded.status==='QUARANTINED'
        ? 'Видео прошло проверку и находится в карантине. Для публикации откройте редактор.'
        : 'Видео загружено.')
      await loadStats(auth.sessionKey)
    } catch (err) {
      if (sessionKeyRef.current !== auth.sessionKey || !adminActive.current) return
      const text = getUserErrorMessage(err, 'Не удалось загрузить видео')
      if (isApiError(err) && err.status === 507) setUploadPause(text)
      else setError(text)
    } finally {
      if (sessionKeyRef.current === auth.sessionKey) setBusy(false)
    }
  }

  async function openUploadReview(videoId: number): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return
    setBusy(true)
    setError('')
    try {
      const row = await getAdminMediaVideo(auth.sessionKey, videoId)
      if (sessionKeyRef.current === auth.sessionKey && adminActive.current) setReviewMedia(row)
    } catch (err) {
      setError(getUserErrorMessage(err))
    } finally { setBusy(false) }
  }

  async function approveUploadReview(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN' || !reviewMedia) return
    const warn = reviewMedia.uploadReview !== 'CLEAR' || reviewMedia.similarVideoId != null
    if (!window.confirm(warn
      ? 'Есть предупреждение или проверка ИИ не завершена. Подтверждаете, что лично просмотрели видео, проверили содержание и права на публикацию?'
      : 'Подтверждаете, что лично просмотрели видео, проверили содержание и права на публикацию?')) return
    const author = reviewMedia.publicationRights === 'UNKNOWN' && !reviewMedia.sourceAuthor
      ? window.prompt('Укажите автора видео, если он известен (можно оставить пустым).', '') : undefined
    if (author === null) return
    setBusy(true)
    setError('')
    try {
      const updated = await approveManualUpload(auth.sessionKey, reviewMedia.id, warn, author?.trim().slice(0, 255))
      if (sessionKeyRef.current !== auth.sessionKey || !adminActive.current) return
      setVideos(current => current.map(row => row.id === updated.id ? updated : row))
      setReviewMedia(null)
      setMessage('Видео одобрено и опубликовано.')
      await loadStats(auth.sessionKey)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось одобрить загрузку.'))
    } finally { setBusy(false) }
  }

  async function reprocessSelected(): Promise<void> {
    if (!selectedVideo) return
    await runAnalysis(sessionKey => reprocessVideo<AiJobResult>(sessionKey, selectedVideo.id))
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
      const items = await request(value, 50, { sessionKey: auth?.sessionKey })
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

  async function bulkDeleteVideos(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN' || selectedVideos.length === 0) return

    const ok = window.confirm(`Удалить выбранные видео: ${selectedVideos.length}?`)
    if (!ok) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      await bulkDeleteVideosRequest(auth.sessionKey, selectedVideos)

      const deletedIds = new Set(selectedVideos)
      const nextVideos = videos.filter((video) => !deletedIds.has(video.id))

      setVideos(nextVideos)
      setSelectedVideos([])
      setSelectedId((current) => {
        if (current && !deletedIds.has(current)) return current
        return nextVideos[0]?.id ?? null
      })

      await loadStats(auth.sessionKey)
      setMessage('Выбранные видео удалены.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить выбранные видео'))
    } finally {
      setBusy(false)
    }
  }

  async function bulkUpdateVideos(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN' || selectedVideos.length === 0) return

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
      await bulkUpdateVideoMetadata(auth.sessionKey, {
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
      await loadStats(auth.sessionKey)
      showUndo('Выбранные видео обновлены', async () => {
        if (!sessionKeyRef.current) throw new Error('Сессия истекла.')
        await Promise.all(snapshot.map(async (video) => {
          await updateVideoMetadata(sessionKeyRef.current!, video.id, {
            caption: video.caption,
            category: video.category,
            tags: video.tags
          })
          if (video.status) {
            await updateVideoStatus(sessionKeyRef.current!, video.id, video.status)
          }
        }))
        await loadAdminVideos()
        await loadStats(sessionKeyRef.current)
        setMessage('Массовое изменение отменено.')
      })
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось обновить выбранные видео'))
    } finally {
      setBusy(false)
    }
  }

  async function deleteSelectedVideo(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN' || !selectedVideo) return

    const ok = window.confirm('Удалить это видео из базы и с диска?')
    if (!ok) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      await deleteVideoRequest(auth.sessionKey, selectedVideo.id)

      const nextVideos = videos.filter((video) => video.id !== selectedVideo.id)
      setVideos(nextVideos)
      setSelectedVideos((current) => current.filter((id) => id !== selectedVideo.id))
      setSelectedId(nextVideos[0]?.id ?? null)
      await loadStats(auth.sessionKey)
      setMessage('Видео удалено.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить видео'))
    } finally {
      setBusy(false)
    }
  }

  return {
    setCatalog, setSelectedVideos, setAdminIssue, setBulkFilterCategory, setBulkFilterTag,
    loadAdminVideos, loadCatalogFilter, deleteSelectedVideo, selectedVideos,
    filters: {
      catalog, adminIssue, setAdminIssue, bulkFilterCategory, setBulkFilterCategory,
      bulkFilterTag, setBulkFilterTag, loadAdminVideos, loadCatalogFilter
    },
    editor: {
      videos, selectedVideos, bulkCategory, setBulkCategory, bulkTag, setBulkTag,
      bulkTagRemove, setBulkTagRemove, bulkStatus, setBulkStatus, uploadFile, setUploadFile,
      uploadCaption, setUploadCaption, uploadPause, selectedVideo, uploadVideo, reprocessSelected,
      toggleVideoSelection, clearSelectedVideos, selectVisibleVideos, selectCurrentVideo,
      bulkDeleteVideos, bulkUpdateVideos, reviewMedia, setReviewMedia, openUploadReview, approveUploadReview
    }
  }
}
