type Event = { videoId: number, eventId: string } & (
  { collectionId: number } | { surface: string, sessionId?: string }
)

export function createQueue(send: (session: string, item: Event) => Promise<void>) {
  const memory = new Map<string, Event[]>()
  let tail = Promise.resolve()
  const key = (session: string) => 'melltok_events:' + session.split(':')[0]
  function read(session: string): Event[] {
    const fallback = memory.get(key(session))
    if (fallback) return fallback
    try {
      const rows = JSON.parse(localStorage.getItem(key(session)) || '[]')
      return rows.filter((row: Event) => Number.isSafeInteger(row?.videoId) && typeof row.eventId === 'string'
        && ('collectionId' in row ? Number.isSafeInteger(row.collectionId) : typeof row.surface === 'string'))
    } catch { return [] }
  }
  function write(session: string, rows: Event[]) {
    try {
      localStorage.setItem(key(session), JSON.stringify(rows))
      memory.delete(key(session))
    } catch { memory.set(key(session), rows) }
  }
  function flush(session: string) {
    tail = tail.then(async () => {
      for (const item of read(session)) {
        if (!navigator.onLine) break
        if (!read(session).some(row => row.eventId === item.eventId)) continue
        try {
          await send(session, item)
        } catch (error) {
          if (![400, 403, 404, 409].includes((error as {status?: number})?.status ?? 0)) break
        }
        write(session, read(session).filter(row => row.eventId !== item.eventId))
      }
    })
    return tail
  }
  function enqueue(session: string, item: Event) {
    const rows = read(session).filter(row => row.eventId !== item.eventId &&
      !('collectionId' in item && 'collectionId' in row && row.collectionId === item.collectionId))
    write(session, [...rows, item].slice(-200))
    return flush(session)
  }
  return { enqueue, flush }
}

// getRandomValues is also available on local HTTP networks without randomUUID.
export function newEventId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  return Array.from(bytes, (b,i) => ([4,6,8,10].includes(i) ? '-' : '') + b.toString(16).padStart(2,'0')).join('')
}
