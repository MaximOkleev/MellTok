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
  historyGeneration?: number
  progressEventAtMs?: number | null
  progressPercent?: number | null
  recommendationReason?: string | null
  recommendationSession?: string
  matchTimeSec?: number | null
  matchSource?: 'frame' | 'speech' | 'both' | null
  category?: string | null
  tags?: string | null
  status?: string
  processingStatus?: string
  aiConfidence?: number | null
  aiStatus?: 'PENDING' | 'RUNNING' | 'READY' | 'UNKNOWN' | 'FAILED' | null
  aiError?: string | null
  uploadReview?: 'PENDING' | 'CLEAR' | 'SENSITIVE' | 'VIOLENCE' | 'UNCERTAIN' | null
  uploadApprovedAt?: string | null
  similarVideoId?: number | null
  uploadWidth?: number | null
  uploadHeight?: number | null
  sourceAuthor?: string | null
  publicationRights?: 'UNKNOWN' | 'AUTHORIZED' | null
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

export function recordImpression(videoId: number, surface: string, sessionKey?: string, sessionId?: string, eventId?: string): Promise<void> {
  return apiClient.recordImpression({ path: { id: videoId }, query: { surface, sessionId, eventId } }, { sessionKey })
}

export type LibrarySection = 'favorites' | 'history' | 'continue'

export function getLibraryPage(section: LibrarySection, options: ApiRequestOptions, cursor?: string) {
  const params = new URLSearchParams({ limit: '20' })
  if (cursor) params.set('cursor', cursor)
  return apiClient.request<{ items: VideoDto[]; nextCursor?: string | null }>(
    'GET', `/api/videos/library/${section}?${params}`, options)
}

export function getVideosByCategory(category: string, limit = 50, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  const params = new URLSearchParams({ category, limit: String(limit) })
  return apiClient.request<VideoDto[]>('GET', `/api/videos/category?${params}`, options)
}

export function getVideosByTag(tag: string, limit = 50, options: ApiRequestOptions = {}): Promise<VideoDto[]> {
  const params = new URLSearchParams({ tag, limit: String(limit) })
  return apiClient.request<VideoDto[]>('GET', `/api/videos/tag?${params}`, options)
}

export function toggleVideoLike(videoId: number, sessionKey: string, active?: boolean, eventAtMs = Date.now()): Promise<VideoDto> {
  const query = active === undefined ? '' : `?active=${active}&eventAtMs=${eventAtMs}`
  return apiClient.request<VideoDto>('POST', `/api/videos/${videoId}/like${query}`, { sessionKey })
}

export function toggleVideoFavorite(videoId: number, sessionKey: string, active?: boolean, eventAtMs = Date.now()): Promise<VideoDto> {
  const query = active === undefined ? '' : `?active=${active}&eventAtMs=${eventAtMs}`
  return apiClient.request<VideoDto>('POST', `/api/videos/${videoId}/favorite${query}`, { sessionKey })
}

export function saveVideoProgress(
  videoId: number,
  sessionKey: string,
  positionSec: number,
  durationSec: number | null,
  watchedSec: number | null,
  context: { impressionId?: string, impressionSurface?: string, impressionSession?: string, historyGeneration?: number, updatedAt?: number } = {},
  options: Pick<ApiRequestOptions, 'headers' | 'signal'> = {}
): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/videos/${videoId}/progress`, {
    ...options,
    sessionKey,
    body: { positionSec, durationSec, watchedSec, impressionId: context.impressionId,
      impressionSurface: context.impressionSurface, impressionSession: context.impressionSession,
      historyGeneration: context.historyGeneration ?? 0, eventAtMs: context.updatedAt ?? Date.now() }
  })
}

export function recordVideoView(videoId: number, sessionKey: string): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/videos/${videoId}/view`, { sessionKey })
}

export function removeVideoFromHistory(videoId: number, sessionKey: string, historyGeneration = 0): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('DELETE', `/api/videos/${videoId}/history?historyGeneration=${historyGeneration}`, { sessionKey })
}
