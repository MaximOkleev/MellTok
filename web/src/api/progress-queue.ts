export type ProgressQueueItem = {
  videoId: number
  positionSec: number
  durationSec: number | null
  watchedSec?: number
  updatedAt: number
  historyGeneration?: number
  impressionId?: string
  impressionSurface?: string
  impressionSession?: string
  revision: string
}

type QueueStorage = Pick<Storage, 'getItem' | 'setItem'>

// fetch resolves even when a keepalive request receives a server error.
export function shouldRemoveProgress(status: number): boolean {
  return (status >= 200 && status < 300) || [400, 403, 404, 409].includes(status)
}

export function progressQueueKey(sessionKey?: string): string | null {
  const id = sessionKey?.match(/^(\d+):\d+$/)?.[1]
  return id && Number.isSafeInteger(Number(id)) && Number(id) > 0 ? `melltok_progress_queue:v2:${id}` : null
}

export function readProgressQueue(storage: QueueStorage, sessionKey?: string): ProgressQueueItem[] {
  const key = progressQueueKey(sessionKey)
  if (!key) return []
  try {
    const items: unknown = JSON.parse(storage.getItem(key) || '[]')
    if (!Array.isArray(items)) return []
    return items.filter((item): item is ProgressQueueItem =>
      item != null && Number.isSafeInteger(item.videoId) && item.videoId > 0 &&
      Number.isSafeInteger(item.positionSec) && item.positionSec >= 0 &&
      (item.durationSec === null || (Number.isSafeInteger(item.durationSec) && item.durationSec > 0)) &&
      (item.watchedSec === undefined || (Number.isFinite(item.watchedSec) && item.watchedSec >= 0)) &&
      (item.historyGeneration === undefined || (Number.isSafeInteger(item.historyGeneration) && item.historyGeneration >= 0)) &&
      Number.isFinite(item.updatedAt) && typeof item.revision === 'string'
    ).slice(-200)
  } catch {
    return []
  }
}

export function enqueueProgress(storage: QueueStorage, sessionKey: string, item: ProgressQueueItem): boolean {
  const key = progressQueueKey(sessionKey)
  if (!key) return false
  const queue = readProgressQueue(storage, sessionKey)
  if (queue.some((row) => row.videoId === item.videoId && row.updatedAt > item.updatedAt)) return true
  return writeQueue(storage, key, [...queue.filter((row) => row.videoId !== item.videoId), item].slice(-200))
}

export function acknowledgeProgress(storage: QueueStorage, sessionKey: string, item: ProgressQueueItem): boolean {
  const key = progressQueueKey(sessionKey)
  if (!key) return false
  // Re-read: a newer position or a different video may have been queued in flight.
  const queue = readProgressQueue(storage, sessionKey)
  return writeQueue(storage, key, queue.filter((row) =>
    row.videoId !== item.videoId || row.revision !== item.revision
  ))
}

function writeQueue(storage: QueueStorage, key: string, items: ProgressQueueItem[]): boolean {
  try {
    storage.setItem(key, JSON.stringify(items))
    return true
  } catch {
    // Online saves must still be attempted when local persistence fails.
    return false
  }
}
