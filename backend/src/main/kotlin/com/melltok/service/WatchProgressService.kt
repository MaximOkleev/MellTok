package com.melltok.service

import com.melltok.dto.*
import com.melltok.exception.ValidationException
import com.melltok.model.*
import com.melltok.repository.*
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class WatchProgressService(
    private val interactions: VideoInteractionService,
    private val videos: VideoRepository,
    private val views: VideoViewRepository,
    private val viewEvents: VideoViewEventRepository,
    private val progress: VideoProgressRepository,
    private val impressions: VideoImpressionRepository,
    private val mapper: VideoMapperService,
    private val preferences: PreferenceService,
    private val abuse: AbuseProtectionService
) {
    @Transactional
    fun removeFromHistory(videoId: Long, user: User): Map<String, Any> {
        views.deleteByUserIdAndVideoId(user.id, videoId)
        viewEvents.deleteAllByUserIdAndVideoId(user.id, videoId)
        progress.deleteByUserIdAndVideoId(user.id, videoId)
        return mapOf("status" to "removed", "videoId" to videoId)
    }

    @Transactional
    fun saveProgress(videoId: Long, user: User, request: VideoProgressRequest): VideoDto {
        abuse.requireAllowed(user.id, "progress")
        val video = videos.requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val duration = video.durationSec?.takeIf { it > 0 } ?: request.durationSec?.takeIf { it > 0 }
        if (duration != null && request.positionSec > duration + 2) {
            throw ValidationException("positionSec cannot exceed durationSec")
        }
        val position = request.positionSec.coerceAtLeast(0).let { duration?.let(it::coerceAtMost) ?: it }
        if (request.offlineResume) {
            val now = Instant.now()
            val resume = progress.lockResume(user.id, id)
                ?: VideoProgress(userId = user.id, videoId = id, startedAt = now)
            if (position > resume.positionSec && !resume.completed) {
                resume.positionSec = position
                resume.durationSec = duration
                resume.updatedAt = now
                resume.lastOpenedAt = now
                progress.save(resume)
            }
            return mapper.toDto(video, user)
        }
        // Progress can reach us first when the browser reconnects or closes.
        val linked = if (request.impressionId != null && request.impressionSurface != null)
            interactions.recordImpression(id, user, request.impressionSurface, request.impressionSession, request.impressionId)
        else null
        val now = Instant.now()
        val row = progress.findByUserIdAndVideoId(user.id, id)
            ?: VideoProgress(userId = user.id, videoId = id, startedAt = now)
        val previousWatched = row.watchedSec ?: 0.0
        val wasComplete = row.completed
        row.positionSec = position
        row.durationSec = duration
        row.maxPositionSec = maxOf(row.maxPositionSec, position)
        if (request.watchedSec != null) {
            row.watchedSec = maxOf(row.watchedSec ?: 0.0, request.watchedSec).coerceAtMost(86_400.0)
        }
        row.lastOpenedAt = now
        row.updatedAt = now
        val completedNow = VideoScoring.isCompletedPlayback(row.maxPositionSec, row.watchedSec, duration)
        if (completedNow && !row.completed) row.completedAt = now
        row.completed = row.completed || completedNow
        val positionPercent = VideoScoring.progressPercent(row.maxPositionSec, duration) ?: 0
        val engagementPercent = VideoScoring.watchedPercent(row.watchedSec, duration)?.coerceAtMost(positionPercent)
            ?: positionPercent
        preferences.rewardProgress(user, video, row, engagementPercent)
        progress.save(row)

        // Only legacy clients use the most recent exposure as a fallback.
        val watched = row.watchedSec ?: 0.0
        if (!wasComplete && (watched > previousWatched || completedNow)) {
            val exposure = if (request.impressionId != null) linked else impressions.findFirstByUserIdAndVideoIdAndShownAtBetweenOrderByShownAtDescIdDesc(
                user.id, id, now.minusSeconds(1800), now)
            if (exposure?.algorithmVersion != null && exposure.outcome != "complete") {
                val elapsed = watched - (exposure.watchedAtShow ?: 0.0)
                exposure.outcome = when {
                    completedNow -> "complete"
                    elapsed <= (if ((duration ?: 60) <= 60) 3.0 else 5.0) -> "skip"
                    else -> "watch"
                }
            }
        }
        recordInitialViewIfEligible(video, user, row, duration)

        if (video.durationSec == null && duration != null) {
            video.durationSec = duration
            video.updatedAt = now
            videos.save(video)
        }
        return mapper.toDto(video, user)
    }

    private fun recordInitialViewIfEligible(video: Video, user: User, row: VideoProgress, durationSec: Int?) {
        val watchedSec = row.watchedSec ?: return
        val videoId = requireNotNull(video.id)
        if (!VideoScoring.hasMinimumWatch(watchedSec, durationSec)) return
        if (views.existsByUserIdAndVideoId(user.id, videoId)) return

        val decision = abuse.classifyView(user.id, videoId, durationSec, row)
        viewEvents.save(VideoViewEvent(userId = user.id, videoId = videoId, suspicious = decision.suspicious))
        if (decision.suspicious) return

        views.save(VideoView(userId = user.id, videoId = videoId))
        video.views += 1
        preferences.view(user, video, false)
        videos.save(video)
    }

    @Transactional
    fun view(videoId: Long, user: User): VideoDto {
        val video = videos.requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val row = progress.findByUserIdAndVideoId(user.id, id)
        val decision = abuse.classifyView(user.id, id, video.durationSec, row)
        viewEvents.save(VideoViewEvent(userId = user.id, videoId = id, suspicious = decision.suspicious))
        if (decision.suspicious) return mapper.toDto(video, user)

        val existing = views.findByUserIdAndVideoId(user.id, id)
        val repeat = existing != null
        if (existing == null) {
            views.save(VideoView(userId = user.id, videoId = id))
            video.views += 1
        } else {
            existing.createdAt = Instant.now()
            views.save(existing)
        }
        preferences.view(user, video, repeat)
        return mapper.toDto(videos.save(video), user)
    }
}
