import { apiClient, type ApiRequestOptions } from './client'

export type VideoDto = {
  id: number
  url: string
  previewUrl: string | null
  thumbnailSheetUrl?: string | null
  thumbnailSheetColumns?: number
  telegramMessageId: number | null
  sourceMessageUrl?: string | null
  caption: string | null
  views: number
  likes: number
  durationSec: number | null
  createdAt: string
  likedByMe?: boolean
  viewedByMe?: boolean
  favoriteByMe?: boolean
  qualityScore?: number
  progressSec?: number | null
  progressPercent?: number | null
  category?: string | null
  tags?: string | null
  status?: string
  processingStatus?: string
  aiConfidence?: number | null
  categorySource?: string
  tagsSource?: string
  maxProgressSec?: number | null
  watchedSec?: number | null
  completed?: boolean
}

export function getVideoFeed(limit = 20, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  return apiClient.request<VideoDto[]>('GET', `/api/videos/feed?limit=${limit}`, options)
}

export function getVideoById(videoId: number, options: ApiRequestOptions = {}): Promise<VideoDto> {
  return apiClient.request<VideoDto>('GET', `/api/videos/${videoId}`, options)
}

export function getPopularVideos(limit = 20, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  return apiClient.request<VideoDto[]>('GET', `/api/videos/popular?limit=${limit}`, options)
}

export function getLatestVideos(limit = 50, options: ApiRequestOptions = {}, afterId?: number): Promise<VideoDto[]> {
  const params = new URLSearchParams({ limit: String(limit) })
  if (afterId != null) params.set('afterId', String(afterId))
  return apiClient.request<VideoDto[]>('GET', `/api/videos/latest?${params}`, options)
}

export function recordImpression(videoId: number, surface: string, token?: string): Promise<void> {
  return apiClient.recordImpression({ path: { id: videoId }, query: { surface } }, { token })
}

export function getFavoriteVideos(limit = 50, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  return apiClient.request<VideoDto[]>('GET', `/api/videos/favorites?limit=${limit}`, options)
}

export function getWatchHistory(limit = 50, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  return apiClient.request<VideoDto[]>('GET', `/api/videos/history?limit=${limit}`, options)
}

export function getContinueWatchingVideos(limit = 50, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  return apiClient.request<VideoDto[]>('GET', `/api/videos/continue-watching?limit=${limit}`, options)
}

export function getVideosByCategory(category: string, limit = 50, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  const params = new URLSearchParams({ category, limit: String(limit) })
  return apiClient.request<VideoDto[]>('GET', `/api/videos/category?${params}`, options)
}

export function getVideosByTag(tag: string, limit = 50, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  const params = new URLSearchParams({ tag, limit: String(limit) })
  return apiClient.request<VideoDto[]>('GET', `/api/videos/tag?${params}`, options)
}

export function toggleVideoLike(videoId: number, token: string): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/videos/${videoId}/like`, { token })
}

export function toggleVideoFavorite(videoId: number, token: string): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/videos/${videoId}/favorite`, { token })
}

export function saveVideoProgress(
  videoId: number,
  token: string,
  positionSec: number,
  durationSec: number | null,
  watchedSec: number | null,
  options: Pick<ApiRequestOptions, 'headers' | 'signal'> = {}
): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/videos/${videoId}/progress`, {
    ...options,
    token,
    body: { positionSec, durationSec, watchedSec }
  })
}

export function recordVideoView(videoId: number, token: string): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/videos/${videoId}/view`, { token })
}

export function removeVideoFromHistory(videoId: number, token: string): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('DELETE', `/api/videos/${videoId}/history`, { token })
}
