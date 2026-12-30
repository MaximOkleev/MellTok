import { apiClient, type ApiRequestOptions } from './client'
import type { VideoDto } from './video-api'

export type SearchCoverage = 'METADATA' | 'EXTENDED' | 'PARTIAL' | 'UNAVAILABLE'

export type VideoPageDto = {
  items: VideoDto[]
  page: number
  size: number
  total: number
  hasMore: boolean
  searchCoverage?: SearchCoverage | null
}

export type SearchVideosParams = {
  searchId?: string
  strict?: boolean
  metadataOnly?: boolean
  q?: string
  category?: string
  tag?: string
  sort?: string
  page?: number
  size?: number
}

export function searchVideos(params: SearchVideosParams, options: ApiRequestOptions = {}): Promise<VideoPageDto> {
  const query = new URLSearchParams({
    q: params.q ?? '',
    category: params.category ?? '',
    tag: params.tag ?? '',
    sort: params.sort ?? 'relevance',
    page: String(params.page ?? 0),
    size: String(params.size ?? 20)
  })
  if ((params.page ?? 0) === 0) {
    const id = params.searchId ?? globalThis.crypto?.randomUUID?.()
    if (id) query.set('searchId', id)
  }
  if (params.strict) query.set('strict','true')
  if (params.metadataOnly) query.set('metadataOnly','true')
  return apiClient.request<VideoPageDto>('GET', `/api/videos/search?${query}`, options)
}

