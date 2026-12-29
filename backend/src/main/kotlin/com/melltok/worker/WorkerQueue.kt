package com.melltok.worker

import com.melltok.exception.ConflictException
import com.melltok.model.*
import com.melltok.repository.*
import com.melltok.service.*
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

internal fun stale(): Nothing = throw ConflictException("Worker lease or media changed")
internal const val MAX_MEDIA = 500L * 1024 * 1024

data class ClaimResult(val assignment: Assignment? = null, val skipped: Boolean = false, val paused: Boolean = false)

@Service
class WorkerQueue(
    private val queue: VideoAiJobService,
    private val control: AiQueueControl,
    private val jobs: VideoAiJobRepository,
    private val items: VideoAiJobItemRepository,
    private val videos: VideoRepository
) {
    fun report(worker: String, version: String, available: Boolean) {
        require(version.matches(Regex("[0-9]{1,4}[.][0-9]{1,4}[.][0-9]{1,4}")))
        queue.registerRemoteWorker(worker, version, available)
    }

    @Transactional
    fun claim(worker: String): ClaimResult {
        queue.registerRemoteWorker(worker)
        val claim = queue.claimRemote(worker) ?: return ClaimResult(paused = control.pausedForClaim())
        val target = queue.start(claim)?.singleOrNull()
        if (target == null) {
            queue.complete(claim, emptyList())
            return ClaimResult(skipped = true)
        }
        val hash = target.fileHash
        val size = target.sizeBytes
        if (hash == null || !hash.matches(Regex("[0-9a-f]{64}")) || size == null || size !in 1..MAX_MEDIA) {
            queue.fail(claim, "MEDIA_INVALID")
            return ClaimResult(skipped = true)
        }
        val ticket = Ticket(claim.id, claim.attempt, target.id, hash)
        return ClaimResult(assignment(locked(worker, ticket), ticket, size))
    }

    private fun assignment(job: VideoAiJob, ticket: Ticket, size: Long) =
        Assignment(ticket, job.leaseUntil ?: stale(), if (job.reprocess) "REPROCESS" else "ANALYZE", size,
            videos.findById(ticket.videoId).orElseThrow { ConflictException("Video not found") }.uploadReview != null)

    private fun locked(worker: String, ticket: Ticket): VideoAiJob {
        val job = jobs.lockById(ticket.jobId) ?: stale()
        if (job.workerId != worker || job.attempts != ticket.attempt ||
            job.status != VideoAiJobStatus.PROCESSING || job.leaseUntil?.isAfter(Instant.now()) != true) stale()
        return job
    }

    private fun media(job: VideoAiJob, ticket: Ticket): VideoAiJobItem {
        val item = items.findAllByJob_IdOrderByVideoId(job.id).singleOrNull {
            it.status == VideoAiItemStatus.RUNNING && it.videoId == ticket.videoId
        } ?: stale()
        val video = videos.lockAllByIdIn(listOf(ticket.videoId)).singleOrNull() ?: stale()
        if (video.status == VideoStatus.DELETED || video.aiStatus != VideoAiStatus.RUNNING ||
            item.mediaHash != ticket.sha256 || video.fileHash != item.mediaHash ||
            item.mediaName != video.storedFileName || item.mediaSize != video.sizeBytes ||
            job.leaseUntil?.isAfter(Instant.now()) != true) stale()
        return item
    }

    private fun Ticket.claim(worker: String) = ClaimedVideoAiJob(jobId, listOf(videoId), false, attempt, worker)

    @Transactional
    fun status(worker: String, ticket: Ticket, renew: Boolean = false): Assignment {
        // heartbeat takes the worker lock before the job lock. A mismatched item rolls back renewal.
        if (renew && !queue.heartbeat(ticket.claim(worker))) stale()
        val job = locked(worker, ticket)
        return assignment(job, ticket, media(job, ticket).mediaSize ?: stale())
    }

    @Transactional
    fun source(worker: String, ticket: Ticket, fingerprint: String? = null): Pair<String, Long>? {
        val job = jobs.lockById(ticket.jobId) ?: stale()
        if (fingerprint != null && job.lastCompletedWorker == worker &&
            job.lastCompletedAttempt == ticket.attempt && job.lastResultDigest == fingerprint) return null
        val item = media(locked(worker, ticket), ticket)
        return (item.mediaName ?: stale()) to (item.mediaSize ?: stale())
    }

    @Transactional
    fun finish(worker: String, ticket: Ticket, result: VideoAiResult, fingerprint: String): Receipt {
        if (source(worker, ticket, fingerprint) == null) return Receipt("ALREADY_APPLIED")
        val job = locked(worker, ticket)
        if (queue.complete(ticket.claim(worker), listOf(result)) != AiCompletionDisposition.APPLIED) stale()
        job.lastResultDigest = fingerprint
        return Receipt("APPLIED")
    }
}
