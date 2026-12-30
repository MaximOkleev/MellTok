import type { VideoDto } from '../api/video-api'

// Playback responses must never overwrite reaction, catalog or favorite fields.
export function mergeProgress(current: VideoDto, incoming: VideoDto): VideoDto {
  const currentGeneration = current.historyGeneration ?? 0
  const nextGeneration = incoming.historyGeneration ?? 0
  if (nextGeneration < currentGeneration) return current
  const same = nextGeneration === currentGeneration
  const newer = !same || (incoming.progressEventAtMs ?? 0) >= (current.progressEventAtMs ?? 0)
  return {
    ...current,
    historyGeneration: nextGeneration,
    progressEventAtMs: newer ? incoming.progressEventAtMs : current.progressEventAtMs,
    progressSec: newer ? incoming.progressSec : current.progressSec,
    progressPercent: same ? Math.max(current.progressPercent ?? 0, incoming.progressPercent ?? 0) : incoming.progressPercent,
    maxProgressSec: same ? Math.max(current.maxProgressSec ?? 0, incoming.maxProgressSec ?? 0) : incoming.maxProgressSec,
    watchedSec: same ? Math.max(current.watchedSec ?? 0, incoming.watchedSec ?? 0) : incoming.watchedSec,
    completed: same ? current.completed || incoming.completed : incoming.completed,
    viewedByMe: same ? current.viewedByMe || incoming.viewedByMe : incoming.viewedByMe,
    views: Math.max(current.views, incoming.views),
    durationSec: incoming.durationSec ?? current.durationSec
  }
}
