import React, { useState, type RefObject } from 'react'
import { Player } from './Player'
import { minimumWatchSeconds } from '../api/playback-tracker'
import { type Setter } from '../app/types'
import { caption, mediaUrl } from '../site/video'
import { type Playback } from './usePlayback'
import { type Feed } from '../feed/useFeed'

type Props = {
  cinema: boolean
  setCinema: Setter<boolean>
  autoNext: boolean
  videoRef: RefObject<HTMLVideoElement | null>
  restoreTime: (player: HTMLVideoElement, id: number) => boolean
  goForward: () => void
  playback: Playback
  feed: Feed
}

export function WatchVideo({ cinema, setCinema, autoNext, videoRef, restoreTime, goForward, playback, feed }: Props) {
  const {
    setVideos, setLocalDurations, selectedVideoRef, selectedVideo, moveSelection, hasNext
  } = feed
  const {
    playerSettingsRef, playbackRate, progressSaveAtRef, saveVideoProgress, clearPlaybackTracking,
    beginPlaybackTracking, trackPlayback, resetPlaybackAfterSeek, handleVideoDoubleClick,
    toggleMute, changePlaybackRate, rememberVolume, openFullscreen, togglePictureInPicture
  } = playback
  const [videoError, setVideoError] = useState('')
  if (!selectedVideo) return null

  return (
    <Player player={videoRef}
      poster={selectedVideo.previewUrl ? mediaUrl(selectedVideo.previewUrl) : undefined}
      sheet={selectedVideo.thumbnailSheetUrl ? mediaUrl(selectedVideo.thumbnailSheetUrl) : undefined}
      columns={selectedVideo.thumbnailSheetColumns} seconds={selectedVideo.durationSec}
      cinema={cinema} onCinema={()=>setCinema(!cinema)} error={videoError} speed={playbackRate}
      onMute={toggleMute} onSpeed={changePlaybackRate} hasNext={hasNext} next={goForward}
      onPiP={()=>void togglePictureInPicture()} onFullscreen={openFullscreen}>
          <video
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
  )
}
