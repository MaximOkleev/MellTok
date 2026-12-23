import { useEffect, useEffectEvent, type RefObject } from 'react'
import type { Setter } from '../app/types'
import type { Feed } from '../feed/useFeed'
import type { VideoActions } from '../feed/useVideoActions'
import type { Playback } from './usePlayback'

type Options = {
  videoRef: RefObject<HTMLVideoElement | null>
  disabled: boolean
  shortsMode: boolean
  shortsFullscreen: boolean
  setShortsFullscreen: Setter<boolean>
  setShortsPausedByUser: Setter<boolean>
  setCinema: Setter<boolean>
  moveShort: Feed['moveShort']
  playback: Playback
  actions: VideoActions
}

export function usePlayerKeys({
  videoRef, disabled, shortsMode, shortsFullscreen, setShortsFullscreen,
  setShortsPausedByUser, setCinema, moveShort, playback, actions
}: Options) {
  const { seekVideo, changeVolume, toggleMute, openFullscreen } = playback
  const { showReportDialog, setShowReportDialog, likeSelected } = actions

  const handleKey = useEffectEvent((event: KeyboardEvent) => {
    if (disabled || event.ctrlKey || event.altKey || event.metaKey) return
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
            if (shortsMode && videoRef.current === player) setShortsPausedByUser(true)
          })
        } else {
          if (shortsMode && videoRef.current === player) setShortsPausedByUser(true)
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
  })

  useEffect(() => {
    window.addEventListener('keydown', handleKey)
    return () => window.removeEventListener('keydown', handleKey)
  }, [])
}
