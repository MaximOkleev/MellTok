package com.melltok.service

import com.melltok.dto.VideoDto
import com.melltok.model.User
import com.melltok.model.UserRole
import com.melltok.model.Video
import com.melltok.model.VideoProgress
import com.melltok.model.VideoUserRevision
import com.melltok.repository.*
import org.springframework.stereotype.Service

data class VideoDtoContext(
    val admin: Boolean = false,
    val likedIds: Set<Long> = emptySet(),
    val viewedIds: Set<Long> = emptySet(),
    val favoriteIds: Set<Long> = emptySet(),
    val progressByVideoId: Map<Long, VideoProgress> = emptyMap(),
    val revisionsByVideoId: Map<Long, VideoUserRevision> = emptyMap(),
    val scores: Map<Long, VideoQualitySignals> = emptyMap()
)

@Service
class VideoMapperService(
    private val likes: VideoLikeRepository,
    private val views: VideoViewRepository,
    private val favorites: VideoFavoriteRepository,
    private val progress: VideoProgressRepository,
    private val revisions: VideoUserRevisionRepository,
    private val quality: VideoQualityService
) {
    fun toDtos(videos: List<Video>, user: User?, knownScores: Map<Long, VideoQualitySignals> = emptyMap()): List<VideoDto> {
        if (videos.isEmpty()) return emptyList()
        val ids = videos.mapNotNull { it.id }.distinct()
        val context = VideoDtoContext(
            admin = user?.role == UserRole.ADMIN,
            likedIds = user?.let { likes.findAllByUserIdAndVideoIdIn(it.id, ids).map { row -> row.videoId }.toSet() }.orEmpty(),
            viewedIds = user?.let { views.findAllByUserIdAndVideoIdIn(it.id, ids).map { row -> row.videoId }.toSet() }.orEmpty(),
            favoriteIds = user?.let { favorites.findAllByUserIdAndVideoIdIn(it.id, ids).map { row -> row.videoId }.toSet() }.orEmpty(),
            progressByVideoId = user?.let { progress.findAllByUserIdAndVideoIdIn(it.id, ids).associateBy { row -> row.videoId } }.orEmpty(),
            revisionsByVideoId = user?.let { revisions.findAllByUserIdAndVideoIdIn(it.id, ids).associateBy { row -> row.videoId } }.orEmpty(),
            scores = knownScores + quality.scores(videos.filterNot { it.id in knownScores })
        )
        return videos.map { toDto(it, context) }
    }

    fun toDto(video: Video, user: User?): VideoDto = toDtos(listOf(video), user).single()

    private fun toDto(video: Video, context: VideoDtoContext): VideoDto {
        val id = requireNotNull(video.id) { "Video id is null" }
        val row = context.progressByVideoId[id]
        val signals = context.scores[id]
        val favoritesCount = signals?.favorites ?: 0
        val reportsCount = signals?.reports ?: 0
        val progressDuration = row?.durationSec ?: video.durationSec
        return VideoDto(
            id = id,
            url = "/api/videos/$id/file",
            previewUrl = video.previewFileName?.let { "/api/videos/$id/preview" },
            thumbnailSheetUrl = video.thumbnailSheetFileName?.let { "/api/videos/$id/thumbnail-sheet" },
            telegramMessageId = video.telegramMessageId,
            sourceMessageUrl = video.sourceMessageUrl,
            caption = video.caption,
            views = video.views,
            likes = video.likes,
            favoritesCount = favoritesCount,
            reportsCount = reportsCount,
            rating = VideoScoring.rating(video.views, video.likes, favoritesCount, reportsCount),
            qualityScore = signals?.qualityScore ?: 0.0,
            likedByMe = id in context.likedIds,
            viewedByMe = id in context.viewedIds,
            favoriteByMe = id in context.favoriteIds,
            progressSec = row?.positionSec,
            historyGeneration = context.revisionsByVideoId[id]?.historyGeneration ?: 0,
            progressEventAtMs = context.revisionsByVideoId[id]?.progressEventAtMs,
            progressPercent = VideoScoring.progressPercent(row?.maxPositionSec, progressDuration),
            maxProgressSec = row?.maxPositionSec,
            watchedSec = row?.watchedSec,
            completed = row?.completed == true,
            durationSec = video.durationSec ?: row?.durationSec,
            category = video.category,
            tags = video.tags,
            status = video.status.name,
            processingStatus = video.processingStatus.name,
            aiConfidence = video.aiConfidence,
            aiStatus = video.aiStatus.name.takeIf { context.admin },
            aiError = video.aiError.takeIf { context.admin },
            categorySource = video.categorySource.name,
            tagsSource = video.tagsSource.name,
            createdAt = video.createdAt,
            uploadReview = video.uploadReview.takeIf { context.admin },
            uploadApprovedAt = video.uploadApprovedAt.takeIf { context.admin },
            similarVideoId = video.similarVideoId.takeIf { context.admin },
            uploadWidth = video.uploadWidth.takeIf { context.admin },
            uploadHeight = video.uploadHeight.takeIf { context.admin },
            sourceAuthor = video.sourceAuthor.takeIf { context.admin },
            publicationRights = video.publicationRights.takeIf { context.admin }
        )
    }
}
