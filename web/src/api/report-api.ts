import { apiClient } from './client'

export type VideoReportDto = {
  id: number
  videoId: number
  userId: number
  reason: string
  status: string
  createdAt: string
  videoCaption?: string | null
  videoPreviewUrl?: string | null
  videoStatus?: string | null
  videoCategory?: string | null
  videoTags?: string | null
}

export function reportVideo(videoId: number, sessionKey: string, reason: string): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('POST', `/api/videos/${videoId}/report`, {
    sessionKey,
    body: { reason }
  })
}

export function getVideoReports(sessionKey: string, status = 'OPEN'): Promise<VideoReportDto[]> {
  return apiClient.request<VideoReportDto[]>('GET', `/api/admin/reports?status=${encodeURIComponent(status)}`, { sessionKey })
}

export function resolveVideoReport(
  reportId: number,
  sessionKey: string,
  action: 'close' | 'reject' = 'close',
  resolution?: string
): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('POST', `/api/admin/reports/${reportId}/${action}`, {
    sessionKey,
    body: resolution ? { resolution } : undefined
  })
}

export function restoreReportedVideo(
  reportId: number,
  sessionKey: string,
  resolution?: string
): Promise<{ status?: string; resolvedReports?: number }> {
  return apiClient.request<{ status?: string; resolvedReports?: number }>('POST', `/api/admin/reports/${reportId}/restore`, {
    sessionKey,
    body: resolution ? { resolution } : undefined
  })
}
