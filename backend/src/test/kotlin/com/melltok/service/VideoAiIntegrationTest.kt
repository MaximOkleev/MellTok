package com.melltok.service

import com.melltok.exception.ExternalServiceException
import com.melltok.model.MetadataSource
import com.melltok.model.User
import com.melltok.model.Video
import com.melltok.model.VideoProcessingStatus
import com.melltok.repository.VideoRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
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
        assertEquals(VideoProcessingStatus.FAILED, stored.processingStatus)
        assertNotNull(stored.lastProcessingError)
    }

    @Test
    fun `successful results and missing results are committed independently`() {
        val completed = video()
        val missing = video()
        server.expect(requestTo("http://localhost:18090/reprocess-existing"))
            .andRespond(withSuccess(
                """{"videos":[{"id":${completed.id},"category":"technology","tags":"kotlin, backend","confidence":1.4,"durationSec":42}]}""",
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
        assertEquals(VideoProcessingStatus.FAILED, failed.processingStatus)
        assertEquals("Importer returned no result", failed.lastProcessingError)
    }

    private fun video(): Video = videos.saveAndFlush(
        Video(storedFileName = "ai-${UUID.randomUUID()}.mp4")
    ).also { createdIds += requireNotNull(it.id) }
}
