import { useEffect, type RefObject } from 'react'
import type { AuthResponse } from '../api/auth-api'
import { recordImpression } from '../api/video-api'
import { events, beginExposure } from '../api/events'
import { newEventId } from '../api/event-queue'
import type { Feed } from './useFeed'

type Options = {
  videoRef: RefObject<HTMLVideoElement | null>
  feed: Feed
  auth: AuthResponse | null
  shortsMode: boolean
  disabled: boolean
}

export function useImpression({ videoRef, feed, auth, shortsMode, disabled }: Options) {
  const { selectedVideo, feedMode, impressionRef } = feed
  const id = selectedVideo?.id
  const sessionId = feedMode === 'recommended' ? selectedVideo?.recommendationSession : undefined

  useEffect(() => {
    const player = videoRef.current
    if (!player || !id || disabled) return
    const impressionKey = JSON.stringify([auth?.sessionKey, feedMode, id, sessionId])
    if (impressionRef.current === impressionKey) return
    impressionRef.current = null
    const session = auth?.sessionKey
    const exposure = beginExposure({ session: session ?? '', videoId: id, impressionId: newEventId() })
    let visible = false
    let timer: number | undefined
    let sent = false
    const schedule = () => {
      window.clearTimeout(timer)
      if (!visible || sent || document.hidden || player.readyState < 2) return
      timer = window.setTimeout(() => {
        if (document.hidden || videoRef.current !== player || player.error) return
        sent = true
        impressionRef.current = impressionKey
        if (session) {
          exposure.impressionSurface = feedMode
          exposure.impressionSession = sessionId
          void events.enqueue(session, { videoId: id, surface: feedMode, sessionId, eventId: exposure.impressionId })
        } else void recordImpression(id, feedMode).catch(() => undefined)
      }, 1000)
    }
    const observer = new IntersectionObserver(([entry]) => {
      visible = entry.intersectionRatio >= 0.5
      schedule()
    }, { threshold: 0.5 })
    observer.observe(player)
    player.addEventListener('loadeddata', schedule)
    document.addEventListener('visibilitychange', schedule)
    return () => {
      window.clearTimeout(timer)
      observer.disconnect()
      player.removeEventListener('loadeddata', schedule)
      document.removeEventListener('visibilitychange', schedule)
    }
  }, [id, feedMode, auth?.sessionKey, sessionId, shortsMode, disabled, videoRef, impressionRef])
}
