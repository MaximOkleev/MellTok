package com.tgfeed.dto

import java.time.Instant

data class VideoDto(
    val id: Long,
    val url: String,
    val telegramMessageId: Long?,
    val caption: String?,
    val views: Long,
    val likes: Long,
    val likedByMe: Boolean = false,
    val viewedByMe: Boolean = false,
    val durationSec: Int?,
    val createdAt: Instant,
    val category: String?,
    val tags: String?
)

data class ImportVideoRequest(
    val telegramMessageId: Long?,
    val storedFileName: String,
    val originalFileName: String? = null,
    val sourceChatId: String? = null,
    val sizeBytes: Long? = null,
    val durationSec: Int? = null,
    val caption: String? = null
)

data class ImportVideoResponse(
    val saved: Boolean,
    val video: VideoDto
)

data class ViewRequest(
    val userKey: String? = null
)

data class SimpleResponse(
    val ok: Boolean,
    val message: String
)
