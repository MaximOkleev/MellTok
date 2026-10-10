package com.tgfeed.service

import com.tgfeed.model.User
import com.tgfeed.model.UserRole
import com.tgfeed.model.Video
import com.tgfeed.model.VideoAiJobStatus
import com.tgfeed.model.VideoAiJob
import com.tgfeed.model.VideoProcessingStatus
import com.tgfeed.repository.UserRepository
import com.tgfeed.repository.VideoAiJobRepository
import com.tgfeed.repository.VideoRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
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
                """{"videos":[{"id":${video.id},"category":"technology","confidence":0.9}]}""",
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
        assertEquals(VideoProcessingStatus.FAILED, videos.findById(video.id!!).orElseThrow().processingStatus)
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
            .andRespond(withSuccess("""{"videos":[{"id":${video.id}}]}""", MediaType.APPLICATION_JSON))

        worker.runNext()

        val recovered = jobs.findById(stale.id).orElseThrow()
        assertEquals(VideoAiJobStatus.READY, recovered.status)
        assertEquals(2, recovered.attempts)
        assertEquals(1, recovered.updatedVideos)
    }

    private fun video(): Video = videos.saveAndFlush(
        Video(storedFileName = "job-${UUID.randomUUID()}.mp4")
    ).also { createdVideoIds += requireNotNull(it.id) }
}
