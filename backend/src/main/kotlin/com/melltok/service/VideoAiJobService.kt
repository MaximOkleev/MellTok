package com.melltok.service

import com.melltok.dto.VideoAiJobDto
import com.melltok.exception.NotFoundException
import com.melltok.exception.ValidationException
import com.melltok.exception.ConflictException
import com.melltok.model.User
import com.melltok.model.VideoAiJob
import com.melltok.model.VideoAiStatus
import com.melltok.model.VideoAiJobStatus
import com.melltok.model.VideoStatus
import com.melltok.repository.VideoAiJobRepository
import com.melltok.repository.VideoRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

data class ClaimedVideoAiJob(val id: String, val videoIds: List<Long>, val reprocess: Boolean, val attempt: Int)

@Service
class VideoAiJobService(
    private val jobs: VideoAiJobRepository,
    private val videos: VideoRepository,
    private val mapper: VideoMapperService,
    private val states: VideoAiStateService,
    @param:Value("\${ai.jobs.lease-seconds:7200}") private val leaseSeconds: Long
) {
    private val batchSize = 100

    @Transactional
    fun retryAiFailures(user: User): List<VideoAiJobDto> =
        videos.lockAiFailureIds().chunked(batchSize).map { enqueue(it, reprocess = false, user = user) }

    @Transactional
    fun enqueue(videoIds: List<Long>, reprocess: Boolean, user: User): VideoAiJobDto {
        val requestedIds = videoIds.distinct().take(batchSize).sorted()
        if (requestedIds.isEmpty()) throw ValidationException("No videos available for AI processing")
        val rows = videos.lockAllByIdIn(requestedIds)
            .filter { it.status != VideoStatus.DELETED }
        val ids = rows.mapNotNull { it.id }.sorted()
        if (ids.isEmpty()) throw ValidationException("No videos available for AI processing")
        val activeKey = fingerprint(ids, reprocess)
        jobs.findByActiveKey(activeKey)?.let { return toDto(it, user) }
        if (jobs.findAllByStatusIn(listOf(VideoAiJobStatus.QUEUED, VideoAiJobStatus.PROCESSING))
                .any { active -> parseIds(active.videoIds).any { it in ids } }) {
            throw ConflictException("Some videos already have an active AI job")
        }
        rows.forEach {
            it.aiStatus = VideoAiStatus.PENDING
            it.aiError = null
        }
        val now = Instant.now()
        val job = jobs.save(
            VideoAiJob(
                id = UUID.randomUUID().toString(),
                videoIds = ids.joinToString(","),
                reprocess = reprocess,
                requestedBy = user.id,
                activeKey = activeKey,
                createdAt = now,
                updatedAt = now
            )
        )
        return toDto(job, user)
    }

    @Transactional(readOnly = true)
    fun get(id: String, user: User): VideoAiJobDto =
        toDto(jobs.findById(id).orElseThrow { NotFoundException("AI job not found") }, user)

    @Transactional
    fun claimNext(): ClaimedVideoAiJob? {
        val now = Instant.now()
        val job = jobs.findClaimable(
            VideoAiJobStatus.QUEUED,
            VideoAiJobStatus.PROCESSING,
            now,
            PageRequest.of(0, 1)
        ).firstOrNull() ?: return null
        job.status = VideoAiJobStatus.PROCESSING
        job.attempts += 1
        job.error = null
        job.startedAt = now
        job.updatedAt = now
        job.leaseUntil = now.plusSeconds(leaseSeconds.coerceAtLeast(60))
        jobs.save(job)
        return ClaimedVideoAiJob(job.id, parseIds(job.videoIds), job.reprocess, job.attempts)
    }

    @Transactional
    fun start(claim: ClaimedVideoAiJob): List<VideoAiTarget>? {
        ownedJob(claim) ?: return null
        return states.start(claim.videoIds)
    }

    @Transactional
    fun complete(claim: ClaimedVideoAiJob, results: List<VideoAiResult>) {
        val job = ownedJob(claim) ?: return
        val completion = states.complete(claim.videoIds, results)
        val now = Instant.now()
        val failure = completion.videos.firstOrNull { it.aiStatus == VideoAiStatus.FAILED }
        job.status = if (failure == null) VideoAiJobStatus.READY else VideoAiJobStatus.FAILED
        job.updatedVideos = completion.updated
        job.error = failure?.aiError
        job.activeKey = null
        job.leaseUntil = null
        job.completedAt = now
        job.updatedAt = now
        jobs.save(job)
    }

    @Transactional
    fun fail(claim: ClaimedVideoAiJob, error: String) {
        val job = ownedJob(claim) ?: return
        states.fail(claim.videoIds, error)
        val now = Instant.now()
        job.status = VideoAiJobStatus.FAILED
        job.error = aiErrorCode(error) ?: "analysis_failed"
        job.activeKey = null
        job.leaseUntil = null
        job.completedAt = now
        job.updatedAt = now
        jobs.save(job)
    }

    private fun toDto(job: VideoAiJob, user: User): VideoAiJobDto {
        val ids = parseIds(job.videoIds)
        val resultVideos = if (job.status == VideoAiJobStatus.READY || job.status == VideoAiJobStatus.FAILED) {
            mapper.toDtos(videos.findAllById(ids), user)
        } else {
            emptyList()
        }
        return VideoAiJobDto(
            id = job.id,
            status = job.status.name,
            videoIds = ids,
            reprocess = job.reprocess,
            attempts = job.attempts,
            updated = job.updatedVideos,
            error = job.error,
            createdAt = job.createdAt,
            updatedAt = job.updatedAt,
            completedAt = job.completedAt,
            videos = resultVideos
        )
    }

    private fun ownedJob(claim: ClaimedVideoAiJob): VideoAiJob? =
        jobs.lockById(claim.id)?.takeIf {
            it.status == VideoAiJobStatus.PROCESSING && it.attempts == claim.attempt
        }

    private fun parseIds(value: String): List<Long> = value.split(',').mapNotNull { it.toLongOrNull() }

    private fun fingerprint(ids: List<Long>, reprocess: Boolean): String {
        val input = "${if (reprocess) "reprocess" else "analyze"}:${ids.joinToString(",")}".toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(input).joinToString("") { "%02x".format(it) }
    }
}
