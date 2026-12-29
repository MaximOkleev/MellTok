package com.melltok.service

import com.melltok.model.MetadataSource
import com.melltok.model.Video
import com.melltok.model.VideoAiStatus
import com.melltok.model.VideoStatus
import com.melltok.repository.VideoRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

data class VideoAiTarget(
    val id: Long,
    val telegramMessageId: Long?,
    val storedFileName: String,
    val previewFileName: String?,
    val thumbnailSheetFileName: String?,
    val fileHash: String? = null,
    val sizeBytes: Long? = null,
    val reviewRequired: Boolean = false
)

data class VideoAiResult(
    val id: Long,
    val category: String?,
    val tags: String?,
    val confidence: Double?,
    val previewFileName: String?,
    val thumbnailSheetFileName: String?,
    val durationSec: Int?,
    val aiStatus: String? = null,
    val aiError: String? = null,
    val contentReview: String? = null
)

internal fun analysisStatus(status: String?, error: String?, category: String?): VideoAiStatus = when {
    !error.isNullOrBlank() || (status != null && status !in setOf("READY", "UNKNOWN")) -> VideoAiStatus.FAILED
    status == "UNKNOWN" || category == null || category == "Другое" -> VideoAiStatus.UNKNOWN
    else -> VideoAiStatus.READY
}

internal fun aiErrorCode(error: String?): String? = error?.takeIf { it.matches(Regex("[a-zA-Z][a-zA-Z0-9_]{0,63}")) }

internal fun analysisError(status: VideoAiStatus, error: String?): String? =
    if (status == VideoAiStatus.FAILED) aiErrorCode(error) ?: "analysis_failed" else null

data class VideoAiCompletion(val videos: List<Video>, val updated: Int)

@Service
class VideoAiStateService(
    private val videos: VideoRepository,
    private val files: VideoFileService
) {
    @Transactional
    fun start(videoIds: List<Long>): List<VideoAiTarget> {
        val rows = videos.lockAllByIdIn(videoIds.distinct().take(100))
            .filter { it.status != VideoStatus.DELETED }
        rows.forEach {
            it.aiStatus = VideoAiStatus.RUNNING
            it.aiError = null
            it.updatedAt = Instant.now()
        }
        videos.saveAll(rows)
        return rows.map {
            VideoAiTarget(
                id = requireNotNull(it.id),
                telegramMessageId = it.telegramMessageId,
                storedFileName = it.storedFileName,
                previewFileName = it.previewFileName,
                thumbnailSheetFileName = it.thumbnailSheetFileName,
                fileHash = it.fileHash,
                sizeBytes = it.sizeBytes,
                reviewRequired = it.uploadReview != null && it.uploadApprovedAt == null
            )
        }
    }

    @Transactional
    fun complete(videoIds: List<Long>, results: List<VideoAiResult>): VideoAiCompletion {
        val rows = videos.lockAllByIdIn(videoIds).filter { it.status != VideoStatus.DELETED && it.aiStatus == VideoAiStatus.RUNNING }
        val byId = results.associateBy { it.id }
        var updated = 0
        rows.forEach { video ->
            val result = byId[video.id]
            if (result == null) {
                video.aiStatus = VideoAiStatus.FAILED
                video.aiError = "missing_result"
                video.updatedAt = Instant.now()
                return@forEach
            }
            val confidence = result.confidence?.coerceIn(0.0, 1.0)
            val category = MetadataNormalizer.category(result.category, confidence)
            video.aiStatus = analysisStatus(result.aiStatus, result.aiError, category)
            video.aiError = analysisError(video.aiStatus, result.aiError)
            if (video.aiStatus == VideoAiStatus.READY) {
                if (video.categorySource != MetadataSource.MANUAL) {
                    video.category = category
                    video.categorySource = MetadataSource.AI
                    video.aiConfidence = confidence
                }
                if (video.tagsSource != MetadataSource.MANUAL) {
                    MetadataNormalizer.tags(result.tags)?.let { tags ->
                        video.tags = tags
                        video.tagsSource = MetadataSource.AI
                    }
                }
            }
            if (video.uploadReview != null && video.uploadApprovedAt == null && result.contentReview in reviewCodes)
                video.uploadReview = result.contentReview
            // Media regeneration is independent of the model's availability.
            result.previewFileName?.takeIf { it.isNotBlank() }?.let {
                files.resolveExisting(it)
                video.previewFileName = it
            }
            result.thumbnailSheetFileName?.takeIf { it.isNotBlank() }?.let {
                files.resolveExisting(it)
                video.thumbnailSheetFileName = it
            }
            result.durationSec?.takeIf { it > 0 && video.uploadReview == null }?.let { video.durationSec = it }
            video.updatedAt = Instant.now()
            if (video.aiStatus == VideoAiStatus.READY) updated++
        }
        return VideoAiCompletion(videos.saveAll(rows), updated)
    }

    @Transactional
    fun fail(videoIds: List<Long>, error: String) {
        val rows = videos.lockAllByIdIn(videoIds).filter {
            it.status != VideoStatus.DELETED && it.aiStatus in setOf(VideoAiStatus.PENDING, VideoAiStatus.RUNNING)
        }
        rows.forEach {
            it.aiStatus = VideoAiStatus.FAILED
            it.aiError = analysisError(it.aiStatus, error)
            it.updatedAt = Instant.now()
        }
        videos.saveAll(rows)
    }
}
