package com.tgfeed.service

import com.tgfeed.dto.AdminStatItemDto
import com.tgfeed.dto.AdminStatsDto
import com.tgfeed.dto.AdminTopVideoDto
import com.tgfeed.model.Video
import com.tgfeed.model.VideoReportStatus
import com.tgfeed.repository.UserRepository
import com.tgfeed.repository.VideoFavoriteRepository
import com.tgfeed.repository.VideoLikeRepository
import com.tgfeed.repository.VideoRepository
import com.tgfeed.repository.VideoReportRepository
import com.tgfeed.repository.VideoViewRepository
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.temporal.ChronoUnit

@Service
class AdminStatsService(
    private val videoRepository: VideoRepository,
    private val userRepository: UserRepository,
    private val videoLikeRepository: VideoLikeRepository,
    private val videoViewRepository: VideoViewRepository,
    private val videoFavoriteRepository: VideoFavoriteRepository,
    private val videoReportRepository: VideoReportRepository
) {
    fun stats(): AdminStatsDto {
        val allVideos = videoRepository.findAll()

        return AdminStatsDto(
            videos = videoRepository.count(),
            users = userRepository.count(),
            views = videoViewRepository.count(),
            likes = videoLikeRepository.count(),
            favorites = videoFavoriteRepository.count(),
            reports = videoReportRepository.countByStatus(VideoReportStatus.OPEN),
            newVideosToday = videoRepository.countByCreatedAtAfter(Instant.now().minus(1, ChronoUnit.DAYS)),
            newVideosWeek = videoRepository.countByCreatedAtAfter(Instant.now().minus(7, ChronoUnit.DAYS)),
            avgDurationSec = videoRepository.averageDurationSec(),
            avgLikesPerVideo = videoRepository.averageLikesPerVideo(),
            topCategories = videoRepository.topCategories(8).map {
                AdminStatItemDto(
                    name = it.name,
                    total = it.total
                )
            },
            topTags = videoRepository.topTags(10).map {
                AdminStatItemDto(
                    name = it.name,
                    total = it.total
                )
            },
            topByViews = videoRepository.topByViews(5).map { toTopVideoDto(it) },
            topByLikes = videoRepository.topByLikes(5).map { toTopVideoDto(it) },
            topByRating = allVideos
                .map { toTopVideoDto(it) }
                .sortedByDescending { it.rating }
                .take(10),
            topByFavorites = allVideos
                .map { toTopVideoDto(it) }
                .sortedByDescending { it.favorites }
                .take(10),
            controversialVideos = allVideos
                .map { toTopVideoDto(it) }
                .filter { it.reports > 0 }
                .sortedWith(
                    compareByDescending<AdminTopVideoDto> { it.reports }
                        .thenBy { it.rating }
                )
                .take(10)
        )
    }

    private fun toTopVideoDto(video: Video): AdminTopVideoDto {
        val id = video.id ?: 0L
        val favorites = videoFavoriteRepository.countByVideoId(id)
        val reports = videoReportRepository.countByVideoIdAndStatus(id, VideoReportStatus.OPEN)

        val rating = video.views + video.likes * 3 + favorites * 5 - reports * 10

        return AdminTopVideoDto(
            id = id,
            caption = video.caption,
            previewUrl = video.previewFileName?.let { "/api/videos/$id/preview" },
            views = video.views,
            likes = video.likes,
            favorites = favorites,
            reports = reports,
            rating = rating,
            category = video.category,
            tags = video.tags
        )
    }
}
