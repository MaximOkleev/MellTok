package com.melltok.service

import com.melltok.model.MetadataSource
import com.melltok.model.Video
import com.melltok.model.VideoProcessingStatus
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
    val thumbnailSheetFileName: String?
)

data class VideoAiResult(
    val id: Long,
    val category: String?,
    val tags: String?,
    val confidence: Double?,
    val previewFileName: String?,
    val thumbnailSheetFileName: String?,
    val durationSec: Int?
)

data class VideoAiCompletion(val videos: List<Video>, val updated: Int)

@Service
class VideoAiStateService(
    private val videos: VideoRepository,
    private val files: VideoFileService
) {
    @Transactional
    fun start(videoIds: List<Long>): List<VideoAiTarget> {
        val rows = videos.findAllById(videoIds.distinct().take(100))
            .filter { it.status != VideoStatus.DELETED }
        rows.forEach {
            it.processingStatus = VideoProcessingStatus.PROCESSING
            it.lastProcessingError = null
            it.updatedAt = Instant.now()
        }
        videos.saveAll(rows)
        return rows.map {
            VideoAiTarget(
                id = requireNotNull(it.id),
                telegramMessageId = it.telegramMessageId,
                storedFileName = it.storedFileName,
                previewFileName = it.previewFileName,
                thumbnailSheetFileName = it.thumbnailSheetFileName
            )
        }
    }

    @Transactional
    fun complete(videoIds: List<Long>, results: List<VideoAiResult>): VideoAiCompletion {
        val rows = videos.findAllById(videoIds).filter { it.status != VideoStatus.DELETED }
        val byId = results.associateBy { it.id }
        var updated = 0
        rows.forEach { video ->
            val result = byId[video.id]
            if (result == null) {
                video.processingStatus = VideoProcessingStatus.FAILED
                video.lastProcessingError = "Importer returned no result"
                return@forEach
            }
            val confidence = result.confidence?.coerceIn(0.0, 1.0)
            if (video.categorySource != MetadataSource.MANUAL) {
                video.category = MetadataNormalizer.category(result.category, confidence)
                video.categorySource = MetadataSource.AI
            }
            if (video.tagsSource != MetadataSource.MANUAL) {
                video.tags = MetadataNormalizer.tags(result.tags)
                video.tagsSource = MetadataSource.AI
            }
            result.previewFileName?.takeIf { it.isNotBlank() }?.let {
                files.resolveExisting(it)
                video.previewFileName = it
            }
            result.thumbnailSheetFileName?.takeIf { it.isNotBlank() }?.let {
                files.resolveExisting(it)
                video.thumbnailSheetFileName = it
            }
            result.durationSec?.takeIf { it > 0 }?.let { video.durationSec = it }
            video.aiConfidence = confidence
            video.processingStatus = VideoProcessingStatus.READY
            video.lastProcessingError = null
            video.updatedAt = Instant.now()
            updated++
        }
        return VideoAiCompletion(videos.saveAll(rows), updated)
    }

    @Transactional
    fun fail(videoIds: List<Long>, error: String) {
        val rows = videos.findAllById(videoIds).filter {
            it.status != VideoStatus.DELETED && it.processingStatus == VideoProcessingStatus.PROCESSING
        }
        rows.forEach {
            it.processingStatus = VideoProcessingStatus.FAILED
            it.lastProcessingError = error.take(2000)
            it.updatedAt = Instant.now()
        }
        videos.saveAll(rows)
    }
}
