package com.tgfeed.dto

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
    val quickExitRatePercent: Double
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
    val controversialVideos: List<AdminTopVideoDto>,
    val retention: RetentionStatsDto,
    val importStats: ImportStatsDto,
    val problems: ProblemVideoSummaryDto
)
