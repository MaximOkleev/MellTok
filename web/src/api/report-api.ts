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
  videoCategory?: string | null
  videoTags?: string | null
}

export function reportVideo(videoId: number, token: string, reason: string): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('POST', `/api/videos/${videoId}/report`, {
    token,
    body: { reason }
  })
}

export function getVideoReports(token: string, status = 'OPEN'): Promise<VideoReportDto[]> {
  return apiClient.request<VideoReportDto[]>('GET', `/api/admin/reports?status=${encodeURIComponent(status)}`, { token })
}

export function resolveVideoReport(
  reportId: number,
  token: string,
  action: 'close' | 'reject' = 'close',
  resolution?: string
): Promise<{ status?: string }> {
  return apiClient.request<{ status?: string }>('POST', `/api/admin/reports/${reportId}/${action}`, {
    token,
    body: resolution ? { resolution } : undefined
  })
}

