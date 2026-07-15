package com.tgfeed.service

import com.tgfeed.dto.*
import com.tgfeed.model.VideoProcessingStatus
import com.tgfeed.model.VideoReportStatus
import com.tgfeed.model.VideoStatus
import com.tgfeed.repository.*
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.temporal.ChronoUnit

@Service
class AdminStatsService(
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val likes: VideoLikeRepository,
    private val views: VideoViewRepository,
    private val viewEvents: VideoViewEventRepository,
    private val favorites: VideoFavoriteRepository,
    private val reports: VideoReportRepository,
    private val progress: VideoProgressRepository,
    private val imports: ImportRunRepository,
    private val mapper: VideoMapperService
) {
    @Volatile private var cachedAt: Instant = Instant.EPOCH
    @Volatile private var cached: AdminStatsDto? = null

    fun stats(): AdminStatsDto {
        val now = Instant.now()
        cached?.takeIf { now.isBefore(cachedAt.plusSeconds(60)) }?.let { return it }
        return synchronized(this) {
            cached?.takeIf { now.isBefore(cachedAt.plusSeconds(60)) } ?: buildStats(now).also {
                cached = it
                cachedAt = now
            }
        }
    }

    fun viewsByDay(days: Int): List<DailyStatDto> =
        viewEvents.viewsByDay(Instant.now().minus(days.coerceIn(1, 365).toLong(), ChronoUnit.DAYS))
            .map { DailyStatDto(it.bucket, it.total) }

    fun usersByDay(days: Int): List<UserDailyStatDto> {
        val since = Instant.now().minus(days.coerceIn(1, 365).toLong(), ChronoUnit.DAYS)
        val active = viewEvents.activeUsersByDay(since).associate { it.bucket to it.total }
        return users.registrationsByDay(since).map { UserDailyStatDto(it.bucket, it.total, active[it.bucket] ?: 0) }
    }

    fun categoryAnalytics(): List<CategoryAnalyticsDto> {
        val rows = videos.findAll().filter { it.status != VideoStatus.DELETED }
        val dtos = mapper.toDtos(rows, null).associateBy { it.id }
        val progressRows = progress.findAllByVideoIdIn(rows.mapNotNull { it.id }).groupBy { it.videoId }
        return rows.groupBy { it.category?.trim()?.ifBlank { "Без категории" } ?: "Без категории" }
            .map { (name, categoryVideos) ->
                val categoryDtos = categoryVideos.mapNotNull { dtos[it.id] }
                val percentages = categoryVideos.flatMap { video ->
                    progressRows[video.id].orEmpty().mapNotNull { VideoScoring.progressPercent(it.maxPositionSec, it.durationSec ?: video.durationSec) }
                }
                CategoryAnalyticsDto(
                    name = name,
                    videos = categoryVideos.size.toLong(),
                    views = categoryVideos.sumOf { it.views },
                    likes = categoryVideos.sumOf { it.likes },
                    favorites = categoryDtos.sumOf { it.favoritesCount },
                    reports = categoryDtos.sumOf { it.reportsCount },
                    averageRating = categoryDtos.map { it.rating }.average().takeUnless(Double::isNaN) ?: 0.0,
                    averageProgressPercent = percentages.average().takeUnless(Double::isNaN) ?: 0.0
                )
            }.sortedByDescending { it.videos }
    }

    fun invalidate() {
        cachedAt = Instant.EPOCH
        cached = null
    }

    private fun buildStats(now: Instant): AdminStatsDto {
        val topRows = (videos.topByViews(10) + videos.topByLikes(10) + videos.topByRating(10) +
            videos.topByFavorites(10) + videos.controversialVideos(10)).distinctBy { it.id }
        val topDtos = mapper.toDtos(topRows, null).associateBy { it.id }
        val progressCount = progress.count()
        val completedCount = progress.countByCompletedTrue()
        val quickExitCount = progress.countByQuickExitPenalizedTrue()
        val importTotals = imports.totalsSince(now.minus(1, ChronoUnit.DAYS))

        fun top(rows: List<com.tgfeed.model.Video>) = rows.mapNotNull { row ->
            topDtos[row.id]?.let {
                AdminTopVideoDto(
                    id = it.id, caption = it.caption, previewUrl = it.previewUrl,
                    views = it.views, likes = it.likes, favorites = it.favoritesCount,
                    reports = it.reportsCount, rating = it.rating, category = it.category,
                    tags = it.tags, status = it.status
                )
            }
        }

        return AdminStatsDto(
            videos = videos.count() - videos.countByStatus(VideoStatus.DELETED),
            users = users.count(),
            views = views.count(),
            likes = likes.count(),
            favorites = favorites.count(),
            reports = reports.countByStatus(VideoReportStatus.OPEN),
            newVideosToday = videos.countByCreatedAtAfter(now.minus(1, ChronoUnit.DAYS)),
            newVideosWeek = videos.countByCreatedAtAfter(now.minus(7, ChronoUnit.DAYS)),
            avgDurationSec = videos.averageDurationSec(),
            avgLikesPerVideo = videos.averageLikesPerVideo(),
            topCategories = videos.topCategories(8).map { AdminStatItemDto(it.name, it.total) },
            topTags = videos.topTags(10).map { AdminStatItemDto(it.name, it.total) },
            topByViews = top(videos.topByViews(5)),
            topByLikes = top(videos.topByLikes(5)),
            topByRating = top(videos.topByRating(10)),
            topByFavorites = top(videos.topByFavorites(10)),
            controversialVideos = top(videos.controversialVideos(10)),
            retention = RetentionStatsDto(
                averageProgressPercent = progress.averageProgressPercent(),
                completionRatePercent = if (progressCount == 0L) 0.0 else completedCount * 100.0 / progressCount,
                quickExitRatePercent = if (progressCount == 0L) 0.0 else quickExitCount * 100.0 / progressCount
            ),
            importStats = ImportStatsDto(
                downloaded = importTotals.downloaded,
                registered = importTotals.registered,
                duplicates = importTotals.skipped,
                errors = importTotals.errors,
                previewed = importTotals.previewed,
                withoutPreview = videos.countWithoutPreview(),
                withoutCategory = videos.countWithoutCategory(),
                withoutTags = videos.countWithoutTags()
            ),
            problems = ProblemVideoSummaryDto(
                withoutPreview = videos.countWithoutPreview(),
                withoutDuration = videos.countWithoutDuration(),
                withoutCategory = videos.countWithoutCategory(),
                withoutTags = videos.countWithoutTags(),
                quarantined = videos.countByStatus(VideoStatus.QUARANTINED),
                failedProcessing = videos.findAll().count { it.processingStatus == VideoProcessingStatus.FAILED }.toLong()
            )
        )
    }
}
