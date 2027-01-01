/* eslint-disable */
// Auto-generated from MellTok API 1.0.0.
// Run: pnpm generate:api
import { apiErrorFromResponse } from '../api/errors'

export interface InterestInput {
  "interests": Array<string>
}

export interface CollectionInput {
  "name": string
  "videoId"?: number | null
}

export interface CollectionOrderInput {
  "direction": string
}

export interface ImportVideoRequest {
  "telegramMessageId"?: number | null
  "storedFileName": string
  "originalFileName"?: string | null
  "sourceChatId"?: string | null
  "sourceMessageUrl"?: string | null
  "sourceAuthor"?: string | null
  "sizeBytes"?: number | null
  "durationSec"?: number | null
  "caption"?: string | null
  "previewFileName"?: string | null
  "thumbnailSheetFileName"?: string | null
  "category"?: string | null
  "tags"?: string | null
  "fileHash"?: string | null
  "aiConfidence"?: number | null
  "aiStatus"?: string | null
  "aiError"?: string | null
}

export interface ImportVideoResponse {
  "saved": boolean
  "video": VideoDto
  "duplicateOfFile"?: string | null
}

export interface VideoDto {
  "id": number
  "url": string
  "previewUrl"?: string | null
  "thumbnailSheetUrl"?: string | null
  "thumbnailSheetColumns": number
  "telegramMessageId"?: number | null
  "sourceMessageUrl"?: string | null
  "caption"?: string | null
  "views": number
  "likes": number
  "favoritesCount": number
  "reportsCount": number
  "rating": number
  "qualityScore": number
  "likedByMe": boolean
  "viewedByMe": boolean
  "favoriteByMe": boolean
  "progressSec"?: number | null
  "historyGeneration": number
  "progressEventAtMs"?: number | null
  "progressPercent"?: number | null
  "maxProgressSec"?: number | null
  "watchedSec"?: number | null
  "completed": boolean
  "durationSec"?: number | null
  "category"?: string | null
  "tags"?: string | null
  "status": "ACTIVE" | "HIDDEN" | "DELETED"
  "processingStatus": "PENDING" | "PROCESSING" | "READY" | "FAILED"
  "aiConfidence"?: number | null
  "aiStatus"?: "PENDING" | "RUNNING" | "READY" | "UNKNOWN" | "FAILED" | null
  "aiError"?: string | null
  "categorySource": "IMPORT" | "AI" | "MANUAL"
  "tagsSource": "IMPORT" | "AI" | "MANUAL"
  "createdAt": string
  "matchTimeSec"?: number | null
  "matchSource"?: "frame" | "speech" | "both" | null
  "recommendationReason"?: string | null
  "uploadReview"?: string | null
  "uploadApprovedAt"?: string | null
  "similarVideoId"?: number | null
  "uploadWidth"?: number | null
  "uploadHeight"?: number | null
  "sourceAuthor"?: string | null
  "publicationRights"?: string | null
}

export interface ImportRunReportRequest {
  "mode": string
  "downloaded"?: number
  "registered"?: number
  "skipped"?: number
  "errors"?: number
  "previewed"?: number
}

export interface ReportVideoRequest {
  "reason": string
}

export interface VideoProgressRequest {
  "positionSec": number
  "durationSec"?: number | null
  "watchedSec"?: number | null
  "impressionId"?: string | null
  "impressionSurface"?: string | null
  "impressionSession"?: string | null
  "offlineResume"?: boolean
  "historyGeneration"?: number | null
  "eventAtMs"?: number | null
}

export interface RecommendationPageDto {
  "items": Array<VideoDto>
  "sessionId": string
  "page": number
  "hasMore": boolean
}

export interface CollectionMoveInput {
  "targetCollectionId": number
}

export interface RegisterRequest {
  "username": string
  "password": string
  "invitation"?: string | null
}

export interface AuthResponse {
  "id": number
  "username": string
  "role": "USER" | "ADMIN"
  "expiresAt": number
}

export interface OnboardingRequest {
  "interests"?: Array<string>
}

export interface LoginRequest {
  "username": string
  "password": string
  "factor"?: string | null
}

export interface FactorRequest {
  "password"?: string
  "factor"?: string
}

export interface FactorSetup {
  "secret": string
  "codes": Array<string>
}

export interface ChangePasswordRequest {
  "oldPassword": string
  "newPassword": string
}

export interface AvatarDto {
  "avatar"?: string | null
}

export interface ApproveUploadRequest {
  "reviewed"?: boolean
  "acceptWarnings"?: boolean
  "publicationAuthorized"?: boolean
  "sourceAuthor"?: string | null
}

export interface VideoAiJobDto {
  "id": string
  "status": string
  "videoIds": Array<number>
  "reprocess": boolean
  "attempts": number
  "updated": number
  "error"?: string | null
  "createdAt": string
  "updatedAt": string
  "completedAt"?: string | null
  "videos": Array<VideoDto>
}

export interface UploadTicket {
  "id": string
  "requestId": string
  "name": string
  "size": number
  "status": string
  "error"?: string | null
  "videoId"?: number | null
}

export interface BulkVideoIdsRequest {
  "ids": Array<number>
}

export interface AiAnalyzeVideosRequest {
  "ids": Array<number>
}

export interface ResolveReportRequest {
  "resolution"?: string | null
}

export interface CreateInvitationRequest {
  "validHours"?: number
  "maxUses"?: number
}

export interface CreatedInvitationDto {
  "invitation": InvitationDto
  "code": string
}

export interface InvitationDto {
  "id": number
  "createdBy": number
  "createdAt": string
  "expiresAt": string
  "maxUses": number
  "usedCount": number
  "revokedAt"?: string | null
  "revokedBy"?: number | null
  "active": boolean
}

export interface TelegramImportRequest {
  "limit"?: number | null
  "mode"?: string | null
}

export interface UpdateVideoMetaRequest {
  "caption"?: string | null
  "category"?: string | null
  "tags"?: string | null
}

export interface UpdateVideoStatusRequest {
  "status": "ACTIVE" | "HIDDEN" | "DELETED"
}

export interface BulkVideoMetaRequest {
  "ids": Array<number>
  "category"?: string | null
  "tagToAdd"?: string | null
  "tagToRemove"?: string | null
  "status"?: string | null
}

export interface UpdateUserRoleRequest {
  "role": "USER" | "ADMIN"
}

export interface AdminUserDto {
  "id": number
  "username": string
  "role": "USER" | "ADMIN"
  "createdAt": string
}

export interface VideoPageDto {
  "items": Array<VideoDto>
  "page": number
  "size": number
  "total": number
  "hasMore": boolean
  "content": Array<VideoDto>
  "totalElements": number
  "totalPages": number
  "first": boolean
  "last": boolean
  "searchCoverage"?: "METADATA" | "EXTENDED" | "PARTIAL" | "UNAVAILABLE" | null
}

export interface LibraryPage {
  "items": Array<VideoDto>
  "nextCursor"?: string | null
}

export interface CollectionDto {
  "id": number
  "name": string
  "count": number
  "included": boolean
  "watchLater": boolean
  "resumeVideoId"?: number | null
}

export interface CollectionPage {
  "name": string
  "items": Array<VideoDto>
  "nextCursor"?: number | null
  "watchLater": boolean
  "resumeVideoId"?: number | null
}

export interface SessionDto {
  "id": string
  "current": boolean
  "device": string
  "createdAt": string
  "expiresAt": string
}

export interface CurrentUserDto {
  "expiresAt": number
  "id": number
  "username": string
  "role": "USER" | "ADMIN"
  "createdAt": string
}

export interface AccessModeDto {
  "closedAccess": boolean
  "offlineAllowed": boolean
}

export interface AdminStatItemDto {
  "name": string
  "total": number
}

export interface UploadList {
  "enabled": boolean
  "items": Array<UploadTicket>
}

export interface AccountAudit {
  "id": number
  "actorId": number
  "targetId": number
  "action": "ROLE_ADMIN" | "ROLE_USER" | "DELETE_ACCOUNT" | "FACTOR_CONFIRMED" | "FACTOR_DISABLED" | "REVOKE_OTHERS" | "VIDEO_UPLOAD" | "VIDEO_ACTIVE" | "VIDEO_HIDDEN" | "VIDEO_QUARANTINED" | "VIDEO_DELETE" | "VIDEO_EDIT"
  "occurredAt": string
}

export interface DependencyHealthDto {
  "status": string
  "message"?: string | null
}

export interface ObservabilityStatsDto {
  "avgImportSeconds": number
  "avgFfmpegSeconds": number
  "avgAiSeconds": number
  "frequentErrors": Array<AdminStatItemDto>
  "diskFillBytesPerDay": number
  "storageExhaustionDate"?: string | null
}

export interface StorageHealthDto {
  "directory": string
  "usableBytes": number
  "totalBytes": number
  "configuredMaxBytes": number
  "usedBytes": number
  "reservedBytes": number
  "minFreeBytes": number
  "availableBytes": number
  "pauseReason"?: string | null
  "fileCount": number
  "databaseVideoCount": number
  "orphanFiles": number
  "missingFiles": number
}

export interface SystemDiagnosticsDto {
  "backup": DependencyHealthDto
  "integrity": DependencyHealthDto
  "backend": DependencyHealthDto
  "database": DependencyHealthDto
  "importer": DependencyHealthDto
  "ollama": DependencyHealthDto
  "storage": StorageHealthDto
  "observability": ObservabilityStatsDto
}

export interface AdminStatsDto {
  "videos": number
  "users": number
  "views": number
  "likes": number
  "favorites": number
  "reports": number
  "newVideosToday": number
  "newVideosWeek": number
  "avgDurationSec": number
  "avgLikesPerVideo": number
  "topCategories": Array<AdminStatItemDto>
  "topTags": Array<AdminStatItemDto>
  "topByViews": Array<AdminTopVideoDto>
  "topByLikes": Array<AdminTopVideoDto>
  "topByRating": Array<AdminTopVideoDto>
  "topByFavorites": Array<AdminTopVideoDto>
  "topByQuality": Array<AdminTopVideoDto>
  "controversialVideos": Array<AdminTopVideoDto>
  "retention": RetentionStatsDto
  "activity": ProductActivityDto
  "sessions": SessionStatsDto
  "conversions": ProductConversionDto
  "skips": SkipStatsDto
  "funnel": FunnelStatsDto
  "categoryWatchTime": Array<CategoryWatchTimeDto>
  "recommendationQuality": RecommendationQualityDto
  "searchAnalytics": SearchAnalyticsDto
  "importStats": ImportStatsDto
  "problems": ProblemVideoSummaryDto
}

export interface AdminTopVideoDto {
  "id": number
  "caption"?: string | null
  "previewUrl"?: string | null
  "views": number
  "likes": number
  "favorites": number
  "reports": number
  "rating": number
  "qualityScore": number
  "category"?: string | null
  "tags"?: string | null
  "status": string
}

export interface CategoryWatchTimeDto {
  "name": string
  "averageWatchTimeSec": number
  "totalWatchTimeSec": number
}

export interface CohortRetentionDto {
  "cohortDate": string
  "users": number
  "d1Percent": number
  "d7Percent": number
  "d30Percent": number
}

export interface FunnelStatsDto {
  "shown": number
  "playbackStarted": number
  "watched25": number
  "watched50": number
  "watched90": number
  "liked": number
  "favorited": number
}

export interface ImportStatsDto {
  "downloaded": number
  "registered": number
  "duplicates": number
  "errors": number
  "previewed": number
  "withoutPreview": number
  "withoutCategory": number
  "withoutTags": number
}

export interface ProblemVideoSummaryDto {
  "withoutPreview": number
  "withoutDuration": number
  "withoutCategory": number
  "withoutTags": number
  "quarantined": number
  "failedProcessing": number
}

export interface ProductActivityDto {
  "dau": number
  "wau": number
  "mau": number
}

export interface ProductConversionDto {
  "firstLikeUserPercent": number
  "openedFavoritesUserPercent": number
  "impressionToViewPercent": number
  "viewToLikePercent": number
}

export interface RecommendationQualityDto {
  "newUserViewToLikePercent": number
  "returningUserViewToLikePercent": number
  "newUserCompletionPercent": number
  "returningUserCompletionPercent": number
}

export interface RetentionStatsDto {
  "averageProgressPercent": number
  "completionRatePercent": number
  "quickExitRatePercent": number
  "d1Percent": number
  "d7Percent": number
  "d30Percent": number
  "cohorts": Array<CohortRetentionDto>
}

export interface SearchAnalyticsDto {
  "emptySearchPercent": number
  "topZeroResultQueries": Array<AdminStatItemDto>
}

export interface SessionStatsDto {
  "sessions": number
  "averageDurationSec": number
  "videosPerSession": number
}

export interface SkipStatsDto {
  "first1Sec": number
  "first3Sec": number
  "first5Sec": number
}

export interface DailyStatDto {
  "date": string
  "total": number
}

export interface UserDailyStatDto {
  "date": string
  "registrations": number
  "activeUsers": number
}

export interface CategoryAnalyticsDto {
  "name": string
  "videos": number
  "views": number
  "likes": number
  "favorites": number
  "reports": number
  "averageRating": number
  "averageProgressPercent": number
}

export interface AdminVideoReportDto {
  "id": number
  "videoId": number
  "userId": number
  "reason": string
  "status": "OPEN" | "CLOSED" | "REJECTED"
  "createdAt": string
  "videoCaption"?: string | null
  "videoPreviewUrl"?: string | null
  "videoStatus"?: string | null
  "videoCategory"?: string | null
  "videoTags"?: string | null
  "resolution"?: string | null
  "resolvedAt"?: string | null
  "reasonCounts": Record<string, number>
}

export interface AdminAiStatusDto {
  "model": string
  "available": boolean
  "error"?: string | null
  "clipReady": boolean
  "indexed": number
  "total": number
  "errors": number
  "lastSyncAt"?: number | null
  "unknown": number
  "totalVideos": number
  "failed": number
  "retryable": number
  "running": number
}

export interface AdminAiQueueDto {
  "paused": boolean
  "unprocessed": number
  "waiting": number
  "running": number
  "ready": number
  "unknown": number
  "modelFailures": number
  "fileFailures": number
  "otherFailures": number
  "retryable": number
  "batchTotal": number
  "batchDone": number
  "lastError"?: string | null
  "lastSeenAt"?: string | null
  "online": boolean
  "workerVersion"?: string | null
  "modelAvailable"?: boolean | null
}

export interface ApiErrorResponse {
  "code": string
  "message": string
  "timestamp": string
  "path"?: string
  "details"?: Record<string, string>
  "status"?: number
  "error"?: string
}

export type RequestOptions = {
  sessionKey?: string
  signal?: AbortSignal
  headers?: HeadersInit
  body?: unknown
}

function buildUrl(pathTemplate: string, args: { path?: Record<string, unknown>; query?: Record<string, unknown> }): string {
  let path = pathTemplate
  for (const [key, value] of Object.entries(args.path || {})) {
    path = path.replace(`{${key}}`, encodeURIComponent(String(value)))
  }

  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(args.query || {})) {
    if (value == null) continue
    if (Array.isArray(value)) value.forEach((item) => query.append(key, String(item)))
    else query.set(key, String(value))
  }

  const suffix = query.toString()
  return suffix ? `${path}?${suffix}` : path
}

export class ApiClient {
  constructor(private readonly baseUrl = '') {}

  async request<T>(method: string, path: string, options: RequestOptions = {}): Promise<T> {
    const headers = new Headers(options.headers)
    if (options.body !== undefined && !(options.body instanceof FormData) && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json')
    }
    if (options.sessionKey) headers.set('X-MellTok-User', options.sessionKey.split(':')[0])
    if (method !== 'GET' && method !== 'HEAD') headers.set('X-MellTok-Request', '1')

    const response = await fetch(`${this.baseUrl}${path}`, {
      method,
      credentials: options.sessionKey || path.startsWith('/api/auth/') ? 'include' : 'omit',
      headers,
      signal: options.signal,
      body: options.body === undefined
        ? undefined
        : options.body instanceof FormData
          ? options.body
          : JSON.stringify(options.body)
    })

    if (!response.ok) {
      const error = await apiErrorFromResponse(response)
      if (error.status === 401 && options.sessionKey) window.dispatchEvent(new CustomEvent('melltok:auth-expired', { detail: { error, sessionKey: options.sessionKey } }))
      throw error
    }
    if (response.status === 204) return undefined as T
    return response.json() as Promise<T>
  }

  async getInterests(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<string>> {
    return this.request<Array<string>>("GET", buildUrl("/api/me/interests", {}), { ...options })
  }

  async setInterests(args: { body: InterestInput } = {} as { body: InterestInput }, options: RequestOptions = {}): Promise<Array<string>> {
    return this.request<Array<string>>("PUT", buildUrl("/api/me/interests", {}), { ...options, body: args.body })
  }

  async getCollection(args: { path: { "id": number }; query?: { "before"?: number; "resume"?: boolean } } = {} as { path: { "id": number }; query?: { "before"?: number; "resume"?: boolean } }, options: RequestOptions = {}): Promise<CollectionPage> {
    return this.request<CollectionPage>("GET", buildUrl("/api/me/collections/{id}", args), { ...options })
  }

  async renameCollection(args: { path: { "id": number }; body: CollectionInput } = {} as { path: { "id": number }; body: CollectionInput }, options: RequestOptions = {}): Promise<number> {
    return this.request<number>("PUT", buildUrl("/api/me/collections/{id}", args), { ...options, body: args.body })
  }

  async deleteCollection(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("DELETE", buildUrl("/api/me/collections/{id}", args), { ...options })
  }

  async addToCollection(args: { path: { "id": number; "videoId": number } } = {} as { path: { "id": number; "videoId": number } }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("PUT", buildUrl("/api/me/collections/{id}/videos/{videoId}", args), { ...options })
  }

  async removeFromCollection(args: { path: { "id": number; "videoId": number } } = {} as { path: { "id": number; "videoId": number } }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("DELETE", buildUrl("/api/me/collections/{id}/videos/{videoId}", args), { ...options })
  }

  async resumeCollection(args: { path: { "id": number; "videoId": number } } = {} as { path: { "id": number; "videoId": number } }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("PUT", buildUrl("/api/me/collections/{id}/videos/{videoId}/resume", args), { ...options })
  }

  async reorderVideo(args: { path: { "id": number; "videoId": number }; body: CollectionOrderInput } = {} as { path: { "id": number; "videoId": number }; body: CollectionOrderInput }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("PUT", buildUrl("/api/me/collections/{id}/videos/{videoId}/order", args), { ...options, body: args.body })
  }

  async watchLater(args: { path: { "videoId": number } } = {} as { path: { "videoId": number } }, options: RequestOptions = {}): Promise<number> {
    return this.request<number>("PUT", buildUrl("/api/me/collections/watch-later/videos/{videoId}", args), { ...options })
  }

  async getAiQueue(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<AdminAiQueueDto> {
    return this.request<AdminAiQueueDto>("GET", buildUrl("/api/admin/ai/queue", {}), { ...options })
  }

  async setAiQueuePaused(args: { query?: { "paused": boolean } } = {} as { query?: { "paused": boolean } }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("PUT", buildUrl("/api/admin/ai/queue", args), { ...options })
  }

  async importVideo(args: { body: ImportVideoRequest } = {} as { body: ImportVideoRequest }, options: RequestOptions = {}): Promise<ImportVideoResponse> {
    return this.request<ImportVideoResponse>("POST", buildUrl("/internal", {}), { ...options, body: args.body })
  }

  async saveImportRun(args: { body: ImportRunReportRequest } = {} as { body: ImportRunReportRequest }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("POST", buildUrl("/internal/import-runs", {}), { ...options, body: args.body })
  }

  async recordVideoView(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("POST", buildUrl("/api/videos/{id}/view", args), { ...options })
  }

  async createReport(args: { path: { "id": number }; body: ReportVideoRequest } = {} as { path: { "id": number }; body: ReportVideoRequest }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("POST", buildUrl("/api/videos/{id}/report", args), { ...options, body: args.body })
  }

  async saveWatchProgress(args: { path: { "id": number }; body: VideoProgressRequest } = {} as { path: { "id": number }; body: VideoProgressRequest }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("POST", buildUrl("/api/videos/{id}/progress", args), { ...options, body: args.body })
  }

  async markVideoNotInterested(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("POST", buildUrl("/api/videos/{id}/not-interested", args), { ...options })
  }

  async undoVideoNotInterested(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("DELETE", buildUrl("/api/videos/{id}/not-interested", args), { ...options })
  }

  async likeVideo(args: { path: { "id": number }; query?: { "active"?: boolean; "eventAtMs"?: number } } = {} as { path: { "id": number }; query?: { "active"?: boolean; "eventAtMs"?: number } }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("POST", buildUrl("/api/videos/{id}/like", args), { ...options })
  }

  async recordImpression(args: { path: { "id": number }; query?: { "surface": string; "sessionId"?: string; "eventId"?: string } } = {} as { path: { "id": number }; query?: { "surface": string; "sessionId"?: string; "eventId"?: string } }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("POST", buildUrl("/api/videos/{id}/impression", args), { ...options })
  }

  async addVideoToFavorites(args: { path: { "id": number }; query?: { "active"?: boolean; "eventAtMs"?: number } } = {} as { path: { "id": number }; query?: { "active"?: boolean; "eventAtMs"?: number } }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("POST", buildUrl("/api/videos/{id}/favorite", args), { ...options })
  }

  async getRecommendationPage(args: { query?: { "sessionId"?: string; "page"?: number } } = {} as { query?: { "sessionId"?: string; "page"?: number } }, options: RequestOptions = {}): Promise<RecommendationPageDto> {
    return this.request<RecommendationPageDto>("POST", buildUrl("/api/videos/recommended/page", args), { ...options })
  }

  async resetLearnedInterests(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<string>> {
    return this.request<Array<string>>("POST", buildUrl("/api/me/interests/reset-learned", {}), { ...options })
  }

  async listCollections(args: { query?: { "videoId"?: number } } = {} as { query?: { "videoId"?: number } }, options: RequestOptions = {}): Promise<Array<CollectionDto>> {
    return this.request<Array<CollectionDto>>("GET", buildUrl("/api/me/collections", args), { ...options })
  }

  async createCollection(args: { body: CollectionInput } = {} as { body: CollectionInput }, options: RequestOptions = {}): Promise<number> {
    return this.request<number>("POST", buildUrl("/api/me/collections", {}), { ...options, body: args.body })
  }

  async moveVideo(args: { path: { "id": number; "videoId": number }; body: CollectionMoveInput } = {} as { path: { "id": number; "videoId": number }; body: CollectionMoveInput }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("POST", buildUrl("/api/me/collections/{id}/videos/{videoId}/move", args), { ...options, body: args.body })
  }

  async register(args: { body: RegisterRequest } = {} as { body: RegisterRequest }, options: RequestOptions = {}): Promise<AuthResponse> {
    return this.request<AuthResponse>("POST", buildUrl("/api/auth/register", {}), { ...options, body: args.body })
  }

  async saveOnboardingInterests(args: { body: OnboardingRequest } = {} as { body: OnboardingRequest }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("POST", buildUrl("/api/auth/onboarding", {}), { ...options, body: args.body })
  }

  async logout(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("POST", buildUrl("/api/auth/logout", {}), { ...options })
  }

  async login(args: { body: LoginRequest } = {} as { body: LoginRequest }, options: RequestOptions = {}): Promise<AuthResponse> {
    return this.request<AuthResponse>("POST", buildUrl("/api/auth/login", {}), { ...options, body: args.body })
  }

  async setupFactor(args: { body: FactorRequest } = {} as { body: FactorRequest }, options: RequestOptions = {}): Promise<FactorSetup> {
    return this.request<FactorSetup>("POST", buildUrl("/api/auth/factor/setup", {}), { ...options, body: args.body })
  }

  async disableFactor(args: { body: FactorRequest } = {} as { body: FactorRequest }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("POST", buildUrl("/api/auth/factor/disable", {}), { ...options, body: args.body })
  }

  async confirmFactor(args: { body: FactorRequest } = {} as { body: FactorRequest }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("POST", buildUrl("/api/auth/factor/confirm", {}), { ...options, body: args.body })
  }

  async changePassword(args: { body: ChangePasswordRequest } = {} as { body: ChangePasswordRequest }, options: RequestOptions = {}): Promise<AuthResponse> {
    return this.request<AuthResponse>("POST", buildUrl("/api/auth/change-password", {}), { ...options, body: args.body })
  }

  async getAvatar(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<AvatarDto> {
    return this.request<AvatarDto>("GET", buildUrl("/api/auth/avatar", {}), { ...options })
  }

  async uploadAvatar(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<AvatarDto> {
    return this.request<AvatarDto>("POST", buildUrl("/api/auth/avatar", {}), { ...options })
  }

  async removeAvatar(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<AvatarDto> {
    return this.request<AvatarDto>("DELETE", buildUrl("/api/auth/avatar", {}), { ...options })
  }

  async approveManualUpload(args: { path: { "id": number }; body: ApproveUploadRequest } = {} as { path: { "id": number }; body: ApproveUploadRequest }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("POST", buildUrl("/api/admin/videos/{id}/upload-approval", args), { ...options, body: args.body })
  }

  async reprocessVideo(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<VideoAiJobDto> {
    return this.request<VideoAiJobDto>("POST", buildUrl("/api/admin/videos/{id}/reprocess", args), { ...options })
  }

  async grantAdminVideoMediaAccess(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("POST", buildUrl("/api/admin/videos/{id}/media-access", args), { ...options })
  }

  async uploadVideo(args: { query?: { "caption"?: string; "category"?: string; "tags"?: string } } = {} as { query?: { "caption"?: string; "category"?: string; "tags"?: string } }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("POST", buildUrl("/api/admin/videos/upload", args), { ...options })
  }

  async getManualUploads(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<UploadList> {
    return this.request<UploadList>("GET", buildUrl("/api/admin/videos/upload-queue", {}), { ...options })
  }

  async queueManualUpload(args: { query?: { "requestId": string; "caption"?: string } } = {} as { query?: { "requestId": string; "caption"?: string } }, options: RequestOptions = {}): Promise<UploadTicket> {
    return this.request<UploadTicket>("POST", buildUrl("/api/admin/videos/upload-queue", args), { ...options })
  }

  async bulkDeleteVideos(args: { body: BulkVideoIdsRequest } = {} as { body: BulkVideoIdsRequest }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("POST", buildUrl("/api/admin/videos/bulk-delete", {}), { ...options, body: args.body })
  }

  async analyzeVideosWithAi(args: { body: AiAnalyzeVideosRequest } = {} as { body: AiAnalyzeVideosRequest }, options: RequestOptions = {}): Promise<VideoAiJobDto> {
    return this.request<VideoAiJobDto>("POST", buildUrl("/api/admin/videos/ai-analyze", {}), { ...options, body: args.body })
  }

  async enqueueUnprocessed(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<VideoAiJobDto>> {
    return this.request<Array<VideoAiJobDto>>("POST", buildUrl("/api/admin/videos/ai-analyze/unprocessed", {}), { ...options })
  }

  async retryAiFailures(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<VideoAiJobDto>> {
    return this.request<Array<VideoAiJobDto>>("POST", buildUrl("/api/admin/videos/ai-analyze/retry-failed", {}), { ...options })
  }

  async resolveVideoReport(args: { path: { "id": number; "action": string }; body: ResolveReportRequest } = {} as { path: { "id": number; "action": string }; body: ResolveReportRequest }, options: RequestOptions = {}): Promise<Record<string, string>> {
    return this.request<Record<string, string>>("POST", buildUrl("/api/admin/reports/{id}/{action}", args), { ...options, body: args.body })
  }

  async restoreReportedVideo(args: { path: { "id": number }; body: ResolveReportRequest } = {} as { path: { "id": number }; body: ResolveReportRequest }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("POST", buildUrl("/api/admin/reports/{id}/restore", args), { ...options, body: args.body })
  }

  async list(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<InvitationDto>> {
    return this.request<Array<InvitationDto>>("GET", buildUrl("/api/admin/invitations", {}), { ...options })
  }

  async create(args: { body: CreateInvitationRequest } = {} as { body: CreateInvitationRequest }, options: RequestOptions = {}): Promise<CreatedInvitationDto> {
    return this.request<CreatedInvitationDto>("POST", buildUrl("/api/admin/invitations", {}), { ...options, body: args.body })
  }

  async revoke(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<InvitationDto> {
    return this.request<InvitationDto>("POST", buildUrl("/api/admin/invitations/{id}/revoke", args), { ...options })
  }

  async runTelegramImport(args: { body: TelegramImportRequest } = {} as { body: TelegramImportRequest }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("POST", buildUrl("/api/admin/import/telegram", {}), { ...options, body: args.body })
  }

  async runTelegramImport_1(args: { body: TelegramImportRequest } = {} as { body: TelegramImportRequest }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("POST", buildUrl("/api/admin/telegram/import", {}), { ...options, body: args.body })
  }

  async updateVideoMetadata(args: { path: { "id": number }; body: UpdateVideoMetaRequest } = {} as { path: { "id": number }; body: UpdateVideoMetaRequest }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("PATCH", buildUrl("/api/admin/videos/{id}", args), { ...options, body: args.body })
  }

  async deleteVideo(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("DELETE", buildUrl("/api/admin/videos/{id}", args), { ...options })
  }

  async updateVideoStatus(args: { path: { "id": number }; body: UpdateVideoStatusRequest } = {} as { path: { "id": number }; body: UpdateVideoStatusRequest }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("PATCH", buildUrl("/api/admin/videos/{id}/status", args), { ...options, body: args.body })
  }

  async bulkUpdateVideoMetadata(args: { body: BulkVideoMetaRequest } = {} as { body: BulkVideoMetaRequest }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("PATCH", buildUrl("/api/admin/videos/bulk-meta", {}), { ...options, body: args.body })
  }

  async updateUserRole(args: { path: { "id": number }; body: UpdateUserRoleRequest } = {} as { path: { "id": number }; body: UpdateUserRoleRequest }, options: RequestOptions = {}): Promise<AdminUserDto> {
    return this.request<AdminUserDto>("PATCH", buildUrl("/api/admin/users/{id}/role", args), { ...options, body: args.body })
  }

  async getVideoById(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<VideoDto> {
    return this.request<VideoDto>("GET", buildUrl("/api/videos/{id}", args), { ...options })
  }

  async getVideoThumbnailSheet(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<unknown> {
    return this.request<unknown>("GET", buildUrl("/api/videos/{id}/thumbnail-sheet", args), { ...options })
  }

  async getVideoPreview(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<unknown> {
    return this.request<unknown>("GET", buildUrl("/api/videos/{id}/preview", args), { ...options })
  }

  async getVideoFile(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<unknown> {
    return this.request<unknown>("GET", buildUrl("/api/videos/{id}/file", args), { ...options })
  }

  async getVideosByTag(args: { query?: { "tag": string; "limit"?: number } } = {} as { query?: { "tag": string; "limit"?: number } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/tag", args), { ...options })
  }

  async searchVideos(args: { query?: { "q"?: string; "category"?: string; "tag"?: string; "sort"?: string; "strict"?: boolean; "metadataOnly"?: boolean; "searchId"?: string; "page"?: number; "size"?: number } } = {} as { query?: { "q"?: string; "category"?: string; "tag"?: string; "sort"?: string; "strict"?: boolean; "metadataOnly"?: boolean; "searchId"?: string; "page"?: number; "size"?: number } }, options: RequestOptions = {}): Promise<VideoPageDto> {
    return this.request<VideoPageDto>("GET", buildUrl("/api/videos/search", args), { ...options })
  }

  async getPersonalFeed(args: { query?: { "limit"?: number; "excludeIds"?: string } } = {} as { query?: { "limit"?: number; "excludeIds"?: string } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/recommended", args), { ...options })
  }

  async getPopularVideos(args: { query?: { "limit"?: number } } = {} as { query?: { "limit"?: number } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/popular", args), { ...options })
  }

  async getLibraryPage(args: { path: { "section": string }; query?: { "limit"?: number; "cursor"?: string } } = {} as { path: { "section": string }; query?: { "limit"?: number; "cursor"?: string } }, options: RequestOptions = {}): Promise<LibraryPage> {
    return this.request<LibraryPage>("GET", buildUrl("/api/videos/library/{section}", args), { ...options })
  }

  async getLatestVideos(args: { query?: { "limit"?: number; "afterId"?: number } } = {} as { query?: { "limit"?: number; "afterId"?: number } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/latest", args), { ...options })
  }

  async getWatchHistory(args: { query?: { "limit"?: number } } = {} as { query?: { "limit"?: number } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/history", args), { ...options })
  }

  async getVideoFeed(args: { query?: { "limit"?: number } } = {} as { query?: { "limit"?: number } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/feed", args), { ...options })
  }

  async getFavoriteVideos(args: { query?: { "limit"?: number } } = {} as { query?: { "limit"?: number } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/favorites", args), { ...options })
  }

  async getContinueWatchingVideos(args: { query?: { "limit"?: number } } = {} as { query?: { "limit"?: number } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/continue-watching", args), { ...options })
  }

  async getVideosByCategory(args: { query?: { "category": string; "limit"?: number } } = {} as { query?: { "category": string; "limit"?: number } }, options: RequestOptions = {}): Promise<Array<VideoDto>> {
    return this.request<Array<VideoDto>>("GET", buildUrl("/api/videos/category", args), { ...options })
  }

  async learned(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<string>> {
    return this.request<Array<string>>("GET", buildUrl("/api/me/interests/learned", {}), { ...options })
  }

  async getSessions(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<SessionDto>> {
    return this.request<Array<SessionDto>>("GET", buildUrl("/api/auth/sessions", {}), { ...options })
  }

  async revokeOtherSessions(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("DELETE", buildUrl("/api/auth/sessions", {}), { ...options })
  }

  async getCurrentUser(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<CurrentUserDto> {
    return this.request<CurrentUserDto>("GET", buildUrl("/api/auth/me", {}), { ...options })
  }

  async deleteOwnAccount(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("DELETE", buildUrl("/api/auth/me", {}), { ...options })
  }

  async factorStatus(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Record<string, boolean>> {
    return this.request<Record<string, boolean>>("GET", buildUrl("/api/auth/factor", {}), { ...options })
  }

  async accessMode(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<AccessModeDto> {
    return this.request<AccessModeDto>("GET", buildUrl("/api/auth/access-mode", {}), { ...options })
  }

  async getAdminVideos(args: { query?: { "status"?: string; "issue"?: string; "page"?: number; "size"?: number } } = {} as { query?: { "status"?: string; "issue"?: string; "page"?: number; "size"?: number } }, options: RequestOptions = {}): Promise<VideoPageDto> {
    return this.request<VideoPageDto>("GET", buildUrl("/api/admin/videos", args), { ...options })
  }

  async getVideoReportReasons(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<Array<AdminStatItemDto>> {
    return this.request<Array<AdminStatItemDto>>("GET", buildUrl("/api/admin/videos/{id}/report-reasons", args), { ...options })
  }

  async getVideoAiJob(args: { path: { "jobId": string } } = {} as { path: { "jobId": string } }, options: RequestOptions = {}): Promise<VideoAiJobDto> {
    return this.request<VideoAiJobDto>("GET", buildUrl("/api/admin/videos/ai-jobs/{jobId}", args), { ...options })
  }

  async getAdminUsers(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<AdminUserDto>> {
    return this.request<Array<AdminUserDto>>("GET", buildUrl("/api/admin/users", {}), { ...options })
  }

  async accountAudit(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<AccountAudit>> {
    return this.request<Array<AccountAudit>>("GET", buildUrl("/api/admin/users/audit", {}), { ...options })
  }

  async getSystemDiagnostics(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<SystemDiagnosticsDto> {
    return this.request<SystemDiagnosticsDto>("GET", buildUrl("/api/admin/system", {}), { ...options })
  }

  async getAdminStats(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<AdminStatsDto> {
    return this.request<AdminStatsDto>("GET", buildUrl("/api/admin/stats", {}), { ...options })
  }

  async getViewsByDay(args: { query?: { "days"?: number } } = {} as { query?: { "days"?: number } }, options: RequestOptions = {}): Promise<Array<DailyStatDto>> {
    return this.request<Array<DailyStatDto>>("GET", buildUrl("/api/admin/stats/views-by-day", args), { ...options })
  }

  async getUsersByDay(args: { query?: { "days"?: number } } = {} as { query?: { "days"?: number } }, options: RequestOptions = {}): Promise<Array<UserDailyStatDto>> {
    return this.request<Array<UserDailyStatDto>>("GET", buildUrl("/api/admin/stats/users-by-day", args), { ...options })
  }

  async getCategoryAnalytics(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Array<CategoryAnalyticsDto>> {
    return this.request<Array<CategoryAnalyticsDto>>("GET", buildUrl("/api/admin/stats/categories", {}), { ...options })
  }

  async getVideoReports(args: { query?: { "status"?: string } } = {} as { query?: { "status"?: string } }, options: RequestOptions = {}): Promise<Array<AdminVideoReportDto>> {
    return this.request<Array<AdminVideoReportDto>>("GET", buildUrl("/api/admin/reports", args), { ...options })
  }

  async getAdminVideoThumbnailSheet(args: { path: { "id": number }; query?: { "grant": string } } = {} as { path: { "id": number }; query?: { "grant": string } }, options: RequestOptions = {}): Promise<unknown> {
    return this.request<unknown>("GET", buildUrl("/api/admin/media/{id}/thumbnail-sheet", args), { ...options })
  }

  async getAdminVideoPreview(args: { path: { "id": number }; query?: { "grant": string } } = {} as { path: { "id": number }; query?: { "grant": string } }, options: RequestOptions = {}): Promise<unknown> {
    return this.request<unknown>("GET", buildUrl("/api/admin/media/{id}/preview", args), { ...options })
  }

  async getAdminVideoFile(args: { path: { "id": number }; query?: { "grant": string } } = {} as { path: { "id": number }; query?: { "grant": string } }, options: RequestOptions = {}): Promise<unknown> {
    return this.request<unknown>("GET", buildUrl("/api/admin/media/{id}/file", args), { ...options })
  }

  async getTelegramImporterHealth(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("GET", buildUrl("/api/admin/import/telegram/health", {}), { ...options })
  }

  async getAdminAiStatus(args: Record<string, never> = {} as Record<string, never>, options: RequestOptions = {}): Promise<AdminAiStatusDto> {
    return this.request<AdminAiStatusDto>("GET", buildUrl("/api/admin/ai/status", {}), { ...options })
  }

  async removeVideoFromHistory(args: { path: { "id": number }; query?: { "historyGeneration"?: number } } = {} as { path: { "id": number }; query?: { "historyGeneration"?: number } }, options: RequestOptions = {}): Promise<Record<string, unknown>> {
    return this.request<Record<string, unknown>>("DELETE", buildUrl("/api/videos/{id}/history", args), { ...options })
  }

  async revokeSession(args: { path: { "id": string } } = {} as { path: { "id": string } }, options: RequestOptions = {}): Promise<void> {
    return this.request<void>("DELETE", buildUrl("/api/auth/sessions/{id}", args), { ...options })
  }

  async deleteUser(args: { path: { "id": number } } = {} as { path: { "id": number } }, options: RequestOptions = {}): Promise<Record<string, string>> {
    return this.request<Record<string, string>>("DELETE", buildUrl("/api/admin/users/{id}", args), { ...options })
  }
}

export const apiClient = new ApiClient()
