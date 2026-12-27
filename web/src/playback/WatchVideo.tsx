import { rememberRecent } from './preload'
import React, { useState, type RefObject } from 'react'
import { useVideoWindow, VideoSlot } from './VideoSlot'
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
  pausedByOverlay: boolean
  videoRef: RefObject<HTMLVideoElement | null>
  restoreTime: (player: HTMLVideoElement, id: number) => boolean
  goForward: () => void
  playback: Playback
  feed: Feed
}

export function WatchVideo({ cinema, setCinema, autoNext, pausedByOverlay, videoRef, restoreTime, goForward, playback, feed }: Props) {
  const {
    setVideos, setLocalDurations, selectedVideoRef, selectedVideo, moveSelection, hasNext
  } = feed
  const {
    playerSettingsRef, playbackRate, progressSaveAtRef, saveVideoProgress, clearPlaybackTracking,
    beginPlaybackTracking, trackPlayback, resetPlaybackAfterSeek, handleVideoDoubleClick,
    toggleMute, changePlaybackRate, rememberVolume, openFullscreen, togglePictureInPicture
  } = playback
  const [failedId, setFailedId] = useState<number | null>(null)
  const slots = useVideoWindow(feed.videos, feed.selectedIndex, videoRef)
  if (!selectedVideo) return null

  return (
    <Player player={videoRef} videoId={selectedVideo.id}
      poster={selectedVideo.previewUrl ? mediaUrl(selectedVideo.previewUrl) : undefined}
      sheet={selectedVideo.thumbnailSheetUrl ? mediaUrl(selectedVideo.thumbnailSheetUrl) : undefined}
      columns={selectedVideo.thumbnailSheetColumns} seconds={selectedVideo.durationSec}
      cinema={cinema} onCinema={()=>setCinema(!cinema)} error={failedId === selectedVideo.id ? 'Видео временно недоступно' : ''} speed={playbackRate}
      onMute={toggleMute} onSpeed={changePlaybackRate} hasNext={hasNext} next={goForward}
      onPiP={()=>void togglePictureInPicture()} onFullscreen={openFullscreen}>
      {slots.map(slot => (
          <VideoSlot key={slot.video.id} {...slot} player={videoRef}
              muted={playerSettingsRef.current.muted}
              className="preview-video"
              poster={selectedVideo.previewUrl ? mediaUrl(selectedVideo.previewUrl) : undefined}
              aria-label={caption(selectedVideo)}
              onDoubleClick={handleVideoDoubleClick}
              onVolumeChange={(event) => rememberVolume(event.currentTarget)}
              blocked={pausedByOverlay}
              onUnavailable={failed => setFailedId(failed ? slot.video.id : null)}
              onCanPlay={event => restoreTime(event.currentTarget, selectedVideo.id)}
              onReady={(node, recovered) => {
                setFailedId(null)
                const duration = Number.isFinite(node.duration) ? Math.round(node.duration) : selectedVideo.durationSec || 0
                node.playbackRate = playbackRate
                node.volume = playerSettingsRef.current.volume
                node.muted = playerSettingsRef.current.muted
                if (duration <= 0) return
                if (selectedVideo.durationSec !== duration) {
                  setLocalDurations(current => current[selectedVideo.id] === duration
                    ? current : { ...current, [selectedVideo.id]: duration })
                  if (!selectedVideo.durationSec) {
                    setVideos(current => current.map(video => video.id === selectedVideo.id
                      ? { ...video, durationSec: duration } : video))
                  }
                }
                const resumeAt = selectedVideo.progressSec ?? 0
                if (!recovered && !restoreTime(node, selectedVideo.id) && resumeAt >= 5 && resumeAt < duration * 0.9 && duration - resumeAt > 5) {
                  node.currentTime = Math.min(resumeAt, duration - 1)
                }
                rememberRecent(progressSaveAtRef.current, selectedVideo.id, Date.now())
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
                    if (progressPercent !== selectedVideo.progressPercent && Math.floor(position) !== selectedVideo.progressSec) {
                      setVideos(current => current.map(video => video.id === selectedVideo.id
                        ? { ...video, progressSec: Math.floor(position), progressPercent } : video))
                    }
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
                if (autoNext && selectedVideoRef.current?.id === selectedVideo.id &&
                    videoRef.current === event.currentTarget && event.currentTarget.ended) {
                  moveSelection(1)
                }
              }}
          />
      ))}
    </Player>
  )
}
