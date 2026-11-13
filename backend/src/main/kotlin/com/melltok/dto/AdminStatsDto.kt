package com.melltok.dto

data class AdminStatItemDto(
    val name: String,
    val total: Long
)

data class AdminTopVideoDto(
    val id: Long,
    val caption: String?,
    val previewUrl: String?,
    val views: Long,
    val likes: Long,
    val favorites: Long = 0,
    val reports: Long = 0,
    val rating: Long = 0,
    val qualityScore: Double = 0.0,
    val category: String?,
    val tags: String?,
    val status: String = "ACTIVE"
)

data class DailyStatDto(
    val date: String,
    val total: Long
)

data class UserDailyStatDto(
    val date: String,
    val registrations: Long,
    val activeUsers: Long = 0
)

data class RetentionStatsDto(
    val averageProgressPercent: Double,
    val completionRatePercent: Double,
    val quickExitRatePercent: Double,
    val d1Percent: Double = 0.0,
    val d7Percent: Double = 0.0,
    val d30Percent: Double = 0.0,
    val cohorts: List<CohortRetentionDto> = emptyList()
)

data class ProductActivityDto(
    val dau: Long,
    val wau: Long,
    val mau: Long
)

data class SessionStatsDto(
    val sessions: Long,
    val averageDurationSec: Double,
    val videosPerSession: Double
)

data class CohortRetentionDto(
    val cohortDate: String,
    val users: Long,
    val d1Percent: Double,
    val d7Percent: Double,
    val d30Percent: Double
)

data class ProductConversionDto(
    val firstLikeUserPercent: Double,
    val openedFavoritesUserPercent: Double,
    val impressionToViewPercent: Double,
    val viewToLikePercent: Double
)

data class SkipStatsDto(
    val first1Sec: Long,
    val first3Sec: Long,
    val first5Sec: Long
)

data class FunnelStatsDto(
    val shown: Long,
    val playbackStarted: Long,
    val watched25: Long,
    val watched50: Long,
    val watched90: Long,
    val liked: Long,
    val favorited: Long
)

data class CategoryWatchTimeDto(
    val name: String,
    val averageWatchTimeSec: Double,
    val totalWatchTimeSec: Long
)

data class RecommendationQualityDto(
    val newUserViewToLikePercent: Double,
    val returningUserViewToLikePercent: Double,
    val newUserCompletionPercent: Double,
    val returningUserCompletionPercent: Double
)

data class SearchAnalyticsDto(
    val emptySearchPercent: Double,
    val topZeroResultQueries: List<AdminStatItemDto>
)

data class CategoryAnalyticsDto(
    val name: String,
    val videos: Long,
    val views: Long,
    val likes: Long,
    val favorites: Long,
    val reports: Long,
    val averageRating: Double,
    val averageProgressPercent: Double
)

data class ImportStatsDto(
    val downloaded: Long,
    val registered: Long,
    val duplicates: Long,
    val errors: Long,
    val previewed: Long,
    val withoutPreview: Long,
    val withoutCategory: Long,
    val withoutTags: Long
)

data class ProblemVideoSummaryDto(
    val withoutPreview: Long,
    val withoutDuration: Long,
    val withoutCategory: Long,
    val withoutTags: Long,
    val quarantined: Long,
    val failedProcessing: Long
)

data class AdminStatsDto(
    val videos: Long,
    val users: Long,
    val views: Long,
    val likes: Long,
    val favorites: Long,
    val reports: Long,
    val newVideosToday: Long,
    val newVideosWeek: Long,
    val avgDurationSec: Double,
    val avgLikesPerVideo: Double,
    val topCategories: List<AdminStatItemDto>,
    val topTags: List<AdminStatItemDto>,
    val topByViews: List<AdminTopVideoDto>,
    val topByLikes: List<AdminTopVideoDto>,
    val topByRating: List<AdminTopVideoDto>,
    val topByFavorites: List<AdminTopVideoDto>,
    val topByQuality: List<AdminTopVideoDto>,
    val controversialVideos: List<AdminTopVideoDto>,
    val retention: RetentionStatsDto,
    val activity: ProductActivityDto,
    val sessions: SessionStatsDto,
    val conversions: ProductConversionDto,
    val skips: SkipStatsDto,
    val funnel: FunnelStatsDto,
    val categoryWatchTime: List<CategoryWatchTimeDto>,
    val recommendationQuality: RecommendationQualityDto,
    val searchAnalytics: SearchAnalyticsDto,
    val importStats: ImportStatsDto,
    val problems: ProblemVideoSummaryDto
)
