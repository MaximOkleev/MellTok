import { mergeProgress } from './mergeProgress'
import { playerStorage } from '../api/browser-storage'
import { rememberRecent } from './preload'
import React, { useEffect, useRef, useState, type RefObject } from 'react'
import { type FeedMode } from '../site/navigation'
import { acknowledgeProgress, enqueueProgress, readProgressQueue, shouldRemoveProgress, type ProgressQueueItem } from '../api/progress-queue'
import { isApiError, getUserErrorMessage } from '../api/errors'
import { readPlayerSettings, savePlayerSettings } from '../api/player-settings'
import { advancePlayback, playbackSample, type PlaybackSample } from '../api/playback-tracker'
import { type VideoDto as Video, saveVideoProgress as saveVideoProgressRequest } from '../api/video-api'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter } from '../app/types'
import { readAuth } from '../api/session'
import { contextFor, events } from '../api/events'
import { newEventId } from '../api/event-queue'
import { collectionResumeWriter } from '../feed/collection'
import { type NetworkStatus, api } from '../api/request'

function queuedProgress(sessionKey = readAuth()?.sessionKey): ProgressQueueItem[] {
  return readProgressQueue(playerStorage, sessionKey)
}

type Options = {
  auth: Auth | null
  setVideos: Setter<Video[]>
  setMessage: Setter<string>
  setError: Setter<string>
  shortsMode: boolean
  setShortsFullscreen: Setter<boolean>
  videoRef: RefObject<HTMLVideoElement | null>
  selectedVideoRef: RefObject<Video | null>
  sessionKeyRef: RefObject<string | undefined>
  feedModeRef: RefObject<FeedMode>
  collectionId?: number
  onComplete: () => void
}

export function usePlayback({
  auth, setVideos, setMessage, setError, shortsMode, setShortsFullscreen, videoRef,
  selectedVideoRef, sessionKeyRef, feedModeRef, collectionId, onComplete
}: Options) {
  const [recordCollection]=useState(()=>collectionResumeWriter(async (session,id,videoId)=>{
    // Persist immediately even when a previous request is still in flight.
    void events.enqueue(session, { collectionId: id, videoId, eventId: newEventId() })
  }))
  const [networkStatus, setNetworkStatus] = useState<NetworkStatus>(() => ({
    online: navigator.onLine,
    retrying: false,
    message: navigator.onLine ? '' : 'Соединение потеряно'
  }))

  const [initialPlayerSettings] = useState(() => readPlayerSettings(playerStorage))
  const playerSettingsRef = useRef(initialPlayerSettings)
  const [playbackRate, setPlaybackRate] = useState(initialPlayerSettings.rate)

  const suppressShortsPauseRef = useRef(false)

  const progressSaveAtRef = useRef<Map<number, number>>(new Map())
  const progressPayloadRef = useRef<Map<number, string>>(new Map())
  const watchedSecondsRef = useRef<Map<number, number>>(new Map())
  const historyGenerationsRef = useRef<Map<number, number>>(new Map())
  const playbackSamplesRef = useRef<Map<number, PlaybackSample>>(new Map())

  const progressSyncingRef = useRef(false)

  useEffect(() => {
    clearSamples()
    progressPayloadRef.current.clear()
    progressSaveAtRef.current.clear()
    if (auth?.sessionKey && navigator.onLine) void syncQueuedProgress()
  }, [auth?.sessionKey])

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

    const retry = window.setInterval(() => {
      const session = sessionKeyRef.current
      if (session && navigator.onLine) {
        if (queuedProgress(session).length) void syncQueuedProgress()
        else void events.flush(session)
      }
    }, 15000)
    window.addEventListener('online', handleOnline)
    window.addEventListener('offline', handleOffline)
    window.addEventListener('melltok:network-status', handleNetworkStatus)
    if (navigator.onLine) void syncQueuedProgress()
    return () => {
      window.clearInterval(retry)
      window.removeEventListener('online', handleOnline)
      window.removeEventListener('offline', handleOffline)
      window.removeEventListener('melltok:network-status', handleNetworkStatus)
    }
  }, [])

  useEffect(() => {
    const flushProgress = (): void => {
      const player = videoRef.current
      const video = selectedVideoRef.current
      const sessionKey = sessionKeyRef.current
      if (!player || !video || !sessionKey || player.currentTime <= 0) return

      const positionSec = Math.max(0, Math.floor(player.currentTime))
      const durationSec = Number.isFinite(player.duration) && player.duration > 0
          ? Math.round(player.duration)
          : video.durationSec
      trackPlayback(video.id, player)
      const watchedSec = Math.min(86400, Math.max(0, watchedSecondsRef.current.get(video.id) ?? video.watchedSec ?? 0))

      const updatedAt = Date.now()
      const historyGeneration = video.historyGeneration ?? 0
      const body = { positionSec, durationSec, watchedSec, ...contextFor(sessionKey, video.id), historyGeneration, eventAtMs: updatedAt }
      const item = { ...body, videoId: video.id, updatedAt, revision: newEventId() }
      enqueueProgress(playerStorage, sessionKey, item)
      void api(`/api/videos/${video.id}/progress`, {
        method: 'POST',
        body: JSON.stringify(body),
        keepalive: true
      }, sessionKey).then(response => {
        if (shouldRemoveProgress(response.status)) acknowledgeProgress(playerStorage, sessionKey, item)
      }).catch(() => undefined)
    }

    const handleVisibilityChange = (): void => {
      const player = videoRef.current
      if (document.visibilityState === 'hidden') {
        if (player && selectedVideoRef.current) trackPlayback(selectedVideoRef.current.id, player)
        clearPlaybackTracking()
        flushProgress()
      }
    }

    window.addEventListener('beforeunload', flushProgress)
    document.addEventListener('visibilitychange', handleVisibilityChange)

    return () => {
      window.removeEventListener('beforeunload', flushProgress)
      document.removeEventListener('visibilitychange', handleVisibilityChange)
    }
  }, [])

  async function syncQueuedProgress(): Promise<void> {
    const sessionKey = sessionKeyRef.current
    if (!sessionKey || progressSyncingRef.current || !navigator.onLine) return
    void events.flush(sessionKey)
    const queue = queuedProgress(sessionKey)
    if (queue.length === 0) {
      setNetworkStatus((current) => current.online ? { ...current, retrying: false, message: '' } : current)
      return
    }

    progressSyncingRef.current = true
    setNetworkStatus({ online: true, retrying: true, message: 'Повторная попытка...' })
    try {
      for (const item of queue) {
        if (sessionKeyRef.current !== sessionKey) return
        const current = queuedProgress(sessionKey).find((row) => row.videoId === item.videoId)
        if (current?.revision !== item.revision) continue
        try {
          await saveVideoProgressRequest(item.videoId, sessionKey, item.positionSec, item.durationSec, item.watchedSec ?? null, item)
        } catch (err) {
          // Deleted/unavailable videos must not block every later queue item.
          if (!isApiError(err) || !shouldRemoveProgress(err.status)) throw err
        }
        acknowledgeProgress(playerStorage, sessionKey, item)
        if (sessionKeyRef.current !== sessionKey) return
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
      if (sessionKeyRef.current && sessionKeyRef.current !== sessionKey) void syncQueuedProgress()
    }
  }

  async function saveVideoProgress(
      videoId: number,
      position: number,
      duration: number | null,
      force = false
  ): Promise<void> {
    const sessionKey = sessionKeyRef.current
    if (!sessionKey || !Number.isFinite(position) || position <= 0) return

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

    rememberRecent(progressSaveAtRef.current, videoId, now)
    rememberRecent(progressPayloadRef.current, videoId, payloadKey)

    const queueItem = { ...contextFor(sessionKey, videoId), videoId, positionSec, durationSec, watchedSec, historyGeneration: selectedVideoRef.current?.id === videoId ? selectedVideoRef.current.historyGeneration ?? 0 : historyGenerationsRef.current.get(videoId) ?? 0, updatedAt: now, revision: `${now}-${Math.random()}` }
    const queued = enqueueProgress(playerStorage, sessionKey, queueItem)
    if (!navigator.onLine) {
      setNetworkStatus({ online: false, retrying: false, message: queued ? 'Соединение потеряно. Прогресс сохранён локально.' : 'Не удалось сохранить прогресс: сеть и локальное хранилище недоступны.' })
      return
    }

    try {
      const updated = await saveVideoProgressRequest(videoId, sessionKey, positionSec, durationSec, watchedSec, queueItem)
      acknowledgeProgress(playerStorage, sessionKey, queueItem)
      if (sessionKeyRef.current !== sessionKey) return
      if ((historyGenerationsRef.current.get(videoId) ?? queueItem.historyGeneration) === (updated.historyGeneration ?? 0))
        rememberRecent(watchedSecondsRef.current, videoId, Math.max(watchedSec, updated.watchedSec ?? 0))

      setVideos((current) => {
        const merged = current.map((video) => video.id === videoId ? mergeProgress(video, updated) : video)
        return feedModeRef.current === 'continue' ? merged.filter(video => video.id !== videoId || !video.completed) : merged
      })
    } catch (err) {
      if (isApiError(err) && shouldRemoveProgress(err.status)) {
        acknowledgeProgress(playerStorage, sessionKey, queueItem)
      }
      if (sessionKeyRef.current !== sessionKey) return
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
    if (!video || !sessionKeyRef.current) return
    if (collectionId && feedModeRef.current==='collection') {
      void recordCollection(sessionKeyRef.current,collectionId,video.id)
    }
    const generation = video.historyGeneration ?? 0
    if (historyGenerationsRef.current.get(video.id) !== generation) {
      rememberRecent(historyGenerationsRef.current, video.id, generation)
      watchedSecondsRef.current.delete(video.id)
      progressPayloadRef.current.delete(video.id)
      progressSaveAtRef.current.delete(video.id)
      playbackSamplesRef.current.delete(video.id)
    }
    if (!watchedSecondsRef.current.has(video.id)) {
      rememberRecent(watchedSecondsRef.current, video.id, video.watchedSec ?? 0)
    }
    rememberRecent(playbackSamplesRef.current, video.id, playbackSample(player.currentTime))
  }

  function trackPlayback(videoId: number, player: HTMLVideoElement): { before: number; after: number } {
    if (!sessionKeyRef.current) return { before: 0, after: 0 }
    const previous = playbackSamplesRef.current.get(videoId)
    const advanced = advancePlayback(previous, player.currentTime, performance.now(), player.playbackRate)
    rememberRecent(playbackSamplesRef.current, videoId, advanced.sample)
    const baseline = watchedSecondsRef.current.get(videoId) ?? selectedVideoRef.current?.watchedSec ?? 0
    if (advanced.watchedDeltaSec <= 0) return { before: baseline, after: baseline }
    const after = baseline + advanced.watchedDeltaSec
    rememberRecent(watchedSecondsRef.current, videoId, after)
    return { before: baseline, after }
  }

  function resetPlaybackAfterSeek(videoId: number, player: HTMLVideoElement): void {
    if (sessionKeyRef.current) rememberRecent(playbackSamplesRef.current, videoId, playbackSample(player.currentTime))
  }

  function finishPlayback(videoId: number, player: HTMLVideoElement): void {
    // A late event from the previous slot must never advance the new selection.
    if (document.hidden || !player.ended || player !== videoRef.current || selectedVideoRef.current?.id !== videoId) return
    trackPlayback(videoId, player)
    clearPlaybackTracking(videoId)
    void saveVideoProgress(videoId, player.duration, player.duration, true)
    onComplete()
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
    savePlayerSettings(playerStorage, playerSettingsRef.current)
    if (player) player.playbackRate = rate
  }

  function rememberVolume(player: HTMLVideoElement): void {
    if (player !== videoRef.current) return
    playerSettingsRef.current = { ...playerSettingsRef.current, volume: player.volume, muted: player.muted }
    savePlayerSettings(playerStorage, playerSettingsRef.current)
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

  function clearSamples() {
    watchedSecondsRef.current.clear()
    historyGenerationsRef.current.clear()
    playbackSamplesRef.current.clear()
  }

  return {
    networkStatus, setNetworkStatus, playerSettingsRef, playbackRate, suppressShortsPauseRef,
    progressSaveAtRef, saveVideoProgress, clearPlaybackTracking,
    beginPlaybackTracking, trackPlayback, resetPlaybackAfterSeek, finishPlayback, flushCurrentVideo, seekVideo,
    handleVideoDoubleClick, changeVolume, toggleMute, changePlaybackRate, rememberVolume,
    openFullscreen, togglePictureInPicture, clearSamples
  }
}

export type Playback = ReturnType<typeof usePlayback>
