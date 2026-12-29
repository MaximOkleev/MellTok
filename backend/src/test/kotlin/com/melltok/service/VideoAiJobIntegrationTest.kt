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
    private val jobs: VideoAiJobRepository,
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val restTemplate: RestTemplate
) {
    private lateinit var server: MockRestServiceServer
    private lateinit var admin: User
    private val createdVideoIds = mutableListOf<Long>()
    private val createdJobIds = mutableListOf<String>()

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
}
