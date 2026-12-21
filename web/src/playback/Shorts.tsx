import React, { useEffect, useMemo, useRef, type ReactNode, type RefObject } from 'react'
import {
  Bookmark, ChevronLeft, ChevronRight, Flag, Heart, Maximize, Minimize, Pause, Play, Share2,
  ThumbsDown
} from 'lucide-react'
import { AppleButton } from '../ui/Appearance'
import { PlayLens, useGlass } from '../ui/Glass'
import { minimumWatchSeconds } from '../api/playback-tracker'
import { type Setter } from '../app/types'
import { canShare, smartTitle, mediaUrl } from '../site/video'
import { type Playback } from './usePlayback'
import { type VideoActions } from '../feed/useVideoActions'
import { type Feed } from '../feed/useFeed'

type Props = {
  busy: boolean
  shortsFullscreen: boolean
  shortsPausedByUser: boolean
  setShortsPausedByUser: Setter<boolean>
  videoRef: RefObject<HTMLVideoElement | null>
  share: () => void
  restoreTime: (player: HTMLVideoElement, id: number) => boolean
  navigate: (path: string, replace?: boolean) => void
  emptyView: ReactNode
  playback: Playback
  actions: VideoActions
  pausedByOverlay: boolean
  feed: Feed
}

export function Shorts({
  busy, shortsFullscreen, shortsPausedByUser, setShortsPausedByUser, videoRef, share, restoreTime,
  navigate, emptyView, playback, actions, pausedByOverlay, feed
}: Props) {
  const {
    videos, feedMode, setLocalDurations, loadingMore, cursor, loadMoreError, selectedVideo,
    selectedIndex, loadMore, moveShort, hasNext
  } = feed
  const {
    playerSettingsRef, playbackRate, suppressShortsPauseRef, pausedByVisibilityRef,
    saveVideoProgress, clearPlaybackTracking, beginPlaybackTracking, trackPlayback,
    resetPlaybackAfterSeek, rememberVolume, openFullscreen
  } = playback
  const {
    likeSelected, favoriteSelected, notInterestedSelected, openReport
  } = actions
  const shortsVideoRefs = useRef<Map<number, HTMLVideoElement>>(new Map())
  const shortsWheelAtRef = useRef(0)
  const shortsTouchStartRef = useRef<number | null>(null)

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

  useEffect(() => {
    if (!selectedVideo || pausedByOverlay) return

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
  }, [selectedVideo?.id, playbackRate, shortsPausedByUser, pausedByOverlay])

  useEffect(() => {

    shortsWindow.forEach((video) => {
      if (!video.previewUrl) return
      const image = new Image()
      image.src = mediaUrl(video.previewUrl)
    })
  }, [shortsWindow])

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

  const shortsPanel=useGlass('shorts',selectedVideo?.id)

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

  return (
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
  )
}
