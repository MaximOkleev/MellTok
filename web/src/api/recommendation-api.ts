import { apiClient, type ApiRequestOptions } from './client'
import type { VideoDto } from './video-api'

export type RecommendationPage = {
  items: VideoDto[]
  sessionId: string
  page: number
  hasMore: boolean
}

export function getRecommendationPage(
  options: ApiRequestOptions,
  sessionId?: string,
  page = 0
): Promise<RecommendationPage> {
  const params = new URLSearchParams({ page: String(page) })
  if (sessionId) params.set('sessionId', sessionId)
  return apiClient.request<RecommendationPage>('POST', `/api/videos/recommended/page?${params}`, options)
    .then(result => ({ ...result, items: result.items.map(item => ({ ...item, recommendationSession: result.sessionId })) }))
}

export function getRecommendedVideos(
  limit = 20,
  excludeIds: number[] = [],
  options: ApiRequestOptions = {}
): Promise<VideoDto[]> {
  const params = new URLSearchParams({ limit: String(limit) })
  if (excludeIds.length > 0) params.set('excludeIds', excludeIds.join(','))
  return apiClient.request<VideoDto[]>('GET', `/api/videos/recommended?${params}`, options)
}

