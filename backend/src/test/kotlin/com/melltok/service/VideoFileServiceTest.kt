package com.melltok.service

import com.melltok.exception.ValidationException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.springframework.mock.web.MockMultipartFile
import org.springframework.web.multipart.MultipartFile
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path

class VideoFileServiceTest {
    @TempDir
    lateinit var directory: Path

    private fun service(quota: Long = 0) = VideoFileService(directory.toString(), quota)

    @Test
    fun `interrupted upload removes partially copied file`() {
        val files = service()
        val stream = object : InputStream() {
            var reads = 0
            override fun read(): Int {
                if (reads++ < 3) return 42
                throw IOException("Upload interrupted")
            }
        }
        val upload = mock<MultipartFile> {
            on { isEmpty } doReturn false
            on { size } doReturn 10L
            on { originalFilename } doReturn "clip.mp4"
            on { inputStream } doReturn stream
        }

        val error = assertThrows(IOException::class.java) { files.store(upload) }

        assertEquals("Upload interrupted", error.message)
        assertEquals(listOf(".trash"), entries(directory))
    }

    @Test
    fun `quota checks actual copied bytes and cleans rejected upload`() {
        val files = service(quota = 2)
        val upload = object : MockMultipartFile("file", "clip.mp4", "video/mp4", byteArrayOf(1, 2, 3)) {
            override fun getSize(): Long = 1
        }

        assertThrows(ValidationException::class.java) { files.store(upload) }
        assertEquals(listOf(".trash"), entries(directory))
    }

    @Test
    fun `successful upload preserves content without temporary files`() {
        val files = service()
        val content = byteArrayOf(1, 2, 3)
        val (name, path) = files.store(MockMultipartFile("file", "clip.webm", "video/webm", content))

        assertTrue(name.endsWith(".webm"))
        assertArrayEquals(content, Files.readAllBytes(path))
        assertEquals(setOf(".trash", name), entries(directory).toSet())
    }

    @Test
    fun `invalid later path does not move earlier media`() {
        val files = service()
        val video = Files.writeString(directory.resolve("clip.mp4"), "video")

        assertThrows(ValidationException::class.java) {
            files.stageDelete(listOf("clip.mp4", "../outside.jpg"))
        }

        assertEquals("video", Files.readString(video))
        assertTrue(entries(directory.resolve(".trash")).isEmpty())
    }

    @Test
    fun `move failure restores already staged media`() {
        val files = service()
        val video = Files.writeString(directory.resolve("clip.mp4"), "video")
        // The source fits a filesystem component; the trash UUID prefix exceeds its limit.
        val longName = "x".repeat(240)
        val preview = Files.writeString(directory.resolve(longName), "preview")

        assertThrows(IOException::class.java) {
            files.stageDelete(listOf("clip.mp4", longName))
        }

        assertEquals("video", Files.readString(video))
        assertEquals("preview", Files.readString(preview))
        assertTrue(entries(directory.resolve(".trash")).isEmpty())
    }

    @Test
    fun `restore attempts other files when one destination is blocked`() {
        val files = service()
        Files.writeString(directory.resolve("clip.mp4"), "video")
        Files.writeString(directory.resolve("preview.jpg"), "preview")
        val staged = files.stageDelete(listOf("clip.mp4", "preview.jpg"))
        Files.createDirectory(directory.resolve("preview.jpg"))
        Files.writeString(directory.resolve("preview.jpg/blocker"), "blocked")

        assertThrows(IOException::class.java) { files.restore(staged) }

        assertEquals("video", Files.readString(directory.resolve("clip.mp4")))
        assertEquals("preview", Files.readString(staged.moves.last().second))
    }

    @Test
    fun `staged deletion handles duplicates missing files and rollback`() {
        val files = service()
        Files.writeString(directory.resolve("clip.mp4"), "video")
        val staged = files.stageDelete(listOf(null, "missing.jpg", "clip.mp4", "./clip.mp4"))

        assertEquals(1, staged.moves.size)
        assertFalse(Files.exists(directory.resolve("clip.mp4")))
        files.restore(staged)
        assertEquals("video", Files.readString(directory.resolve("clip.mp4")))
        assertTrue(entries(directory.resolve(".trash")).isEmpty())
    }

    private fun entries(path: Path): List<String> =
        Files.list(path).use { paths -> paths.map { it.fileName.toString() }.toList() }
}
