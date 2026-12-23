export type PreloadMode = 'none' | 'metadata' | 'auto'

export type Connection = {
  saveData?: boolean
  effectiveType?: string
  downlink?: number
}

export function preloadMode(connection?: Connection, duration?: number | null): PreloadMode {
  if (connection?.saveData || /^(slow-)?2g$/i.test(connection?.effectiveType ?? '')) return 'none'
  if (connection?.effectiveType === '3g' || (connection?.downlink ?? Infinity) < 2 ||
      !duration || duration > 90) return 'metadata'
  return 'auto'
}

// Only the range that contains the playhead can protect playback from a stall.
export function hasHeadroom(player: Pick<HTMLVideoElement, 'buffered' | 'currentTime' | 'duration' | 'playbackRate'>): boolean {
  const { buffered, currentTime, duration, playbackRate } = player
  for (let i = 0; i < buffered.length; i++) {
    if (buffered.start(i) > currentTime || buffered.end(i) <= currentTime) continue
    return buffered.end(i) - currentTime >= 3 * playbackRate || buffered.end(i) >= duration - 0.1
  }
  return false
}

export function releaseVideo(node: HTMLVideoElement): void {
  node.pause()
  node.removeAttribute('src')
  // Reset the media resource selection algorithm, including pending range requests.
  node.load()
}

// Only transient playback bookkeeping is evicted. Pending writes live in the progress queue.
export function rememberRecent<T>(map: Map<number, T>, id: number, value: T): void {
  map.delete(id)
  map.set(id, value)
  if (map.size > 128) map.delete(map.keys().next().value!)
}
