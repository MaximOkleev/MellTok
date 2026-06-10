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
    val tags: String?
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
    val controversialVideos: List<AdminTopVideoDto>
)
