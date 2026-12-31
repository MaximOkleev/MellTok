package com.melltok.service

import com.melltok.exception.NotFoundException
import com.melltok.exception.ValidationException
import com.melltok.model.*
import com.melltok.repository.*
import java.time.Instant

// Account first, then video, in every interaction transaction. The account lock
// also serializes insertion of previously absent progress/preference/revision rows.
internal fun UserRepository.lockViewer(user: User): User =
    lockAccount(user.id) ?: throw NotFoundException("User not found")

internal fun VideoRepository.lockActiveVideo(videoId: Long): Video =
    (lockAllByIdIn(listOf(videoId)).singleOrNull() ?: throw NotFoundException("Video not found")).also {
        if (it.status != VideoStatus.ACTIVE || it.processingStatus != VideoProcessingStatus.READY)
            throw NotFoundException("Video is not available")
    }

internal fun VideoUserRevisionRepository.revision(userId: Long, videoId: Long): VideoUserRevision =
    findByUserIdAndVideoId(userId, videoId) ?: VideoUserRevision(userId = userId, videoId = videoId)

internal fun eventTime(eventAtMs: Long?, now: Instant = Instant.now()): Long {
    if (eventAtMs == null) return now.toEpochMilli()
    if (eventAtMs <= 0 || eventAtMs > now.toEpochMilli() + 300_000)
        throw ValidationException("Invalid event time")
    return eventAtMs
}
