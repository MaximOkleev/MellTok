export async function nextFeedBatch<T extends { id: number }, P extends string | number = number>(
  page: P,
  knownIds: Set<number>,
  fetchPage: (page: P) => Promise<{ items: T[]; page: P; hasMore: boolean; nextPage?: P }>,
  signal: AbortSignal
): Promise<{ items: T[]; nextPage: P; hasMore: boolean }> {
  const visited = new Set<P>()
  while (true) {
    signal.throwIfAborted()
    visited.add(page)
    const data = await fetchPage(page)
    signal.throwIfAborted()
    const seen = new Set<number>()
    const items = data.items.filter(({ id }) => {
      if (knownIds.has(id) || seen.has(id)) return false
      seen.add(id)
      return true
    })
    // Numeric pages advance by one. Opaque library cursors must come from the server.
    const next = data.nextPage ?? (typeof data.page === 'number' ? (data.page + 1) as P : data.page)
    if (data.hasMore && visited.has(next)) throw new Error('Сервер не продвинул очередь видео')
    page = next
    if (items.length || !data.hasMore) return { items, nextPage: page, hasMore: data.hasMore }
  }
}
