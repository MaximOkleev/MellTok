package com.melltok.service

import com.melltok.model.User
import com.melltok.model.UserRole
import com.melltok.model.Video
import com.melltok.model.VideoAiJobStatus
import com.melltok.model.VideoAiStatus
import com.melltok.model.VideoAiJob
import com.melltok.model.VideoProcessingStatus
import com.melltok.model.VideoStatus
import com.melltok.repository.UserRepository
import com.melltok.repository.VideoAiJobRepository
import com.melltok.repository.VideoRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import com.melltok.exception.ConflictException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.response.MockRestResponseCreators.withServerError
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestTemplate
import java.util.UUID
import java.time.Instant

@SpringBootTest(properties = ["ai.jobs.initial-delay-ms=3600000"])
class VideoAiJobIntegrationTest @Autowired constructor(
    private val service: VideoAiJobService,
    private val worker: VideoAiJobWorker,
    private val control: AiQueueControl,
    private val diagnostics: AdminAiStatusService,
    private val jobs: VideoAiJobRepository,
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val remoteWorkers: com.melltok.repository.VideoAiRemoteWorkerRepository,
    private val restTemplate: RestTemplate
) {
    private lateinit var server: MockRestServiceServer
    private lateinit var admin: User
    private val createdVideoIds = mutableListOf<Long>()
    private val createdJobIds = mutableListOf<String>()
    private val workerIds = mutableListOf<String>()

    @BeforeEach
    fun setup() {
        server = MockRestServiceServer.bindTo(restTemplate).build()
        admin = users.save(User(username = "ai-job-${UUID.randomUUID()}", passwordHash = "unused", role = UserRole.ADMIN))
    }

    @AfterEach
    fun cleanup() {
        try {
            server.verify()
        } finally {
            jobs.deleteAllById(createdJobIds)
            videos.deleteAllById(createdVideoIds)
            remoteWorkers.deleteAllById(workerIds)
            users.deleteById(admin.id)
        }
    }

    @Test
    fun `duplicate active request reuses job and a completed request can run again`() {
        val video = video()
        val first = service.enqueue(listOf(video.id!!, video.id!!), reprocess = false, user = admin)
        createdJobIds += first.id
        val duplicate = service.enqueue(listOf(video.id!!), reprocess = false, user = admin)
        assertEquals(first.id, duplicate.id)
        assertEquals("QUEUED", duplicate.status)

        server.expect { request -> assertEquals("http://localhost:18090/analyze-existing", request.uri.toString()) }
            .andRespond(withSuccess(
                """{"videos":[{"id":${video.id},"category":"Игры","confidence":0.9}]}""",
                MediaType.APPLICATION_JSON
            ))
        worker.runNext()

        val completed = service.get(first.id, admin)
        assertEquals("READY", completed.status)
        assertEquals(1, completed.attempts)
        assertEquals(1, completed.updated)
        assertEquals(1, completed.videos.size)

        val next = service.enqueue(listOf(video.id!!), reprocess = false, user = admin)
        createdJobIds += next.id
        assertNotEquals(first.id, next.id)
    }

    @Test
    fun `failed durable job records both job and video failure`() {
        val video = video()
        val queued = service.enqueue(listOf(video.id!!), reprocess = true, user = admin)
        createdJobIds += queued.id
        server.expect { request -> assertEquals("http://localhost:18090/reprocess-existing", request.uri.toString()) }
            .andRespond(withServerError())

        worker.runNext()

        val failed = jobs.findById(queued.id).orElseThrow()
        assertEquals(VideoAiJobStatus.FAILED, failed.status)
        assertEquals(1, failed.attempts)
        assertEquals(null, failed.activeKey)
        val stored = videos.findById(video.id!!).orElseThrow()
        assertEquals(VideoProcessingStatus.READY, stored.processingStatus)
        assertEquals(VideoAiStatus.FAILED, stored.aiStatus)
        assertEquals("analysis_failed", stored.aiError)
    }

    @Test
    fun `expired processing lease is reclaimed after restart`() {
        val video = video()
        val stale = jobs.saveAndFlush(
            VideoAiJob(
                id = UUID.randomUUID().toString(),
                status = VideoAiJobStatus.PROCESSING,
                videoIds = video.id.toString(),
                activeKey = "stale-${UUID.randomUUID()}",
                attempts = 1,
                leaseUntil = Instant.now().minusSeconds(1)
            )
        )
        createdJobIds += stale.id
        server.expect { request -> assertEquals("http://localhost:18090/analyze-existing", request.uri.toString()) }
            .andRespond(withSuccess("""{"videos":[{"id":${video.id},"category":"Спорт"}]}""", MediaType.APPLICATION_JSON))

        worker.runNext()

        val recovered = jobs.findById(stale.id).orElseThrow()
        assertEquals(VideoAiJobStatus.READY, recovered.status)
        assertEquals(2, recovered.attempts)
        assertEquals(1, recovered.updatedVideos)
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `retry selects only model failures across pages and never queues duplicates`() {
        fun row(code: String?, state: VideoAiStatus = VideoAiStatus.FAILED) =
            Video(storedFileName = "retry-${UUID.randomUUID()}.mp4", aiStatus = state, aiError = code)
        val eligible = List(101) { row("MODEL_UNAVAILABLE") } +
            listOf(row("model_missing"), row("INVALID_RESPONSE"), row("CLIP_UNAVAILABLE"), row("MODEL_ERROR"))
        val skipped = listOf(row(null), row("STORAGE_QUOTA"), row("FRAMES_UNAVAILABLE"),
            row("analysis_failed"), row("missing_result"), row("MODEL_ERROR", VideoAiStatus.UNKNOWN),
            row("MODEL_ERROR", VideoAiStatus.READY), row("MODEL_ERROR", VideoAiStatus.RUNNING),
            row("MODEL_ERROR").apply { status = VideoStatus.DELETED })
        videos.saveAllAndFlush(eligible + skipped)
        val queued = service.retryAiFailures(admin)
        assertEquals(listOf(100, 5), queued.map { it.videoIds.size })
        assertEquals(eligible.map { it.id }.sortedBy { it }, queued.flatMap { it.videoIds })
        assertEquals(true, eligible.all { it.aiStatus == VideoAiStatus.PENDING && it.aiError == null })
        assertEquals(true, service.retryAiFailures(admin).isEmpty())
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `catalog queue spans pages skips completed and paused work survives until resume`() {
        val before = diagnostics.queue()
        val pending = List(105) { video() }
        videos.saveAndFlush(video().apply { aiStatus = VideoAiStatus.UNKNOWN })
        videos.saveAndFlush(video().apply { aiStatus = VideoAiStatus.READY })
        videos.saveAndFlush(video().apply { aiStatus = VideoAiStatus.FAILED; aiError = "MEDIA_INVALID" })
        videos.saveAndFlush(video().apply { status = VideoStatus.DELETED })
        videos.saveAndFlush(video().apply { processingStatus = VideoProcessingStatus.FAILED })
        assertEquals(before.unprocessed + 105, diagnostics.queue().unprocessed)
        val queued = service.enqueueUnprocessed(admin)
        val ids = queued.flatMap { it.videoIds }
        assertEquals(105 + before.unprocessed, ids.size.toLong())
        assertEquals(true, ids.containsAll(pending.map { it.id!! }))
        assertEquals(true, service.enqueueUnprocessed(admin).isEmpty())
        jobs.flush()
        val saved = diagnostics.queue()
        assertEquals(0L, saved.unprocessed)
        assertEquals(before.fileFailures + 1, saved.fileFailures)
        assertEquals(before.ready + 1, saved.ready)
        assertEquals(before.unknown + 1, saved.unknown)
        assertEquals(ids.size.toLong(), saved.batchTotal)
        assertEquals(ids.size.toLong(), saved.waiting)
        val remote = remoteWorker()
        val claim = requireNotNull(service.claimRemote(remote))
        service.start(claim)
        control.setPaused(true)
        assertEquals(true, diagnostics.queue().paused)
        assertEquals(null, service.claimNext())
        assertEquals(true, service.heartbeat(claim))
        service.complete(claim, listOf(result(claim.videoIds.single())))
        jobs.flush()
        assertEquals(1L, diagnostics.queue().batchDone)
        assertEquals(null, service.claimRemote(remote))
        control.setPaused(false)
        assertNotEquals(null, service.claimRemote(remote))
    }

    private fun video(): Video = videos.saveAndFlush(
        Video(storedFileName = "job-${UUID.randomUUID()}.mp4")
    ).also { createdVideoIds += requireNotNull(it.id) }

    @Test
    fun `old worker cannot overwrite a reclaimed attempt or its video metadata`() {
        val video = video()
        val queued = service.enqueue(listOf(video.id!!), false, admin)
        createdJobIds += queued.id
        val old = requireNotNull(service.claimNext())
        service.start(old)
        val expired = jobs.findById(queued.id).orElseThrow()
        expired.leaseUntil = Instant.now().minusSeconds(1)
        jobs.saveAndFlush(expired)
        val current = requireNotNull(service.claimNext())
        service.start(current)
        service.complete(current, listOf(VideoAiResult(video.id!!, "Музыка", "новое", 0.9, null, null, 42)))
        service.complete(old, listOf(VideoAiResult(video.id!!, "Еда", "старое", 0.9, null, null, 10)))
        service.fail(old, "late failure")
        val stored = videos.findById(video.id!!).orElseThrow()
        assertEquals("Музыка", stored.category)
        assertEquals(42, stored.durationSec)
        assertEquals(VideoProcessingStatus.READY, stored.processingStatus)
        assertEquals(VideoAiJobStatus.READY, jobs.findById(queued.id).orElseThrow().status)
    }

    @Test
    fun `overlapping requests cannot process the same video concurrently`() {
        val first = video()
        val second = video()
        val queued = service.enqueue(listOf(first.id!!), false, admin)
        createdJobIds += queued.id
        assertThrows(ConflictException::class.java) {
            service.enqueue(listOf(first.id!!, second.id!!), false, admin)
        }
        assertThrows(ConflictException::class.java) {
            service.enqueue(listOf(first.id!!), true, admin)
        }
    }

    @Test
    fun `expired remote lease cannot be renewed or completed and is requeued`() {
        val v = video()
        val job = service.enqueue(listOf(v.id!!), false, admin)
        createdJobIds += job.id
        val firstWorker = remoteWorker()
        val secondWorker = remoteWorker()
        val old = requireNotNull(service.claimRemote(firstWorker))
        assertEquals(old, service.claimRemote(firstWorker))
        assertEquals(true, service.heartbeat(old))
        assertEquals(v.id, service.start(old)?.single()?.id)
        val expired = jobs.findById(job.id).orElseThrow()
        expired.leaseUntil = Instant.now().minusSeconds(1)
        jobs.saveAndFlush(expired)
        assertEquals(false, service.heartbeat(old))
        assertEquals(AiCompletionDisposition.STALE, service.complete(old, listOf(result(v.id!!))))
        assertEquals(1, service.requeueExpired())
        assertEquals("QUEUED", service.get(job.id, admin).status)
        assertEquals(VideoAiStatus.PENDING, videos.findById(v.id!!).orElseThrow().aiStatus)
        val current = requireNotNull(service.claimRemote(secondWorker))
        assertEquals(old.attempt + 1, current.attempt)
        assertEquals(listOf(v.id!!), current.videoIds)
        assertEquals(false, service.heartbeat(current.copy(workerId = firstWorker)))
        service.start(current)
        assertEquals(AiCompletionDisposition.APPLIED, service.complete(current, listOf(result(v.id!!))))
        assertEquals(AiCompletionDisposition.ALREADY_APPLIED, service.complete(current, listOf(result(v.id!!))))
        assertEquals(AiCompletionDisposition.STALE, service.complete(old, listOf(result(v.id!!))))
        assertEquals(1, service.get(job.id, admin).updated)
    }

    @Test
    fun `remote batches persist partial progress and released work never repeats finished items`() {
        val v = listOf(video(), video(), video())
        val queued = service.enqueue(v.map { it.id!! }, false, admin)
        createdJobIds += queued.id
        val workerId = remoteWorker()
        val first = requireNotNull(service.claimRemote(workerId))
        service.start(first)
        service.complete(first, listOf(result(first.videoIds.single())))
        assertEquals(1, service.get(queued.id, admin).updated)
        val second = requireNotNull(service.claimRemote(workerId))
        service.start(second)
        assertNotEquals(first.videoIds, second.videoIds)
        assertEquals(true, service.release(second))
        val reclaimed = requireNotNull(service.claimRemote(workerId))
        assertEquals(second.videoIds, reclaimed.videoIds)
        assertEquals(false, service.release(second))
        service.start(reclaimed)
        service.complete(reclaimed, listOf(result(reclaimed.videoIds.single())))
        val third = requireNotNull(service.claimRemote(workerId))
        service.start(third)
        service.complete(third, listOf(result(third.videoIds.single()).copy(category = "Другое", aiStatus = "UNKNOWN")))
        val done = service.get(queued.id, admin)
        assertEquals("READY", done.status)
        assertEquals(2, done.updated)
        assertEquals(null, service.claimRemote(workerId))
    }

    @Test
    fun `retryable remote failures are bounded and non retryable errors terminate immediately`() {
        val v = video()
        val queued = service.enqueue(listOf(v.id!!), false, admin)
        createdJobIds += queued.id
        val workerId = remoteWorker()
        repeat(3) { attempt ->
            val claim = requireNotNull(service.claimRemote(workerId))
            service.start(claim)
            val bad = result(v.id!!).copy(aiStatus = "FAILED", aiError = "MODEL_ERROR")
            assertEquals(AiCompletionDisposition.APPLIED, service.complete(claim, listOf(bad)))
            assertEquals(if (attempt < 2) "QUEUED" else "FAILED", service.get(queued.id, admin).status)
        }
        assertEquals(VideoAiStatus.FAILED, videos.findById(v.id!!).orElseThrow().aiStatus)
        val another = video()
        val next = service.enqueue(listOf(another.id!!), false, admin)
        createdJobIds += next.id
        val claim = requireNotNull(service.claimRemote(workerId))
        service.start(claim)
        service.complete(claim, listOf(result(another.id!!).copy(aiStatus = "FAILED", aiError = "FRAMES_UNAVAILABLE")))
        assertEquals("FAILED", service.get(next.id, admin).status)
    }

    @Test
    fun `remote results preserve manual metadata and never accept replaced or deleted media`() {
        val v = video()
        val queued = service.enqueue(listOf(v.id!!), false, admin)
        createdJobIds += queued.id
        val workerId = remoteWorker()
        val claim = requireNotNull(service.claimRemote(workerId))
        service.start(claim)
        val edited = videos.findById(v.id!!).orElseThrow()
        edited.category = "Игры"
        edited.tags = "ручной тег"
        edited.categorySource = com.melltok.model.MetadataSource.MANUAL
        edited.tagsSource = com.melltok.model.MetadataSource.MANUAL
        videos.saveAndFlush(edited)
        service.complete(claim, listOf(result(v.id!!).copy(previewFileName = "not-allowed.jpg")))
        val stored = videos.findById(v.id!!).orElseThrow()
        assertEquals("Игры", stored.category)
        assertEquals("ручной тег", stored.tags)
        assertEquals(null, stored.previewFileName)

        val second = service.enqueue(listOf(v.id!!), false, admin)
        createdJobIds += second.id
        val old = requireNotNull(service.claimRemote(workerId))
        service.start(old)
        val replaced = videos.findById(v.id!!).orElseThrow()
        replaced.storedFileName = "replaced-${UUID.randomUUID()}.mp4"
        replaced.category = "Спорт"
        videos.saveAndFlush(replaced)
        service.complete(old, listOf(result(v.id!!)))
        val after = videos.findById(v.id!!).orElseThrow()
        assertEquals("Спорт", after.category)
        assertEquals(VideoAiStatus.PENDING, after.aiStatus)
        assertEquals(0, service.get(second.id, admin).updated)

        val next = service.enqueue(listOf(v.id!!), false, admin)
        createdJobIds += next.id
        val third = requireNotNull(service.claimRemote(workerId))
        service.start(third)
        val deleted = videos.findById(v.id!!).orElseThrow()
        deleted.status = VideoStatus.DELETED
        videos.saveAndFlush(deleted)
        service.complete(third, listOf(result(v.id!!)))
        assertEquals(VideoStatus.DELETED, videos.findById(v.id!!).orElseThrow().status)
        assertEquals(0, service.get(next.id, admin).updated)
    }

    @Test
    fun `concurrent registered executors cannot both claim the same job`() {
        val v = video()
        val queued = service.enqueue(listOf(v.id!!), false, admin)
        createdJobIds += queued.id
        val workers = listOf(remoteWorker(), remoteWorker())
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        val start = java.util.concurrent.CountDownLatch(1)
        try {
            val futures = workers.map { id ->
                pool.submit<ClaimedVideoAiJob?> {
                    start.await()
                    service.claimRemote(id)
                }
            }
            start.countDown()
            val claims = futures.mapNotNull { it.get(20, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1, claims.size)
            assertEquals(queued.id, claims.single().id)
        } finally {
            pool.shutdownNow()
        }
    }


    @Test
    fun `retry failures does not collide with a partially completed active job`() {
        val first = video()
        val second = video()
        val batch = service.enqueue(listOf(first.id!!, second.id!!), false, admin)
        createdJobIds += batch.id
        val remote = remoteWorker()
        repeat(3) {
            val claim = requireNotNull(service.claimRemote(remote))
            assertEquals(listOf(first.id!!), claim.videoIds)
            service.start(claim)
            service.complete(claim, listOf(result(first.id!!).copy(aiStatus = "FAILED", aiError = "MODEL_ERROR")))
        }
        assertEquals("QUEUED", service.get(batch.id, admin).status)
        assertEquals(VideoAiStatus.FAILED, videos.findById(first.id!!).orElseThrow().aiStatus)
        assertEquals(emptyList<String>(), service.retryAiFailures(admin).map { it.id })
        val remaining = requireNotNull(service.claimRemote(remote))
        assertEquals(listOf(second.id!!), remaining.videoIds)
        service.start(remaining)
        service.complete(remaining, listOf(result(second.id!!)))
        val retry = service.retryAiFailures(admin)
        createdJobIds += retry.map { it.id }
        assertEquals(listOf(first.id!!), retry.flatMap { it.videoIds })
    }

    private fun remoteWorker(): String = "test-${UUID.randomUUID()}".also {
        service.registerRemoteWorker(it)
        workerIds += it
    }

    private fun result(id: Long) = VideoAiResult(id, "Музыка", "модель", 0.9, null, null, 20)

}
