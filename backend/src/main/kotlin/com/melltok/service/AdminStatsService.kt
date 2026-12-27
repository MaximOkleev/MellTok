package com.melltok.service

import com.melltok.dto.*
import com.melltok.model.Video
import com.melltok.repository.*
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.springframework.data.domain.PageRequest

@Service
class AdminStatsService(
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val viewEvents: VideoViewEventRepository,
    private val searchEvents: SearchQueryEventRepository,
    private val imports: ImportRunRepository,
    private val analytics: AnalyticsRepository,
    private val quality: VideoQualityService,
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

    fun categoryAnalytics(): List<CategoryAnalyticsDto> = analytics.categories()

    fun invalidate() {
        cachedAt = Instant.EPOCH
        cached = null
    }

    private fun buildStats(now: Instant): AdminStatsDto {
        val byViews = videos.topByViews(5)
        val byLikes = videos.topByLikes(5)
        val byRating = videos.topByRating(10)
        val byFavorites = videos.topByFavorites(10)
        val controversial = videos.controversialVideos(10)
        val best = quality.topIds(10)
        val winners = videos.findAllById(best).associateBy { it.id }
        val byQuality = best.mapNotNull(winners::get)
        val topRows = (byViews + byLikes + byRating + byFavorites + controversial + byQuality).distinctBy { it.id }
        val topDtos = mapper.toDtos(topRows, null).associateBy { it.id }
        val importTotals = imports.totalsSince(now.minus(1, ChronoUnit.DAYS))
        val catalog = analytics.catalog(now)
        val activity = analytics.conversions(now)
        val history = analytics.progress()
        val retention = analytics.retention(now)
        val total = history.long("total")
        val users = activity.long("total_users")
        val likes = activity.long("likes")
        val favorites = activity.long("favorites")
        val views = activity.long("total_views")
        val shown = activity.long("shown")

        fun top(rows: List<Video>) = rows.mapNotNull { row ->
            topDtos[row.id]?.let {
                AdminTopVideoDto(
                    id = it.id, caption = it.caption, previewUrl = it.previewUrl,
                    views = it.views, likes = it.likes, favorites = it.favoritesCount,
                    reports = it.reportsCount, rating = it.rating, qualityScore = it.qualityScore, category = it.category,
                    tags = it.tags, status = it.status
                )
            }
        }

        return AdminStatsDto(
            videos = catalog.long("videos"),
            users = users,
            views = views,
            likes = likes,
            favorites = favorites,
            reports = activity.long("reports"),
            newVideosToday = catalog.long("today"),
            newVideosWeek = catalog.long("week_count"),
            avgDurationSec = catalog.double("duration_avg"),
            avgLikesPerVideo = catalog.double("likes_avg"),
            topCategories = videos.topCategories(8).map { AdminStatItemDto(it.name, it.total) },
            topTags = videos.topTags(10).map { AdminStatItemDto(it.name, it.total) },
            topByViews = top(byViews),
            topByLikes = top(byLikes),
            topByRating = top(byRating),
            topByFavorites = top(byFavorites),
            topByQuality = top(byQuality),
            controversialVideos = top(controversial),
            retention = RetentionStatsDto(
                averageProgressPercent = history.double("progress_avg"),
                completionRatePercent = if (total == 0L) 0.0 else history.long("completed") * 100.0 / total,
                quickExitRatePercent = if (total == 0L) 0.0 else history.long("quick_exits") * 100.0 / total,
                d1Percent = retention.rates[0],
                d7Percent = retention.rates[1],
                d30Percent = retention.rates[2],
                cohorts = retention.cohorts
            ),
            activity = ProductActivityDto(activity.long("dau"), activity.long("wau"), activity.long("mau")),
            sessions = analytics.sessions(),
            conversions = ProductConversionDto(
                firstLikeUserPercent = percent(activity.long("liked"), users),
                openedFavoritesUserPercent = percent(activity.long("favorited"), users),
                impressionToViewPercent = percent(activity.long("monthly_views"), shown),
                viewToLikePercent = percent(likes, views)
            ),
            skips = SkipStatsDto(history.long("first1"), history.long("first3"), history.long("first5")),
            funnel = FunnelStatsDto(
                shown = shown, playbackStarted = history.long("started"),
                watched25 = history.long("watched25"), watched50 = history.long("watched50"),
                watched90 = history.long("watched90"), liked = likes, favorited = favorites
            ),
            categoryWatchTime = analytics.watchTime(),
            recommendationQuality = analytics.recommendations(now),
            searchAnalytics = SearchAnalyticsDto(
                emptySearchPercent = percent(activity.long("empty_searches"), activity.long("searches")),
                topZeroResultQueries = searchEvents.topZeroResultQueries(now.minus(30, ChronoUnit.DAYS), PageRequest.of(0, 10))
                    .map { AdminStatItemDto(it.name, it.total) }
            ),
            importStats = ImportStatsDto(
                downloaded = importTotals.downloaded,
                registered = importTotals.registered,
                duplicates = importTotals.skipped,
                errors = importTotals.errors,
                previewed = importTotals.previewed,
                withoutPreview = catalog.long("no_preview"),
                withoutCategory = catalog.long("no_category"),
                withoutTags = catalog.long("no_tags")
            ),
            problems = ProblemVideoSummaryDto(
                withoutPreview = catalog.long("no_preview"),
                withoutDuration = catalog.long("no_duration"),
                withoutCategory = catalog.long("no_category"),
                withoutTags = catalog.long("no_tags"),
                quarantined = catalog.long("quarantined"),
                failedProcessing = catalog.long("failed")
            )
        )
    }
}
