import { type VideoDto as Video } from '../api/video-api'

export type StatItem = {
  name: string
  total: number
}

export type TopVideoStat = {
  id: number
  caption: string | null
  previewUrl: string | null
  views: number
  likes: number
  favorites?: number
  reports?: number
  rating?: number
  qualityScore?: number
  category: string | null
  tags: string | null
}

export type AdminStats = {
  videos: number
  users: number
  views: number
  likes: number
  favorites?: number
  reports?: number
  newVideosToday?: number
  newVideosWeek?: number
  avgDurationSec?: number
  avgLikesPerVideo?: number
  topCategories?: StatItem[]
  topTags?: StatItem[]
  topByViews?: TopVideoStat[]
  topByLikes?: TopVideoStat[]
  topByRating?: TopVideoStat[]
  topByFavorites?: TopVideoStat[]
  topByQuality?: TopVideoStat[]
  controversialVideos?: TopVideoStat[]
  retention?: {
    averageProgressPercent: number
    completionRatePercent: number
    quickExitRatePercent: number
    d1Percent?: number
    d7Percent?: number
    d30Percent?: number
    cohorts?: { cohortDate: string; users: number; d1Percent: number; d7Percent: number; d30Percent: number }[]
  }
  activity?: { dau: number; wau: number; mau: number }
  sessions?: { sessions: number; averageDurationSec: number; videosPerSession: number }
  conversions?: {
    firstLikeUserPercent: number
    openedFavoritesUserPercent: number
    impressionToViewPercent: number
    viewToLikePercent: number
  }
  skips?: { first1Sec: number; first3Sec: number; first5Sec: number }
  funnel?: {
    shown: number
    playbackStarted: number
    watched25: number
    watched50: number
    watched90: number
    liked: number
    favorited: number
  }
  categoryWatchTime?: { name: string; averageWatchTimeSec: number; totalWatchTimeSec: number }[]
  recommendationQuality?: {
    newUserViewToLikePercent: number
    returningUserViewToLikePercent: number
    newUserCompletionPercent: number
    returningUserCompletionPercent: number
  }
  searchAnalytics?: {
    emptySearchPercent: number
    topZeroResultQueries: StatItem[]
  }
  importStats?: {
    downloaded: number
    registered: number
    duplicates: number
    errors: number
    previewed: number
    withoutPreview: number
    withoutCategory: number
    withoutTags: number
  }
  problems?: {
    withoutPreview: number
    withoutDuration: number
    withoutCategory: number
    withoutTags: number
    quarantined: number
    failedProcessing: number
  }
}

export type StorageState = {
  usedBytes: number
  reservedBytes: number
  minFreeBytes: number
  availableBytes: number
  pauseReason: 'quota' | 'disk_reserve' | null
}

export type SystemDiagnostics = {
  backup: { status: string; message?: string | null }
  integrity: { status: string; message?: string | null }
  backend: { status: string; message?: string | null }
  database: { status: string; message?: string | null }
  importer: { status: string; message?: string | null }
  ollama: { status: string; message?: string | null }
  storage: StorageState & {
    directory: string
    usableBytes: number
    totalBytes: number
    configuredMaxBytes: number
    fileCount: number
    databaseVideoCount: number
    orphanFiles: number
    missingFiles: number
  }
  observability: {
    avgImportSeconds: number
    avgFfmpegSeconds: number
    avgAiSeconds: number
    frequentErrors: StatItem[]
    diskFillBytesPerDay: number
    storageExhaustionDate: string | null
  }
}

export type AiJobResult = {
  videoIds: number[]
  id: string
  status: string
  updated: number
  attempts: number
  error?: string | null
  videos: Video[]
}

export type TelegramImportResult = Partial<StorageState> & {
  pausedJobs?: number
  requiredBytes?: number
  status?: string
  chatConfigured?: boolean
  mode?: string
  limit?: number
  downloaded?: number
  registered?: number
  skipped?: number
  previewed?: number
  errors?: number
  errorDetails?: string[]
  error?: string
  type?: string
}
