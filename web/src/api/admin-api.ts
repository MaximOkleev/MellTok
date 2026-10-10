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

export function getTelegramImporterHealth(token: string): Promise<Record<string, unknown>> {
  return apiClient.request<Record<string, unknown>>('GET', '/api/admin/import/telegram/health', { token })
}

export function runTelegramImport(
  token: string,
  request: { limit: number; mode: 'incremental' | 'full' }
): Promise<Record<string, unknown>> {
  return apiClient.request<Record<string, unknown>>('POST', '/api/admin/import/telegram', {
    token,
    body: request
  })
}

export function getAdminUsers(token: string): Promise<AdminUserDto[]> {
  return apiClient.request<AdminUserDto[]>('GET', '/api/admin/users', { token })
}

export function updateUserRole(token: string, userId: number, role: 'ADMIN' | 'USER'): Promise<AdminUserDto> {
  return apiClient.request<AdminUserDto>('PATCH', `/api/admin/users/${userId}/role`, {
    token,
    body: { role }
  })
}

export function deleteUser(token: string, userId: number): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('DELETE', `/api/admin/users/${userId}`, { token })
}

export function getAdminStats<T>(token: string): Promise<T> {
  return apiClient.request<T>('GET', '/api/admin/stats', { token })
}

export function getSystemDiagnostics<T>(token: string): Promise<T> {
  return apiClient.request<T>('GET', '/api/admin/system', { token })
}

export function getAdminVideos(
  token: string,
  params: { issue?: string; status?: string; page?: number; size?: number } = {}
): Promise<AdminVideoPageDto> {
  const query = new URLSearchParams({
    page: String(params.page ?? 0),
    size: String(params.size ?? 100)
  })
  if (params.issue) query.set('issue', params.issue)
  if (params.status) query.set('status', params.status)
  return apiClient.request<AdminVideoPageDto>('GET', `/api/admin/videos?${query}`, { token })
}

export function getAdminMediaVideo(token: string, videoId: number): Promise<VideoDto> {
  return apiClient.request<VideoDto>('POST', `/api/admin/videos/${videoId}/media-access`, { token })
}

export function updateVideoMetadata(
  token: string,
  videoId: number,
  body: { caption?: string | null; category?: string | null; tags?: string | null }
): Promise<VideoDto> {
  return apiClient.request<VideoDto>('PATCH', `/api/admin/videos/${videoId}`, { token, body })
}

export function updateVideoStatus(token: string, videoId: number, status: string): Promise<VideoDto> {
  return apiClient.request<VideoDto>('PATCH', `/api/admin/videos/${videoId}/status`, {
    token,
    body: { status }
  })
}

export function deleteVideo(token: string, videoId: number): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('DELETE', `/api/admin/videos/${videoId}`, { token })
}

export function uploadVideo(
  token: string,
  file: File,
  meta: { caption?: string; category?: string; tags?: string } = {}
): Promise<VideoDto> {
  const form = new FormData()
  form.append('file', file)
  if (meta.caption?.trim()) form.append('caption', meta.caption.trim())
  if (meta.category?.trim()) form.append('category', meta.category.trim())
  if (meta.tags?.trim()) form.append('tags', meta.tags.trim())
  return apiClient.request<VideoDto>('POST', '/api/admin/videos/upload', { token, body: form })
}

export function bulkDeleteVideos(token: string, ids: number[]): Promise<{ status?: string; deleted?: number }> {
  return apiClient.request<{ status?: string; deleted?: number }>('POST', '/api/admin/videos/bulk-delete', {
    token,
    body: { ids }
  })
}

export function bulkUpdateVideoMetadata(
  token: string,
  body: { ids: number[]; category?: string | null; tagToAdd?: string | null; tagToRemove?: string | null; status?: string | null }
): Promise<{ status?: string; updated?: number }> {
  return apiClient.request<{ status?: string; updated?: number }>('PATCH', '/api/admin/videos/bulk-meta', {
    token,
    body
  })
}

export function analyzeVideosWithAi<T>(token: string, ids: number[]): Promise<T> {
  return apiClient.request<T>('POST', '/api/admin/videos/ai-analyze', {
    token,
    body: { ids }
  })
}

export function reprocessVideo<T>(token: string, videoId: number): Promise<T> {
  return apiClient.request<T>('POST', `/api/admin/videos/${videoId}/reprocess`, { token })
}

export function getVideoAiJob<T>(token: string, jobId: string): Promise<T> {
  return apiClient.request<T>('GET', `/api/admin/videos/ai-jobs/${encodeURIComponent(jobId)}`, { token })
}
