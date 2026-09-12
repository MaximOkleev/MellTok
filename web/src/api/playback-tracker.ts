export type PlaybackSample = {
  mediaTimeSec: number
  observedAtMs: number
}

export type PlaybackAdvance = {
  sample: PlaybackSample
  watchedDeltaSec: number
}

export function minimumWatchSeconds(durationSec: number | null): number {
  if (durationSec == null || !Number.isFinite(durationSec) || durationSec <= 0) return 5
  if (durationSec <= 15) return Math.min(3, durationSec)
  if (durationSec <= 60) return 5
  return 8
}

export function playbackSample(mediaTimeSec: number, observedAtMs = performance.now()): PlaybackSample {
  return { mediaTimeSec, observedAtMs }
}

export function advancePlayback(
  previous: PlaybackSample | undefined,
  mediaTimeSec: number,
  observedAtMs: number,
  playbackRate: number
): PlaybackAdvance {
  const sample = playbackSample(mediaTimeSec, observedAtMs)
  if (!previous || !Number.isFinite(mediaTimeSec) || !Number.isFinite(observedAtMs)) {
    return { sample, watchedDeltaSec: 0 }
  }

  const mediaDelta = mediaTimeSec - previous.mediaTimeSec
  const elapsedSec = Math.max(0, (observedAtMs - previous.observedAtMs) / 1000)
  const safeRate = Number.isFinite(playbackRate) ? Math.min(4, Math.max(0.25, playbackRate)) : 1
  // Browser timeupdate is not periodic. Tolerance avoids losing normal playback while
  // jumps caused by seeking are rejected (onSeeking also resets the sample).
  const maximumNaturalDelta = elapsedSec * safeRate + 0.75
  const watchedDeltaSec = mediaDelta > 0 && mediaDelta <= maximumNaturalDelta ? mediaDelta : 0
  return { sample, watchedDeltaSec }
}
