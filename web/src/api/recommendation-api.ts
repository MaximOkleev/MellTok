import { apiClient, type ApiRequestOptions } from './client'
import type { VideoDto } from './video-api'

export function getRecommendedVideos(
  limit = 20,
  excludeIds: number[] = [],
  options: ApiRequestOptions = {}
): Promise<VideoDto[]> {
  const params = new URLSearchParams({ limit: String(limit) })
  if (excludeIds.length > 0) params.set('excludeIds', excludeIds.join(','))
  return apiClient.request<VideoDto[]>('GET', `/api/videos/recommended?${params}`, options)
}

