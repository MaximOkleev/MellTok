import { apiClient } from './client'
import type { VideoDto } from './video-api'

export type AdminUserDto = {
  id: number
  username: string
  role: 'ADMIN' | 'USER'
  createdAt: string
}

export type AdminVideoPageDto = {
  items: VideoDto[]
  page: number
  size: number
  total: number
  hasMore: boolean
}

export function getTelegramImporterHealth(sessionKey: string): Promise<Record<string, unknown>> {
  return apiClient.request<Record<string, unknown>>('GET', '/api/admin/import/telegram/health', { sessionKey })
}

export function runTelegramImport(
  sessionKey: string,
  request: { limit: number; mode: 'incremental' | 'full' }
): Promise<Record<string, unknown>> {
  return apiClient.request<Record<string, unknown>>('POST', '/api/admin/import/telegram', {
    sessionKey,
    body: request
  })
}

export function getAdminUsers(sessionKey: string): Promise<AdminUserDto[]> {
  return apiClient.request<AdminUserDto[]>('GET', '/api/admin/users', { sessionKey })
}

export function updateUserRole(sessionKey: string, userId: number, role: 'ADMIN' | 'USER'): Promise<AdminUserDto> {
  return apiClient.request<AdminUserDto>('PATCH', `/api/admin/users/${userId}/role`, {
    sessionKey,
    body: { role }
  })
}

export function deleteUser(sessionKey: string, userId: number): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('DELETE', `/api/admin/users/${userId}`, { sessionKey })
}

export function getAdminStats<T>(sessionKey: string): Promise<T> {
  return apiClient.request<T>('GET', '/api/admin/stats', { sessionKey })
}

export type AiQueue = import('../generated/api-client').AdminAiQueueDto

export function getAiQueue(sessionKey: string, signal: AbortSignal) {
  return apiClient.getAiQueue({}, { sessionKey, signal })
}

export function setAiQueuePaused(sessionKey: string, paused: boolean) {
  return apiClient.setAiQueuePaused({ query: { paused } }, { sessionKey })
}

export function enqueueUnprocessed<T>(sessionKey: string) {
  return apiClient.request<T[]>('POST', '/api/admin/videos/ai-analyze/unprocessed', { sessionKey })
}

export type AiDiagnostics = {
  model: string
  available: boolean
  error: string | null
  clipReady: boolean
  indexed: number
  total: number
  errors: number
  lastSyncAt: number | null
  unknown: number
  totalVideos: number
  failed: number
  retryable: number
  running: number
}

export function getAiDiagnostics(sessionKey: string, signal: AbortSignal) {
  return apiClient.request<AiDiagnostics>('GET', '/api/admin/ai/status', { sessionKey, signal })
}

export function getSystemDiagnostics<T>(sessionKey: string): Promise<T> {
  return apiClient.request<T>('GET', '/api/admin/system', { sessionKey })
}

export function getAdminVideos(
  sessionKey: string,
  params: { issue?: string; status?: string; page?: number; size?: number } = {}
): Promise<AdminVideoPageDto> {
  const query = new URLSearchParams({
    page: String(params.page ?? 0),
    size: String(params.size ?? 100)
  })
  if (params.issue) query.set('issue', params.issue)
  if (params.status) query.set('status', params.status)
  return apiClient.request<AdminVideoPageDto>('GET', `/api/admin/videos?${query}`, { sessionKey })
}

export function getAdminMediaVideo(sessionKey: string, videoId: number): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/admin/videos/${videoId}/media-access`, { sessionKey })
}

export function updateVideoMetadata(
  sessionKey: string,
  videoId: number,
  body: { caption?: string | null; category?: string | null; tags?: string | null }
): Promise<VideoDto> {
  return apiClient.request<VideoDto>('PATCH', `/api/admin/videos/${videoId}`, { sessionKey, body })
}

export function updateVideoStatus(sessionKey: string, videoId: number, status: string): Promise<VideoDto> {
  return apiClient.request<VideoDto>('PATCH', `/api/admin/videos/${videoId}/status`, {
    sessionKey,
    body: { status }
  })
}

export function approveManualUpload(sessionKey: string, id: number, acceptWarnings: boolean, sourceAuthor?: string): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/admin/videos/${id}/upload-approval`, {
    sessionKey, body: { reviewed: true, acceptWarnings, publicationAuthorized: true, sourceAuthor }
  })
}

export function deleteVideo(sessionKey: string, videoId: number): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('DELETE', `/api/admin/videos/${videoId}`, { sessionKey })
}

export function uploadVideo(
  sessionKey: string,
  file: File,
  meta: { caption?: string; category?: string; tags?: string } = {}
): Promise<VideoDto> {
  const form = new FormData()
  form.append('file', file)
  if (meta.caption?.trim()) form.append('caption', meta.caption.trim())
  if (meta.category?.trim()) form.append('category', meta.category.trim())
  if (meta.tags?.trim()) form.append('tags', meta.tags.trim())
  return apiClient.request<VideoDto>('POST', '/api/admin/videos/upload', { sessionKey, body: form })
}

export function bulkDeleteVideos(sessionKey: string, ids: number[]): Promise<{ status?: string; deleted?: number }> {
  return apiClient.request<{ status?: string; deleted?: number }>('POST', '/api/admin/videos/bulk-delete', {
    sessionKey,
    body: { ids }
  })
}

export function bulkUpdateVideoMetadata(
  sessionKey: string,
  body: { ids: number[]; category?: string | null; tagToAdd?: string | null; tagToRemove?: string | null; status?: string | null }
): Promise<{ status?: string; updated?: number }> {
  return apiClient.request<{ status?: string; updated?: number }>('PATCH', '/api/admin/videos/bulk-meta', {
    sessionKey,
    body
  })
}

export function analyzeVideosWithAi<T>(sessionKey: string, ids: number[]): Promise<T> {
  return apiClient.request<T>('POST', '/api/admin/videos/ai-analyze', {
    sessionKey,
    body: { ids }
  })
}

export function retryAiFailures<T>(sessionKey: string): Promise<T[]> {
  return apiClient.request<T[]>('POST', '/api/admin/videos/ai-analyze/retry-failed', { sessionKey })
}

export function reprocessVideo<T>(sessionKey: string, videoId: number): Promise<T> {
  return apiClient.request<T>('POST', `/api/admin/videos/${videoId}/reprocess`, { sessionKey })
}

export function getVideoAiJob<T>(sessionKey: string, jobId: string): Promise<T> {
  return apiClient.request<T>('GET', `/api/admin/videos/ai-jobs/${encodeURIComponent(jobId)}`, { sessionKey })
}
