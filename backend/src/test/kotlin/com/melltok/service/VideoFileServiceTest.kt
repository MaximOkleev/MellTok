package com.melltok.service

import com.melltok.exception.ValidationException
import com.melltok.exception.StorageCapacityException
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
import java.nio.file.attribute.FileTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.FutureTask

class VideoFileServiceTest {
    @TempDir
    lateinit var directory: Path

    private fun service(quota: Long = 0) = VideoFileService(directory.toString(), quota)

    @Test
    fun `scan scratch cleanup removes only abandoned protocol files`() {
        val files = service()
        val inbox = Files.createDirectory(directory.resolve("inbox"))
        val old = Files.writeString(inbox.resolve("import_00000000-0000-0000-0000-000000000001.mp4"), "old")
        val partial = Files.writeString(inbox.resolve(".upload_00000000-0000-0000-0000-000000000002.mp4.part"), "partial")
        val unrelated = Files.writeString(inbox.resolve("original.mp4"), "keep")
        val active = Files.writeString(inbox.resolve("import_00000000-0000-0000-0000-000000000003.mp4"), "active")
        listOf(old, partial, unrelated).forEach { Files.setLastModifiedTime(it, FileTime.fromMillis(0)) }
        assertEquals(2, files.cleanupStaleScanInput(inbox, java.time.Instant.now().minusSeconds(86400)))
        assertFalse(Files.exists(old))
        assertFalse(Files.exists(partial))
        assertEquals("keep", Files.readString(unrelated))
        assertEquals("active", Files.readString(active))
    }

    @Test
    fun `partial Telegram writes are charged once and an abandoned lease expires`() {
        val files = service(12)
        val part = ".0123456789abcdef0123456789abcdef.part"
        Files.writeString(directory.resolve(part), "123")
        val lease = Files.createFile(directory.resolve("$part.reserve-8"))
        Files.writeString(directory.resolve(".trash/old.jpg"), "xyz")
        val capacity = files.capacity.status()
        assertEquals(6L, capacity.usedBytes)
        assertEquals(5L, capacity.reservedBytes)
        assertEquals(1L, capacity.availableBytes)
        val upload = MockMultipartFile("clip", ByteArray(2))
        assertEquals("quota", assertThrows(StorageCapacityException::class.java) { files.store(upload) }.reason)
        Files.setLastModifiedTime(lease, FileTime.fromMillis(0))
        assertEquals(6L, files.capacity.status().availableBytes)
        assertFalse(Files.exists(lease))
        files.store(upload)
    }

    @Test
    fun `disk reserve blocks writes but existing clips remain readable`() {
        val files = VideoFileService(directory.toString(), 0, Long.MAX_VALUE)
        Files.writeString(directory.resolve("clip.mp4"), "still available")
        assertEquals("disk_reserve", files.capacity.status().pauseReason)
        assertThrows(StorageCapacityException::class.java) { files.store(MockMultipartFile("new", ByteArray(10))) }
        assertEquals("still available", Files.readString(files.resolveExisting("clip.mp4")))
    }

    @Test
    fun `concurrent uploads cannot both consume the last space`() {
        val first = service(10)
        val second = service(10)
        val acquired = CountDownLatch(1)
        val release = CountDownLatch(1)
        val task = FutureTask {
            first.store(object : MockMultipartFile("a", ByteArray(7)) {
                override fun getInputStream(): InputStream {
                    acquired.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                    return super.getInputStream()
                }
            })
        }
        val writer = Thread(task).apply { start() }
        try {
            assertTrue(acquired.await(5, TimeUnit.SECONDS))
            assertEquals(7L, second.capacity.status().reservedBytes)
            assertThrows(StorageCapacityException::class.java) {
                second.store(MockMultipartFile("b", ByteArray(4)))
            }
        } finally {
            release.countDown()
            task.get(10, TimeUnit.SECONDS)
            writer.join(10_000)
            assertFalse(writer.isAlive)
        }
        assertEquals(0L, first.capacity.status().reservedBytes)
        assertEquals(7L, first.capacity.status().usedBytes)
    }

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

        Files.delete(directory.resolve("preview.jpg/blocker"))
        Files.delete(directory.resolve("preview.jpg"))
        files.restore(staged)
        assertEquals("preview", Files.readString(directory.resolve("preview.jpg")))
        assertEquals("video", Files.readString(directory.resolve("clip.mp4")))
        assertTrue(entries(directory.resolve(".trash")).isEmpty())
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
