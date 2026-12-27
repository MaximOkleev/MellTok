import { useEffect, useLayoutEffect, useRef, useState, type RefObject, type VideoHTMLAttributes } from 'react'
import type { VideoDto } from '../api/video-api'
import type { PlayerSettings } from '../api/player-settings'
import { mediaUrl } from '../site/video'
import { hasHeadroom, preloadMode, releaseVideo, type Connection, type PreloadMode } from './preload'
import { attachRecovery } from './recovery'

type PlayerRef = RefObject<HTMLVideoElement | null>

export function useVideoWindow(videos: VideoDto[], index: number, player: PlayerRef) {
  const active = videos[index]
  const next = videos[index + 1]
  const [warm, setWarm] = useState<{ owner: number; id: number; mode: PreloadMode } | null>(null)

  useEffect(() => {
    const node = player.current
    if (!active || !next || !node) return
    const connection = (navigator as Navigator & { connection?: Connection & EventTarget }).connection
    let timer: number | undefined
    let started = false
    const stop = () => {
      window.clearTimeout(timer)
      timer = undefined
      started = false
      setWarm(null)
    }
    const ready = () => player.current === node && !document.hidden && navigator.onLine &&
      !node.error && !node.seeking && node.readyState >= 3 && hasHeadroom(node)
    const check = () => {
      if (started || timer !== undefined || node.paused || !ready()) return
      const mode = preloadMode(connection, next.durationSec)
      if (mode === 'none') return
      // Avoid speculative requests during rapid swipes.
      timer = window.setTimeout(() => {
        timer = undefined
        if (node.paused || !ready()) return
        started = true
        setWarm({ owner: active.id, id: next.id, mode })
      }, 300)
    }
    const refresh = () => { stop(); check() }
    const monitor = () => {
      // Seeking within a buffered range must not evict an already warm neighbour.
      if (started && !hasHeadroom(node) && !node.ended) stop()
      else check()
    }
    const events = ['playing', 'canplay', 'progress', 'timeupdate', 'ratechange', 'seeked', 'waiting']
    const interruptions = ['error', 'emptied']
    events.forEach(name => node.addEventListener(name, monitor))
    interruptions.forEach(name => node.addEventListener(name, stop))
    document.addEventListener('visibilitychange', refresh)
    window.addEventListener('offline', stop)
    window.addEventListener('online', check)
    connection?.addEventListener('change', refresh)
    refresh()
    return () => {
      window.clearTimeout(timer)
      events.forEach(name => node.removeEventListener(name, monitor))
      interruptions.forEach(name => node.removeEventListener(name, stop))
      document.removeEventListener('visibilitychange', refresh)
      window.removeEventListener('offline', stop)
      window.removeEventListener('online', check)
      connection?.removeEventListener('change', refresh)
    }
  }, [active?.id, next?.id, next?.durationSec, player])

  if (!active) return []
  const slots = [{ video: active, active: true, preload: 'auto' as PreloadMode }]
  if (next && warm?.owner === active.id && warm.id === next.id) {
    slots.push({ video: next, active: false, preload: warm.mode })
  }
  return slots
}

type SlotProps = VideoHTMLAttributes<HTMLVideoElement> & {
  video: VideoDto
  active: boolean
  player: PlayerRef
  settings: PlayerSettings
  blocked: boolean
  onUnavailable: (failed: boolean) => void
  onReady: (node: HTMLVideoElement, recovered: boolean) => void
}

// A slot stays keyed by video ID during promotion. Never reassign its src or
// call load() on a normal handoff: the browser can play the existing buffer.
export function VideoSlot({ video, active, player, settings, preload, blocked, onUnavailable, onReady, ...props }: SlotProps) {
  const ref = useRef<HTMLVideoElement>(null)
  const recovery = useRef<ReturnType<typeof attachRecovery> | null>(null)
  const blockedRef = useRef(blocked)
  useLayoutEffect(() => { blockedRef.current = blocked }, [blocked])
  useLayoutEffect(() => {
    const node = ref.current!
    return () => releaseVideo(node)
  }, [])
  useLayoutEffect(() => {
    const node = ref.current!
    if (!active) return
    player.current = node
    // Unmuting a preloaded slot queues volumechange. Restore the user's level
    // before that event can persist the new element's default volume of 100%.
    node.volume = settings.volume
    node.muted = settings.muted
    node.playbackRate = settings.rate
    recovery.current = attachRecovery(node, () => blockedRef.current, onUnavailable)
    onUnavailable(false)
    if (node.error) node.load()
    else if (node.readyState >= 1) onReady(node, false)
    return () => {
      recovery.current?.dispose()
      recovery.current = null
      if (player.current === node) player.current = null
    }
  }, [active, player])

  return <video {...(active ? props : { hidden: true, tabIndex: -1 })} muted={!active || settings.muted}
    ref={ref} playsInline preload={preload} src={mediaUrl(video.url)}
    onLoadedMetadata={active ? event => onReady(event.currentTarget, recovery.current?.restore() ?? false) : undefined}/>
}
