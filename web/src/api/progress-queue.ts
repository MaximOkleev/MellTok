export type ProgressQueueItem = {
  videoId: number
  positionSec: number
  durationSec: number | null
  updatedAt: number
  revision: string
}

type QueueStorage = Pick<Storage, 'getItem' | 'setItem'>

// This only chooses a local namespace. The backend still authenticates the JWT.
export function progressQueueKey(token?: string): string | null {
  try {
    if (!token) return null
    const body = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const { userId } = JSON.parse(atob(body))
    return Number.isSafeInteger(userId) && userId > 0 ? `tgfeed_progress_queue:v2:${userId}` : null
  } catch {
    return null
  }
}

export function readProgressQueue(storage: QueueStorage, token?: string): ProgressQueueItem[] {
  const key = progressQueueKey(token)
  if (!key) return []
  try {
    const items: unknown = JSON.parse(storage.getItem(key) || '[]')
    if (!Array.isArray(items)) return []
    return items.filter((item): item is ProgressQueueItem =>
      item != null && Number.isSafeInteger(item.videoId) && item.videoId > 0 &&
      Number.isSafeInteger(item.positionSec) && item.positionSec >= 0 &&
      (item.durationSec === null || (Number.isSafeInteger(item.durationSec) && item.durationSec > 0)) &&
      Number.isFinite(item.updatedAt) && typeof item.revision === 'string'
    ).slice(-200)
  } catch {
    return []
  }
}

export function enqueueProgress(storage: QueueStorage, token: string, item: ProgressQueueItem): void {
  const key = progressQueueKey(token)
  if (!key) return
  const queue = readProgressQueue(storage, token)
  if (queue.some((row) => row.videoId === item.videoId && row.updatedAt > item.updatedAt)) return
  storage.setItem(key, JSON.stringify([...queue.filter((row) => row.videoId !== item.videoId), item].slice(-200)))
}

export function acknowledgeProgress(storage: QueueStorage, token: string, item: ProgressQueueItem): void {
  const key = progressQueueKey(token)
  if (!key) return
  // Re-read: a newer position or a different video may have been queued in flight.
  const queue = readProgressQueue(storage, token)
  storage.setItem(key, JSON.stringify(queue.filter((row) =>
    row.videoId !== item.videoId || row.revision !== item.revision
  )))
}
