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

@Service
class VideoInteractionService(
    private val videos: VideoRepository,
    private val likes: VideoLikeRepository,
    private val favorites: VideoFavoriteRepository,
    private val reports: VideoReportRepository,
    private val hidden: HiddenVideoRepository,
    private val impressions: VideoImpressionRepository,
    private val mapper: VideoMapperService,
    private val preferences: PreferenceService,
    private val abuse: AbuseProtectionService,
    @Value("\${app.quarantine-report-threshold:5}") private val quarantineReportThreshold: Long
) {
    @Transactional
    fun like(videoId: Long, user: User): VideoDto {
        abuse.requireAllowed(user.id, "like")
        val video = videos.requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val added = !likes.existsByUserIdAndVideoId(user.id, id)
        if (added) {
            likes.save(VideoLike(userId = user.id, videoId = id))
            video.likes += 1
        } else {
            likes.deleteByUserIdAndVideoId(user.id, id)
            video.likes = (video.likes - 1).coerceAtLeast(0)
        }
        preferences.like(user, video, added)
        return mapper.toDto(videos.save(video), user)
    }

    @Transactional
    fun favorite(videoId: Long, user: User): VideoDto {
        abuse.requireAllowed(user.id, "favorite")
        val video = videos.requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val added = !favorites.existsByUserIdAndVideoId(user.id, id)
        if (added) {
            favorites.save(VideoFavorite(userId = user.id, videoId = id))
            hidden.deleteByUserIdAndVideoId(user.id, id)
        } else {
            favorites.deleteByUserIdAndVideoId(user.id, id)
        }
        preferences.favorite(user, video, added)
        return mapper.toDto(video, user)
    }

    @Transactional
    fun notInterested(videoId: Long, user: User): Map<String, Any> {
        abuse.requireAllowed(user.id, "hide")
        val video = videos.requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        if (!hidden.existsByUserIdAndVideoId(user.id, id)) {
            hidden.save(HiddenVideo(userId = user.id, videoId = id, hiddenCategory = video.category, hiddenTags = video.tags))
        }
        return mapOf("status" to "hidden", "videoId" to id)
    }

    @Transactional
    fun undoNotInterested(videoId: Long, user: User): Map<String, Any> {
        hidden.deleteByUserIdAndVideoId(user.id, videoId)
        return mapOf("status" to "visible", "videoId" to videoId)
    }

    @Transactional
    fun report(videoId: Long, user: User, reason: String): Map<String, Any> {
        abuse.requireAllowed(user.id, "report")
        val video = videos.requireActiveVideo(videoId)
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

    fun recordImpression(videoId: Long, user: User?, surface: String) {
        if (surface !in setOf("feed", "recommended", "search", "latest", "popular", "favorites", "history", "continue", "collection")) {
            throw ValidationException("Unknown surface")
        }
        videos.requireActiveVideo(videoId)
        impressions.save(VideoImpression(userId = user?.id, videoId = videoId, surface = surface))
    }
}
