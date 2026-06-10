package com.tgfeed.dto

import java.time.Instant

data class VideoDto(
    val id: Long,
    val url: String,
    val previewUrl: String?,
    val telegramMessageId: Long?,
    val caption: String?,
    val views: Long,
    val likes: Long,
    val favoritesCount: Long = 0,
    val reportsCount: Long = 0,
    val rating: Long = 0,
    val likedByMe: Boolean = false,
    val viewedByMe: Boolean = false,
    val favoriteByMe: Boolean = false,
    val progressSec: Int? = null,
    val progressPercent: Int? = null,
    val durationSec: Int?,
    val category: String?,
    val tags: String?,
    val createdAt: Instant
)

data class ImportVideoRequest(
    val telegramMessageId: Long?,
    val storedFileName: String,
    val originalFileName: String? = null,
    val sourceChatId: String? = null,
    val sizeBytes: Long? = null,
    val durationSec: Int? = null,
    val caption: String? = null,
    val previewFileName: String? = null,
    val category: String? = null,
    val tags: String? = null
)

data class ImportVideoResponse(
    val saved: Boolean,
    val video: VideoDto
)

data class ViewRequest(
    val userKey: String? = null
)

data class VideoProgressRequest(
    val positionSec: Int,
    val durationSec: Int? = null
)

data class ReportVideoRequest(
    val reason: String
)

data class SimpleResponse(
    val ok: Boolean,
    val message: String
)

data class BulkVideoIdsRequest(
    val ids: List<Long>
)

data class BulkVideoMetaRequest(
    val ids: List<Long>,
    val category: String? = null,
    val tagToAdd: String? = null
)

data class AiAnalyzeVideosRequest(
    val ids: List<Long>
)
