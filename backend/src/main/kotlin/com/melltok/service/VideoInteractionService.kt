package com.melltok.service

import com.melltok.dto.*
import com.melltok.exception.ConflictException
import com.melltok.exception.ValidationException
import com.melltok.model.*
import com.melltok.repository.*
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Service
class VideoInteractionService(
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val revisions: VideoUserRevisionRepository,
    private val likes: VideoLikeRepository,
    private val favorites: VideoFavoriteRepository,
    private val reports: VideoReportRepository,
    private val hidden: HiddenVideoRepository,
    private val impressions: VideoImpressionRepository,
    private val deliveries: RecommendationDeliveryRepository,
    private val progress: VideoProgressRepository,
    private val mapper: VideoMapperService,
    private val preferences: PreferenceService,
    private val abuse: AbuseProtectionService,
    @Value("\${app.quarantine-report-threshold:5}") private val quarantineReportThreshold: Long
) {
    @Transactional
    fun like(videoId: Long, user: User, active: Boolean? = null, eventAtMs: Long? = null): VideoDto {
        abuse.requireAllowed(user.id, "like")
        val viewer = users.lockViewer(user)
        val video = videos.lockActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val rev = revisions.revision(viewer.id, id)
        val at = eventTime(eventAtMs)
        if (eventAtMs != null && rev.likeEventAtMs?.let { at <= it } == true)
            return mapper.toDto(video, viewer)
        val previous = likes.findByUserIdAndVideoId(viewer.id, id)
        val desired = active ?: (previous == null)
        if (desired != (previous != null)) {
            if (desired) {
                likes.save(VideoLike(userId = viewer.id, videoId = id))
                video.likes++
            } else {
                likes.delete(requireNotNull(previous))
                video.likes = (video.likes - 1).coerceAtLeast(0)
            }
            if (previous == null || previous.createdAt > (viewer.preferencesResetAt ?: Instant.EPOCH))
                preferences.like(viewer, video, desired)
        }
        rev.likeEventAtMs = maxOf(at, rev.likeEventAtMs ?: 0)
        revisions.save(rev)
        return mapper.toDto(video, viewer)
    }

    @Transactional
    fun favorite(videoId: Long, user: User, active: Boolean? = null, eventAtMs: Long? = null): VideoDto {
        abuse.requireAllowed(user.id, "favorite")
        val viewer = users.lockViewer(user)
        val video = videos.lockActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val rev = revisions.revision(viewer.id, id)
        val at = eventTime(eventAtMs)
        if (eventAtMs != null && rev.favoriteEventAtMs?.let { at <= it } == true)
            return mapper.toDto(video, viewer)
        val previous = favorites.findByUserIdAndVideoId(viewer.id, id)
        val desired = active ?: (previous == null)
        if (desired != (previous != null)) {
            if (desired) {
                favorites.save(VideoFavorite(userId = viewer.id, videoId = id))
                hidden.deleteByUserIdAndVideoId(viewer.id, id)
            } else {
                favorites.delete(requireNotNull(previous))
            }
            if (previous == null || previous.createdAt > (viewer.preferencesResetAt ?: Instant.EPOCH))
                preferences.favorite(viewer, video, desired)
        }
        rev.favoriteEventAtMs = maxOf(at, rev.favoriteEventAtMs ?: 0)
        revisions.save(rev)
        return mapper.toDto(video, viewer)
    }

    @Transactional
    fun notInterested(videoId: Long, user: User): Map<String, Any> {
        abuse.requireAllowed(user.id, "hide")
        users.lockViewer(user)
        val video = videos.lockActiveVideo(videoId)
        val id = requireNotNull(video.id)
        if (!hidden.existsByUserIdAndVideoId(user.id, id)) {
            hidden.save(HiddenVideo(userId = user.id, videoId = id, hiddenCategory = video.category, hiddenTags = video.tags))
        }
        return mapOf("status" to "hidden", "videoId" to id)
    }

    @Transactional
    fun undoNotInterested(videoId: Long, user: User): Map<String, Any> {
        users.lockViewer(user)
        hidden.deleteByUserIdAndVideoId(user.id, videoId)
        return mapOf("status" to "visible", "videoId" to videoId)
    }

    @Transactional
    fun report(videoId: Long, user: User, reason: String): Map<String, Any> {
        abuse.requireAllowed(user.id, "report")
        users.lockViewer(user)
        val video = videos.lockActiveVideo(videoId)
        val id = requireNotNull(video.id)
        if (reports.existsByUserIdAndVideoIdAndStatus(user.id, id, VideoReportStatus.OPEN)) {
            throw ConflictException("An open report for this video already exists")
        }
        val cleanReason = reason.trim().take(200)
        reports.save(VideoReport(userId = user.id, videoId = id, reason = cleanReason))
        preferences.report(user, video, cleanReason)
        val openReports = reports.countByVideoIdAndStatus(id, VideoReportStatus.OPEN)
        if (openReports >= quarantineReportThreshold && video.status == VideoStatus.ACTIVE) {
            video.status = VideoStatus.QUARANTINED
            video.updatedAt = Instant.now()
            videos.save(video)
        }
        return mapOf("status" to "reported", "openReports" to openReports, "videoStatus" to video.status.name)
    }

    @Transactional
    fun recordImpression(videoId: Long, user: User?, surface: String, sessionId: UUID? = null,
                         eventId: UUID? = null): VideoImpression {
        if (user != null) users.lockViewer(user)
        if (user != null && eventId != null) {
            impressions.findByUserIdAndEventId(user.id, eventId)?.let {
                if (it.videoId != videoId || it.surface != surface) throw ConflictException("Impression mismatch")
                return it
            }
        }
        if (surface !in setOf("feed", "recommended", "search", "latest", "popular", "favorites", "history", "continue", "collection")) {
            throw ValidationException("Unknown surface")
        }
        videos.requireActiveVideo(videoId)
        val viewer = user?.takeIf { surface == "recommended" }
        val delivery = if (viewer != null && sessionId != null)
            deliveries.findByUserIdAndSessionIdAndVideoId(viewer.id, sessionId, videoId) else null
        return impressions.save(VideoImpression(eventId = eventId?.takeIf { user != null }, userId = user?.id, videoId = videoId, surface = surface,
            algorithmVersion = viewer?.let { "v19" }, reason = delivery?.reason,
            watchedAtShow = viewer?.let { progress.findByUserIdAndVideoId(it.id, videoId)?.watchedSec ?: 0.0 }))
    }
}
