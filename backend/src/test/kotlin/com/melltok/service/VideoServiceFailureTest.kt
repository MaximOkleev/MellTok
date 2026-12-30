package com.melltok.service

import com.melltok.dto.VideoDto
import com.melltok.dto.ImportVideoRequest
import com.melltok.dto.VideoProgressRequest
import com.melltok.exception.ValidationException
import com.melltok.model.User
import com.melltok.model.Video
import com.melltok.repository.*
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

    private fun service(quarantine: Boolean = false) = VideoManagementService(
        quarantineUploads = quarantine,
        videos = videos,
        likes = mock(),
        views = mock(),
        viewEvents = mock(),
        progress = mock(),
        favorites = mock(),
        reports = mock(),
        hidden = mock(),
        impressions = mock(),
        mapper = mapper,
        files = VideoFileService(directory.toString(), 0)
    )

    private fun playback() = WatchProgressService(
        interactions = mock(),
        users = mock<UserRepository>().also { whenever(it.lockAccount(user.id)).thenReturn(user) },
        revisions = mock(),
        impressions = mock(),
        videos = videos,
        views = mock(),
        viewEvents = mock(),
        progress = mock(),
        mapper = mapper,
        preferences = mock(),
        abuse = mock()
    )

    private fun upload(service: VideoManagementService, category: String? = null) = service.upload(
        MockMultipartFile("file", "clip.mp4", "video/mp4", byteArrayOf(0, 0, 0, 20) + "ftypisom".toByteArray()),
        null, category, null, user
    )

    private fun mediaFiles(): List<Path> = Files.list(directory).use { paths ->
        paths.filter { Files.isRegularFile(it) }.toList()
    }

    @Test
    fun `optional quarantine prevents immediate publication of manual uploads`() {
        whenever(videos.save(any<Video>())).thenAnswer { it.arguments[0] }
        val dto = mock<VideoDto>()
        whenever(mapper.toDto(any<Video>(), eq(user))).thenReturn(dto)
        upload(service(true))
        verify(videos).save(check<Video> {
            assertEquals(com.melltok.model.VideoStatus.QUARANTINED, it.status)
        })
    }

    @Test
    fun `only an unreferenced duplicate with an intact original permits importer cleanup`() {
        val original = Files.writeString(directory.resolve("original.mp4"), "clip")
        Files.writeString(directory.resolve("new.mp4"), "clip")
        val existing = Video(id = 1, storedFileName = "original.mp4")
        whenever(videos.findByFileHash(any())).thenReturn(existing)
        val dto = mock<VideoDto>()
        whenever(mapper.toDto(eq(existing), isNull<User>())).thenReturn(dto)
        val request = ImportVideoRequest(23, "new.mp4")
        val service = service()
        assertEquals("original.mp4", service.importVideo(request).duplicateOfFile)
        assertNull(service.importVideo(request.copy(storedFileName = "original.mp4")).duplicateOfFile)
        Files.writeString(original, "corrupted")
        assertNull(service.importVideo(request).duplicateOfFile)
        whenever(videos.findByTelegramMessageId(23)).thenReturn(existing)
        assertNull(service.importVideo(request).duplicateOfFile)
    }

    @Test
    fun `invalid metadata is rejected before writing media`() {
        assertThrows(ValidationException::class.java) { upload(service(), "not-a-category") }
        assertTrue(mediaFiles().isEmpty())
        verifyNoInteractions(videos)
    }

    @Test
    fun `manual uploads require a matching video container before storage`() {
        val mp4 = byteArrayOf(0, 0, 0, 20) + "ftypisom".toByteArray()
        val ebml = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()) + ByteArray(8)
        val avi = "RIFF0000AVI ".toByteArray()
        for ((filename, data) in listOf("clip.MP4" to mp4, "clip.mov" to mp4, "clip.m4v" to mp4,
            "clip.mkv" to ebml, "clip.webm" to ebml, "clip.avi" to avi)) {
            validateVideoUpload(MockMultipartFile("file", filename, "application/octet-stream", data))
        }
        for ((filename, data) in listOf("clip.txt" to mp4, "clip.webm" to mp4, "clip.mp4" to avi,
            "clip.mp4" to ByteArray(3), "clip" to mp4)) {
            val file = MockMultipartFile("file", filename, "video/mp4", data)
            assertThrows(ValidationException::class.java) { service().upload(file, null, null, null, user) }
        }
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
        whenever(videos.lockAllByIdIn(listOf(1L))).thenReturn(listOf(Video(id = 1, durationSec = 60)))
        assertThrows(ValidationException::class.java) {
            playback().saveProgress(1, user, VideoProgressRequest(positionSec = 100, durationSec = 1000))
        }
    }
}
