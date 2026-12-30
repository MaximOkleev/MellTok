package com.melltok.service

import com.melltok.config.AccessPolicy
import com.melltok.controller.MediaResponseFactory
import com.melltok.exception.NotFoundException
import com.melltok.model.Video
import com.melltok.repository.VideoRepository
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.*
import java.util.Optional

class MediaReadTest {
    @TempDir lateinit var root: Path

    @Test
    fun `replacement after verification cannot change full response range or preview`() {
        val files = VideoFileService(root.toString(), 0, verifyMediaIntegrity = true)
        val original = Files.writeString(root.resolve("sample.mp4"), "abcdefgh")
        val jpeg = byteArrayOf(-1, -40, 1, -1, -39)
        val preview = Files.write(root.resolve("image.jpg"), jpeg)
        val video = Video(storedFileName = "sample.mp4", previewFileName = "image.jpg",
            sizeBytes = 8, fileHash = files.sha256(original))
        val repository = mock<VideoRepository>()
        whenever(repository.findById(1L)).thenReturn(Optional.of(video))
        val media = VideoMediaService(repository, mock(), files)
        val factory = MediaResponseFactory(SimpleMeterRegistry(), AccessPolicy(false))
        val full = factory.file(media.file(1))
        val image = factory.image(media.preview(1))
        val checked = media.adminFile(1)
        val replacement = Files.writeString(root.resolve("new.mp4"), "12345678")
        val replacedWhileOpen = try {
            Files.move(replacement, original, ATOMIC_MOVE, REPLACE_EXISTING)
            true
        } catch (e: java.nio.file.AccessDeniedException) {
            // Windows can deny replacing an open file. Linux must exercise the replacement race.
            if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) throw e
            false
        }
        Files.move(Files.writeString(root.resolve("new.jpg"), "ABCDE"), preview, ATOMIC_MOVE, REPLACE_EXISTING)
        val range = factory.fileRange(checked, "bytes=2-4", true)
        assertAll(
            { assertEquals("abcdefgh", full.body!!.inputStream.use { it.readBytes().decodeToString() }) },
            { assertEquals("cde", range.body!!.inputStream.use { it.readBytes().decodeToString() }) },
            { assertArrayEquals(jpeg, image.body!!.inputStream.use { it.readBytes() }) }
        )
        if (!replacedWhileOpen) Files.move(replacement, original, ATOMIC_MOVE, REPLACE_EXISTING)
        assertThrows(NotFoundException::class.java) { factory.file(media.file(1)) }
    }

    @Test
    fun `ranges cross block boundaries and in-place changes cannot leak into an open stream`() {
        val files = VideoFileService(root.toString(), 0, verifyMediaIntegrity = true)
        val bytes = ByteArray(BLOCK + 29) { (it % 127).toByte() }
        val path = Files.write(root.resolve("blocks.mp4"), bytes)
        val video = Video(storedFileName = "blocks.mp4", sizeBytes = bytes.size.toLong(), fileHash = files.sha256(path))
        val factory = MediaResponseFactory(SimpleMeterRegistry(), AccessPolicy(false))
        val range = factory.fileRange(files.openCatalog(video), "bytes=${BLOCK - 5}-${BLOCK + 2}")
        assertArrayEquals(bytes.copyOfRange(BLOCK - 5, BLOCK + 3), range.body!!.inputStream.use { it.readBytes() })
        val suffix = factory.fileRange(files.openCatalog(video), "bytes=-4")
        assertArrayEquals(bytes.takeLast(4).toByteArray(), suffix.body!!.inputStream.use { it.readBytes() })
        files.openCatalog(video).use { read ->
            val input = read.stream(BLOCK.toLong())
            Files.write(path, ByteArray(bytes.size))
            assertThrows(java.io.IOException::class.java) { input.read() }
        }
    }
}
