package com.melltok.service

import com.melltok.dto.*
import com.melltok.model.VideoProcessingStatus
import com.melltok.model.VideoReportStatus
import com.melltok.model.VideoStatus
import com.melltok.repository.*
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong

@Service
class AdminStatsService(
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val likes: VideoLikeRepository,
    private val views: VideoViewRepository,
    private val viewEvents: VideoViewEventRepository,
    private val favorites: VideoFavoriteRepository,
    private val reports: VideoReportRepository,
    private val impressions: VideoImpressionRepository,
    private val searchEvents: SearchQueryEventRepository,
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
                    progressRows[video.id].orEmpty().mapNotNull { watchedPercent(it, it.durationSec ?: video.durationSec) }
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
        val allUsers = users.findAll()
        val allProgress = progress.findAll()
        val allViewEvents = viewEvents.findAll().filter { !it.suspicious }
        val allLikes = likes.findAll()
        val allFavorites = favorites.findAll()
        val allVideos = videos.findAll().filter { it.status != VideoStatus.DELETED }
        val qualityDtos = mapper.toDtos(allVideos, null).associateBy { it.id }
        val dayAgo = now.minus(1, ChronoUnit.DAYS)
        val weekAgo = now.minus(7, ChronoUnit.DAYS)
        val monthAgo = now.minus(30, ChronoUnit.DAYS)
        val totalImpressions = impressions.countByShownAtAfter(monthAgo)
        val totalSearches = searchEvents.countBySearchedAtAfter(monthAgo)
        val zeroSearches = searchEvents.countBySearchedAtAfterAndResultCount(monthAgo, 0)

        fun top(rows: List<com.melltok.model.Video>) = rows.mapNotNull { row ->
            topDtos[row.id]?.let {
                AdminTopVideoDto(
                    id = it.id, caption = it.caption, previewUrl = it.previewUrl,
                    views = it.views, likes = it.likes, favorites = it.favoritesCount,
                    reports = it.reportsCount, rating = it.rating, qualityScore = it.qualityScore, category = it.category,
                    tags = it.tags, status = it.status
                )
            }
        }

        fun topQuality() = qualityDtos.values.sortedByDescending { it.qualityScore }.take(10).map {
            AdminTopVideoDto(
                id = it.id, caption = it.caption, previewUrl = it.previewUrl,
                views = it.views, likes = it.likes, favorites = it.favoritesCount,
                reports = it.reportsCount, rating = it.rating, qualityScore = it.qualityScore,
                category = it.category, tags = it.tags, status = it.status
            )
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
            topByQuality = topQuality(),
            controversialVideos = top(videos.controversialVideos(10)),
            retention = RetentionStatsDto(
                averageProgressPercent = progress.averageProgressPercent(),
                completionRatePercent = if (progressCount == 0L) 0.0 else completedCount * 100.0 / progressCount,
                quickExitRatePercent = if (progressCount == 0L) 0.0 else quickExitCount * 100.0 / progressCount,
                d1Percent = retentionAt(allUsers, allViewEvents, 1),
                d7Percent = retentionAt(allUsers, allViewEvents, 7),
                d30Percent = retentionAt(allUsers, allViewEvents, 30),
                cohorts = cohortRetention(allUsers, allViewEvents, now)
            ),
            activity = ProductActivityDto(
                dau = viewEvents.activeUsersSince(dayAgo),
                wau = viewEvents.activeUsersSince(weekAgo),
                mau = viewEvents.activeUsersSince(monthAgo)
            ),
            sessions = sessionStats(allViewEvents),
            conversions = ProductConversionDto(
                firstLikeUserPercent = percent(allLikes.map { it.userId }.distinct().size.toLong(), allUsers.size.toLong()),
                openedFavoritesUserPercent = percent(allFavorites.map { it.userId }.distinct().size.toLong(), allUsers.size.toLong()),
                impressionToViewPercent = percent(allViewEvents.count { it.watchedAt >= monthAgo }.toLong(), totalImpressions),
                viewToLikePercent = percent(likes.count(), views.count())
            ),
            skips = SkipStatsDto(
                first1Sec = allProgress.count { it.maxPositionSec in 1..1 }.toLong(),
                first3Sec = allProgress.count { it.maxPositionSec in 1..3 }.toLong(),
                first5Sec = allProgress.count { it.maxPositionSec in 1..5 }.toLong()
            ),
            funnel = funnelStats(now, allProgress, allLikes.size.toLong(), allFavorites.size.toLong()),
            categoryWatchTime = categoryWatchTime(allVideos, allProgress),
            recommendationQuality = recommendationQuality(allUsers, allProgress, allLikes, now),
            searchAnalytics = SearchAnalyticsDto(
                emptySearchPercent = percent(zeroSearches, totalSearches),
                topZeroResultQueries = searchEvents.topZeroResultQueries(monthAgo).take(10).map { AdminStatItemDto(it.name, it.total) }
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
                failedProcessing = allVideos.count { it.processingStatus == VideoProcessingStatus.FAILED }.toLong()
            )
        )
    }

    private fun sessionStats(events: List<com.melltok.model.VideoViewEvent>): SessionStatsDto {
        var sessions = 0L
        var totalDurationSec = 0L
        var totalVideos = 0L
        events.groupBy { it.userId }.values.forEach { userEvents ->
            val sorted = userEvents.sortedBy { it.watchedAt }
            var sessionStart: Instant? = null
            var previous: Instant? = null
            var videosInSession = 0L
            fun closeSession() {
                val start = sessionStart
                val end = previous
                if (start != null && end != null) {
                    sessions += 1
                    totalDurationSec += Duration.between(start, end).seconds.coerceAtLeast(0)
                    totalVideos += videosInSession
                }
            }
            sorted.forEach { event ->
                val prev = previous
                if (prev == null || Duration.between(prev, event.watchedAt).toMinutes() > 30) {
                    closeSession()
                    sessionStart = event.watchedAt
                    videosInSession = 0
                }
                previous = event.watchedAt
                videosInSession += 1
            }
            closeSession()
        }
        return SessionStatsDto(
            sessions = sessions,
            averageDurationSec = if (sessions == 0L) 0.0 else totalDurationSec.toDouble() / sessions,
            videosPerSession = if (sessions == 0L) 0.0 else totalVideos.toDouble() / sessions
        )
    }

    private fun funnelStats(now: Instant, rows: List<com.melltok.model.VideoProgress>, likesCount: Long, favoritesCount: Long): FunnelStatsDto =
        FunnelStatsDto(
            shown = impressions.countByShownAtAfter(now.minus(30, ChronoUnit.DAYS)),
            playbackStarted = rows.count { (it.watchedSec ?: it.maxPositionSec.toDouble()) > 0.0 }.toLong(),
            watched25 = rows.count { progressPercent(it) >= 25 }.toLong(),
            watched50 = rows.count { progressPercent(it) >= 50 }.toLong(),
            watched90 = rows.count { progressPercent(it) >= 90 }.toLong(),
            liked = likesCount,
            favorited = favoritesCount
        )

    private fun categoryWatchTime(
        rows: List<com.melltok.model.Video>,
        progressRows: List<com.melltok.model.VideoProgress>
    ): List<CategoryWatchTimeDto> {
        val byVideo = rows.associateBy { it.id }
        return progressRows.groupBy { byVideo[it.videoId]?.category?.trim()?.ifBlank { "Без категории" } ?: "Без категории" }
            .map { (category, items) ->
                val total = items.sumOf { (it.watchedSec ?: it.maxPositionSec.toDouble()).toLong() }
                CategoryWatchTimeDto(
                    name = category,
                    averageWatchTimeSec = if (items.isEmpty()) 0.0 else total.toDouble() / items.size,
                    totalWatchTimeSec = total
                )
            }
            .sortedByDescending { it.totalWatchTimeSec }
            .take(10)
    }

    private fun recommendationQuality(
        users: List<com.melltok.model.User>,
        progressRows: List<com.melltok.model.VideoProgress>,
        likeRows: List<com.melltok.model.VideoLike>,
        now: Instant
    ): RecommendationQualityDto {
        val newUserIds = users.filter { it.createdAt >= now.minus(7, ChronoUnit.DAYS) }.map { it.id }.toSet()
        val returningUserIds = users.map { it.id }.filter { it !in newUserIds }.toSet()
        fun group(ids: Set<Long>): Pair<Double, Double> {
            val userProgress = progressRows.filter { it.userId in ids }
            val userLikes = likeRows.count { it.userId in ids }.toLong()
            return percent(userLikes, userProgress.size.toLong()) to
                percent(userProgress.count { it.completed }.toLong(), userProgress.size.toLong())
        }
        val (newLike, newComplete) = group(newUserIds)
        val (oldLike, oldComplete) = group(returningUserIds)
        return RecommendationQualityDto(newLike, oldLike, newComplete, oldComplete)
    }

    private fun retentionAt(
        rows: List<com.melltok.model.User>,
        events: List<com.melltok.model.VideoViewEvent>,
        day: Long
    ): Double {
        val now = Instant.now()
        val eventDatesByUser = events.groupBy { it.userId }
            .mapValues { (_, items) -> items.map { it.watchedAt.atZone(ZoneOffset.UTC).toLocalDate() }.toSet() }
        val eligible = rows.filter { it.createdAt <= now.minus(day, ChronoUnit.DAYS) }
        val retained = eligible.count { user ->
            val cohortDate = user.createdAt.atZone(ZoneOffset.UTC).toLocalDate()
            eventDatesByUser[user.id]?.contains(cohortDate.plusDays(day)) == true
        }
        return percent(retained.toLong(), eligible.size.toLong())
    }

    private fun cohortRetention(
        rows: List<com.melltok.model.User>,
        events: List<com.melltok.model.VideoViewEvent>,
        now: Instant
    ): List<CohortRetentionDto> {
        val eventDatesByUser = events.groupBy { it.userId }
            .mapValues { (_, items) -> items.map { it.watchedAt.atZone(ZoneOffset.UTC).toLocalDate() }.toSet() }
        val today = LocalDate.now(ZoneOffset.UTC)
        return rows.groupBy { it.createdAt.atZone(ZoneOffset.UTC).toLocalDate() }
            .filterKeys { it >= now.minus(30, ChronoUnit.DAYS).atZone(ZoneOffset.UTC).toLocalDate() }
            .toSortedMap()
            .map { (date, cohortUsers) ->
                fun retained(days: Long): Double {
                    if (date.plusDays(days) > today) return 0.0
                    val count = cohortUsers.count { eventDatesByUser[it.id]?.contains(date.plusDays(days)) == true }
                    return percent(count.toLong(), cohortUsers.size.toLong())
                }
                CohortRetentionDto(date.toString(), cohortUsers.size.toLong(), retained(1), retained(7), retained(30))
            }
            .takeLast(12)
    }

    private fun progressPercent(row: com.melltok.model.VideoProgress): Int =
        watchedPercent(row, row.durationSec) ?: 0

    private fun watchedPercent(row: com.melltok.model.VideoProgress, durationSec: Int?): Int? =
        VideoScoring.watchedPercent(row.watchedSec, durationSec)
            ?: VideoScoring.progressPercent(row.maxPositionSec, durationSec)

    private fun percent(part: Long, total: Long): Double =
        if (total <= 0) 0.0 else ((part * 1000.0 / total).roundToLong() / 10.0)
}
