package com.tgfeed.service

import com.tgfeed.exception.TooManyRequestsException
import com.tgfeed.model.VideoProgress
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

data class ViewAbuseDecision(
    val suspicious: Boolean,
    val reason: String? = null
)

@Service
class AbuseProtectionService {
    private data class Bucket(var windowStartedAt: Instant, var count: Int)

    private val buckets = ConcurrentHashMap<String, Bucket>()
    private val recentTrustedViews = ConcurrentHashMap<String, Instant>()

    fun requireAllowed(userId: Long, action: String) {
        val limit = when (action) {
            "like" -> 80 to Duration.ofHours(1)
            "favorite" -> 120 to Duration.ofHours(1)
            "report" -> 12 to Duration.ofHours(1)
            "hide" -> 160 to Duration.ofHours(1)
            "progress" -> 240 to Duration.ofMinutes(10)
            "view" -> 180 to Duration.ofHours(1)
            else -> 120 to Duration.ofHours(1)
        }
        val now = Instant.now()
        val key = "$userId:$action"
        val bucket = buckets.compute(key) { _, previous ->
            if (previous == null || Duration.between(previous.windowStartedAt, now) > limit.second) {
                Bucket(now, 1)
            } else {
                previous.apply { count++ }
            }
        }!!
        if (buckets.size > 20_000) {
            buckets.entries.removeIf { Duration.between(it.value.windowStartedAt, now) > Duration.ofHours(2) }
        }
        if (bucket.count > limit.first) throw TooManyRequestsException("Too many $action events")
    }

    fun classifyView(userId: Long, videoId: Long, durationSec: Int?, progress: VideoProgress?): ViewAbuseDecision {
        requireAllowed(userId, "view")
        val watched = progress?.maxPositionSec ?: 0
        val minimumWatchSec = when {
            durationSec == null -> 5
            durationSec <= 15 -> durationSec.coerceIn(1, 3)
            durationSec <= 60 -> 5
            else -> 8
        }
        if (watched < minimumWatchSec) {
            return ViewAbuseDecision(true, "short_watch")
        }

        val now = Instant.now()
        val key = "$userId:$videoId"
        val previous = recentTrustedViews[key]
        if (previous != null && Duration.between(previous, now) < Duration.ofHours(6)) {
            return ViewAbuseDecision(true, "repeat_view")
        }
        recentTrustedViews[key] = now
        if (recentTrustedViews.size > 50_000) {
            recentTrustedViews.entries.removeIf { Duration.between(it.value, now) > Duration.ofHours(8) }
        }
        return ViewAbuseDecision(false)
    }
}
