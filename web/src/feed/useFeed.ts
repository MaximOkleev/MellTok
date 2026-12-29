import { useEffect, useMemo, useReducer, useRef, useState, type RefObject } from 'react'
import { updateFeedLoad } from './loadState'
import { emptyFilters, searchPath, titles, type Filters, type FeedMode } from '../site/navigation'
import { getUserErrorMessage } from '../api/errors'
import { getRecommendationPage } from '../api/recommendation-api'
import { collectionPage } from '../api/personal'
import { searchVideos, type SearchCoverage } from '../api/search-api'
import { nextFeedBatch } from '../api/shorts-pagination'
import { stableSearchPage, searchMetadataOnly } from './searchCoverage'
import {
  getLibraryPage, type LibrarySection, type VideoDto as Video, getLatestVideos,
  getPopularVideos, getVideoFeed
} from '../api/video-api'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter, type FeedCursor, type VideoCollectionSource } from '../app/types'

type PageOptions = { sessionKey?: string; signal: AbortSignal }

function librarySource(section: LibrarySection): VideoCollectionSource {
  return async options => {
    const { items, nextCursor } = await getLibraryPage(section, options)
    return { items, cursor: nextCursor ? { kind: 'library', section, page: nextCursor } : null }
  }
}

async function loadNextBatch(cursor: FeedCursor, knownIds: Set<number>, options: PageOptions) {
  if (cursor.kind === 'library') {
    const batch = await nextFeedBatch<Video, string>(cursor.page, knownIds, async page => {
      const { items, nextCursor } = await getLibraryPage(cursor.section, options, page)
      return { items, page, nextPage: nextCursor ?? undefined, hasMore: !!nextCursor }
    }, options.signal)
    return { items: batch.items, cursor: batch.hasMore ? { ...cursor, page: batch.nextPage } : null }
  }
  const batch = await nextFeedBatch<Video>(cursor.page, knownIds, async page => {
    if (cursor.kind === 'collection') {
      const {items,nextCursor}=await collectionPage(cursor.id,options,page)
      return {items,page,nextPage:nextCursor??undefined,hasMore:!!nextCursor}
    }
    if (cursor.kind === 'recommended') return getRecommendationPage(options, cursor.sessionId, page)
    if (cursor.kind === 'search') {
      const data = await searchVideos({ ...cursor.filters, page, metadataOnly: searchMetadataOnly(cursor.coverage) }, options)
      return stableSearchPage(cursor.coverage, data)
    }
    const items = await getLatestVideos(20, options, page || undefined)
    return { items, page, nextPage: items[items.length - 1]?.id, hasMore: items.length === 20 }
  }, options.signal)
  return { items: batch.items, cursor: batch.hasMore ? { ...cursor, page: batch.nextPage } : null }
}

type Options = {
  auth: Auth | null
  sessionKeyRef: RefObject<string | undefined>
  busy: boolean
  setBusy: Setter<boolean>
  setMessage: Setter<string>
  setError: Setter<string>
  shortsMode: boolean
  shortsModeRef: RefObject<boolean>
  setShortsFullscreen: Setter<boolean>
  setShortsPausedByUser: Setter<boolean>
  videoRef: RefObject<HTMLVideoElement | null>
  navigate: (path: string, replace?: boolean) => void
  beforeLoad: () => void
  onReset: () => void
  onCollectionLoaded: () => void
  onLatest: () => void
}

export function useFeed({
  auth, sessionKeyRef, busy, setBusy, setMessage, setError, shortsMode, shortsModeRef,
  setShortsFullscreen, setShortsPausedByUser, videoRef, navigate, beforeLoad, onReset,
  onCollectionLoaded, onLatest
}: Options) {
  const [videos, setVideos] = useState<Video[]>([])
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [feedMode, setFeedMode] = useState<FeedMode>('feed')

  const [localDurations, setLocalDurations] = useState<Record<number, number>>({})
  const [filters, applyFilters] = useState<Filters>(emptyFilters)
  const searchTimerRef = useRef<number | undefined>(undefined)

  const [missing,setMissing] = useState(false)
  const [{loading: loadingFeed, error: feedError}, dispatchLoad] = useReducer(updateFeedLoad, {loading: true, error: ''})

  const [loadingMore, setLoadingMore] = useState(false)
  const [cursor, setCursor] = useState<FeedCursor | null>(null)
  const [loadMoreError, setLoadMoreError] = useState('')
  const [searchCoverage, setSearchCoverage] = useState<SearchCoverage | null>(null)
  const moreRequestRef = useRef<AbortController | null>(null)
  const advanceFromRef = useRef<number | null>(null)
  const playNextRef = useRef<number | null>(null)
  const queueRef = useRef(videos)
  const listRef = useRef<HTMLDivElement | null>(null)
  const impressionRef = useRef<string | null>(null)
  queueRef.current = videos

  const selectedVideoRef = useRef<Video | null>(null)

  const feedModeRef = useRef<FeedMode>(feedMode)

  const feedAbortRef = useRef<AbortController | null>(null)
  const collectionVersion = useRef(0)

  const selectedVideo = useMemo(
      () => videos.find((video) => video.id === selectedId) ?? videos[0] ?? null,
      [videos, selectedId]
  )

  const selectedIndex = useMemo(
      () => selectedVideo ? videos.findIndex((video) => video.id === selectedVideo.id) : -1,
      [videos, selectedVideo?.id]
  )

  selectedVideoRef.current = selectedVideo

  feedModeRef.current = feedMode

  useEffect(() => () => {
    feedAbortRef.current?.abort()
    moreRequestRef.current?.abort()
  }, [])

  useEffect(() => {
    if (!busy && !loadingMore && cursor && !loadMoreError &&
        (videos.length === 0 || selectedIndex >= videos.length - 3)) {
      void loadMore()
    }
  }, [selectedIndex, videos.length, busy, loadingMore, cursor, loadMoreError])

  useEffect(() => {
    if (!selectedVideo) setShortsFullscreen(false)
    if (shortsMode || !selectedVideo || playNextRef.current !== selectedVideo.id) return
    playNextRef.current = null
    if (document.visibilityState === 'visible') void videoRef.current?.play().catch(() => undefined)
  }, [shortsMode, selectedVideo?.id])

  function resetPagination(): void {
    dispatchLoad({type: 'reset'})
    onReset()
    collectionVersion.current++
    window.clearTimeout(searchTimerRef.current)
    moreRequestRef.current?.abort()
    moreRequestRef.current = null
    advanceFromRef.current = null
    playNextRef.current = null
    setLoadingMore(false)
    setCursor(null)
    setLoadMoreError('')
    setSearchCoverage(null)
  }

  async function loadVideoCollection(
      source: VideoCollectionSource,
      nextMode: FeedMode,
      emptyMessage: string,
      sessionOverride?: string | null
  ): Promise<void> {
    beforeLoad()
    resetPagination()
    feedAbortRef.current?.abort()
    const controller = new AbortController()
    feedAbortRef.current = controller
    dispatchLoad({type: 'start'})
    setMissing(false)
    const sessionKey = sessionOverride === null ? undefined : sessionOverride ?? sessionKeyRef.current
    setBusy(true)
    setError('')
    setMessage('')
    try {
      const data = await source({ sessionKey, signal: controller.signal })
      if (controller.signal.aborted || sessionKey !== sessionKeyRef.current) return
      const nextVideos = Array.isArray(data) ? data : data.items
      impressionRef.current = null
      if (listRef.current) listRef.current.scrollTop = 0
      setVideos(nextVideos)
      setSelectedId(nextVideos[0]?.id ?? null)
      onCollectionLoaded()
      setFeedMode(nextMode)
      setCursor(Array.isArray(data) ? null : data.cursor)
      setSearchCoverage(Array.isArray(data) ? null : data.searchCoverage ?? null)
      setShortsPausedByUser(false)
      if (nextMode !== 'search') {
        applyFilters(emptyFilters)
      }
      if (!nextVideos.length) setMessage(emptyMessage)
    } catch (err) {
      if (!controller.signal.aborted && sessionKey === sessionKeyRef.current) {
        const message = getUserErrorMessage(err, 'Не удалось загрузить видео')
        dispatchLoad({type: 'failure', message})
        // A retained player hides the empty-feed panel, so only then use a toast.
        if (selectedVideoRef.current) setError(message)
      }
    } finally {
      if (feedAbortRef.current === controller) {
        dispatchLoad({type: 'finish'})
        feedAbortRef.current = null
        setBusy(false)
      }
    }
  }

  async function loadMore(): Promise<void> {
    if (!cursor || moreRequestRef.current || busy || feedAbortRef.current) return
    const controller = new AbortController()
    moreRequestRef.current = controller
    const sessionKey = sessionKeyRef.current
    const options = { sessionKey, signal: controller.signal }
    setLoadingMore(true)
    setLoadMoreError('')
    try {
      const knownIds = new Set(queueRef.current.map(({ id }) => id))
      const batch = await loadNextBatch(cursor, knownIds, options)
      if (moreRequestRef.current !== controller || sessionKeyRef.current !== sessionKey) return
      setCursor(batch.cursor)
      setVideos((current) => {
        const ids = new Set(current.map(({ id }) => id))
        return [...current, ...batch.items.filter(({ id }) => !ids.has(id))]
      })
      const advanceFrom = advanceFromRef.current
      if (batch.items.length && advanceFrom != null && selectedVideoRef.current?.id === advanceFrom) {
        if (!shortsModeRef.current) playNextRef.current = batch.items[0].id
        setShortsPausedByUser(false)
        setSelectedId(batch.items[0].id)
      }
      advanceFromRef.current = null
    } catch (err) {
      if (!controller.signal.aborted && sessionKeyRef.current === sessionKey) {
        setLoadMoreError(getUserErrorMessage(err, 'Не удалось загрузить следующие видео'))
      }
    } finally {
      if (moreRequestRef.current === controller) {
        moreRequestRef.current = null
        setLoadingMore(false)
      }
    }
  }

  async function loadHome(sessionOverride?: string | null): Promise<void> {
    const sessionKey = sessionOverride === null ? undefined : sessionOverride ?? sessionKeyRef.current
    if (sessionKey) {
      await loadVideoCollection(async (options) => {
        const data = await getRecommendationPage(options)
        return {
          items: data.items,
          cursor: data.hasMore ? { kind: 'recommended', sessionId: data.sessionId, page: data.page + 1 } : null
        }
      }, 'recommended', 'Новых рекомендаций пока нет. Попробуйте «Популярное» или «История».', sessionKey)
    } else {
      await loadVideoCollection(async (options) => {
        const items = await getVideoFeed(20, options)
        return { items, cursor: items.length === 20 ? { kind: 'latest', page: 0 } : null }
      }, 'feed', 'Лента пока пустая.', null)
    }
  }

  async function loadFeed(input: Filters = filters): Promise<void> {
    const filters = { ...input, size: 20 }
    if (!filters.q && !filters.category && !filters.tag && filters.sort === 'relevance') return loadHome()
    await loadVideoCollection(async (options) => {
      const data = await searchVideos({ ...filters, page: 0 }, options)
      return { items: data.items, searchCoverage: data.searchCoverage,
        cursor: data.hasMore ? { kind: 'search', filters, page: 1, coverage: data.searchCoverage } : null }
    }, 'search', 'Ничего не найдено. Измените запрос или сбросьте фильтры.')
  }

  function selectVideo(videoId: number): void {
    if (videoId === selectedVideoRef.current?.id) return

    beforeLoad()
    advanceFromRef.current = null
    setSelectedId(videoId)
  }

  function moveSelection(offset: number): void {
    const currentId = selectedVideoRef.current?.id
    const queue = queueRef.current
    const current = queue.findIndex((video) => video.id === currentId)
    if (current < 0) return
    const next = queue[current + offset]
    if (next) {
      if (!shortsModeRef.current) playNextRef.current = next.id
      setShortsPausedByUser(false)
      selectVideo(next.id)
    } else if (offset > 0 && cursor) {
      advanceFromRef.current = currentId ?? null
      void loadMore()
    }
  }

  function moveShort(offset: number): void {
    if (shortsModeRef.current) moveSelection(offset)
  }

  async function loadFavorites(): Promise<void> {
    if (!auth?.sessionKey) {
      setError('Избранное доступно только после входа.')
      return
    }

    await loadVideoCollection(
        librarySource('favorites'),
        'favorites',
        'В избранном пока ничего нет.'
    )
  }

  async function loadPopular(): Promise<void> {
    await loadVideoCollection(
        (options) => getPopularVideos(20, options),
        'popular',
        'Популярных видео пока нет.'
    )
  }

  async function loadHistory(): Promise<void> {
    if (!auth?.sessionKey) {
      setError('История доступна только после входа.')
      return
    }

    await loadVideoCollection(
        librarySource('history'),
        'history',
        'История пока пуста.'
    )
  }

  async function loadContinueWatching(): Promise<void> {
    if (!auth?.sessionKey) {
      setError('Продолжение просмотра доступно только после входа.')
      return
    }

    await loadVideoCollection(
        librarySource('continue'),
        'continue',
        'Нет незавершённых видео.'
    )
  }

  async function loadLatestVideos(): Promise<void> {
    onLatest()
    await loadVideoCollection(
        async (options) => {
          const items = await getLatestVideos(20, options)
          return { items, cursor: items.length === 20 ? { kind: 'latest', page: items[items.length - 1].id } : null }
        },
        'latest',
        'Новых видео пока нет.'
    )
  }

  function editSearch(filters: Filters) {
    applyFilters(filters)
    window.clearTimeout(searchTimerRef.current)
    searchTimerRef.current = window.setTimeout(()=>navigate(searchPath(filters),location.pathname==='/search'),400)
  }

  const { q: search, category: searchCategory, tag: searchTag } = filters
  const pageTitle=feedMode==='search' ? (search.trim()? 'Поиск по «'+search.trim()+'»':searchCategory || (searchTag?'#'+searchTag:'Результаты поиска')) : titles[feedMode]
  const hasNext=selectedIndex<videos.length-1 || Boolean(cursor)

  return {
    videos, setVideos, selectedId, setSelectedId, feedMode, setFeedMode, localDurations,
    setLocalDurations, filters, applyFilters, editSearch, searchTimerRef, missing, setMissing,
    loadingFeed, feedError, loadingMore, cursor, setCursor, loadMoreError, playNextRef, searchCoverage, setSearchCoverage,
    queueRef, listRef, impressionRef, selectedVideoRef, feedModeRef, feedAbortRef,
    collectionVersion, selectedVideo, selectedIndex, resetPagination, loadVideoCollection, loadMore,
    loadHome, loadFeed, selectVideo, moveSelection, moveShort, loadFavorites, loadPopular,
    loadHistory, loadContinueWatching, loadLatestVideos, pageTitle, hasNext
  }
}

export type Feed = ReturnType<typeof useFeed>
