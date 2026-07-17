package com.tgfeed.dto

import java.time.Instant
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin

data class VideoDto(
    val id: Long,
    val url: String,
    val previewUrl: String?,
    val thumbnailSheetUrl: String?,
    val thumbnailSheetColumns: Int = 10,
    val telegramMessageId: Long?,
    val sourceMessageUrl: String?,
    val caption: String?,
    val views: Long,
    val likes: Long,
    val favoritesCount: Long = 0,
    val reportsCount: Long = 0,
    val rating: Long = 0,
    val qualityScore: Double = 0.0,
    val likedByMe: Boolean = false,
    val viewedByMe: Boolean = false,
    val favoriteByMe: Boolean = false,
    val progressSec: Int? = null,
    val progressPercent: Int? = null,
    val maxProgressSec: Int? = null,
    val durationSec: Int?,
    val category: String?,
    val tags: String?,
    val status: String,
    val processingStatus: String,
    val aiConfidence: Double?,
    val categorySource: String,
    val tagsSource: String,
    val createdAt: Instant
)

data class ImportVideoRequest(
    val telegramMessageId: Long?,
    @field:NotBlank
    @field:Size(max = 255)
    val storedFileName: String,
    @field:Size(max = 255)
    val originalFileName: String? = null,
    @field:Size(max = 255)
    val sourceChatId: String? = null,
    @field:Size(max = 1000)
    val sourceMessageUrl: String? = null,
    @field:Min(0)
    val sizeBytes: Long? = null,
    @field:Min(1)
    @field:Max(86400)
    val durationSec: Int? = null,
    @field:Size(max = 2000)
    val caption: String? = null,
    @field:Size(max = 255)
    val previewFileName: String? = null,
    @field:Size(max = 255)
    val thumbnailSheetFileName: String? = null,
    @field:Size(max = 50)
    val category: String? = null,
    @field:Size(max = 500)
    val tags: String? = null,
    @field:Size(min = 64, max = 64)
    val fileHash: String? = null,
    @field:DecimalMin("0.0")
    @field:DecimalMax("1.0")
    val aiConfidence: Double? = null
)

data class ImportVideoResponse(
    val saved: Boolean,
    val video: VideoDto
)

data class ViewRequest(
    val userKey: String? = null
)

data class VideoProgressRequest(
    @field:Min(0)
    @field:Max(86400)
    val positionSec: Int,
    @field:Min(1)
    @field:Max(86400)
    val durationSec: Int? = null
)

data class ReportVideoRequest(
    @field:NotBlank
    @field:Size(max = 200)
    val reason: String
)

data class SimpleResponse(
    val ok: Boolean,
    val message: String
)

data class BulkVideoIdsRequest(
    @field:Size(min = 1, max = 100)
    val ids: List<Long>
)

data class BulkVideoMetaRequest(
    @field:Size(min = 1, max = 100)
    val ids: List<Long>,
    @field:Size(max = 50)
    val category: String? = null,
    @field:Size(max = 30)
    val tagToAdd: String? = null,
    @field:Size(max = 30)
    val tagToRemove: String? = null,
    val status: String? = null
)

data class AiAnalyzeVideosRequest(
    @field:Size(min = 1, max = 100)
    val ids: List<Long>
)

data class VideoPageDto(
    val items: List<VideoDto>,
    val page: Int,
    val size: Int,
    val total: Long,
    val hasMore: Boolean
)

data class ImportRunReportRequest(
    @field:NotBlank val mode: String,
    @field:Min(0) val downloaded: Int = 0,
    @field:Min(0) val registered: Int = 0,
    @field:Min(0) val skipped: Int = 0,
    @field:Min(0) val errors: Int = 0,
    @field:Min(0) val previewed: Int = 0
)
