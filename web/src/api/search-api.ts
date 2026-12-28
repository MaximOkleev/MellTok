import { apiClient, type ApiRequestOptions } from './client'
import type { VideoDto } from './video-api'

export type VideoPageDto = {
  items: VideoDto[]
  page: number
  size: number
  total: number
  hasMore: boolean
}

export type SearchVideosParams = {
  strict?: boolean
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
  if (params.strict) query.set('strict','true')
  return apiClient.request<VideoPageDto>('GET', `/api/videos/search?${query}`, options)
}

