package com.melltok.worker

import com.melltok.service.VideoAiResult
import io.swagger.v3.oas.annotations.Hidden
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.web.bind.annotation.*
import java.nio.file.Files

// Keep small downloads at the original 120-second limit; large verified media
// has a bounded allowance for a 512 KiB/s connection plus startup overhead.
internal fun workerTransferSeconds(size: Long): Long {
    require(size in 1..MAX_MEDIA)
    val bytesPerSecond = 512L * 1024
    return maxOf(120L, 30L + (size + bytesPerSecond - 1) / bytesPerSecond)
}

@Hidden
@RestController
@RequestMapping("/internal/worker/v1")
class WorkerController(
    private val protocol: WorkerProtocol,
    private val queue: WorkerQueue,
    private val media: WorkerMedia,
    private val request: HttpServletRequest,
    private val response: HttpServletResponse
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(InvalidWorkerMedia::class)
    fun invalidMedia() {
        response.status = 409
        response.setHeader("X-Worker-Error", "MEDIA_INVALID")
    }

    private fun worker(): String {
        response.setHeader("Cache-Control", "no-store")
        return protocol.authenticate(request)
    }

    @PostMapping("/check")
    fun check(): Receipt {
        val id = worker()
        protocol.read(request, EmptyRequest::class.java)
        request.getHeader("X-Worker-Version")?.let { version ->
            queue.report(id, version, requireNotNull(request.getHeader("X-Model-Available")?.toBooleanStrictOrNull()))
        }
        return Receipt("ONLINE")
    }

    @PostMapping("/claim")
    fun claim(): Assignment? {
        val id = worker()
        protocol.read(request, EmptyRequest::class.java)
        val (job, skipped, paused) = queue.claim(id)
        if (paused) response.setHeader("X-Worker-Paused", "1")
        if (skipped) response.setHeader("X-Worker-Skipped", "1")
        if (job == null) response.status = 204
        else log.info("worker={} claim job={} attempt={} video={}", id, job.ticket.jobId,
            job.ticket.attempt, job.ticket.videoId)
        return job
    }

    @PostMapping("/heartbeat")
    fun heartbeat() = queue.status(worker(), protocol.read(request, Ticket::class.java), true)

    @PostMapping("/status")
    fun status() = queue.status(worker(), protocol.read(request, Ticket::class.java))

    @PostMapping("/download")
    fun download() {
        val id = worker()
        val ticket = protocol.read(request, Ticket::class.java)
        val source = queue.source(id, ticket) ?: stale()
        media.verified(source, ticket) { path ->
            if (worker() != id || queue.source(id, ticket) != source) stale()
            response.contentType = "application/octet-stream"
            response.setContentLengthLong(source.second)
            response.setHeader("X-Content-Type-Options", "nosniff")
            response.setHeader("X-Media-SHA256", ticket.sha256)
            val deadline = System.nanoTime() + workerTransferSeconds(source.second) * 1_000_000_000L
            Files.newInputStream(path).use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    // A partial response fails the declared length and checksum. Retry under a valid lease.
                    if (System.nanoTime() > deadline) break
                    response.outputStream.write(buffer, 0, count)
                }
            }
        }
    }

    @PostMapping("/complete")
    fun complete(): Receipt {
        val id = worker()
        val dto = protocol.read(request, Completion::class.java)
        return finish(id, dto.ticket, dto.metadata(), protocol.fingerprint(dto))
    }

    @PostMapping("/fail")
    fun fail(): Receipt {
        val id = worker()
        val dto = protocol.read(request, Failure::class.java)
        return finish(id, dto.ticket, dto.result(), protocol.fingerprint(dto))
    }

    private fun finish(id: String, ticket: Ticket, result: VideoAiResult, fingerprint: String): Receipt {
        val source = queue.source(id, ticket, fingerprint)
        if (source != null && result.aiError == null) media.verified(source, ticket)
        if (worker() != id) stale()
        val receipt = queue.finish(id, ticket, result, fingerprint)
        log.info("worker={} finish job={} attempt={} video={} disposition={} code={}", id,
            ticket.jobId, ticket.attempt, ticket.videoId, receipt.status, result.aiError ?: result.aiStatus)
        return receipt
    }
}
