export async function nextFeedBatch<T extends { id: number }>(
  page: number,
  knownIds: Set<number>,
  fetchPage: (page: number) => Promise<{ items: T[]; page: number; hasMore: boolean; nextPage?: number }>,
  signal: AbortSignal
): Promise<{ items: T[]; nextPage: number; hasMore: boolean }> {
  while (true) {
    signal.throwIfAborted()
    const data = await fetchPage(page)
    signal.throwIfAborted()
    const seen = new Set<number>()
    const items = data.items.filter(({ id }) => {
      if (knownIds.has(id) || seen.has(id)) return false
      seen.add(id)
      return true
    })
    const next = data.nextPage ?? data.page + 1
    if (data.hasMore && next === page) throw new Error('Сервер не продвинул очередь видео')
    page = next
    if (items.length || !data.hasMore) return { items, nextPage: page, hasMore: data.hasMore }
  }
}
