package com.tgfeed.service

import com.tgfeed.dto.VideoDto
import com.tgfeed.model.User
import com.tgfeed.model.Video
import com.tgfeed.model.VideoProgress
import com.tgfeed.model.VideoReportStatus
import com.tgfeed.repository.*
import org.springframework.stereotype.Service

data class VideoDtoContext(
    val likedIds: Set<Long> = emptySet(),
    val viewedIds: Set<Long> = emptySet(),
    val favoriteIds: Set<Long> = emptySet(),
    val progressByVideoId: Map<Long, VideoProgress> = emptyMap(),
    val favoriteCounts: Map<Long, Long> = emptyMap(),
    val reportCounts: Map<Long, Long> = emptyMap()
)

@Service
class VideoMapperService(
    private val likes: VideoLikeRepository,
    private val views: VideoViewRepository,
    private val favorites: VideoFavoriteRepository,
    private val progress: VideoProgressRepository,
    private val reports: VideoReportRepository
) {
    fun toDtos(videos: List<Video>, user: User?): List<VideoDto> {
        if (videos.isEmpty()) return emptyList()
        val ids = videos.mapNotNull { it.id }.distinct()
        val context = VideoDtoContext(
            likedIds = user?.let { likes.findAllByUserIdAndVideoIdIn(it.id, ids).map { row -> row.videoId }.toSet() }.orEmpty(),
            viewedIds = user?.let { views.findAllByUserIdAndVideoIdIn(it.id, ids).map { row -> row.videoId }.toSet() }.orEmpty(),
            favoriteIds = user?.let { favorites.findAllByUserIdAndVideoIdIn(it.id, ids).map { row -> row.videoId }.toSet() }.orEmpty(),
            progressByVideoId = user?.let { progress.findAllByUserIdAndVideoIdIn(it.id, ids).associateBy { row -> row.videoId } }.orEmpty(),
            favoriteCounts = favorites.countsByVideoIds(ids).associate { it.videoId to it.total },
            reportCounts = reports.countsByVideoIdsAndStatus(ids, VideoReportStatus.OPEN).associate { it.videoId to it.total }
        )
        return videos.map { toDto(it, context) }
    }

    fun toDto(video: Video, user: User?): VideoDto = toDtos(listOf(video), user).single()

    private fun toDto(video: Video, context: VideoDtoContext): VideoDto {
        val id = requireNotNull(video.id) { "Video id is null" }
        val row = context.progressByVideoId[id]
        val favoritesCount = context.favoriteCounts[id] ?: 0
        val reportsCount = context.reportCounts[id] ?: 0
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
            likedByMe = id in context.likedIds,
            viewedByMe = id in context.viewedIds,
            favoriteByMe = id in context.favoriteIds,
            progressSec = row?.positionSec,
            progressPercent = VideoScoring.progressPercent(row?.maxPositionSec, progressDuration),
            maxProgressSec = row?.maxPositionSec,
            durationSec = video.durationSec ?: row?.durationSec,
            category = video.category,
            tags = video.tags,
            status = video.status.name,
            processingStatus = video.processingStatus.name,
            aiConfidence = video.aiConfidence,
            categorySource = video.categorySource.name,
            tagsSource = video.tagsSource.name,
            createdAt = video.createdAt
        )
    }
}
