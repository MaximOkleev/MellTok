package com.melltok.service

import com.melltok.dto.VideoAiJobDto
import com.melltok.exception.ConflictException
import com.melltok.exception.NotFoundException
import com.melltok.exception.ValidationException
import com.melltok.model.*
import com.melltok.repository.VideoAiJobItemRepository
import com.melltok.repository.VideoAiJobRepository
import com.melltok.repository.VideoAiRemoteWorkerRepository
import com.melltok.repository.VideoRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

data class ClaimedVideoAiJob(
    val id: String, val videoIds: List<Long>, val reprocess: Boolean, val attempt: Int,
    val workerId: String = "local"
)

enum class AiCompletionDisposition { APPLIED, ALREADY_APPLIED, STALE }

@Service
class VideoAiJobService(
    private val jobs: VideoAiJobRepository,
    private val items: VideoAiJobItemRepository,
    private val remoteWorkers: VideoAiRemoteWorkerRepository,
    private val videos: VideoRepository,
    private val mapper: VideoMapperService,
    private val states: VideoAiStateService,
    private val control: AiQueueControl,
    @param:Value("\${ai.jobs.lease-seconds:7200}") private val leaseSeconds: Long,
    @param:Value("\${ai.jobs.remote-lease-seconds:90}") private val remoteLeaseSeconds: Long,
    @param:Value("\${ai.jobs.remote-max-failures:3}") private val remoteMaxFailures: Int
) {
    private val batchSize = 100
    private val claimSize = 4
    private val local = "local"
    private val retryable = setOf("MODEL_UNAVAILABLE", "MODEL_MISSING", "MODEL_ERROR",
        "CLIP_UNAVAILABLE", "INVALID_RESPONSE", "MISSING_RESULT")

    @Transactional
    fun retryAiFailures(user: User) = enqueueBatch(videos.lockAiFailureIds(), user)

    @Transactional
    fun enqueueUnprocessed(user: User) = enqueueBatch(videos.lockUnprocessedIds(), user)

    private fun enqueueBatch(candidates: List<Long>, user: User): List<VideoAiJobDto> {
        if (candidates.isEmpty()) return emptyList()
        val batch = UUID.randomUUID().toString()
        val activeIds = jobs.findAllByStatusIn(listOf(VideoAiJobStatus.QUEUED, VideoAiJobStatus.PROCESSING))
            .flatMap { parseIds(it.videoIds) }.toSet()
        return candidates.filterNot { it in activeIds }.chunked(batchSize).map { enqueue(it, reprocess = false, user = user, batchId = batch) }
    }

    @Transactional
    fun enqueue(videoIds: List<Long>, reprocess: Boolean, user: User, batchId: String? = null): VideoAiJobDto =
        toDto(enqueueJob(videoIds, reprocess, user.id, batchId), user)

    @Transactional
    fun enqueueImported(videoId: Long) {
        enqueueJob(listOf(videoId), false, null, null)
    }

    private fun enqueueJob(videoIds: List<Long>, reprocess: Boolean, requestedBy: Long?, batchId: String?): VideoAiJob {
        val requestedIds = videoIds.distinct().take(batchSize).sorted()
        if (requestedIds.isEmpty()) throw ValidationException("No videos available for AI processing")
        val rows = videos.lockAllByIdIn(requestedIds).filter { it.status != VideoStatus.DELETED }
        val ids = rows.mapNotNull { it.id }.sorted()
        if (ids.isEmpty()) throw ValidationException("No videos available for AI processing")
        val activeKey = fingerprint(ids, reprocess)
        jobs.findByActiveKey(activeKey)?.let { return it }
        if (jobs.findAllByStatusIn(listOf(VideoAiJobStatus.QUEUED, VideoAiJobStatus.PROCESSING))
                .any { active -> parseIds(active.videoIds).any { it in ids } }) {
            throw ConflictException("Some videos already have an active AI job")
        }
        rows.forEach {
            it.aiStatus = VideoAiStatus.PENDING
            it.aiError = null
        }
        val now = Instant.now()
        val job = jobs.save(VideoAiJob(
            id = UUID.randomUUID().toString(), videoIds = ids.joinToString(","), reprocess = reprocess,
            requestedBy = requestedBy, batchId = batchId, activeKey = activeKey, createdAt = now, updatedAt = now
        ))
        items.saveAll(ids.map { VideoAiJobItem(job = job, videoId = it) })
        return job
    }

    @Transactional(readOnly = true)
    fun get(id: String, user: User): VideoAiJobDto =
        toDto(jobs.findById(id).orElseThrow { NotFoundException("AI job not found") }, user)

    @Transactional
    fun registerRemoteWorker(id: String, version: String? = null, model: Boolean? = null) {
        if (id == local || !id.matches(Regex("[a-zA-Z0-9._-]{1,64}")))
            throw ValidationException("Invalid worker id")
        val worker = remoteWorkers.lockById(id) ?: VideoAiRemoteWorker(id)
        worker.lastSeenAt = Instant.now()
        if (version != null) {
            worker.workerVersion = version
            worker.modelAvailable = model
        }
        remoteWorkers.save(worker)
    }

    @Transactional(readOnly = true)
    fun onlineRemoteWorkers(): Long =
        remoteWorkers.countByLastSeenAtAfter(Instant.now().minusSeconds(remoteLeaseSeconds.coerceIn(5, 600)))

    @Transactional
    fun claimNext(): ClaimedVideoAiJob? = claim(local)

    @Transactional
    fun claimRemote(workerId: String): ClaimedVideoAiJob? {
        val worker = remoteWorkers.lockById(workerId) ?: throw NotFoundException("Worker not registered")
        val existing = jobs.findOwned(workerId, VideoAiJobStatus.PROCESSING,
            Instant.now(), PageRequest.of(0, 1)).firstOrNull()?.takeIf {
                it.status == VideoAiJobStatus.PROCESSING && it.workerId == workerId && it.leaseUntil?.isAfter(Instant.now()) == true
            }
        val result = if (existing == null) claim(workerId) else ClaimedVideoAiJob(
            existing.id, jobItems(existing).filter { it.status == VideoAiItemStatus.RUNNING }.map { it.videoId },
            existing.reprocess, existing.attempts, workerId)
        worker.lastSeenAt = Instant.now()
        return result
    }

    private fun claim(workerId: String): ClaimedVideoAiJob? {
        if (control.pausedForClaim()) return null
        val now = Instant.now()
        val job = jobs.findClaimable(VideoAiJobStatus.QUEUED, VideoAiJobStatus.PROCESSING,
            now, PageRequest.of(0, 1)).firstOrNull() ?: return null
        if (job.status != VideoAiJobStatus.QUEUED &&
            (job.status != VideoAiJobStatus.PROCESSING || job.leaseUntil?.isAfter(now) == true)) return null
        val rows = jobItems(job)
        if (job.status == VideoAiJobStatus.PROCESSING) releaseItems(job, rows, now)
        val pending = rows.filter { it.status == VideoAiItemStatus.PENDING }.take(
            if (workerId == local) claimSize else 1)
        if (pending.isEmpty()) {
            finishBatch(job, rows, now)
            return null
        }
        pending.forEach {
            it.status = VideoAiItemStatus.RUNNING
            it.mediaName = null
            it.mediaHash = null
            it.mediaSize = null
        }
        job.status = VideoAiJobStatus.PROCESSING
        job.attempts += 1
        job.workerId = workerId
        job.error = null
        job.startedAt = now
        job.updatedAt = now
        job.leaseUntil = now.plusSeconds(leaseFor(workerId))
        return ClaimedVideoAiJob(job.id, pending.map { it.videoId }, job.reprocess, job.attempts, workerId)
    }

    @Transactional
    fun heartbeat(claim: ClaimedVideoAiJob): Boolean {
        val worker = if (claim.workerId != local) remoteWorkers.lockById(claim.workerId) ?: return false else null
        val job = ownedJob(claim) ?: return false
        val now = Instant.now()
        job.leaseUntil = now.plusSeconds(leaseFor(claim.workerId))
        job.updatedAt = now
        worker?.lastSeenAt = now
        return true
    }

    @Transactional
    fun start(claim: ClaimedVideoAiJob): List<VideoAiTarget>? {
        val job = ownedJob(claim) ?: return null
        val running = jobItems(job).filter { it.status == VideoAiItemStatus.RUNNING }
        val byId = lockVideos(running)
        val valid = running.mapNotNull { item ->
            val video = byId[item.videoId]
            if (video == null || video.status == VideoStatus.DELETED) {
                skip(item, "video_deleted")
                null
            } else if (item.mediaName != null && !sameMedia(item, video)) {
                skip(item, "media_changed")
                markPending(video)
                null
            } else {
                item.mediaName = video.storedFileName
                item.mediaHash = video.fileHash
                item.mediaSize = video.sizeBytes
                item.videoId
            }
        }
        return if (valid.isEmpty()) emptyList() else states.start(valid)
    }

    @Transactional
    fun complete(claim: ClaimedVideoAiJob, results: List<VideoAiResult>): AiCompletionDisposition {
        val job = jobs.lockById(claim.id) ?: return AiCompletionDisposition.STALE
        if (job.lastCompletedAttempt == claim.attempt && job.lastCompletedWorker == claim.workerId)
            return AiCompletionDisposition.ALREADY_APPLIED
        if (!owns(job, claim)) return AiCompletionDisposition.STALE
        if (results.map { it.id }.distinct().size != results.size)
            throw ValidationException("Duplicate AI result")
        val rows = jobItems(job)
        val running = rows.filter { it.status == VideoAiItemStatus.RUNNING }
        val byId = lockVideos(running)
        if (running.any { it.mediaName == null && byId[it.videoId]?.status?.let { status -> status != VideoStatus.DELETED } == true })
            return AiCompletionDisposition.STALE
        val byResult = results.associateBy { it.id }
        val accepted = mutableListOf<Long>()
        val payload = mutableListOf<VideoAiResult>()
        running.forEach { item ->
            val video = byId[item.videoId]
            val raw = byResult[item.videoId]
            if (video == null || video.status == VideoStatus.DELETED) {
                skip(item, "video_deleted")
            } else if (item.mediaName == null || !sameMedia(item, video)) {
                skip(item, "media_changed")
                markPending(video)
            } else {
                val error = raw?.aiError?.uppercase() ?: if (raw == null) "MISSING_RESULT" else null
                if (claim.workerId != local && error in retryable &&
                    ++item.failures < remoteMaxFailures.coerceIn(1, 10)) {
                    resetItem(item)
                    item.error = error
                    markPending(video)
                } else {
                    accepted += item.videoId
                    raw?.let { payload += if (claim.workerId == local) it else
                        it.copy(previewFileName = null, thumbnailSheetFileName = null, durationSec = null) }
                }
            }
        }
        val completion = if (accepted.isEmpty()) VideoAiCompletion(emptyList(), 0)
            else states.complete(accepted, payload)
        val completedVideos = completion.videos.associateBy { it.id }
        running.filter { it.videoId in accepted }.forEach { item ->
            val video = completedVideos[item.videoId]
            item.status = when (video?.aiStatus) {
                VideoAiStatus.READY -> VideoAiItemStatus.READY
                VideoAiStatus.UNKNOWN -> VideoAiItemStatus.UNKNOWN
                VideoAiStatus.FAILED -> VideoAiItemStatus.FAILED
                else -> VideoAiItemStatus.SKIPPED
            }
            item.error = video?.aiError ?: if (video == null) "video_changed" else null
        }
        job.updatedVideos += completion.updated
        job.lastCompletedAttempt = claim.attempt
        job.lastCompletedWorker = claim.workerId
        finishBatch(job, rows, Instant.now())
        return AiCompletionDisposition.APPLIED
    }

    @Transactional
    fun fail(claim: ClaimedVideoAiJob, error: String) {
        val job = ownedJob(claim) ?: return
        val rows = jobItems(job)
        val running = rows.filter { it.status == VideoAiItemStatus.RUNNING }
        val byId = lockVideos(running)
        val failedIds = running.mapNotNull { item ->
            val video = byId[item.videoId]
            if (video == null || video.status == VideoStatus.DELETED) {
                skip(item, "video_deleted")
                null
            } else if (item.mediaName != null && !sameMedia(item, video)) {
                skip(item, "media_changed")
                markPending(video)
                null
            } else {
                item.status = VideoAiItemStatus.FAILED
                item.error = aiErrorCode(error) ?: "analysis_failed"
                item.videoId
            }
        }
        if (failedIds.isNotEmpty()) states.fail(failedIds, error)
        finishBatch(job, rows, Instant.now())
    }

    @Transactional
    fun release(claim: ClaimedVideoAiJob): Boolean {
        val job = ownedJob(claim) ?: return false
        releaseItems(job, jobItems(job), Instant.now())
        return true
    }

    @Transactional
    fun requeueExpired(): Int {
        val now = Instant.now()
        val expired = jobs.findExpired(VideoAiJobStatus.PROCESSING, now, PageRequest.of(0, 20))
        expired.forEach { releaseItems(it, jobItems(it), now) }
        return expired.size
    }

    private fun releaseItems(job: VideoAiJob, rows: List<VideoAiJobItem>, now: Instant) {
        val running = rows.filter { it.status == VideoAiItemStatus.RUNNING }
        val byId = lockVideos(running)
        running.forEach { item ->
            val video = byId[item.videoId]
            if (video != null && video.status != VideoStatus.DELETED) markPending(video)
            resetItem(item)
        }
        job.workerId = null
        job.leaseUntil = null
        job.status = VideoAiJobStatus.QUEUED
        job.updatedAt = now
    }

    private fun finishBatch(job: VideoAiJob, rows: List<VideoAiJobItem>, now: Instant) {
        job.workerId = null
        job.leaseUntil = null
        job.updatedAt = now
        if (rows.any { it.status == VideoAiItemStatus.PENDING || it.status == VideoAiItemStatus.RUNNING }) {
            job.status = VideoAiJobStatus.QUEUED
            return
        }
        val failure = rows.firstOrNull { it.status == VideoAiItemStatus.FAILED }
        job.status = if (failure == null) VideoAiJobStatus.READY else VideoAiJobStatus.FAILED
        job.error = failure?.error
        job.activeKey = null
        job.completedAt = now
    }

    private fun resetItem(item: VideoAiJobItem) {
        item.status = VideoAiItemStatus.PENDING
        item.error = null
        item.mediaName = null
        item.mediaHash = null
        item.mediaSize = null
    }

    private fun skip(item: VideoAiJobItem, error: String) {
        item.status = VideoAiItemStatus.SKIPPED
        item.error = error
    }

    private fun markPending(video: Video) {
        if (video.aiStatus == VideoAiStatus.RUNNING) {
            video.aiStatus = VideoAiStatus.PENDING
            video.aiError = null
        }
    }

    private fun sameMedia(item: VideoAiJobItem, video: Video): Boolean =
        item.mediaName == video.storedFileName && item.mediaHash == video.fileHash && item.mediaSize == video.sizeBytes

    private fun lockVideos(rows: List<VideoAiJobItem>): Map<Long, Video> =
        if (rows.isEmpty()) emptyMap() else videos.lockAllByIdIn(rows.map { it.videoId }.sorted()).associateBy { requireNotNull(it.id) }

    private fun jobItems(job: VideoAiJob): List<VideoAiJobItem> {
        val saved = items.findAllByJob_IdOrderByVideoId(job.id)
        return if (saved.isNotEmpty()) saved else items.saveAll(parseIds(job.videoIds).distinct().sorted().map {
            VideoAiJobItem(job = job, videoId = it)
        })
    }

    private fun toDto(job: VideoAiJob, user: User): VideoAiJobDto {
        val ids = parseIds(job.videoIds)
        val resultVideos = if (job.status == VideoAiJobStatus.READY || job.status == VideoAiJobStatus.FAILED)
            mapper.toDtos(videos.findAllById(ids), user) else emptyList()
        return VideoAiJobDto(
            id = job.id, status = job.status.name, videoIds = ids, reprocess = job.reprocess,
            attempts = job.attempts, updated = job.updatedVideos, error = job.error,
            createdAt = job.createdAt, updatedAt = job.updatedAt, completedAt = job.completedAt, videos = resultVideos
        )
    }

    private fun leaseFor(workerId: String): Long =
        if (workerId == local) leaseSeconds.coerceAtLeast(60) else remoteLeaseSeconds.coerceIn(5, 600)

    private fun ownedJob(claim: ClaimedVideoAiJob): VideoAiJob? =
        jobs.lockById(claim.id)?.takeIf { owns(it, claim) }

    private fun owns(job: VideoAiJob, claim: ClaimedVideoAiJob): Boolean =
        job.status == VideoAiJobStatus.PROCESSING && job.attempts == claim.attempt &&
            job.workerId == claim.workerId && job.leaseUntil?.isAfter(Instant.now()) == true

    private fun parseIds(value: String): List<Long> = value.split(',').mapNotNull { it.toLongOrNull() }

    private fun fingerprint(ids: List<Long>, reprocess: Boolean): String {
        val input = "${if (reprocess) "reprocess" else "analyze"}:${ids.joinToString(",")}".toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(input).joinToString("") { "%02x".format(it) }
    }
}
