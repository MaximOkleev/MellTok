export async function nextShortsBatch<T extends { id: number }>(
  page: number,
  knownIds: Set<number>,
  fetchPage: (page: number) => Promise<{ items: T[]; page: number; hasMore: boolean }>,
  signal: AbortSignal
): Promise<{ items: T[]; nextPage: number; hasMore: boolean }> {
  while (true) {
    signal.throwIfAborted()
    const data = await fetchPage(page)
    signal.throwIfAborted()
    const items = data.items.filter((item) => !knownIds.has(item.id))
    page = data.page + 1
    if (items.length || !data.hasMore) return { items, nextPage: page, hasMore: data.hasMore }
  }
}
