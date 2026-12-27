import React, { useEffect, useRef, useState, type ReactNode, type RefObject } from 'react'
import {
  ListVideo, Bookmark, ChevronLeft, ChevronRight, Clock3, Flag, Heart, Maximize, Minimize, Pause, Play, Share2,
  ThumbsDown
} from 'lucide-react'
import { useVideoWindow, VideoSlot } from './VideoSlot'
import { retryMedia } from './recovery'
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
  collect: () => void
  watchLater: () => void
  savingLater: boolean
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
  busy, shortsFullscreen, shortsPausedByUser, setShortsPausedByUser, videoRef, collect, watchLater, savingLater, share, restoreTime,
  navigate, emptyView, playback, actions, pausedByOverlay, feed
}: Props) {
  const {
    videos, feedMode, setLocalDurations, loadingMore, cursor, loadMoreError, selectedVideo,
    selectedIndex, loadMore, moveShort, hasNext
  } = feed
  const {
    playerSettingsRef, playbackRate, suppressShortsPauseRef,
    saveVideoProgress, clearPlaybackTracking, beginPlaybackTracking, trackPlayback,
    resetPlaybackAfterSeek, rememberVolume, openFullscreen
  } = playback
  const {
    likeSelected, favoriteSelected, notInterestedSelected, openReport
  } = actions
  const slots = useVideoWindow(videos, selectedIndex, videoRef)
  const [unavailable, setUnavailable] = useState(false)
  const shortsWheelAtRef = useRef(0)
  const shortsTouchStartRef = useRef<number | null>(null)

  useEffect(() => {
    const player = videoRef.current
    if (!player || !selectedVideo || pausedByOverlay) return
    player.playbackRate = playbackRate
    player.volume = playerSettingsRef.current.volume
    player.muted = playerSettingsRef.current.muted
    if (document.hidden || shortsPausedByUser) {
      player.pause()
      return
    }
    void player.play().catch(error => {
      if (error.name === 'NotAllowedError' && videoRef.current === player) setShortsPausedByUser(true)
    })
  }, [selectedVideo?.id, playbackRate, shortsPausedByUser, pausedByOverlay])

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
    if (unavailable) retryMedia(player)
    else if (player.paused && (!player.error || shortsPausedByUser)) {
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
              {slots.map(({ video, active: isActive, preload }) => {
                return (
                    <article
                        key={video.id}
                        className={`shorts-item ${isActive ? 'active' : ''}`}
                        aria-hidden={!isActive}
                    >
                      <VideoSlot
                          video={video} active={isActive} player={videoRef} preload={preload}
                          blocked={pausedByOverlay || shortsPausedByUser}
                          onUnavailable={setUnavailable}
                          poster={video.previewUrl ? mediaUrl(video.previewUrl) : undefined}
                          className="shorts-video"
                          controls
                          muted={playerSettingsRef.current.muted}
                          onVolumeChange={event => rememberVolume(event.currentTarget)}
                          onReady={(node, recovered) => {
                            const duration = Number.isFinite(node.duration) ? Math.round(node.duration) : video.durationSec || 0
                            if (!recovered) restoreTime(node, video.id)
                            node.playbackRate = playbackRate
                            if (duration > 0 && duration !== video.durationSec) {
                              setLocalDurations(current => current[video.id] === duration
                                ? current : { ...current, [video.id]: duration })
                            }
                          }}
                          onPlay={(event) => {
                            if (document.visibilityState === 'hidden') {
                              event.currentTarget.pause()
                              return
                            }
                            suppressShortsPauseRef.current = false
                            setShortsPausedByUser(false)
                            beginPlaybackTracking(event.currentTarget)
                          }}
                          onSeeking={(event) => {
                            resetPlaybackAfterSeek(video.id, event.currentTarget)
                          }}
                          onTimeUpdate={(event) => {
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
                            trackPlayback(video.id, event.currentTarget)
                            if (suppressShortsPauseRef.current) {
                              suppressShortsPauseRef.current = false
                            } else if (!document.hidden && !pausedByOverlay && event.currentTarget.paused &&
                                !event.currentTarget.error && event.currentTarget.readyState > 0 && !event.currentTarget.ended) {
                              setShortsPausedByUser(true)
                            }
                            clearPlaybackTracking(video.id)
                            if (document.visibilityState === 'visible') {
                              void saveVideoProgress(video.id, event.currentTarget.currentTime, event.currentTarget.duration, true)
                            }
                          }}
                          onEnded={(event) => {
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

            {unavailable ? <div className="player-problem" role="alert">
              Видео временно недоступно
              <button className="soft" type="button" onClick={() => retryMedia(videoRef.current)}>Повторить</button>
            </div> : shortsPausedByUser && <PlayLens key={selectedVideo.id} shorts resume={toggleShortPlayback}/>}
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
              <AppleButton type="button" onClick={watchLater} disabled={savingLater} title="Посмотреть позже" aria-label="Посмотреть позже"><Clock3/><span>Позже</span></AppleButton>
              <AppleButton type="button" onClick={collect} aria-label="В коллекцию"><ListVideo/><span>Подборки</span></AppleButton>
              <AppleButton type="button" onClick={openReport} disabled={!selectedVideo} title="Пожаловаться">
                <Flag/><span>Жалоба</span>
              </AppleButton>
              <AppleButton type="button" onClick={() => void notInterestedSelected()} disabled={!selectedVideo} title="Не интересно">
                <ThumbsDown/><span>Скрыть</span>
              </AppleButton>
            </div>

            <div className="shorts-bottom">
              {feedMode==='recommended' && selectedVideo.recommendationReason &&
                <div className="recommendation-reason">{selectedVideo.recommendationReason}</div>}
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
