package com.tgfeed.service

import com.tgfeed.dto.VideoDto
import com.tgfeed.dto.VideoProgressRequest
import com.tgfeed.exception.ValidationException
import com.tgfeed.model.User
import com.tgfeed.model.Video
import com.tgfeed.repository.*
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.*
import org.springframework.mock.web.MockMultipartFile
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional

class VideoServiceFailureTest {
    @TempDir lateinit var directory: Path
    private val videos = mock<VideoRepository>()
    private val mapper = mock<VideoMapperService>()
    private val user = User(id = 1, username = "tester", passwordHash = "test")

    private fun service() = VideoService(
        videos = videos, likes = mock(), views = mock(), viewEvents = mock(),
        progress = mock(), favorites = mock(), reports = mock(), hidden = mock(),
        impressions = mock(), searchEvents = mock(), mapper = mapper,
        preferences = mock(), quality = mock(), abuse = mock(),
        files = VideoFileService(directory.toString(), 0), restTemplate = mock(),
        registry = SimpleMeterRegistry(), importerUrl = "http://localhost:18090",
        importToken = "test-import-token-at-least-24-chars", quarantineReportThreshold = 5
    )

    private fun upload(service: VideoService, category: String? = null) = service.upload(
        MockMultipartFile("file", "clip.mp4", "video/mp4", byteArrayOf(1, 2, 3)),
        null, category, null, user
    )

    private fun mediaFiles(): List<Path> = Files.list(directory).use { paths ->
        paths.filter { Files.isRegularFile(it) }.toList()
    }

    @Test
    fun `invalid metadata is rejected before writing media`() {
        assertThrows(ValidationException::class.java) { upload(service(), "not-a-category") }
        assertTrue(mediaFiles().isEmpty())
        verifyNoInteractions(videos)
    }

    @Test
    fun `database save failure cleans the uploaded file`() {
        whenever(videos.save(any<Video>())).thenThrow(IllegalStateException("database unavailable"))
        val error = assertThrows(IllegalStateException::class.java) { upload(service()) }
        assertEquals("database unavailable", error.message)
        assertTrue(mediaFiles().isEmpty())
    }

    private fun completeUpload(status: Int): List<Path> {
        whenever(videos.save(any<Video>())).thenAnswer { invocation ->
            invocation.getArgument<Video>(0).also { it.id = 1 }
        }
        val dto = mock<VideoDto>()
        whenever(mapper.toDto(any<Video>(), eq(user))).thenReturn(dto)
        TransactionSynchronizationManager.initSynchronization()
        try {
            upload(service())
            assertEquals(1, mediaFiles().size)
            TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCompletion(status) }
            return mediaFiles()
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
        }
    }

    @Test
    fun `transaction rollback cleans file after upload method has returned`() {
        assertTrue(completeUpload(TransactionSynchronization.STATUS_ROLLED_BACK).isEmpty())
    }

    @Test
    fun `committed upload preserves file`() {
        assertEquals(1, completeUpload(TransactionSynchronization.STATUS_COMMITTED).size)
    }

    @Test
    fun `unknown transaction outcome does not destroy potentially committed media`() {
        assertEquals(1, completeUpload(TransactionSynchronization.STATUS_UNKNOWN).size)
    }

    @Test
    fun `bulk metadata cannot bypass permanent deletion cleanup`() {
        assertThrows(ValidationException::class.java) {
            service().bulkUpdateMeta(listOf(1), null, null, status = "DELETED")
        }
        verifyNoInteractions(videos)
    }

    @Test
    fun `client duration cannot override known server duration`() {
        whenever(videos.findById(1)).thenReturn(Optional.of(Video(id = 1, durationSec = 60)))
        assertThrows(ValidationException::class.java) {
            service().saveProgress(1, user, VideoProgressRequest(positionSec = 100, durationSec = 1000))
        }
    }
}
