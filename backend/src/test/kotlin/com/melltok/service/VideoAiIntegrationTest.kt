package com.melltok.service

import com.melltok.exception.ExternalServiceException
import com.melltok.model.MetadataSource
import com.melltok.model.User
import com.melltok.model.Video
import com.melltok.model.VideoAiStatus
import com.melltok.dto.UpdateVideoMetaRequest
import org.springframework.jdbc.core.JdbcTemplate
import com.melltok.model.VideoProcessingStatus
import com.melltok.repository.VideoRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withServerError
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestTemplate
import java.util.UUID

@SpringBootTest
class VideoAiIntegrationTest @Autowired constructor(
    private val service: VideoAiService,
    private val states: VideoAiStateService,
    private val management: VideoManagementService,
    private val jdbc: JdbcTemplate,
    private val videos: VideoRepository,
    private val restTemplate: RestTemplate
) {
    private lateinit var server: MockRestServiceServer
    private val createdIds = mutableListOf<Long>()
    private val admin = User(id = -100, username = "ai-test-admin", passwordHash = "unused")

    @BeforeEach
    fun bindServer() {
        server = MockRestServiceServer.bindTo(restTemplate).build()
    }

    @AfterEach
    fun cleanup() {
        try {
            server.verify()
        } finally {
            videos.deleteAllById(createdIds)
            createdIds.clear()
        }
    }

    @Test
    fun `external failure is committed as failed after processing state`() {
        val video = video()
        server.expect(requestTo("http://localhost:18090/analyze-existing"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("X-Import-Token", "test-import-token-that-is-not-used-outside-tests"))
            .andRespond(withServerError())

        assertThrows(ExternalServiceException::class.java) {
            service.analyzeVideos(listOf(video.id!!), admin)
        }

        val stored = videos.findById(video.id!!).orElseThrow()
        assertEquals(VideoProcessingStatus.READY, stored.processingStatus)
        assertNull(stored.lastProcessingError)
        assertEquals(VideoAiStatus.FAILED, stored.aiStatus)
        assertEquals("analysis_failed", stored.aiError)
    }

    @Test
    fun `successful results and missing results are committed independently`() {
        val completed = video()
        val missing = video()
        server.expect(requestTo("http://localhost:18090/reprocess-existing"))
            .andRespond(withSuccess(
                """{"videos":[{"id":${completed.id},"category":"Игры","tags":"kotlin, backend","confidence":1.4,"durationSec":42}]}""",
                MediaType.APPLICATION_JSON
            ))

        val response = service.analyzeVideos(listOf(completed.id!!, missing.id!!), admin, reprocess = true)

        assertEquals(1, response["updated"])
        val ready = videos.findById(completed.id!!).orElseThrow()
        assertEquals(VideoProcessingStatus.READY, ready.processingStatus)
        assertEquals(MetadataSource.AI, ready.categorySource)
        assertEquals(1.0, ready.aiConfidence)
        assertEquals(42, ready.durationSec)
        val failed = videos.findById(missing.id!!).orElseThrow()
        assertEquals(VideoProcessingStatus.READY, failed.processingStatus)
        assertEquals(VideoAiStatus.FAILED, failed.aiStatus)
        assertEquals("missing_result", failed.aiError)
    }

    @Test
    fun `unknown and failed preserve last successful labels and manual changes win on retry`() {
        val id = video().id!!
        val ids = listOf(id)
        val good = VideoAiResult(id, "Игры", "игра", 0.9, null, null, 30, "READY")
        states.start(ids)
        states.complete(ids, listOf(good))
        for (status in listOf(VideoAiStatus.UNKNOWN, VideoAiStatus.FAILED)) {
            states.start(ids)
            val running = videos.findById(id).orElseThrow()
            assertEquals(VideoProcessingStatus.READY, running.processingStatus)
            assertEquals(VideoAiStatus.RUNNING, running.aiStatus)
            val error = "model_offline".takeIf { status == VideoAiStatus.FAILED }
            val result = good.copy(category = "Другое", tags = "видео", confidence = 0.3,
                aiStatus = status.name, aiError = error)
            val stored = states.complete(ids, listOf(result)).videos.single()
            assertEquals(status, stored.aiStatus)
            assertEquals(error, stored.aiError)
            assertEquals("Игры", stored.category)
            assertEquals("игра", stored.tags)
            assertEquals(0.9, stored.aiConfidence)
        }
        states.start(ids)
        management.updateMeta(id, UpdateVideoMetaRequest(null, "Спорт", "лыжи"), admin)
        val stored = states.complete(ids, listOf(good)).videos.single()
        assertEquals("Спорт", stored.category)
        assertEquals("лыжи", stored.tags)
        assertEquals(VideoAiStatus.READY, stored.aiStatus)
        assertNull(stored.aiError)
    }

    @Test
    fun `diagnostics keeps SQL counts and CLIP health when importer is unavailable`() {
        val diagnostics = AdminAiStatusService(jdbc, "http://importer", "test-token", "http://vision")
        val remote = MockRestServiceServer.bindTo(diagnostics.client).build()
        repeat(2) {
            remote.expect(requestTo("http://importer/ai/health"))
                .andExpect(header("X-Import-Token", "test-token")).andRespond(withServerError())
            remote.expect(requestTo("http://vision/health")).andRespond(withSuccess(
                """{"ready":true,"indexed":10,"total":12,"errors":2,"lastSyncAt":1750000000}""",
                MediaType.APPLICATION_JSON))
        }
        val before = diagnostics.status()
        val ids = listOf(video().id!!)
        states.start(ids)
        states.fail(ids, "model_offline")
        val status = diagnostics.status()
        assertEquals(false, status.available)
        assertEquals("importer_unavailable", status.error)
        assertEquals(true, status.clipReady)
        assertEquals(10, status.indexed)
        assertEquals(1750000000.0, status.lastSyncAt)
        assertEquals(before.unknown + 1, status.unknown)
        assertEquals(before.totalVideos + 1, status.totalVideos)
        assertEquals(before.failed + 1, status.failed)
        assertEquals(before.retryable + 1, status.retryable)
        remote.verify()
    }

    private fun video(): Video = videos.saveAndFlush(
        Video(storedFileName = "ai-${UUID.randomUUID()}.mp4")
    ).also { createdIds += requireNotNull(it.id) }
}
