package com.melltok.service

import com.melltok.dto.*
import com.melltok.exception.ValidationException
import com.melltok.exception.ConflictException
import com.melltok.model.*
import com.melltok.repository.*
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class WatchProgressService(
    private val interactions: VideoInteractionService,
    private val users: UserRepository,
    private val revisions: VideoUserRevisionRepository,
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
    fun removeFromHistory(videoId: Long, user: User, historyGeneration: Long? = null): Map<String, Any> {
        users.lockViewer(user)
        if (videos.lockAllByIdIn(listOf(videoId)).isEmpty()) return mapOf("status" to "removed", "videoId" to videoId)
        val rev = revisions.revision(user.id, videoId)
        if (historyGeneration != null && historyGeneration != rev.historyGeneration)
            throw ConflictException("History version changed")
        rev.countedView = rev.countedView || views.existsByUserIdAndVideoId(user.id, videoId)
        progress.findByUserIdAndVideoId(user.id, videoId)?.let {
            rev.rewarded25 = rev.rewarded25 || it.rewarded25
            rev.rewarded50 = rev.rewarded50 || it.rewarded50
            rev.rewarded90 = rev.rewarded90 || it.rewarded90
        }
        rev.historyGeneration++
        rev.progressEventAtMs = null
        revisions.save(rev)
        views.deleteByUserIdAndVideoId(user.id, videoId)
        viewEvents.deleteAllByUserIdAndVideoId(user.id, videoId)
        progress.deleteByUserIdAndVideoId(user.id, videoId)
        return mapOf("status" to "removed", "videoId" to videoId)
    }

    @Transactional
    fun saveProgress(videoId: Long, user: User, request: VideoProgressRequest): VideoDto {
        abuse.requireAllowed(user.id, "progress")
        val viewer = users.lockViewer(user)
        val video = videos.lockActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val duration = video.durationSec?.takeIf { it > 0 } ?: request.durationSec?.takeIf { it > 0 }
        if (duration != null && request.positionSec > duration + 2) {
            throw ValidationException("positionSec cannot exceed durationSec")
        }
        val position = request.positionSec.coerceAtLeast(0).let { duration?.let(it::coerceAtMost) ?: it }
        val rev = revisions.revision(viewer.id, id)
        if ((request.historyGeneration ?: 0) != rev.historyGeneration)
            throw ConflictException("History version changed; reopen the video")
        val now = Instant.now()
        val at = eventTime(request.eventAtMs, now)
        val newest = request.eventAtMs == null || rev.progressEventAtMs?.let { at > it } != false
        if (request.offlineResume) {
            val resume = progress.findByUserIdAndVideoId(viewer.id, id)
                ?: VideoProgress(userId = user.id, videoId = id, startedAt = now)
            if (newest && position > resume.positionSec && !resume.completed) {
                resume.positionSec = position
                resume.durationSec = duration
                resume.updatedAt = now
                resume.lastOpenedAt = now
                progress.save(resume)
                rev.progressEventAtMs = maxOf(at, rev.progressEventAtMs ?: 0)
                revisions.save(rev)
            }
            return mapper.toDto(video, viewer)
        }
        // Progress can reach us first when the browser reconnects or closes.
        val linked = if (newest && request.impressionId != null && request.impressionSurface != null)
            interactions.recordImpression(id, viewer, request.impressionSurface, request.impressionSession, request.impressionId)
        else null
        val row = progress.findByUserIdAndVideoId(viewer.id, id)
            ?: VideoProgress(userId = user.id, videoId = id, startedAt = now)
        val previousWatched = row.watchedSec ?: 0.0
        if (!newest && position <= row.maxPositionSec && (request.watchedSec ?: 0.0) <= previousWatched)
            return mapper.toDto(video, viewer)
        val wasComplete = row.completed
        if (newest) {
            row.positionSec = position
            row.durationSec = duration
            row.lastOpenedAt = now
            rev.progressEventAtMs = maxOf(at, rev.progressEventAtMs ?: 0)
        }
        row.maxPositionSec = maxOf(row.maxPositionSec, position)
        if (request.watchedSec != null) {
            row.watchedSec = maxOf(row.watchedSec ?: 0.0, request.watchedSec).coerceAtMost(86_400.0)
        }
        row.updatedAt = now
        val completedNow = VideoScoring.isCompletedPlayback(row.maxPositionSec, row.watchedSec, duration)
        if (completedNow && !row.completed) row.completedAt = now
        row.completed = row.completed || completedNow
        val positionPercent = VideoScoring.progressPercent(row.maxPositionSec, duration) ?: 0
        val engagementPercent = VideoScoring.watchedPercent(row.watchedSec, duration)?.coerceAtMost(positionPercent)
            ?: positionPercent
        row.rewarded25 = row.rewarded25 || rev.rewarded25
        row.rewarded50 = row.rewarded50 || rev.rewarded50
        row.rewarded90 = row.rewarded90 || rev.rewarded90
        preferences.rewardProgress(viewer, video, row, engagementPercent)
        rev.rewarded25 = row.rewarded25
        rev.rewarded50 = row.rewarded50
        rev.rewarded90 = row.rewarded90
        progress.save(row)

        // Only legacy clients use the most recent exposure as a fallback.
        val watched = row.watchedSec ?: 0.0
        if (newest && !wasComplete && (watched > previousWatched || completedNow)) {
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
        recordInitialViewIfEligible(video, viewer, row, duration, rev)
        revisions.save(rev)

        if (video.durationSec == null && duration != null) {
            video.durationSec = duration
            video.updatedAt = now
            videos.save(video)
        }
        return mapper.toDto(video, viewer)
    }

    private fun recordInitialViewIfEligible(video: Video, user: User, row: VideoProgress, durationSec: Int?, rev: VideoUserRevision) {
        val watchedSec = row.watchedSec ?: return
        val videoId = requireNotNull(video.id)
        if (!VideoScoring.hasMinimumWatch(watchedSec, durationSec)) return
        if (views.existsByUserIdAndVideoId(user.id, videoId)) {
            rev.countedView = true
            return
        }
        if (rev.countedView) {
            // Restore personal history after an intentional new playback, never recount a historical view.
            abuse.requireAllowed(user.id, "view")
            views.save(VideoView(userId = user.id, videoId = videoId))
            return
        }

        val decision = abuse.classifyView(user.id, videoId, durationSec, row)
        viewEvents.save(VideoViewEvent(userId = user.id, videoId = videoId, suspicious = decision.suspicious))
        if (decision.suspicious) return

        views.save(VideoView(userId = user.id, videoId = videoId))
        rev.countedView = true
        video.views += 1
        preferences.view(user, video, false)
        videos.save(video)
    }

    @Transactional
    fun view(videoId: Long, user: User): VideoDto {
        val viewer = users.lockViewer(user)
        val video = videos.lockActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val row = progress.findByUserIdAndVideoId(viewer.id, id)
        val rev = revisions.revision(viewer.id, id)
        val existing = views.findByUserIdAndVideoId(viewer.id, id)
        // The persisted timestamp keeps retries idempotent even after a process restart.
        if (existing != null && existing.createdAt.isAfter(Instant.now().minusSeconds(21600))) {
            abuse.requireAllowed(viewer.id, "view")
            return mapper.toDto(video, viewer)
        }
        val decision = abuse.classifyView(viewer.id, id, video.durationSec, row)
        viewEvents.save(VideoViewEvent(userId = viewer.id, videoId = id, suspicious = decision.suspicious))
        if (decision.suspicious) return mapper.toDto(video, viewer)
        if (existing == null) {
            views.save(VideoView(userId = viewer.id, videoId = id))
            if (!rev.countedView) {
                video.views++
                preferences.view(viewer, video, false)
            }
        } else {
            existing.createdAt = Instant.now()
            views.save(existing)
            preferences.view(viewer, video, true)
        }
        rev.countedView = true
        revisions.save(rev)
        return mapper.toDto(video, viewer)
    }
}
