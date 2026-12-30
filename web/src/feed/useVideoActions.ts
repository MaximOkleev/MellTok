import { useRef, useState, type RefObject } from 'react'
import { type FeedMode } from '../site/navigation'
import { getUserErrorMessage } from '../api/errors'
import { reportVideo } from '../api/report-api'
import {
  type VideoDto as Video, removeVideoFromHistory, toggleVideoFavorite, toggleVideoLike
} from '../api/video-api'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter, type LoginIntent, type UndoToast } from '../app/types'
import { readError, api } from '../api/request'

type Options = {
  auth: Auth | null
  videos: Video[]
  setVideos: Setter<Video[]>
  selectedId: number | null
  setSelectedId: Setter<number | null>
  feedMode: FeedMode
  setMessage: Setter<string>
  setError: Setter<string>
  setSelectedVideos: Setter<number[]>
  sessionKeyRef: RefObject<string | undefined>
  collectionVersion: RefObject<number>
  selectedVideo: Video | null
  selectVideo: (videoId: number) => void
  loadStats: (sessionKey?: string) => Promise<void>
  showUndo: (message: string, onUndo: UndoToast['onUndo'], actionLabel?: string) => void
  askLogin: (intent?: LoginIntent, path?: string) => void
}

export function useVideoActions({
  auth, videos, setVideos, selectedId, setSelectedId, feedMode, setMessage, setError,
  setSelectedVideos, sessionKeyRef, collectionVersion, selectedVideo, selectVideo, loadStats,
  showUndo, askLogin
}: Options) {
  const [showReportDialog, setShowReportDialog] = useState(false)

  const [reportCustomReason, setReportCustomReason] = useState('')

  const [reportReason, setReportReason] = useState('Не тот тег')

  const optimisticActionIdsRef = useRef<Set<string>>(new Set())

  async function likeSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.sessionKey) {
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
      const updated = await toggleVideoLike(id, auth.sessionKey, nextLiked)
      if (sessionKeyRef.current !== auth.sessionKey) return
      setVideos((current) =>
          current.map((video) => video.id === id ? { ...video, likes: updated.likes, likedByMe: updated.likedByMe } : video)
      )
    } catch (err) {
      if (sessionKeyRef.current !== auth.sessionKey) return
      setVideos((current) =>
          current.map((video) => video.id === id ? { ...video, likes: previousVideo.likes, likedByMe: previousVideo.likedByMe } : video)
      )
      setError(getUserErrorMessage(err, 'Не удалось изменить лайк'))
    } finally {
      optimisticActionIdsRef.current.delete(actionKey)
    }
  }

  async function favoriteSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.sessionKey) {
      askLogin('favorite')
      return
    }

    const id = selectedVideo.id
    const nextFavorite = !selectedVideo.favoriteByMe
    const version = collectionVersion.current
    const isCurrent = () => version === collectionVersion.current && sessionKeyRef.current === auth.sessionKey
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
      const updated = await toggleVideoFavorite(id, auth.sessionKey, nextFavorite)
      if (sessionKeyRef.current !== auth.sessionKey) return
      setVideos((current) =>
          current.map((video) => video.id === id ? { ...video, favoriteByMe: updated.favoriteByMe } : video)
      )
      if (!isCurrent()) return
      if (!nextFavorite) {
        showUndo('Видео удалено из избранного', async () => {
          if (!isCurrent()) return
          const restored = await toggleVideoFavorite(id, auth.sessionKey, true)
          if (!isCurrent()) return
          setVideos((current) =>
              current.some((video) => video.id === id)
                  ? current.map((video) => video.id === id ? { ...video, favoriteByMe: restored.favoriteByMe } : video)
                  : [restored, ...current]
          )
          setSelectedId(id)
          setMessage('Видео возвращено в избранное.')
        })
      } else if (previousVideo.favoriteByMe !== updated.favoriteByMe) {
        setMessage('Видео добавлено в избранное.')
      }
      await loadStats(auth.sessionKey)
    } catch (err) {
      if (sessionKeyRef.current !== auth.sessionKey) return
      setVideos((current) =>
          current.map((video) => video.id === id ? { ...video, favoriteByMe: previousVideo.favoriteByMe } : video)
      )
      setError(getUserErrorMessage(err, 'Не удалось изменить избранное'))
    } finally {
      optimisticActionIdsRef.current.delete(actionKey)
    }
  }

  async function notInterestedSelected(): Promise<void> {
    if (!selectedVideo) return

    if (!auth?.sessionKey) {
      askLogin('hide')
      return
    }

    const id = selectedVideo.id
    const hiddenVideo = selectedVideo
    const actionKey = `hide:${id}`
    if (optimisticActionIdsRef.current.has(actionKey)) return
    const version = collectionVersion.current
    const isCurrent = () => version === collectionVersion.current && sessionKeyRef.current === auth.sessionKey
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
      }, auth.sessionKey)

      if (!response.ok) throw new Error(await readError(response))

      if (!isCurrent()) return
      showUndo('Видео скрыто как неинтересное', async () => {
        if (!isCurrent()) return
        const undoResponse = await api(`/api/videos/${id}/not-interested`, { method: 'DELETE' }, auth.sessionKey)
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
    if (!selectedVideo || !auth?.sessionKey) return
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
      await removeVideoFromHistory(id, auth.sessionKey, removedVideo.historyGeneration ?? 0)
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

    if (!auth?.sessionKey) {
      setError('Чтобы отправить жалобу, войдите или зарегистрируйтесь.')
      return
    }

    const reason = (reasonFromDialog ?? reportReason).trim() || 'Другое'

    try {
      await reportVideo(selectedVideo.id, auth.sessionKey, reason)
      if (sessionKeyRef.current !== auth.sessionKey) return
      setVideos((current) => current.filter(({ id }) => id !== selectedVideo.id))

      setShowReportDialog(false)
      setReportCustomReason('')
      setReportReason('Не тот тег')
      setMessage('Жалоба отправлена.')
      await loadStats(auth.sessionKey)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось отправить жалобу'))
    }
  }

  const openReport=()=> auth ? setShowReportDialog(true) : askLogin('report')

  return {
    showReportDialog, setShowReportDialog, likeSelected, favoriteSelected, notInterestedSelected,
    removeSelectedFromHistory, openReport, reportCustomReason, setReportCustomReason, reportReason,
    setReportReason, reportSelected
  }
}

export type VideoActions = ReturnType<typeof useVideoActions>
