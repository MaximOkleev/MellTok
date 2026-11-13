package com.melltok.service

import com.melltok.model.Video
import com.melltok.model.VideoProcessingStatus
import com.melltok.repository.*
import org.springframework.stereotype.Service
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

data class VideoQualitySignals(
    val impressions: Long,
    val completionRate: Double,
    val repeatViewRate: Double,
    val likeRate: Double,
    val favoriteRate: Double,
    val fastSkipRate: Double,
    val reportRate: Double,
    val technicalFailureRate: Double,
    val qualityScore: Double
)

@Service
class VideoQualityService(
    private val impressions: VideoImpressionRepository,
    private val viewEvents: VideoViewEventRepository,
    private val progress: VideoProgressRepository,
    private val likes: VideoLikeRepository,
    private val favorites: VideoFavoriteRepository,
    private val reports: VideoReportRepository
) {
    fun scores(videos: List<Video>): Map<Long, VideoQualitySignals> {
        val ids = videos.mapNotNull { it.id }.distinct()
        if (ids.isEmpty()) return emptyMap()

        val impressionCounts = impressions.countsByVideoIds(ids).associate { it.videoId to it.total }
        val viewEventCounts = viewEvents.countsByVideoIds(ids).associate { it.videoId to it.total }
        val likeCounts = likes.countsByVideoIds(ids).associate { it.videoId to it.total }
        val favoriteCounts = favorites.countsByVideoIds(ids).associate { it.videoId to it.total }
        val reportCounts = reports.countsByVideoIdsAndStatus(ids, com.melltok.model.VideoReportStatus.OPEN)
            .associate { it.videoId to it.total }
        val progressRows = progress.findAllByVideoIdIn(ids).groupBy { it.videoId }

        return videos.mapNotNull { video ->
            val id = video.id ?: return@mapNotNull null
            val shown = max(1L, impressionCounts[id] ?: video.views.coerceAtLeast(1))
            val rows = progressRows[id].orEmpty()
            val duration = video.durationSec?.takeIf { it > 0 }
            val completed = rows.count { row ->
                VideoScoring.isCompleted(row.maxPositionSec, row.durationSec ?: duration)
            }.toLong()
            val fastSkips = rows.count { row ->
                val rowDuration = row.durationSec ?: duration
                val threshold = when {
                    rowDuration == null -> 3
                    rowDuration <= 15 -> 1
                    rowDuration <= 60 -> 3
                    else -> 5
                }
                row.maxPositionSec in 1..threshold
            }.toLong()
            val viewEventsTotal = viewEventCounts[id] ?: video.views
            val repeatViews = (viewEventsTotal - video.views).coerceAtLeast(0)
            val technicalFailure = if (video.processingStatus == VideoProcessingStatus.FAILED) 1L else 0L
            val signals = VideoQualitySignals(
                impressions = shown,
                completionRate = rate(completed, shown, prior = 0.35),
                repeatViewRate = rate(repeatViews, shown, prior = 0.08),
                likeRate = rate(likeCounts[id] ?: video.likes, shown, prior = 0.04),
                favoriteRate = rate(favoriteCounts[id] ?: 0, shown, prior = 0.015),
                fastSkipRate = rate(fastSkips, shown, prior = 0.18),
                reportRate = rate(reportCounts[id] ?: 0, shown, prior = 0.01),
                technicalFailureRate = rate(technicalFailure, shown, prior = 0.0),
                qualityScore = 0.0
            )
            id to signals.copy(qualityScore = score(signals, shown))
        }.toMap()
    }

    private fun rate(events: Long, impressions: Long, prior: Double): Double {
        val priorWeight = 20.0
        return ((events.coerceAtLeast(0).toDouble() + prior * priorWeight) / (impressions + priorWeight))
            .coerceIn(0.0, 1.0)
    }

    private fun score(signals: VideoQualitySignals, impressions: Long): Double {
        val confidence = min(1.0, ln(impressions.toDouble() + 1.0) / ln(200.0))
        val raw = signals.completionRate * 0.38 +
            signals.likeRate * 0.22 +
            signals.favoriteRate * 0.18 +
            signals.repeatViewRate * 0.10 -
            signals.fastSkipRate * 0.24 -
            signals.reportRate * 0.34 -
            signals.technicalFailureRate * 0.50
        val normalized = ((raw + 0.25) / 1.15).coerceIn(0.0, 1.0)
        return (normalized * confidence * 100.0).let { kotlin.math.round(it * 10.0) / 10.0 }
    }
}
